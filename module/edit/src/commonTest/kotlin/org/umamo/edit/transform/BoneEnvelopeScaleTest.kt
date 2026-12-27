package org.umamo.edit.transform

import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins what a factor does to a bone's envelope: the radius at each selected point, or the falloff of the whole bone,
 * from the bone's own sizes or the ones it has by default, and a size of none grown back from its default.
 */
class BoneEnvelopeScaleTest {
	private val head = setOf(BONE_HEAD_VERTEX)
	private val tail = setOf(BONE_TAIL_VERTEX)

	/** A bone 40 long, whose sizes by default are 4, 2, and 10. */
	private val bone = Deformer.Rotation(id = DeformerId("bone"), name = "bone", parent = null, partId = null, baseAngle = 0f, geometryGrid = null, length = 40f)

	@Test
	fun theRadiusScalesAtTheSelectedPoints() {
		assertEquals(BoneEnvelope(8f, 2f, 10f), bone.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, head, 2f), "at the head")
		assertEquals(BoneEnvelope(4f, 4f, 10f), bone.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, tail, 2f), "at the tail")
		assertEquals(BoneEnvelope(2f, 1f, 10f), bone.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, head + tail, 0.5f), "at both")
	}

	@Test
	fun theFalloffScalesFromEitherPoint() {
		for (points in listOf(head, tail, head + tail)) {
			assertEquals(BoneEnvelope(4f, 2f, 15f), bone.scaledEnvelope(MeshOperatorKind.EnvelopeFalloff, points, 1.5f), "$points")
		}
	}

	@Test
	fun aBonesOwnSizesScaleInPlaceOfTheDefaults() {
		val sized = bone.copy(envelope = BoneEnvelope(6f, 3f, 8f))

		assertEquals(BoneEnvelope(12f, 6f, 8f), sized.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, head + tail, 2f))
		assertEquals(BoneEnvelope(6f, 3f, 16f), sized.scaledEnvelope(MeshOperatorKind.EnvelopeFalloff, head, 2f))
	}

	/** A factor of none leaves a size of none, which no factor could scale, so it grows from its default instead. */
	@Test
	fun aSizeOfNoneGrowsFromItsDefault() {
		val none = bone.copy(envelope = bone.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, head + tail, 0f))
		assertEquals(BoneEnvelope(0f, 0f, 10f), none.envelope)

		assertEquals(BoneEnvelope(0f, 0f, 10f), none.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, head + tail, 1f), "a factor of 1 changes nothing")
		assertEquals(BoneEnvelope(0f, 0f, 10f), none.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, head + tail, 0.5f), "none cannot shrink")
		assertEquals(BoneEnvelope(2f, 1f, 10f), none.scaledEnvelope(MeshOperatorKind.EnvelopeRadius, head + tail, 1.5f), "half as much again is half the default")

		val hard = bone.copy(envelope = BoneEnvelope(4f, 2f, 0f))
		assertEquals(BoneEnvelope(4f, 2f, 10f), hard.scaledEnvelope(MeshOperatorKind.EnvelopeFalloff, head, 2f))
	}

	@Test
	fun theOtherOperatorsChangeNoSize() {
		for (kind in MeshOperatorKind.entries.filterNot { kind -> kind.scalesEnvelope }) {
			assertEquals(BoneEnvelope(4f, 2f, 10f), bone.scaledEnvelope(kind, head + tail, 3f), "$kind")
		}
	}
}