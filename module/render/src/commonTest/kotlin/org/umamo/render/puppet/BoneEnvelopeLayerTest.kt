package org.umamo.render.puppet

import org.umamo.render.FrameOverlays
import org.umamo.render.eval.preparePose
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins the outlines of a bone's envelope: each lies exactly where the weight a bind gives reaches full or none, at the
 * scale and the place the pose draws the bone; the filled area is the full weight's whole outline; and a value an edit
 * previews stands in for the model's.  An unchanged layer keeps its instances, and each frame's options pick the roles
 * it draws.
 */
class BoneEnvelopeLayerTest {
	private val sizes = MeshOverlaySizes(2.5f, 1f, 2.5f)
	private val tolerance = 2e-3f
	private val outlinePointCount = ENVELOPE_POINT_COUNT / 2

	/**
	 * The layer of envelopes over the bone rig at a pose.
	 *
	 * @param Map<DeformerId, BoneEnvelopeView> envelopes The envelopes to draw.
	 * @param PuppetModel                       model     The rig.
	 * @param Map<ParameterId, Float>           pose      The pose.
	 * @param DirectMeshOverlay?                previous  The previous layer, or null.
	 * @return DirectMeshOverlay? The layer.
	 */
	private fun layerOf(
		envelopes: Map<DeformerId, BoneEnvelopeView>,
		model: PuppetModel = boneRigModel(),
		pose: Map<ParameterId, Float> = emptyMap(),
		previous: DirectMeshOverlay? = null,
	): DirectMeshOverlay? = boneEnvelopeLayerOf(DeformerOverlay(emptyMap(), sizes, envelopes = envelopes), model, preparePose(model, pose).deformerWorlds, previous)

	/**
	 * The outlines of one bone's envelope.
	 *
	 * @param DirectMeshOverlay? layer  The layer.
	 * @param DeformerId         boneId The bone.
	 * @return FloatArray Its points.
	 */
	private fun outlinesOf(layer: DirectMeshOverlay?, boneId: DeformerId = BONE_RIG_SPINE): FloatArray =
		assertNotNull(assertNotNull(layer, "the layer draws something").positionsByOwner[ElementOwner.Bone(boneId)], "$boneId has an envelope")

