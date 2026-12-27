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

	/**
	 * What a default 2D area asks for: everything but the wireframe, the weights, the bone envelopes, and every deformer,
	 * whose rows are off by default.
	 */
	private val viewportDefaults =
		FrameOverlays(gridLines = true, axes = true, meshOverlay = true, wireframe = false, allLattices = false, allBones = false, boneEnvelopes = false, weights = false)

	/** A default 2D state asks for everything but the rows that start off, on the application's grid. */
	@Test
	fun aDefaultViewportStateAsksForEverythingButTheWireframe() {
		assertEquals(AreaOverlays(applicationGrid, viewportDefaults), areaOverlaysFor(ViewportOverlayState(OverlaySurface.Viewport2D), applicationGrid))
	}

	/** Each row's flag reaches its frame flag, and the geometry rides along untouched. */
	@Test
	fun eachFlagReachesTheFrame() {
		val state = ViewportOverlayState(OverlaySurface.Viewport2D)
		state[OverlayToggle.Grid] = false
		assertEquals(AreaOverlays(GridConfig(50f, 4), viewportDefaults.copy(gridLines = false)), areaOverlaysFor(state, GridConfig(50f, 4)))
		state[OverlayToggle.Grid] = true
		state[OverlayToggle.Axes] = false
		assertEquals(viewportDefaults.copy(axes = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.Axes] = true
		state[OverlayToggle.Wireframe] = true
		assertEquals(viewportDefaults.copy(wireframe = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.Wireframe] = false
		state[OverlayToggle.SelectionTint] = false
		assertEquals(viewportDefaults.copy(selectionTint = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.SelectionTint] = true
		state[OverlayToggle.Warps] = true
		assertEquals(viewportDefaults.copy(allLattices = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.Warps] = false
		state[OverlayToggle.Bones] = true
		assertEquals(viewportDefaults.copy(allBones = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.Bones] = false
		state[OverlayToggle.BoneEnvelopes] = true
		assertEquals(viewportDefaults.copy(boneEnvelopes = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.BoneEnvelopes] = false
		state[OverlayOpacity.Wireframe] = 0.3f
		assertEquals(viewportDefaults.copy(wireframeOpacity = 0.3f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayOpacity.Wireframe] = 1f
		state[OverlayToggle.CullHidden] = false
		assertEquals(viewportDefaults.copy(wireframeCulling = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.CullHidden] = true
		state[OverlayOpacity.Deformers] = 0.4f
		assertEquals(viewportDefaults.copy(deformerOpacity = 0.4f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayOpacity.Deformers] = 1f
		state[OverlayToggle.DimBackFacing] = false
		assertEquals(viewportDefaults.copy(dimBackFacing = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.DimBackFacing] = true
		state[OverlayOpacity.BackFacing] = 0.55f
		assertEquals(viewportDefaults.copy(backFacingOpacity = 0.55f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayOpacity.BackFacing] = FrameOverlays.DEFAULT_BACK_FACING_OPACITY
		state[OverlayToggle.Weights] = true
		assertEquals(viewportDefaults.copy(weights = true), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.Weights] = false
		state[OverlayToggle.WeightWarnings] = false
		assertEquals(viewportDefaults.copy(weightWarnings = false), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayToggle.WeightWarnings] = true
		state[OverlayOpacity.Weights] = 0.2f
		assertEquals(viewportDefaults.copy(weightOpacity = 0.2f), areaOverlaysFor(state, GridConfig(50f, 4)).frame)
		state[OverlayOpacity.Weights] = FrameOverlays.DEFAULT_WEIGHT_OPACITY
		state[OverlayZeroWeights] = ZeroWeights.All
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
		state[OverlayToggle.Wireframe] = true
		state[OverlayToggle.Warps] = true
		state[OverlayToggle.Bones] = true
		state[OverlayToggle.BoneEnvelopes] = true
		state[OverlayToggle.Weights] = true
		state[OverlayOpacity.Weights] = 0.2f
		state[OverlayOpacity.Wireframe] = 0.5f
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
					boneEnvelopes = false,
					weights = false,
					weightOpacity = 0.2f,
					weightWarnings = false,
				),
			),
			areaOverlaysFor(state, GridConfig(25f, 5)),
		)
	}

	/**
	 * Every setting changes what the renderer is asked for, but the two overlays Compose draws over the frame.  The mapping
	 * is written by hand, so this is what finds a setting it leaves out.
	 */
	@Test
	fun everySettingReachesTheFrame() {
		val drawnByCompose = setOf<OverlaySetting<*>>(OverlayToggle.Cursor, OverlayToggle.Info)
		val atDefaults = areaOverlaysFor(ViewportOverlayState(OverlaySurface.Viewport2D), applicationGrid)

		for (setting in overlaySettingsFor(OverlaySurface.Viewport2D)) {
			val state = ViewportOverlayState(OverlaySurface.Viewport2D)
			state.deviate(setting)

			assertEquals(setting !in drawnByCompose, areaOverlaysFor(state, applicationGrid) != atDefaults, "$setting")
		}
	}

	/** A UV editor asks for its grid, its mesh overlay, and its islands' opacity, and for nothing it offers no setting for. */
	@Test
	fun aUvEditorAsksForItsOwnOverlaysOnly() {
		val state = ViewportOverlayState(OverlaySurface.UvEditor)
		state[OverlayOpacity.Wireframe] = 0.3f
		assertEquals(
			FrameOverlays(
				gridLines = true,
				axes = false,
				meshOverlay = true,
				wireframe = false,
				selectionTint = false,
				wireframeOpacity = 0.3f,
				wireframeCulling = false,
				allLattices = false,
				dimBackFacing = false,
				allBones = false,
				boneEnvelopes = false,
				weights = false,
				weightWarnings = false,
			),
			areaOverlaysFor(state, applicationGrid).frame,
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

		state[OverlayToggle.Warps] = true
		val warps = areaOverlaysFor(state, applicationGrid).frame
		assertTrue(warps.allLattices)
		assertFalse(warps.allBones, "the warps' row draws no idle bone")

		state[OverlayToggle.Warps] = false
		state[OverlayToggle.Bones] = true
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