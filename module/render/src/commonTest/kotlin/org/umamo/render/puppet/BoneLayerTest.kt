package org.umamo.render.puppet

import org.umamo.render.FrameOverlays
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.eval.preparePose
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins a bone's derive from a pose: its kite is exactly where the rotation's own transform puts it, in world space,
 * so it turns, grows, and rides its parent with the pose; a bone with no length is its head alone, a bone the pose
 * hides has none, and an unmoved bone or an unchanged layer keeps its instances.  The layer holds bones beside
 * lattices in model order, and each kind answers to its own row of a frame's overlays.
 */
class BoneLayerTest {
	private val sizes = MeshOverlaySizes(2.5f, 1f, 2.5f)
	private val tolerance = 1e-3f

	/**
	 * The rig's deformers at [pose], from the same pose inputs the renderer keeps.
	 *
	 * @param PuppetModel                     model    The rig.
	 * @param Map<ParameterId, Float>         pose     The pose.
	 * @param Map<DeformerId, DeformerPoints> previous The previous pose's deformers.
	 * @return Map<DeformerId, DeformerPoints> The deformers.
	 */
	private fun pointsAt(
		model: PuppetModel,
		pose: Map<ParameterId, Float>,
		previous: Map<DeformerId, DeformerPoints> = emptyMap(),
	): Map<DeformerId, DeformerPoints> = deformerPointsOf(model.deformers, preparePose(model, pose).deformerWorlds, previous)

	/**
	 * A bone of [length]'s kite in the bone's own space: the head, the tail, and the two shoulders.
	 *
	 * @param Float length The bone's length.
	 * @return FloatArray The four points, interleaved.
	 */
	private fun kiteLocal(length: Float): FloatArray = floatArrayOf(0f, 0f, 0f, -length, 0.1f * length, -0.1f * length, -0.1f * length, -0.1f * length)

	@Test
	fun theKiteIsWhereTheBonesOwnTransformPutsIt() {
		val model = boneRigModel()

		for (pose in listOf(emptyMap(), mapOf(BONE_RIG_TURN to -1f), mapOf(BONE_RIG_TURN to 0.6f))) {
			val points = pointsAt(model, pose)

			for ((boneId, length) in listOf(BONE_RIG_SPINE to BONE_RIG_SPINE_LENGTH, BONE_RIG_ARM to BONE_RIG_ARM_LENGTH, BONE_RIG_HELD to 10f)) {
				val expected = assertNotNull(parentSpaceAt(model, boneId, pose), "$boneId is drawn at $pose").localToWorld(kiteLocal(length))
				val bone = assertIs<BonePoints>(points[boneId], "$boneId has a bone at $pose")
				assertContentEquals(expected, bone.world, "$boneId sits where its transform draws it at $pose")
			}
		}
	}

	@Test
	fun atRestTheSpineStandsStraightUpFromItsPivot() {
		val spine = assertIs<BonePoints>(pointsAt(boneRigModel(), emptyMap())[BONE_RIG_SPINE])

		assertEquals(100f, spine.world[0], tolerance, "the head on the pivot's x")
		assertEquals(-200f, spine.world[1], tolerance, "and its y, which is lower in the world")
		assertEquals(100f, spine.world[2], tolerance, "the tail straight above")
		assertEquals(-150f, spine.world[3], tolerance, "by the bone's length")
		assertEquals(105f, spine.world[4], tolerance, "a shoulder a tenth of the length to one side")
		assertEquals(-195f, spine.world[5], tolerance, "a tenth of the way up")
		assertEquals(95f, spine.world[6], tolerance, "and the other to the other side")
		assertEquals(-195f, spine.world[7], tolerance)
		assertContentEquals(floatArrayOf(100f, -175f), spine.center, "a region select takes it by the middle of its length")
	}

