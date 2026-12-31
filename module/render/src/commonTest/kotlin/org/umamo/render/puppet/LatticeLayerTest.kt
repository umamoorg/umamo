package org.umamo.render.puppet

import org.umamo.render.FrameOverlays
import org.umamo.render.eval.preparePose
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.WarpLatticeLayout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies deformer-layer lattice derivation from a pose: world coordinates, role-based shape selection,
 * visibility filtering, and instance reuse for unchanged lattices.
 */
class LatticeLayerTest {
	private val sizes = MeshOverlaySizes(2.5f, 1f, 2.5f)

	/**
	 * The rig's lattices at [pose], from the same pose inputs the renderer keeps.
	 *
	 * @param PuppetModel                    model    The rig.
	 * @param Map<ParameterId, Float>        pose     The pose.
	 * @param Map<DeformerId, LatticePoints> previous The previous pose's lattices.
	 * @param DeformerFormOverrides          pending  The pending forms.
	 * @return Map<DeformerId, LatticePoints> The lattices.
	 */
	private fun latticesAt(
		model: PuppetModel,
		pose: Map<ParameterId, Float>,
		previous: Map<DeformerId, LatticePoints> = emptyMap(),
		pending: DeformerFormOverrides = DeformerFormOverrides.Empty,
	): Map<DeformerId, LatticePoints> =
		deformerPointsOf(model.deformers, preparePose(model, pose, formOverrides = pending).deformerWorlds, previous)
			.mapNotNull { (deformerId, points) -> (points as? LatticePoints)?.let { lattice -> deformerId to lattice } }
			.toMap()

	@Test
	fun thePointsAreWhereTheBakeDrawsEachWarp() {
		val model = latticeRigModel()

		for (pose in listOf(emptyMap(), mapOf(LATTICE_RIG_ANGLE_X to -1f), mapOf(LATTICE_RIG_ANGLE_X to 0.6f, LATTICE_RIG_ANGLE_Y to 0.3f))) {
			val lattices = latticesAt(model, pose)

			for (warpId in listOf(LATTICE_RIG_OUTER, LATTICE_RIG_INNER, LATTICE_RIG_RANGED)) {
				val expected = assertNotNull(warpLatticeAt(model, pose, warpId), "$warpId is drawn at $pose")
				val lattice = assertNotNull(lattices[warpId], "$warpId has a lattice at $pose")
				assertContentEquals(expected.world, lattice.world, "$warpId sits where the bake draws it at $pose")
				assertEquals(expected.rows to expected.columns, lattice.layout.rows to lattice.layout.columns)
			}
		}
	}

	@Test
	fun theOuterLatticeIsInWorldSpaceWithZUp() {
		val lattice = assertNotNull(latticesAt(latticeRigModel(), mapOf(LATTICE_RIG_ANGLE_X to 1f))[LATTICE_RIG_OUTER])

		assertEquals(10f, lattice.world[0], "the first point slid by the key's 10")
		assertEquals(0f, lattice.world[1], 0f, "the top row stays on the axis")
		assertEquals(70f, lattice.world[16], "the last point's x")
		assertEquals(-60f, lattice.world[17], "a point lower in the cascade's y-down space is lower in the world")
	}

