package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.umamo.render.FrameOverlays
import org.umamo.render.ZeroWeights
import org.umamo.runtime.model.DeformerId
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.PickKind

/*
 * The per-area render options the editor hands the render service: each work-surface area's grid geometry
 * (its own, else the application's setting) and its frame's overlays (grid lines, axes, mesh overlay,
 * wireframe and its opacity, weights, selection tint), derived from the area's ViewportOverlayState, pushed as the
 * area registers and again whenever the value changes.  The engine keeps the value on the area's slot and
 * compares it by value for freshness, so a flip or a grid edit re-renders that area alone and the other areas
 * of the document never notice.
 */

/**
 * What one area asks the renderer to draw beyond its scene: its grid geometry and its frame overlays.
 *
 * @property GridConfig    grid  The grid's major spacing and subdivisions.
 * @property FrameOverlays frame Whether the frame draws the grid lines, the world axes, the mesh overlay, the
 *   wireframe, the vertex group weights and the selection tint, and how opaque the wireframe and the weights draw.
 */
data class AreaOverlays(
	val grid: GridConfig,
	val frame: FrameOverlays,
) {
	companion object {
		/**
		 * The editor's defaults: the built-in grid geometry with every overlay shown, axes and wireframe
		 * included, the wireframe at full opacity and the selection tinted.  What an area renders before its
		 * first push, and what a capture takes when no area stands behind it (a capture draws no mesh overlay
		 * and no selection, so the wireframe and the tint are moot there).
		 */
		val Default: AreaOverlays = AreaOverlays(GridConfig(), FrameOverlays(gridLines = true, axes = true, meshOverlay = true))
	}
}

/**
 * These options with [deformerId] as the area's hovered deformer ([FrameOverlays.hoveredDeformer]), or this value
 * itself when it already says so.  The render service lays an area's hover over each value the area pushes, since
 * the pointer, not the overlay state, owns it.
 *
 * @param DeformerId? deformerId The hovered deformer, or null for none.
 * @return AreaOverlays The options with that hover.
 */
fun AreaOverlays.withHoveredDeformer(deformerId: DeformerId?): AreaOverlays =
	if (frame.hoveredDeformer == deformerId) this else copy(frame = frame.copy(hoveredDeformer = deformerId))

/**
 * These options with every lattice and every bone drawn ([FrameOverlays.allLattices], [FrameOverlays.allBones]), or
 * this value itself when they already draw them: what a 2D area shows while a relation pick that takes a deformer is
 * armed, so a deformer the area's overlays hide is there to click.  The deformer overlay lists only the deformers
 * that pick would bind, so those are the ones drawn.  The Show Overlays master and a deformer opacity of 0 still hide
 * them.
 *
 * @return AreaOverlays The options with every deformer drawn.
 */
fun AreaOverlays.withEveryDeformer(): AreaOverlays = if (frame.allLattices && frame.allBones) this else copy(frame = frame.copy(allLattices = true, allBones = true))

/**
 * The render options an area's overlay state asks for over the application's grid for its surface, each overlay
 * following the state only on a surface that has a row for it.  A null state (no area, as in a standalone shell)
 * shows everything on the application's grid.
 *
 * @param ViewportOverlayState? state           The area's overlay state, or null for none.
 * @param GridConfig            applicationGrid The application's grid for the area's surface.
 * @return AreaOverlays The options to push.
 */
fun areaOverlaysFor(state: ViewportOverlayState?, applicationGrid: GridConfig): AreaOverlays =
	AreaOverlays(
		state?.gridOver(applicationGrid) ?: applicationGrid,
		FrameOverlays(
			gridLines = state?.effectiveGrid ?: true,
			axes = state == null || (state.surface == OverlaySurface.Viewport2D && state.effectiveAxes),
			// The Edit cage has no row of its own, so the mesh overlay follows the Show Overlays master alone.
			meshOverlay = state?.showOverlays ?: true,
			wireframe = state == null || (state.surface == OverlaySurface.Viewport2D && state.effectiveWireframe),
			selectionTint = state == null || state.surface == OverlaySurface.UvEditor || state.effectiveSelectionTint,
			wireframeOpacity = state?.wireframeOpacity ?: 1f,
			wireframeCulling = state == null || state.surface == OverlaySurface.UvEditor || state.effectiveCullHiddenWireframe,
			allLattices = state == null || (state.surface == OverlaySurface.Viewport2D && state.effectiveWarps),
			allBones = state == null || (state.surface == OverlaySurface.Viewport2D && state.effectiveBones),
			deformerOpacity = if (state == null || state.surface != OverlaySurface.Viewport2D) 1f else state.deformerOpacity,
			weights = state == null || (state.surface == OverlaySurface.Viewport2D && state.effectiveWeights),
			weightOpacity = if (state == null || state.surface != OverlaySurface.Viewport2D) FrameOverlays.DEFAULT_WEIGHT_OPACITY else state.weightOpacity,
			zeroWeights = if (state == null || state.surface != OverlaySurface.Viewport2D) ZeroWeights.Active else state.zeroWeights,
			dimBackFacing = state == null || (state.surface == OverlaySurface.Viewport2D && state.effectiveDimBackFacing),
			backFacingOpacity = if (state == null || state.surface != OverlaySurface.Viewport2D) FrameOverlays.DEFAULT_BACK_FACING_OPACITY else state.backFacingOpacity,
		),
	)

/**
 * Keeps the render service's copy of an area's render options current: the area's overlay state over the
 * application's grid setting for its surface (a null state is a 2D viewport's), seeded as the area registers
 * and pushed again whenever either changes, or a relation pick that takes a deformer arms or ends.
 *
 * @param PuppetViewportService service The render service the area registered with.
 * @param String                areaId  The area.
 * @param ViewportOverlayState? state   The area's overlay state, or null for none (everything shown).
 */
@Composable
fun AreaOverlaysPublisher(service: PuppetViewportService, areaId: String, state: ViewportOverlayState?) {
	// The setting directly, never the state's mirror of it (ApplicationGridMirror): the mirror is written after
	// composition, so reading it back here would cost a second composition and push per setting change.
	val surface = state?.surface ?: OverlaySurface.Viewport2D
	val applicationGrid = rememberApplicationGrid(surface)
	// While a relation pick that takes a deformer is armed, a 2D area draws every deformer the pick would bind, so
	// there is one to click; the area's own value returns as the pick ends.
	val pickShowsDeformers = surface == OverlaySurface.Viewport2D && LocalRelationPick.current.request?.accepts?.contains(PickKind.Deformer) == true
	val overlays = areaOverlaysFor(state, applicationGrid).let { own -> if (pickShowsDeformers) own.withEveryDeformer() else own }
	// A composition-time seed, like the registration it follows in the host, so the slot carries the area's value
	// before the resize that triggers its first render.
	remember(areaId, service) { service.setAreaOverlays(areaId, overlays) }
	LaunchedEffect(areaId, service, overlays) {
		service.setAreaOverlays(areaId, overlays)
	}
}