	@Test
	fun theKiteTurnsAndGrowsWithTheBone() {
		val model = boneRigModel()
		val atRest = assertIs<BonePoints>(pointsAt(model, emptyMap())[BONE_RIG_SPINE])
		val turned = assertIs<BonePoints>(pointsAt(model, mapOf(BONE_RIG_TURN to 1f))[BONE_RIG_SPINE])

		assertEquals(atRest.world[0], turned.world[0], tolerance, "the head stays on the pivot")
		assertEquals(atRest.world[1], turned.world[1], tolerance)
		assertEquals(0f, turned.world[3] - turned.world[1], tolerance, "a quarter turn lays the bone flat")
		assertEquals(75f, hypot(turned.world[2] - turned.world[0], turned.world[3] - turned.world[1]), tolerance, "at one and a half times its length")
		assertEquals(15f, hypot(turned.world[4] - turned.world[6], turned.world[5] - turned.world[7]), tolerance, "and as much wider across the shoulders")
	}

	@Test
	fun aChildBoneOnItsParentsTailRidesIt() {
		val model = boneRigModel()

		for (pose in listOf(emptyMap(), mapOf(BONE_RIG_TURN to 1f), mapOf(BONE_RIG_TURN to -0.4f))) {
			val points = pointsAt(model, pose)
			val spine = assertIs<BonePoints>(points[BONE_RIG_SPINE])
			val arm = assertIs<BonePoints>(points[BONE_RIG_ARM])

			assertEquals(spine.world[2], arm.world[0], tolerance, "the arm's head is the spine's tail at $pose")
			assertEquals(spine.world[3], arm.world[1], tolerance)
		}
	}

	@Test
	fun aBoneWithNoLengthIsItsHeadAlone() {
		val stub = assertIs<BonePoints>(pointsAt(boneRigModel(), emptyMap())[BONE_RIG_STUB])
		val shape = stub.shapeFor(DeformerRole.Selected)

		assertContentEquals(floatArrayOf(-40f, 40f), stub.world)
		assertContentEquals(floatArrayOf(-40f, 40f), stub.center)
		assertEquals(1, shape.dotCount, "one dot, on the head")
		assertEquals(0, shape.edgeEndpoints.size, "no line")
		assertEquals(0, shape.fillTriangles.size, "and no fill")
	}

	@Test
	fun theKiteIsOutlinedCrossedDottedAtBothEndsAndFilled() {
		val spine = assertIs<BonePoints>(pointsAt(boneRigModel(), emptyMap())[BONE_RIG_SPINE])
		val shape = spine.shapeFor(DeformerRole.Idle)

		assertSame(spine.world, shape.positions, "the shape draws the bone's own points")
		assertContentEquals(intArrayOf(0, 2, 0, 3, 1, 2, 1, 3, 2, 3), shape.edgeEndpoints, "the head and the tail to each shoulder, and the line across")
		assertEquals(2, shape.dotCount, "a dot on the head and on the tail, the first two points")
		assertContentEquals(intArrayOf(0, 2, 3, 2, 1, 3), shape.fillTriangles, "the head's half and the tail's")
		assertSame(shape, spine.shapeFor(DeformerRole.Selected), "a bone draws the same in every role")
		assertSame(shape, spine.shapeFor(DeformerRole.Active))
	}

	@Test
	fun aHiddenBoneHasNoneAndAWarpHasALattice() {
		val model = boneRigModel()
		val shown = pointsAt(model, mapOf(BONE_RIG_RANGE to 0.25f))
		val hidden = pointsAt(model, mapOf(BONE_RIG_RANGE to 0.75f))

		assertEquals(listOf(BONE_RIG_CAGE, BONE_RIG_SPINE, BONE_RIG_ARM, BONE_RIG_STUB, BONE_RIG_RANGED, BONE_RIG_HELD), shown.keys.toList(), "every deformer, in model order")
		assertIs<LatticePoints>(shown[BONE_RIG_CAGE])
		assertFalse(BONE_RIG_RANGED in hidden, "a pose past the ranged bone's keys hides it")
		assertTrue(BONE_RIG_SPINE in hidden)
	}