	@Test
	fun aPoseChangeMovesTheLattices() {
		val model = latticeRigModel()
		val left = assertNotNull(latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to -1f))[LATTICE_RIG_OUTER])
		val right = assertNotNull(latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to 1f))[LATTICE_RIG_OUTER])

		for (pointIndex in 0 until left.layout.pointCount) {
			assertEquals(20f, right.world[pointIndex * 2] - left.world[pointIndex * 2], "point $pointIndex slid along x")
			assertEquals(left.world[pointIndex * 2 + 1], right.world[pointIndex * 2 + 1], "and kept its height")
		}

		val innerLeft = assertNotNull(latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to -1f))[LATTICE_RIG_INNER])
		val innerRight = assertNotNull(latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to 1f))[LATTICE_RIG_INNER])
		assertEquals(20f, innerRight.world[0] - innerLeft.world[0], "the child warp rides its parent")
	}

	@Test
	fun aHiddenWarpAndARotationHaveNoLattice() {
		val model = latticeRigModel()
		val shown = latticesAt(model, mapOf(LATTICE_RIG_ANGLE_Y to 0.25f))
		val hidden = latticesAt(model, mapOf(LATTICE_RIG_ANGLE_Y to 0.75f))

		assertEquals(listOf(LATTICE_RIG_OUTER, LATTICE_RIG_INNER, LATTICE_RIG_RANGED), shown.keys.toList(), "every warp, in model order, and no rotation")
		assertFalse(LATTICE_RIG_RANGED in hidden, "a pose past the ranged warp's keys hides its lattice")
		assertTrue(LATTICE_RIG_OUTER in hidden)
	}

	@Test
	fun anUnmovedLatticeKeepsItsInstance() {
		val model = latticeRigModel()
		val before = latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to -1f))

		val again = latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to -1f), before)
		val moved = latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to 1f), before)

		assertSame(before[LATTICE_RIG_OUTER], again[LATTICE_RIG_OUTER], "the same pose keeps the lattice")
		assertNotSame(before[LATTICE_RIG_OUTER], moved[LATTICE_RIG_OUTER], "a moved lattice is a new one")
		assertSame(before[LATTICE_RIG_OUTER]?.layout, moved[LATTICE_RIG_OUTER]?.layout, "over the same layout")
		assertSame(before[LATTICE_RIG_RANGED], moved[LATTICE_RIG_RANGED], "a lattice the pose did not move keeps its instance")
	}

	@Test
	fun theLayerHoldsEachLatticeInModelOrderStyledByItsRole() {
		val lattices = latticesAt(latticeRigModel(), emptyMap())
		val roles = mapOf(LATTICE_RIG_OUTER to DeformerRole.Active, LATTICE_RIG_INNER to DeformerRole.Idle, LATTICE_RIG_RANGED to DeformerRole.Selected)

		val layer = assertNotNull(deformerLayerOf(DeformerOverlay(roles, sizes), lattices, null))
		val modelOrder = lattices.keys.filter { warpId -> warpId in roles }

		assertEquals(MeshOverlayKind.Deformers, layer.overlay.kind)
		assertEquals(modelOrder.map { warpId -> ElementOwner.Deformer(warpId) }, layer.overlay.meshes.map { mesh -> mesh.owner })
		assertEquals(modelOrder.map { warpId -> MeshStyle.Lattice(roles.getValue(warpId), pending = false) }, layer.overlay.meshes.map { mesh -> mesh.style })

		for (mesh in layer.overlay.meshes) {
			val warpId = (mesh.owner as ElementOwner.Deformer).id
			val shape = assertNotNull(lattices[warpId]).shapeFor(roles.getValue(warpId))
			assertSame(shape.positions, layer.positionsByOwner[mesh.owner], "${mesh.owner} draws its role's shape's points")
			assertSame(shape.edgeEndpoints, mesh.edgeEndpoints, "${mesh.owner} draws its role's shape's lines")
			assertEquals(shape.dotCount, mesh.vertexDotCount, "${mesh.owner} dots its role's shape's points")
			assertEquals(0, assertNotNull(layer.triangleIndicesByOwner[mesh.owner]).size, "${mesh.owner} has no triangles to draw")
		}
	}

	@Test
	fun anIdleLatticeDrawsItsOutlineAndItsCornersAlone() {
		val lattice = assertNotNull(latticesAt(latticeRigModel(), mapOf(LATTICE_RIG_ANGLE_X to -1f))[LATTICE_RIG_OUTER])
		val layer = assertNotNull(deformerLayerOf(DeformerOverlay(mapOf(LATTICE_RIG_OUTER to DeformerRole.Idle), sizes), mapOf(LATTICE_RIG_OUTER to lattice), null))
		val mesh = layer.overlay.meshes.single()
		val positions = assertNotNull(layer.positionsByOwner[mesh.owner])
		val layout = lattice.layout

		assertEquals(8, mesh.vertexCount, "a 2x2 lattice's eight border points")
		assertEquals(4, mesh.vertexDotCount, "of which only the corners are dotted")
		assertSame(layout.outlineEdgeEndpoints, mesh.edgeEndpoints, "the border ring alone")

		for ((slot, pointIndex) in layout.outlinePointIndices.withIndex()) {
			assertEquals(lattice.world[pointIndex * 2], positions[slot * 2], "slot $slot's x is point $pointIndex's")
			assertEquals(lattice.world[pointIndex * 2 + 1], positions[slot * 2 + 1], "slot $slot's z is point $pointIndex's")
		}

		assertEquals(lattice.world[layout.pointIndex(2, 2) * 2], positions[4], "the third dot is the far corner")
	}

	@Test
	fun eachShapeCarriesTheSpacingOfThePointsItDots() {
		val lattices = latticesAt(latticeRigModel(), emptyMap())
		val outer = assertNotNull(lattices[LATTICE_RIG_OUTER])

		assertEquals(30f, assertNotNull(outer.full.dotSpacing), 1e-4f, "the grid's points are 30 apart")
		assertEquals(60f, assertNotNull(outer.outline.dotSpacing), 1e-4f, "the outline dots its corners alone, which are 60 apart")

		val roles = mapOf(LATTICE_RIG_OUTER to DeformerRole.Idle, LATTICE_RIG_RANGED to DeformerRole.Selected)
		val layer = assertNotNull(deformerLayerOf(DeformerOverlay(roles, sizes), lattices, null))
		assertEquals(60f, assertNotNull(layer.dotSpacingByOwner[ElementOwner.Deformer(LATTICE_RIG_OUTER)]), 1e-4f, "the layer carries the idle lattice's corner spacing")
		assertEquals(10f, assertNotNull(layer.dotSpacingByOwner[ElementOwner.Deformer(LATTICE_RIG_RANGED)]), 1e-4f, "and the selected one's grid spacing")
	}

	/** Outer lattice columns collapsed onto the first column, each offset 30 units in depth behind the previous one. */
	@Test
	fun aLatticeFoldedInDepthKeepsTheSpacingOfBothShapes() {
		val model = latticeRigModel()
		val foldedPoints = FloatArray(18) { componentIndex -> if (componentIndex % 2 == 0) 0f else (componentIndex / 2 / 3) * 30f }
		val foldedDepth = LatticeDepth.PerPoint(FloatArray(9) { pointIndex -> (pointIndex % 3) * 30f })
		val folded = latticesAt(model, emptyMap(), pending = DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_OUTER to WarpLatticeForm(foldedPoints, foldedDepth))))
		val outer = assertNotNull(folded[LATTICE_RIG_OUTER])

		assertEquals(outer.world[0], outer.world[2], "the columns draw on top of each other")
		assertEquals(30f, assertNotNull(outer.full.dotSpacing), 1e-4f, "and the grid's points are still 30 apart")
		assertEquals(60f, assertNotNull(outer.outline.dotSpacing), 1e-4f, "as its corners are still 60")

		val flattened = latticesAt(model, emptyMap(), folded, DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_OUTER to WarpLatticeForm(foldedPoints))))
		assertEquals(0f, assertNotNull(assertNotNull(flattened[LATTICE_RIG_OUTER]).full.dotSpacing), 1e-4f, "a change of depth alone measures again")
	}

	/** Four columns wrapped around a 30-unit square so the last column meets the first and adjacent corners coincide. */
	@Test
	fun aLatticeWrappedClosedKeepsItsCornersApart() {
		val layout = WarpLatticeLayout(1, 4)
		val columnX = floatArrayOf(0f, 30f, 30f, 0f, 0f)
		val columnDepth = floatArrayOf(0f, 0f, 30f, 30f, 0f)
		val world = FloatArray(layout.pointCount * 2) { componentIndex -> if (componentIndex % 2 == 0) columnX[componentIndex / 2 % 5] else -(componentIndex / 2 / 5) * 50f }
		val wrapped = LatticePoints(layout, world, LatticeDepth.PerPoint(FloatArray(layout.pointCount) { pointIndex -> columnDepth[pointIndex % 5] }))

		assertEquals(30f, assertNotNull(wrapped.full.dotSpacing), 1e-4f, "the grid's points sit along the square")
		assertEquals(50f, assertNotNull(wrapped.outline.dotSpacing), 1e-4f, "and its corners are nearest down the sides, the top and bottom being 120 around")
	}

	@Test
	fun aRoleChangeSwapsTheShape() {
		val lattices = latticesAt(latticeRigModel(), emptyMap())
		val idle = assertNotNull(deformerLayerOf(DeformerOverlay(mapOf(LATTICE_RIG_OUTER to DeformerRole.Idle), sizes), lattices, null))
		val selected = assertNotNull(deformerLayerOf(DeformerOverlay(mapOf(LATTICE_RIG_OUTER to DeformerRole.Selected), sizes), lattices, idle))
		val lattice = assertNotNull(lattices[LATTICE_RIG_OUTER])

		assertSame(lattice.world, selected.positionsByOwner[ElementOwner.Deformer(LATTICE_RIG_OUTER)], "selected, it draws every point")
		assertSame(lattice.layout.edgeEndpoints, selected.overlay.meshes.single().edgeEndpoints, "and every grid line")
		assertEquals(lattice.layout.pointCount, selected.overlay.meshes.single().vertexDotCount, "dotting every point")
		assertSame(lattice.outline, lattice.shapeFor(DeformerRole.Idle), "the outline is built once per lattice")
	}

	@Test
	fun aWarpTheLayerCannotDrawIsLeftOut() {
		val lattices = latticesAt(latticeRigModel(), mapOf(LATTICE_RIG_ANGLE_Y to 0.75f))
		val roles = mapOf(LATTICE_RIG_RANGED to DeformerRole.Selected, LATTICE_RIG_ROTATION to DeformerRole.Active, DeformerId("missing") to DeformerRole.Idle)

		assertNull(deformerLayerOf(DeformerOverlay(roles, sizes), lattices, null), "a hidden warp, a rotation, and an unknown id draw nothing")

		val layer = assertNotNull(deformerLayerOf(DeformerOverlay(roles + (LATTICE_RIG_INNER to DeformerRole.Idle), sizes), lattices, null))
		assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(LATTICE_RIG_INNER)), layer.overlay.meshes.map { mesh -> mesh.owner })
	}

	@Test
	fun anUnchangedLayerIsTheSameValue() {
		val model = latticeRigModel()
		val lattices = latticesAt(model, emptyMap())
		val roles = mapOf(LATTICE_RIG_OUTER to DeformerRole.Selected, LATTICE_RIG_INNER to DeformerRole.Idle)
		val first = assertNotNull(deformerLayerOf(DeformerOverlay(roles, sizes), lattices, null))

		assertSame(first, deformerLayerOf(DeformerOverlay(roles, sizes), lattices, first), "a new value naming the same roles is the same layer")
		assertSame(first, deformerLayerOf(DeformerOverlay(roles, sizes), latticesAt(model, emptyMap(), lattices), first), "and so is a pose that moved nothing")

		val promoted = assertNotNull(deformerLayerOf(DeformerOverlay(roles + (LATTICE_RIG_OUTER to DeformerRole.Active), sizes), lattices, first))
		assertNotSame(first, promoted, "a role change is a new layer")
		assertSame(
			first.overlay.meshes.first { mesh -> mesh.owner == ElementOwner.Deformer(LATTICE_RIG_INNER) },
			promoted.overlay.meshes.first { mesh -> mesh.owner == ElementOwner.Deformer(LATTICE_RIG_INNER) },
			"that keeps the mesh whose role held",
		)

		val moved = assertNotNull(deformerLayerOf(DeformerOverlay(roles, sizes), latticesAt(model, mapOf(LATTICE_RIG_ANGLE_X to 1f), lattices), first))
		assertNotSame(first, moved, "a moved lattice is a new layer")
		assertSame(first.overlay.meshes[0], moved.overlay.meshes[0], "over the same mesh values")

		assertNotSame(first, deformerLayerOf(DeformerOverlay(roles, sizes.copy(vertexDotRadiusPx = 4f)), lattices, first), "and new sizes are a new layer")
	}

	@Test
	fun aFrameDrawsTheLatticesItsOverlaysAllow() {
		val lattices = latticesAt(latticeRigModel(), emptyMap())
		val overlay = DeformerOverlay(mapOf(LATTICE_RIG_OUTER to DeformerRole.Selected, LATTICE_RIG_INNER to DeformerRole.Idle), sizes)

		assertEquals(listOf(LATTICE_RIG_OUTER, LATTICE_RIG_INNER), deformersDrawnIn(overlay, lattices, FrameOverlays()).keys.toList(), "every listed warp, in model order")
		assertEquals(listOf(LATTICE_RIG_OUTER), deformersDrawnIn(overlay, lattices, FrameOverlays(allLattices = false)).keys.toList(), "no idle one without every deformer")
		assertTrue(deformersDrawnIn(overlay, lattices, FrameOverlays(meshOverlay = false)).isEmpty(), "none without the overlays")
		assertTrue(deformersDrawnIn(null, lattices, FrameOverlays()).isEmpty(), "none without an overlay")

		val shapes = deformerShapesDrawnIn(overlay, lattices, FrameOverlays())
		assertEquals(listOf(LATTICE_RIG_OUTER, LATTICE_RIG_INNER), shapes.keys.toList(), "the shapes follow the same rule")
		assertSame(lattices.getValue(LATTICE_RIG_OUTER).full, shapes[LATTICE_RIG_OUTER], "a selected lattice picks by its grid")
		assertSame(lattices.getValue(LATTICE_RIG_INNER).outline, shapes[LATTICE_RIG_INNER], "an idle one by its outline")
		assertEquals(listOf(LATTICE_RIG_OUTER), deformerShapesDrawnIn(overlay, lattices, FrameOverlays(allLattices = false)).keys.toList())

		val unseen = FrameOverlays(deformerOpacity = 0f)
		assertTrue(latticeRolesDrawnIn(unseen).isEmpty(), "no opacity draws no role")
		assertTrue(deformersDrawnIn(overlay, lattices, unseen).isEmpty(), "so no lattice is drawn")
		assertTrue(deformerShapesDrawnIn(overlay, lattices, unseen).isEmpty(), "and none can be picked")
		assertEquals(listOf(LATTICE_RIG_OUTER, LATTICE_RIG_INNER), deformersDrawnIn(overlay, lattices, FrameOverlays(deformerOpacity = 0.1f)).keys.toList(), "while any opacity draws them all")
	}
}