	/**
	 * The rig with bone [boneId] holding [envelope].
	 *
	 * @param DeformerId   boneId   The bone.
	 * @param BoneEnvelope envelope The sizes.
	 * @return PuppetModel The rig.
	 */
	private fun rigWith(boneId: DeformerId, envelope: BoneEnvelope): PuppetModel =
		boneRigModel().let { model -> model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == boneId) deformer.copy(envelope = envelope) else deformer }) }

	/**
	 * How far past an envelope's radius a point is, as a bind measures it: from the nearest point of the bone, whose
	 * radius runs evenly from the head's to the tail's.
	 *
	 * @param Float      pointX     The point's x.
	 * @param Float      pointZ     The point's z.
	 * @param FloatArray ends       The bone's head, then tail.
	 * @param Float      headRadius The radius at the head.
	 * @param Float      tailRadius The radius at the tail.
	 * @return Float The distance past it, negative inside.
	 */
	private fun distancePast(pointX: Float, pointZ: Float, ends: FloatArray, headRadius: Float, tailRadius: Float): Float {
		val alongX = ends[2] - ends[0]
		val alongZ = ends[3] - ends[1]
		val share = (((pointX - ends[0]) * alongX + (pointZ - ends[1]) * alongZ) / (alongX * alongX + alongZ * alongZ)).coerceIn(0f, 1f)

		return hypot(pointX - ends[0] - share * alongX, pointZ - ends[1] - share * alongZ) - (headRadius + share * (tailRadius - headRadius))
	}

	/**
	 * Requires both outlines to lie where the weight reaches full and none, along their lines as at their points.
	 *
	 * @param FloatArray   outlines The points.
	 * @param FloatArray   ends     The bone's head, then tail.
	 * @param BoneEnvelope world    The sizes in world units.
	 * @param String       message  What is being checked.
	 */
	private fun assertOnTheBoundary(outlines: FloatArray, ends: FloatArray, world: BoneEnvelope, message: String) {
		assertEquals(ENVELOPE_POINT_COUNT * 2, outlines.size)

		for (outlineIndex in 0..1) {
			val past = outlineIndex * world.falloff

			for (pointIndex in 0 until outlinePointCount) {
				val at = (outlineIndex * outlinePointCount + pointIndex) * 2
				val beyond = distancePast(outlines[at], outlines[at + 1], ends, world.headRadius, world.tailRadius)
				assertEquals(past, beyond, tolerance, "$message: point $pointIndex of outline $outlineIndex")
			}

			// The lines between a rounded end's points cut inside its circle by a hair; the two sides lie on the boundary.
			for (sideIndex in listOf(outlinePointCount / 2 - 1, outlinePointCount - 1)) {
				val from = (outlineIndex * outlinePointCount + sideIndex) * 2
				val to = (outlineIndex * outlinePointCount + (sideIndex + 1) % outlinePointCount) * 2
				val beyond = distancePast((outlines[from] + outlines[to]) / 2f, (outlines[from + 1] + outlines[to + 1]) / 2f, ends, world.headRadius, world.tailRadius)
				assertEquals(past, beyond, tolerance, "$message: the middle of a side of outline $outlineIndex")
			}
		}
	}

	@Test
	fun theOutlinesLieWhereTheWeightReachesFullAndNone() {
		val upright = floatArrayOf(100f, -200f, 100f, -150f)
		assertOnTheBoundary(outlinesOf(layerOf(mapOf(BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Shown)))), upright, BoneEnvelope(5f, 2.5f, 12.5f), "the default sizes")

		for (envelope in listOf(BoneEnvelope(8f, 2f, 5f), BoneEnvelope(0f, 12f, 4f), BoneEnvelope(6f, 6f, 0f))) {
			assertOnTheBoundary(outlinesOf(layerOf(mapOf(BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Shown)), rigWith(BONE_RIG_SPINE, envelope))), upright, envelope, "$envelope")
		}
	}

	@Test
	fun theOutlinesFollowTheBoneThroughAPoseAtItsScale() {
		val model = rigWith(BONE_RIG_SPINE, BoneEnvelope(8f, 2f, 6f))
		val pose = mapOf(BONE_RIG_TURN to 1f)
		val spine = assertNotNull(deformerPointsOf(model.deformers, preparePose(model, pose).deformerWorlds, emptyMap())[BONE_RIG_SPINE]).world

		val outlines = outlinesOf(layerOf(mapOf(BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Shown)), model, pose))

		assertTrue(abs(spine[3] - spine[1]) < tolerance, "the pose lays the spine flat")
		assertOnTheBoundary(outlines, spine.copyOf(4), BoneEnvelope(12f, 3f, 9f), "at one and a half times its size")
	}

	@Test
	fun theFillCoversTheFullWeightsOutlineAndTheLinesCloseTheFalloffs() {
		val layer = assertNotNull(layerOf(mapOf(BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Shown)), rigWith(BONE_RIG_SPINE, BoneEnvelope(9f, 4f, 6f))))
		val outlines = outlinesOf(layer)
		val corners = assertNotNull(layer.triangleIndicesByOwner[ElementOwner.Bone(BONE_RIG_SPINE)])
		assertTrue(corners.all { corner -> corner in 0 until outlinePointCount }, "the fill stays inside the full weight's outline")

		/**
		 * Twice the signed area of the triangle from the bone's middle through two outline points.
		 *
		 * @param Int from The first point.
		 * @param Int to   The second.
		 * @return Float The doubled area.
		 */
		fun cross(from: Int, to: Int): Float = (outlines[from * 2] - 100f) * (outlines[to * 2 + 1] + 175f) - (outlines[to * 2] - 100f) * (outlines[from * 2 + 1] + 175f)

		val outlineArea = (0 until outlinePointCount).sumOf { pointIndex -> cross(pointIndex, (pointIndex + 1) % outlinePointCount).toDouble() }
		val triangleAreas = corners.asList().chunked(3).map { (first, second, third) -> (cross(first, second) + cross(second, third) + cross(third, first)).toDouble() }
		assertTrue(triangleAreas.all { area -> area * outlineArea > 0.0 }, "every triangle turns the outline's own way, so none overlaps another")
		assertEquals(outlineArea, triangleAreas.sum(), 1e-2, "and together they are the whole of it")

		val edges = layer.overlay.meshes.single().edgeEndpoints.asList().chunked(2)
		assertEquals((0 until outlinePointCount).map { pointIndex -> listOf(outlinePointCount + pointIndex, outlinePointCount + (pointIndex + 1) % outlinePointCount) }, edges, "a closed loop around the falloff")
		assertEquals(0, layer.overlay.meshes.single().vertexDotCount, "with no dots")
	}

	@Test
	fun anEditsPreviewStandsInForTheModel() {
		val previewed = BoneEnvelope(3f, 7f, 2f)
		val sized = outlinesOf(layerOf(mapOf(BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Dragged, previewed))))
		assertOnTheBoundary(sized, floatArrayOf(100f, -200f, 100f, -150f), previewed, "previewed sizes")

		val ends = floatArrayOf(20f, 30f, 60f, 0f)
		val moved = outlinesOf(layerOf(mapOf(BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Edited, previewed, ends))))
		assertOnTheBoundary(moved, ends, previewed, "previewed ends")
	}

	@Test
	fun aBoneWithNoLengthDrawsACircleOnceItHasSizes() {
		val views = mapOf(BONE_RIG_STUB to BoneEnvelopeView(BoneEnvelopeRole.Shown))
		assertNull(layerOf(views), "its default is no size at all")

		val outlines = outlinesOf(layerOf(views, rigWith(BONE_RIG_STUB, BoneEnvelope(10f, 40f, 5f))), BONE_RIG_STUB)

		for (pointIndex in 0 until ENVELOPE_POINT_COUNT) {
			val distance = hypot(outlines[pointIndex * 2] + 40f, outlines[pointIndex * 2 + 1] - 40f)
			assertEquals(if (pointIndex < outlinePointCount) 10f else 15f, distance, tolerance, "a circle of the head's radius, then one its falloff wider")
		}
	}

	@Test
	fun onlyBonesThePoseDrawsHaveOne() {
		val views = listOf(BONE_RIG_CAGE, BONE_RIG_SPINE, BONE_RIG_RANGED, DeformerId("gone")).associateWith { BoneEnvelopeView(BoneEnvelopeRole.Shown) }

		val layer = assertNotNull(layerOf(views, pose = mapOf(BONE_RIG_RANGE to 0.75f)))

		assertEquals(MeshOverlayKind.BoneEnvelopes, layer.overlay.kind)
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(BONE_RIG_SPINE)), layer.overlay.meshes.map { mesh -> mesh.owner }, "a warp, a bone the pose hides, and one the model lost have none")
		assertNull(layerOf(emptyMap()), "and no envelope is no layer")
	}

	@Test
	fun anUnchangedLayerIsHandedBackAndAMovedBoneChangesItsOwnPointsAlone() {
		val views = listOf(BONE_RIG_SPINE, BONE_RIG_HELD).associateWith { BoneEnvelopeView(BoneEnvelopeRole.Shown) }
		val layer = assertNotNull(layerOf(views))

		assertSame(layer, layerOf(views, previous = layer), "the same envelopes over the same pose")

		val posed = assertNotNull(layerOf(views, pose = mapOf(BONE_RIG_TURN to 1f), previous = layer))
		assertNotSame(outlinesOf(layer), outlinesOf(posed), "the spine moved")
		assertSame(outlinesOf(layer, BONE_RIG_HELD), outlinesOf(posed, BONE_RIG_HELD), "and the bone in the cage did not")
		assertSame(layer.overlay.meshes[0], posed.overlay.meshes[0], "each keeps its mesh, so only points upload")

		val dragged = assertNotNull(layerOf(views + (BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Dragged)), previous = layer))
		assertEquals(MeshStyle.Envelope(BoneEnvelopeRole.Dragged), dragged.overlay.meshes[0].style)
		assertSame(layer.overlay.meshes[1], dragged.overlay.meshes[1])
		assertContentEquals(outlinesOf(layer), outlinesOf(dragged))
	}

	@Test
	fun aFramesOptionsPickTheEnvelopesItDraws() {
		assertEquals(BoneEnvelopeRole.entries.toSet(), envelopeRolesDrawnIn(FrameOverlays()))
		assertEquals(setOf(BoneEnvelopeRole.Dragged), envelopeRolesDrawnIn(FrameOverlays(boneEnvelopes = false)), "one being changed draws whatever the area shows")
		assertEquals(setOf(BoneEnvelopeRole.Edited, BoneEnvelopeRole.Dragged), envelopeRolesDrawnIn(FrameOverlays(deformerOpacity = 0f)), "the deformers' opacity hides the ones over the art")
		assertEquals(emptySet(), envelopeRolesDrawnIn(FrameOverlays(meshOverlay = false)), "and the overlays' master hides them all")
	}

	/** Two views with the same values are equal, whichever arrays hold their ends. */
	@Test
	fun viewsCompareTheirEndsByContents() {
		val view = BoneEnvelopeView(BoneEnvelopeRole.Edited, ends = floatArrayOf(1f, 2f, 3f, 4f))
		val sameEnds = BoneEnvelopeView(BoneEnvelopeRole.Edited, ends = floatArrayOf(1f, 2f, 3f, 4f))

		assertEquals(view, sameEnds)
		assertEquals(view.hashCode(), sameEnds.hashCode())
		assertNotEquals(view, view.copy(ends = floatArrayOf(1f, 2f, 3f, 5f)))
		assertNotEquals(view, view.copy(ends = null))
		assertNotEquals(view, view.copy(role = BoneEnvelopeRole.Shown))
		assertNotEquals(view, view.copy(envelope = BoneEnvelope(1f, 1f, 1f)))
	}
}