	@Test
	fun anUnmovedBoneKeepsItsInstance() {
		val model = boneRigModel()
		val before = pointsAt(model, mapOf(BONE_RIG_TURN to -1f))

		val again = pointsAt(model, mapOf(BONE_RIG_TURN to -1f), before)
		val moved = pointsAt(model, mapOf(BONE_RIG_TURN to 1f), before)

		assertSame(before[BONE_RIG_SPINE], again[BONE_RIG_SPINE], "the same pose keeps the bone")
		assertNotSame(before[BONE_RIG_SPINE], moved[BONE_RIG_SPINE], "a moved bone is a new one")
		assertNotSame(before[BONE_RIG_ARM], moved[BONE_RIG_ARM], "and so is the bone riding it")
		assertSame(before[BONE_RIG_HELD], moved[BONE_RIG_HELD], "a bone the pose did not move keeps its instance")
	}

	@Test
	fun theLayerHoldsBonesBesideLatticesInModelOrderStyledByKindAndRole() {
		val points = pointsAt(boneRigModel(), emptyMap())
		val roles = mapOf(BONE_RIG_CAGE to DeformerRole.Selected, BONE_RIG_SPINE to DeformerRole.Active, BONE_RIG_ARM to DeformerRole.Idle, BONE_RIG_STUB to DeformerRole.Selected)

		val layer = assertNotNull(deformerLayerOf(DeformerOverlay(roles, sizes), points, null))

		assertEquals(MeshOverlayKind.Deformers, layer.overlay.kind)
		assertEquals(listOf(BONE_RIG_CAGE, BONE_RIG_SPINE, BONE_RIG_ARM, BONE_RIG_STUB).map { deformerId -> ElementOwner.Deformer(deformerId) }, layer.overlay.meshes.map { mesh -> mesh.owner })
		assertEquals(
			listOf(MeshStyle.Lattice(DeformerRole.Selected, pending = false), MeshStyle.Bone(DeformerRole.Active, pending = false), MeshStyle.Bone(DeformerRole.Idle, pending = false), MeshStyle.Bone(DeformerRole.Selected, pending = false)),
			layer.overlay.meshes.map { mesh -> mesh.style },
		)

		val spineMesh = layer.overlay.meshes[1]
		val spine = assertIs<BonePoints>(points[BONE_RIG_SPINE])
		assertEquals(4, spineMesh.vertexCount)
		assertEquals(2, spineMesh.vertexDotCount, "the shoulders are only the lines' anchors")
		assertSame(spine.world, layer.positionsByOwner[spineMesh.owner])
		assertContentEquals(intArrayOf(0, 2, 3, 2, 1, 3), layer.triangleIndicesByOwner[spineMesh.owner], "the kite's fill rides the layer")
		assertEquals(0, assertNotNull(layer.triangleIndicesByOwner[layer.overlay.meshes[0].owner]).size, "a lattice has none")
		assertEquals(setOf(ElementOwner.Deformer(BONE_RIG_CAGE)), layer.dotSpacingByOwner.keys, "only the lattice's dots shrink to stay apart; a bone's keep their size")
		assertEquals(1, layer.overlay.meshes[3].vertexCount, "a bone with no length is one point")
	}

	@Test
	fun anUnchangedLayerIsHandedBackAndARoleChangeRebuildsOneMesh() {
		val points = pointsAt(boneRigModel(), emptyMap())
		val roles = mapOf(BONE_RIG_SPINE to DeformerRole.Selected, BONE_RIG_ARM to DeformerRole.Idle)
		val layer = assertNotNull(deformerLayerOf(DeformerOverlay(roles, sizes), points, null))

		assertSame(layer, deformerLayerOf(DeformerOverlay(roles, sizes), points, layer), "the same deformers in the same roles")

		val reselected = assertNotNull(deformerLayerOf(DeformerOverlay(roles + (BONE_RIG_ARM to DeformerRole.Active), sizes), points, layer))
		assertNotSame(layer, reselected)
		assertSame(layer.overlay.meshes[0], reselected.overlay.meshes[0], "the spine's mesh is kept")
		assertNotSame(layer.overlay.meshes[1], reselected.overlay.meshes[1], "the arm's is rebuilt in its new role")
	}

