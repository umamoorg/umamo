package org.umamo.editor.desktop.viewport

import org.umamo.render.ViewportCamera

/**
 * Minimum interval between resize-driven re-renders while an area's size is actively changing (about
 * 20 Hz).  Pose, camera, and state changes are never throttled.
 */
internal const val RESIZE_THROTTLE_NANOS = 50_000_000L

/** How long a size must hold still before it counts as settled (the full-quality render then runs). */
internal const val RESIZE_SETTLE_NANOS = 25_000_000L

/**
 * The values one scheduling pass judges every area against, read once at the top of the pass.
 *
 * @property Long paramsVersion    The pose version a puppet area must have rendered to be fresh.
 * @property Int  settleScale      Framebuffer pixels per display pixel for a still frame.
 * @property Int  interactiveScale The scale for a frame rendered while a size is still in motion.
 * @property Long nowNanos         The pass's monotonic timestamp.
 */
internal class RenderTick(
	val paramsVersion: Long,
	val settleScale: Int,
	val interactiveScale: Int,
	val nowNanos: Long,
)

/** What the loop does with one sized, idle area this pass. */
internal sealed interface AreaRenderDecision {
	/** Every stamp matches what the area shows: nothing to draw. */
	data object Fresh : AreaRenderDecision

	/**
	 * Only the size is stale and the resize throttle holds it back: skip this pass and let the idle
	 * sleep revisit.
	 */
	data object Deferred : AreaRenderDecision

	/**
	 * Render now.
	 *
	 * @property Int scale Framebuffer pixels per display pixel for this render.
	 */
	data class Render(val scale: Int) : AreaRenderDecision
}

/**
 * Records size changes for the resize throttle.  The first observation (0×0) leaves the slot settled
 * so a new area renders at full quality immediately.
 *
 * @param AreaSlot slot     The area observed.
 * @param Int      width    The area's requested width.
 * @param Int      height   The area's requested height.
 * @param Long     nowNanos The pass's monotonic timestamp.
 */
internal fun observeAreaSize(slot: AreaSlot, width: Int, height: Int, nowNanos: Long) {
	if (width != slot.observedWidth || height != slot.observedHeight) {
		val firstObservation = slot.observedWidth == 0 && slot.observedHeight == 0
		slot.observedWidth = width
		slot.observedHeight = height

		if (!firstObservation) {
			slot.sizeChangedNanos = nowNanos
		}
	}
}

/**
 * Whether the area's last render matches its size and settle scale.  Interactive-scale frames stay
 * stale so a settle render replaces them once resizing stops.
 *
 * @param AreaSlot slot        The area.
 * @param Int      width       The requested width.
 * @param Int      height      The requested height.
 * @param Int      settleScale The scale a still frame renders at.
 * @return Boolean True when neither the size nor the quality is stale.
 */
internal fun isSizeFresh(slot: AreaSlot, width: Int, height: Int, settleScale: Int): Boolean =
	slot.renderedWidth == width && slot.renderedHeight == height && slot.renderedScale == settleScale

/**
 * Whether everything but the size is fresh.  A UV scene is model-independent, so its freshness ignores
 * the pose version and the puppet render version.
 *
 * @param AreaSlot       slot             The area.
 * @param ViewportCamera camera           The camera established for this pass, compared by identity.
 * @param Long           paramsVersion    The pose version.
 * @param Long           puppetRenderBump The puppet render version.
 * @param Long           atlasRenderBump  The atlas render version.
 * @return Boolean True when the area's last render still shows the current state.
 */
internal fun isRestFresh(
	slot: AreaSlot,
	camera: ViewportCamera,
	paramsVersion: Long,
	puppetRenderBump: Long,
	atlasRenderBump: Long,
): Boolean =
	when (slot.scene) {
		RenderScene.Puppet2D -> {
			slot.renderedParamsVersion == paramsVersion &&
				slot.renderedCamera === camera &&
				slot.puppetRenderBumpDone == puppetRenderBump &&
				slot.renderedOverlays == slot.overlays
		}

		// Kind and payload are read as ONE value, so a switch can never be observed half
		// applied.  Equality rather than identity: AtlasPage compares its index, SourceLayer's
		// image compares by reference, and the overlay and placement preview either carries
		// compare by identity, which is the freshness test either surface wants.
		RenderScene.UvScene -> {
			slot.renderedUvContent == slot.uvContent &&
				slot.renderedCamera === camera &&
				slot.atlasRenderBumpDone == atlasRenderBump &&
				slot.renderedOverlays == slot.overlays
		}
	}

/**
 * Whether a size-only staleness should wait for the settle or throttle interval.
 *
 * @param AreaSlot slot     The area being considered.
 * @param Long     nowNanos The loop pass's monotonic timestamp.
 * @return Boolean True to skip this tick and let the idle sleep revisit.
 */
internal fun shouldDeferResizeRender(slot: AreaSlot, nowNanos: Long): Boolean {
	val settled = nowNanos - slot.sizeChangedNanos >= RESIZE_SETTLE_NANOS
	val throttleElapsed = nowNanos - slot.resizeRenderNanos >= RESIZE_THROTTLE_NANOS

	return !settled && !throttleElapsed
}

/**
 * Scale for this render: interactive scale while resizing, settle scale once still.
 *
 * @param AreaSlot slot             The area being rendered.
 * @param Long     nowNanos         The pass's monotonic timestamp.
 * @param Int      settleScale      The scale a still frame renders at.
 * @param Int      interactiveScale The scale a frame renders at while the size is in motion.
 * @return Int Framebuffer pixels per display pixel for this render.
 */
internal fun renderScaleFor(slot: AreaSlot, nowNanos: Long, settleScale: Int, interactiveScale: Int): Int {
	val sizeInMotion = nowNanos - slot.sizeChangedNanos < RESIZE_SETTLE_NANOS

	return if (sizeInMotion) interactiveScale else settleScale
}

/**
 * Pure render scheduling decision (`Fresh`, `Deferred`, or `Render`) for one sized, idle area.
 * Render versions are passed per area so mid-pass bumps apply to later areas.
 *
 * @param AreaSlot       slot             The area.
 * @param Int            width            The requested width.
 * @param Int            height           The requested height.
 * @param ViewportCamera camera           The camera established for this pass.
 * @param RenderTick     tick             The pass's pose version, scales, and timestamp.
 * @param Long           puppetRenderBump The puppet render version, as read for this area.
 * @param Long           atlasRenderBump  The atlas render version, as read for this area.
 * @return AreaRenderDecision Fresh, Deferred, or Render with its scale.
 */
internal fun decideAreaRender(
	slot: AreaSlot,
	width: Int,
	height: Int,
	camera: ViewportCamera,
	tick: RenderTick,
	puppetRenderBump: Long,
	atlasRenderBump: Long,
): AreaRenderDecision {
	val sizeFresh = isSizeFresh(slot, width, height, tick.settleScale)
	val restFresh = isRestFresh(slot, camera, tick.paramsVersion, puppetRenderBump, atlasRenderBump)

	if (sizeFresh && restFresh) {
		return AreaRenderDecision.Fresh
	}

	if (restFresh && shouldDeferResizeRender(slot, tick.nowNanos)) {
		return AreaRenderDecision.Deferred
	}

	return AreaRenderDecision.Render(renderScaleFor(slot, tick.nowNanos, tick.settleScale, tick.interactiveScale))
}