package org.umamo.geometry.weight

import kotlin.test.Test
import kotlin.test.assertEquals

/** An envelope's weight inside its radius, across its fade, and past its ends. */
class WeightEnvelopeTest {
	private val envelope = WeightEnvelope(WeightSegment(0.0, 0.0, 10.0, 0.0), startRadius = 2.0, endRadius = 1.0, falloff = 4.0)

	@Test
	fun insideTheRadiusTheWeightIsWhole() {
		assertEquals(1.0, envelope.weightAt(0.0, 0.0))
		assertEquals(1.0, envelope.weightAt(0.0, 2.0))
		assertEquals(1.0, envelope.weightAt(5.0, -1.5), "halfway along, the radius is halfway between the two")
		assertEquals(1.0, envelope.weightAt(10.0, 1.0))
	}

	@Test
	fun pastTheRadiusItFadesToNothing() {
		assertEquals(0.75, envelope.weightAt(0.0, 4.0), 1e-12, "half the falloff gone takes a quarter of the weight")
		assertEquals(0.75, envelope.weightAt(5.0, 3.5), 1e-12)
		assertEquals(0.0, envelope.weightAt(0.0, 6.0))
		assertEquals(0.0, envelope.weightAt(0.0, 60.0))
	}

	@Test
	fun pastAnEndTheRadiusIsThatEnds() {
		assertEquals(1.0, envelope.weightAt(-2.0, 0.0))
		assertEquals(0.75, envelope.weightAt(-4.0, 0.0), 1e-12)
		assertEquals(0.75, envelope.weightAt(13.0, 0.0), 1e-12)
	}

	@Test
	fun withNoFalloffItStopsAtTheRadius() {
		val hard = WeightEnvelope(WeightSegment(0.0, 0.0, 10.0, 0.0), startRadius = 2.0, endRadius = 2.0, falloff = 0.0)

		assertEquals(1.0, hard.weightAt(5.0, 2.0))
		assertEquals(0.0, hard.weightAt(5.0, 2.001))
	}

	@Test
	fun aSegmentOfNoLengthIsACircleOfItsStartsRadius() {
		val circle = WeightEnvelope(WeightSegment(3.0, 3.0, 3.0, 3.0), startRadius = 2.0, endRadius = 9.0, falloff = 4.0)

		assertEquals(1.0, circle.weightAt(5.0, 3.0))
		assertEquals(0.75, circle.weightAt(3.0, 7.0), 1e-12)
	}
}