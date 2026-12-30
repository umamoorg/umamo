package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.umamo.render.FrameOverlays
import org.umamo.runtime.model.DeformerId
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.PickKind

/*
 * Per-area render options handed to the render service: grid geometry and frame overlays derived from
 * ViewportOverlayState.  The engine compares by value per slot so edits re-render only that area.
 */

/**
 * What one area asks the renderer to draw beyond its scene: its grid geometry and its frame overlays.
 *
 * @property GridConfig    grid  The grid's major spacing and subdivisions.
 * @property FrameOverlays frame Which overlays the frame draws, and how opaque.
 */
data class AreaOverlays(
	val grid: GridConfig,
	val frame: FrameOverlays,
) {
	companion object {
		/**
		 * Built-in defaults used before an area's first push and for offscreen captures.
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
 * Returns these options with every lattice and bone drawn (used while a deformer relation pick is armed).
 * The Show Overlays master and a deformer opacity of 0 still hide them.
 *
 * @return AreaOverlays The options with every deformer drawn.
 */
fun AreaOverlays.withEveryDeformer(): AreaOverlays = if (frame.allLattices && frame.allBones) this else copy(frame = frame.copy(allLattices = true, allBones = true))

/**
 * Maps an area's [state] and [applicationGrid] to render options.  A null state uses defaults on [applicationGrid].
 *
 * @param ViewportOverlayState? state           The area's overlay state, or null for none.
 * @param GridConfig            applicationGrid The application's grid for the area's surface.
 * @return AreaOverlays The options to push.
 */
fun areaOverlaysFor(state: ViewportOverlayState?, applicationGrid: GridConfig): AreaOverlays {
	if (state == null) {
		return AreaOverlays.Default.copy(grid = applicationGrid)
	}

	return AreaOverlays(
		state.gridOver(applicationGrid),
		FrameOverlays(
			gridLines = state.shows(OverlayToggle.Grid),
			axes = state.shows(OverlayToggle.Axes),
			// The Edit cage has no toggle of its own, so the mesh overlay follows the Show Overlays master alone.
			meshOverlay = state.showOverlays,
			wireframe = state.shows(OverlayToggle.Wireframe),
			selectionTint = state.shows(OverlayToggle.SelectionTint),
			wireframeOpacity = state[OverlayOpacity.Wireframe],
			wireframeCulling = state.shows(OverlayToggle.CullHidden),
			allLattices = state.shows(OverlayToggle.Warps),
			deformerOpacity = state[OverlayOpacity.Deformers],
			dimBackFacing = state.shows(OverlayToggle.DimBackFacing),
			backFacingOpacity = state[OverlayOpacity.BackFacing],
			allBones = state.shows(OverlayToggle.Bones),
			boneEnvelopes = state.shows(OverlayToggle.BoneEnvelopes),
			weights = state.shows(OverlayToggle.Weights),
			weightOpacity = state[OverlayOpacity.Weights],
			zeroWeights = state[OverlayZeroWeights],
			weightWarnings = state.shows(OverlayToggle.WeightWarnings),
		),
	)
}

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
	// Read the setting directly so changes do not trigger a second composition via ApplicationGridMirror.
	val surface = state?.surface ?: OverlaySurface.Viewport2D
	val applicationGrid = rememberApplicationGrid(surface)
	// Draw every deformer while a deformer relation pick is armed so hidden deformers stay clickable.
	val pickShowsDeformers = surface == OverlaySurface.Viewport2D && LocalRelationPick.current.request?.accepts?.contains(PickKind.Deformer) == true
	val overlays = areaOverlaysFor(state, applicationGrid).let { own -> if (pickShowsDeformers) own.withEveryDeformer() else own }
	// Seed during composition so the slot has overlays before the resize that triggers its first render.
	remember(areaId, service) { service.setAreaOverlays(areaId, overlays) }
	LaunchedEffect(areaId, service, overlays) {
		service.setAreaOverlays(areaId, overlays)
	}
}