package org.umamo.edit

import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a knob or slider on a parameter's slot sets the parameter. */
class ControllerSlotTest {
	private val angle = Parameter(ParameterId("ParamAngleX"), "Angle X", -30f, 30f, 0f)

	@Test
	fun theControlsEndsAreTheRangesEnds() {
		assertEquals(-30f, controllerValueOf(angle, 0f))
		assertEquals(30f, controllerValueOf(angle, 1f))
	}

	/** 128 knob values have no middle one, so the middle a centered knob sends must land on the rest exactly. */
	@Test
	fun theControlsMiddleIsTheDefault() {
		assertEquals(0f, controllerValueOf(angle, 0.5f))

		val leaning = Parameter(ParameterId("ParamBrow"), "Brow", 0f, 10f, 2f)

		assertEquals(2f, controllerValueOf(leaning, 0.5f), "a default off the range's middle still sits at the control's")
		assertEquals(1f, controllerValueOf(leaning, 0.25f), "linear on the low side")
		assertEquals(6f, controllerValueOf(leaning, 0.75f), "and on the high side")
	}

	/** A default at an end has no middle to sit at, so the control spans the range evenly rather than wasting half its turn. */
	@Test
	fun aDefaultAtAnEndSpansTheRangeEvenly() {
		val eyeOpen = Parameter(ParameterId("ParamEyeLOpen"), "Eye L Open", 0f, 1f, 1f)

		assertEquals(0.5f, controllerValueOf(eyeOpen, 0.5f))
		assertEquals(0.25f, controllerValueOf(eyeOpen, 0.25f))
	}

	@Test
	fun aRepeatingParameterSpansItsRangeEvenly() {
		val spin = Parameter(ParameterId("ParamSpin"), "Spin", 0f, 360f, 90f, repeat = true)

		assertEquals(180f, controllerValueOf(spin, 0.5f))
		assertEquals(360f, controllerValueOf(spin, 1f))
	}

	@Test
	fun aPositionPastAnEndStaysInTheRange() {
		assertEquals(-30f, controllerValueOf(angle, -0.5f))
		assertEquals(30f, controllerValueOf(angle, 2f))
	}

	/** An encoder's click is the same change anywhere in the range, with no rest in the middle to pull toward. */
	@Test
	fun aNudgeIsLinearFromTheCurrentValue() {
		assertEquals(0.6f, nudgedValueOf(angle, 0f, 0.01f), 1e-5f)
		assertEquals(-25.6f, nudgedValueOf(angle, -26.2f, 0.01f), 1e-5f)
		assertEquals(12f, nudgedValueOf(angle, 15f, -0.05f), 1e-5f)
	}

	@Test
	fun aNudgePastAnEndStopsThere() {
		assertEquals(30f, nudgedValueOf(angle, 29.9f, 0.05f))
		assertEquals(-30f, nudgedValueOf(angle, -29.9f, -0.05f))
	}

	/** An encoder spins a repeating parameter round past its end, as the evaluator reads the value. */
	@Test
	fun aNudgeWrapsARepeatingParameter() {
		val spin = Parameter(ParameterId("ParamSpin"), "Spin", 0f, 360f, 90f, repeat = true)

		assertEquals(10f, nudgedValueOf(spin, 350f, 20f / 360f), 1e-3f)
		assertEquals(350f, nudgedValueOf(spin, 10f, -20f / 360f), 1e-3f)
	}
}