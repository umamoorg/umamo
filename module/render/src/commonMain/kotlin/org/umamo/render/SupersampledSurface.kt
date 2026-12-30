package org.umamo.render

import org.umamo.render.device.RenderDevice
import org.umamo.render.device.RenderTarget
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import kotlin.math.max

/**
 * Offscreen target pair for the viewport: a write-only supersampled draw target and a sampled
 * display-size resolve target.
 *
 * Allocation is grow-only to avoid recreating framebuffers every frame during resizes or when
 * differently sized areas share one surface.  Each render uses the bottom-left region of both
 * targets at the requested size.  All calls must run on the render thread with the device's context
 * current.
 *
 * @property RenderDevice device The backend owning the targets.
 * @property Int          scale  Maximum framebuffer pixels per display pixel (bounds `activeScale` in [ensure]).
 */
class SupersampledSurface(
	private val device: RenderDevice,
	val scale: Int,
) {
	private var draw: RenderTarget? = null
	private var resolve: RenderTarget? = null
	private var drawCapacityWidth = 0
	private var drawCapacityHeight = 0
	private var resolveCapacityWidth = 0
	private var resolveCapacityHeight = 0

	/** The display-pixel width of the most recent [ensure] - the used extent of both targets. */
	var usedWidth: Int = 0
		private set

	/** The display-pixel height of the most recent [ensure] - the used extent of both targets. */
	var usedHeight: Int = 0
		private set

	/** The supersample factor of the most recent [ensure] (1 up to [scale]). */
	var usedScale: Int = scale
		private set

	/** The supersampled draw target (capacity-sized; render its used region).  Call [ensure] first. */
	val drawTarget: RenderTarget
		get() = draw ?: error("ensure(width, height) before drawTarget")

	/** The resolve target the read-back reads (capacity-sized; used region only).  Call [ensure] first. */
	val resolveTarget: RenderTarget
		get() = resolve ?: error("ensure(width, height) before resolveTarget")

	/**
	 * Ensures both targets fit a [width] x [height] render (draw target at [activeScale]x), growing
	 * only when a requested axis exceeds capacity.
	 *
	 * @param Int width       Display width in pixels.
	 * @param Int height      Display height in pixels.
	 * @param Int activeScale Supersample factor for this render (defaults to [scale]).
	 * @return RenderTarget The supersampled draw target.
	 */
	fun ensure(width: Int, height: Int, activeScale: Int = scale): RenderTarget {
		require(width > 0 && height > 0) { "surface size must be positive, got ${width}x$height" }
		require(activeScale in 1..scale) { "activeScale must be in 1..$scale, got $activeScale" }
		val drawWidth = width * activeScale
		val drawHeight = height * activeScale

		if (drawWidth > drawCapacityWidth || drawHeight > drawCapacityHeight) {
			draw?.let { existing -> device.destroyRenderTarget(existing) }
			drawCapacityWidth = max(drawWidth, drawCapacityWidth)
			drawCapacityHeight = max(drawHeight, drawCapacityHeight)
			draw =
				device.createRenderTarget(
					RenderTargetSpec(drawCapacityWidth, drawCapacityHeight, TextureFormat.Rgba8, sampled = false),
				)
		}

		if (width > resolveCapacityWidth || height > resolveCapacityHeight) {
			resolve?.let { existing -> device.destroyRenderTarget(existing) }
			resolveCapacityWidth = max(width, resolveCapacityWidth)
			resolveCapacityHeight = max(height, resolveCapacityHeight)
			resolve =
				device.createRenderTarget(
					RenderTargetSpec(resolveCapacityWidth, resolveCapacityHeight, TextureFormat.Rgba8, sampled = true),
				)
		}

		usedWidth = width
		usedHeight = height
		usedScale = activeScale

		return drawTarget
	}

	/** Box-downscales the draw target's used region into the resolve target's used region. */
	fun resolve() {
		device.resolveUsed(drawTarget, usedWidth * usedScale, usedHeight * usedScale, resolveTarget, usedWidth, usedHeight)
	}

	/** Frees both targets and resets the capacities.  Safe to call before the first [ensure] and idempotent. */
	fun dispose() {
		draw?.let { device.destroyRenderTarget(it) }
		resolve?.let { device.destroyRenderTarget(it) }
		draw = null
		resolve = null
		drawCapacityWidth = 0
		drawCapacityHeight = 0
		resolveCapacityWidth = 0
		resolveCapacityHeight = 0
		usedWidth = 0
		usedHeight = 0
		usedScale = scale
	}
}