	@Test
	fun eachKindAnswersToItsOwnRowOfTheFramesOverlays() {
		val points = pointsAt(boneRigModel(), emptyMap())
		val overlay =
			DeformerOverlay(
				mapOf(BONE_RIG_CAGE to DeformerRole.Idle, BONE_RIG_SPINE to DeformerRole.Selected, BONE_RIG_ARM to DeformerRole.Idle, BONE_RIG_HELD to DeformerRole.Active),
				sizes,
			)

		fun drawnIn(overlays: FrameOverlays): List<DeformerId> = deformersDrawnIn(overlay, points, overlays).keys.toList()

		assertEquals(listOf(BONE_RIG_CAGE, BONE_RIG_SPINE, BONE_RIG_ARM, BONE_RIG_HELD), drawnIn(FrameOverlays()), "a frame showing every deformer")
		assertEquals(listOf(BONE_RIG_SPINE, BONE_RIG_HELD), drawnIn(FrameOverlays(allLattices = false, allBones = false)), "the picked ones alone")
		assertEquals(listOf(BONE_RIG_SPINE, BONE_RIG_ARM, BONE_RIG_HELD), drawnIn(FrameOverlays(allLattices = false)), "the bones' row alone shows the idle bone and not the idle lattice")
		assertEquals(listOf(BONE_RIG_CAGE, BONE_RIG_SPINE, BONE_RIG_HELD), drawnIn(FrameOverlays(allBones = false)), "the lattices' row alone shows the idle lattice and not the idle bone")
		assertTrue(drawnIn(FrameOverlays(meshOverlay = false)).isEmpty(), "nothing under the master")
		assertTrue(drawnIn(FrameOverlays(deformerOpacity = 0f)).isEmpty(), "and nothing at no opacity")
		assertTrue(deformersDrawnIn(null, points, FrameOverlays()).isEmpty(), "and nothing with no overlay")

		val shapes = deformerShapesDrawnIn(overlay, points, FrameOverlays(allLattices = false))
		assertEquals(listOf(BONE_RIG_SPINE, BONE_RIG_ARM, BONE_RIG_HELD), shapes.keys.toList())
		assertSame(points.getValue(BONE_RIG_ARM).shapeFor(DeformerRole.Idle), shapes[BONE_RIG_ARM], "a click reads the shape that is drawn")
	}

	@Test
	fun theRolesOfEachKindFollowTheFrame() {
		assertEquals(DeformerRole.entries.toSet(), boneRolesDrawnIn(FrameOverlays()))
		assertEquals(setOf(DeformerRole.Selected, DeformerRole.Active), boneRolesDrawnIn(FrameOverlays(allBones = false)))
		assertEquals(DeformerRole.entries.toSet(), latticeRolesDrawnIn(FrameOverlays(allBones = false)), "the bones' row leaves the lattices alone")
		assertEquals(setOf(DeformerRole.Selected, DeformerRole.Active), latticeRolesDrawnIn(FrameOverlays(allLattices = false)))
		assertEquals(DeformerRole.entries.toSet(), boneRolesDrawnIn(FrameOverlays(allLattices = false)), "and the lattices' row the bones")
		assertTrue(boneRolesDrawnIn(FrameOverlays(meshOverlay = false)).isEmpty())
		assertTrue(boneRolesDrawnIn(FrameOverlays(deformerOpacity = 0f)).isEmpty())
	}
}