package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.editsUvs
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.hostsOperationStrip

/*
 * Single resolver for hovered-area command routing.
 *
 * One hovered-surface resolver (area id + space kind) backs every command so actions run where the
 * pointer is, or do nothing when no matching surface is under the pointer.  The exception is
 * [CommandRouting.operationStripArea], which places the settings strip of an already-executed
 * document-wide operation in the last-touched work surface (or the workspace's first work surface).
 *
 * Every method reads live state at dispatch time because the backing tracker is a non-reactive var.
 */

/**
 * Where a modal transform (Grab / Scale / Rotate) runs or a brush is armed: a UV editor or a 2D viewport.
 *
 * @property String areaId The area the gesture belongs to; only that area's overlay drives it.
 */
internal sealed interface TransformTarget {
	val areaId: String

	/** A hovered UV editor: the gesture edits texture coordinates. */
	data class Uv(override val areaId: String) : TransformTarget

	/** The pointer's 2D viewport: the gesture edits geometry, in whichever mode is active. */
	data class Viewport(override val areaId: String) : TransformTarget
}

/**
 * Resolves which area the pointer targets at command dispatch time.
 *
 * Holds only pointer-surface resolvers; per-area registries (cameras, sheets) are queried directly by
 * commands using the area id returned here, since their fallback rules differ per command.
 *
 * @param Function hoveredSurface       Resolves the last-touched editor surface (area id + space kind).
 * @param Function lastTouchedStripHost Resolves the last-touched strip-hosting surface (2D viewport or
 *                                      UV editor), read only by [operationStripArea].
 * @param Function defaultStripHost     Resolves the active workspace's first strip-hosting area in tree
 *                                      order, or null when it has none; read only by [operationStripArea].
 * @param Function lastTouchedViewport  Resolves the last-touched 2D viewport, read only by
 *                                      [framedViewportArea].
 * @param Function uvEditorShowsSurface Whether the UV editor with the given area id shows a page or a layer, read
 *                                      only by [transformTarget].
 * @warning Every resolver must read live state, since one instance lives across document swaps,
 *          workspace switches, and area-tree edits.
 */
internal class CommandRouting(
	private val hoveredSurface: () -> HoveredSurface?,
	private val lastTouchedStripHost: () -> HoveredSurface?,
	private val defaultStripHost: () -> String? = { null },
	private val lastTouchedViewport: () -> HoveredSurface? = { null },
	private val uvEditorShowsSurface: (String) -> Boolean = { true },
) {
	/**
	 * Convenience constructor that forgets work-surface and workspace fallbacks (used by table tests).
	 *
	 * @param Function hoveredSurface Resolves the last-touched editor surface.
	 */
	constructor(hoveredSurface: () -> HoveredSurface?) : this(hoveredSurface, { null }, { null })

	/**
	 * Returns a routing targeting [argument] when it is a [HoveredSurface] (such as a toolbar button's area),
	 * otherwise returns this routing unchanged.
	 *
	 * @param Any? argument Command invocation argument.
	 * @return CommandRouting The routing for this invocation.
	 */
	fun aimedAt(argument: Any?): CommandRouting =
		if (argument is HoveredSurface) {
			CommandRouting({ argument }, lastTouchedStripHost, defaultStripHost, lastTouchedViewport, uvEditorShowsSurface)
		} else {
			this
		}

	/**
	 * Returns the work-surface area where a document-wide operation's settings strip should appear.
	 *
	 * @return String? The area to show the strip in, or null when the workspace has no work surface.
	 */
	fun operationStripArea(): String? {
		val hovered = hoveredSurface()

		if (hovered != null && hovered.kind.hostsOperationStrip) {
			return hovered.areaId
		}

		return lastTouchedStripHost()?.areaId ?: defaultStripHost()
	}

	/**
	 * The editor surface the pointer last touched, or null before any was touched.
	 *
	 * @return HoveredSurface? The last-touched surface, or null.
	 */
	fun hovered(): HoveredSurface? = hoveredSurface()

	/**
	 * Whether the pointer last touched a surface of [kind].
	 *
	 * @param SpaceKind kind The space kind to test for.
	 * @return Boolean True when the last-touched surface hosts that kind.
	 */
	fun isHovering(kind: SpaceKind): Boolean = hoveredSurface()?.kind == kind

	/**
	 * Returns the hovered area's id when it hosts [kind].
	 *
	 * @param SpaceKind kind The space kind the caller acts on.
	 * @return String? The hovered area's id when it hosts [kind], else null.
	 */
	fun areaOf(kind: SpaceKind): String? = hoveredSurface()?.takeIf { surface -> surface.kind == kind }?.areaId

	/**
	 * Returns the hovered area's id regardless of space kind.
	 *
	 * @return String? The last-touched area's id, or null before any surface was touched.
	 * @warning Intentionally kind-agnostic: callers pass this id into session request payloads whose
	 *          collectors filter by area id (for example, Select Linked runs in both viewports and UV editors).
	 */
	fun hoveredAreaIdAnyKind(): String? = hoveredSurface()?.areaId

	/**
	 * Returns the hovered 2D viewport's area id, with no fallback to a previously touched viewport.
	 *
	 * @return String? The hovered viewport's area id, or null.
	 */
	fun viewportArea(): String? = areaOf(SpaceKind.Viewport2D)

	/**
	 * Returns the 2D viewport to frame when capturing an image: the hovered one, else the last touched.
	 *
	 * @return String? The viewport's area id, or null when no viewport has been touched.
	 * @note Safe to fall back because capture only reads camera framing and menu access crosses other areas.
	 */
	fun framedViewportArea(): String? = viewportArea() ?: lastTouchedViewport()?.areaId

	/**
	 * Returns the surface for modal Grab/Scale/Rotate or brush arming: a hovered 2D viewport, or a hovered UV editor
	 * displaying a page or layer.
	 *
	 * @return TransformTarget? The hovered transform-capable surface, or null.
	 * @note An empty UV editor mounts no overlay, so tools started there could not be driven or ended.
	 * @warning Neither branch falls back to the other; a hovered UV editor resolves to
	 *          [TransformTarget.Uv] even in Pose mode, where the session itself refuses it.
	 */
	fun transformTarget(): TransformTarget? {
		val hovered = hoveredSurface() ?: return null

		return when (hovered.kind) {
			SpaceKind.UvEditor -> hovered.areaId.takeIf(uvEditorShowsSurface)?.let { areaId -> TransformTarget.Uv(areaId) }
			SpaceKind.Viewport2D -> TransformTarget.Viewport(hovered.areaId)
			else -> null
		}
	}

	/**
	 * Returns the area for arming Box or Circle select: any [transformTarget], restricted to UV-editable modes
	 * ([editsUvs]) for UV editors.
	 *
	 * @param EditorSession? session The active session, or null when no document is open.
	 * @return String? The arming area's id, or null when no surface can host the tool.
	 * @note The mode gate is required here because beginBoxSelect / beginCircleSelect are mode-agnostic,
	 *       whereas the UV editor composes no overlay to drive the tool in Pose mode.
	 */
	fun selectToolArea(session: EditorSession?): String? =
		when (val target = transformTarget()) {
			is TransformTarget.Viewport -> target.areaId
			is TransformTarget.Uv -> target.areaId.takeIf { session?.mode?.value?.editsUvs == true }
			null -> null
		}
}