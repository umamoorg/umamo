package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** Pins the envelope a bone has: its own as it is, and the default sizes for its length when it has none. */
class BoneEnvelopeTest {
	private val bone = Deformer.Rotation(id = DeformerId("bone"), name = "Bone", parent = null, partId = null, baseAngle = 0f, geometryGrid = null, length = 200f)

	/** The shares of the length are in the file format's text (docs/format/UMA.md §4.5), so another reader works out the same sizes. */
	@Test
	fun aBoneWithNoEnvelopeHasTheDefaultOneOfItsLength() {
		assertEquals(BoneEnvelope(headRadius = 20f, tailRadius = 10f, falloff = 50f), bone.envelopeOrDefault)
		assertEquals(BoneEnvelope(0f, 0f, 0f), bone.copy(length = 0f).envelopeOrDefault, "a bone with no body gives weight to nothing around it")
	}

	@Test
	fun aBonesOwnEnvelopeIsItsEnvelope() {
		val own = BoneEnvelope(headRadius = 3f, tailRadius = 40f, falloff = 0f)

		assertEquals(own, bone.copy(envelope = own).envelopeOrDefault)
	}
}