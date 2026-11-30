package org.umamo.ui.viewport

import org.umamo.render.FrameOverlays
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins what an area's overlay state asks the renderer for: every effective flag under the master, the grid
 * geometry it is handed (its own over the application's), no axes and no wireframe for a UV editor, and
 * everything shown on the application's grid when there is no area state at all.
 */
class AreaOverlaysTest {
	/** The application's grid the tests hand the area. */
	private val applicationGrid = GridConfig(100f, 10)

	/** What a default 2D area asks for: everything but the wireframe and every deformer, whose rows are off by default. */
	private val viewportDefaults = FrameOverlays(gridLines = true, axes = true, meshOverlay = true, wireframe = false, allLattices = false)

	/** A default 2D state asks for everything but the wireframe and every deformer, on the application's grid. */
	@Test
	fun aDefaultViewportStateAsksForEverythingButTheWireframe() {
		assertEquals(AreaOverlays(applicationGrid, viewportDefaults), areaOverlaysFor(ViewportOverlayState(OverlaySurface.Viewport2D), applicationGrid))
	}

	/** Each row's flag reaches its frame flag, and the geometry rides along untouched. */
	@Test
	fun eachFlagReachesTheFrame() {
		val state = ViewportOverlayState(OverlaySurface.Viewport2D)
		state.showGrid = false
		assertEquals(AreaOverlays(GridConfig(50f, 4), viewportDefaults.copy(gridLines = false)), areaOverlaysFor(state, GridConfig(50f, 4)))
		state.showGrid = true
		state.showAxes = false
		assertEquals(viewportDefaults.copy(axes = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.showAxes = true
		state.showWireframe = true
		assertEquals(viewportDefaults.copy(wireframe = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.showWireframe = false
		state.showSelectionTint = false
		assertEquals(viewportDefaults.copy(selectionTint = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.showSelectionTint = true
		state.showDeformers = true
		assertEquals(viewportDefaults.copy(allLattices = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.showDeformers = false
		state.wireframeOpacity = 0.3f
		assertEquals(viewportDefaults.copy(wireframeOpacity = 0.3f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.wireframeOpacity = 1f
		state.cullHiddenWireframe = false
		assertEquals(viewportDefaults.copy(wireframeCulling = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.cullHiddenWireframe = true
		state.deformerOpacity = 0.4f
		assertEquals(viewportDefaults.copy(deformerOpacity = 0.4f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.deformerOpacity = 1f
		state.dimBackFacing = false
		assertEquals(viewportDefaults.copy(dimBackFacing = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.dimBackFacing = true
		state.backFacingOpacity = 0.55f
		assertEquals(viewportDefaults.copy(backFacingOpacity = 0.55f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
	}

	/** An area with a grid of its own asks for that grid, whatever the application's is. */
	@Test
	fun anOwnGridReplacesTheApplications() {
		val state = ViewportOverlayState(OverlaySurface.Viewport2D)
		state.gridGeometry = GridConfig(25f, 5)
		assertEquals(GridConfig(25f, 5), areaOverlaysFor(state, applicationGrid).grid)

		val uvState = ViewportOverlayState(OverlaySurface.UvEditor)
		uvState.gridGeometry = GridConfig(25f, 5)
		assertEquals(GridConfig(25f, 5), areaOverlaysFor(uvState, applicationGrid).grid, "a UV editor's own grid is its own whole, its scale in texels")
	}

	/** The master off hides every frame flag at once, the tint included, while the geometry and the opacity stay. */
	@Test
	fun theMasterOffHidesEveryFrameFlag() {
		val state = ViewportOverlayState(OverlaySurface.Viewport2D)
		state.showWireframe = true
		state.showDeformers = true
		state.wireframeOpacity = 0.5f
		state.showOverlays = false
		assertEquals(
			AreaOverlays(
				GridConfig(25f, 5),
				FrameOverlays(
					gridLines = false,
					axes = false,
					meshOverlay = false,
					wireframe = false,
					selectionTint = false,
					wireframeOpacity = 0.5f,
					wireframeCulling = false,
					allLattices = false,
					dimBackFacing = false,
				),
			),
			areaOverlaysFor(state, GridConfig(25f, 5)),
		)
	}

	/**
	 * A UV editor never asks for the world axes, the wireframe, every deformer, the tint off, or the lattices faded,
	 * whatever its flags say; its wireframe opacity rides along.
	 */
	@Test
	fun aUvEditorNeverAsksForAxesOrTheWireframe() {
		val state = ViewportOverlayState(OverlaySurface.UvEditor)
		state.showWireframe = true
		state.showSelectionTint = false
		state.showDeformers = true
		state.cullHiddenWireframe = false
		state.wireframeOpacity = 0.3f
		state.deformerOpacity = 0.4f
		state.backFacingOpacity = 0.55f
		assertEquals(
			FrameOverlays(
				gridLines = true,
				axes = false,
				meshOverlay = true,
				wireframe = false,
				selectionTint = true,
				wireframeOpacity = 0.3f,
				wireframeCulling = true,
				allLattices = false,
				dimBackFacing = false,
			),
			areaOverlaysFor(state, applicationGrid).frame,
			"its own opacity rides along, while the lattices it never draws stay whole",
		)
	}

	/** No area state (a standalone shell) shows everything, the wireframe included, on the application's grid. */
	@Test
	fun noStateShowsEverything() {
		assertEquals(AreaOverlays.Default, areaOverlaysFor(null, GridConfig()))
		assertEquals(GridConfig(50f, 4), areaOverlaysFor(null, GridConfig(50f, 4)).grid)
	}
}