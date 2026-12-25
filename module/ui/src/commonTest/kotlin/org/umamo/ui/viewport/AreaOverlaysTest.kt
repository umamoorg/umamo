package org.umamo.ui.viewport

import org.umamo.render.FrameOverlays
import org.umamo.render.ZeroWeights
import org.umamo.runtime.model.DeformerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what an area's overlay state asks the renderer for: every effective flag under the master, the grid
 * geometry it is handed (its own over the application's), no axes and no wireframe for a UV editor, and
 * everything shown on the application's grid when there is no area state at all.
 */
class AreaOverlaysTest {
	/** The application's grid the tests hand the area. */
	private val applicationGrid = GridConfig(100f, 10)

	/** What a default 2D area asks for: everything but the wireframe, the weights, and every deformer, whose rows are off by default. */
	private val viewportDefaults = FrameOverlays(gridLines = true, axes = true, meshOverlay = true, wireframe = false, allLattices = false, allBones = false, weights = false)

	/** A default 2D state asks for everything but the wireframe, the weights, and every deformer, on the application's grid. */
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
		state.showWarps = true
		assertEquals(viewportDefaults.copy(allLattices = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.showWarps = false
		state.showBones = true
		assertEquals(viewportDefaults.copy(allBones = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.showBones = false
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
		state.backFacingOpacity = FrameOverlays.DEFAULT_BACK_FACING_OPACITY
		state.showWeights = true
		assertEquals(viewportDefaults.copy(weights = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.showWeights = false
		state.weightOpacity = 0.2f
		assertEquals(viewportDefaults.copy(weightOpacity = 0.2f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state.weightOpacity = FrameOverlays.DEFAULT_WEIGHT_OPACITY
		state.zeroWeights = ZeroWeights.All
		assertEquals(viewportDefaults.copy(zeroWeights = ZeroWeights.All), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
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
		state.showWarps = true
		state.showBones = true
		state.showWeights = true
		state.weightOpacity = 0.2f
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
					allBones = false,
					weights = false,
					weightOpacity = 0.2f,
				),
			),
			areaOverlaysFor(state, GridConfig(25f, 5)),
		)
	}

	/**
	 * A UV editor never asks for the world axes, the wireframe, the weights, every deformer, the tint off, or the
	 * lattices faded, whatever its flags say; its wireframe opacity rides along.
	 */
	@Test
	fun aUvEditorNeverAsksForAxesOrTheWireframe() {
		val state = ViewportOverlayState(OverlaySurface.UvEditor)
		state.showWireframe = true
		state.showSelectionTint = false
		state.showWarps = true
		state.showBones = true
		state.cullHiddenWireframe = false
		state.wireframeOpacity = 0.3f
		state.deformerOpacity = 0.4f
		state.backFacingOpacity = 0.55f
		state.showWeights = true
		state.weightOpacity = 0.2f
		state.zeroWeights = ZeroWeights.None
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
				allBones = false,
				weights = false,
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
		assertTrue(areaOverlaysFor(null, GridConfig()).frame.allBones, "the bones with the rest")
	}

	/** The Warp Deformers and Bones rows each draw their own kind and leave the other as it is. */
	@Test
	fun eachDeformerRowDrawsItsOwnKind() {
		val state = ViewportOverlayState(OverlaySurface.Viewport2D)
		assertFalse(areaOverlaysFor(state, applicationGrid).frame.allLattices, "both rows start off")
		assertFalse(areaOverlaysFor(state, applicationGrid).frame.allBones)

		state.showWarps = true
		val warps = areaOverlaysFor(state, applicationGrid).frame
		assertTrue(warps.allLattices)
		assertFalse(warps.allBones, "the warps' row draws no idle bone")

		state.showWarps = false
		state.showBones = true
		val bones = areaOverlaysFor(state, applicationGrid).frame
		assertFalse(bones.allLattices, "the bones' row draws no idle lattice")
		assertTrue(bones.allBones)

		state.showOverlays = false
		assertFalse(areaOverlaysFor(state, applicationGrid).frame.allBones, "the master hides them like the rest")
	}

	/** An armed deformer pick draws every lattice and every bone, and a value already drawing them is kept. */
	@Test
	fun showingEveryDeformerSetsBothKinds() {
		val own = areaOverlaysFor(ViewportOverlayState(OverlaySurface.Viewport2D), applicationGrid)
		val every = own.withEveryDeformer()

		assertTrue(every.frame.allLattices)
		assertTrue(every.frame.allBones)
		assertEquals(own.frame.copy(allLattices = true, allBones = true), every.frame, "and nothing else changes")
		assertSame(every, every.withEveryDeformer())
		assertNotSame(own, AreaOverlays(own.grid, own.frame.copy(allLattices = true)).withEveryDeformer(), "lattices alone are not every deformer")
	}

	/** The hovered deformer rides the value, and the same one again is the same value. */
	@Test
	fun theHoveredDeformerRidesTheValue() {
		val own = areaOverlaysFor(ViewportOverlayState(OverlaySurface.Viewport2D), applicationGrid)
		val hovered = own.withHoveredDeformer(DeformerId("bone"))

		assertEquals(DeformerId("bone"), hovered.frame.hoveredDeformer)
		assertSame(hovered, hovered.withHoveredDeformer(DeformerId("bone")))
		assertSame(own, own.withHoveredDeformer(null))
	}
}