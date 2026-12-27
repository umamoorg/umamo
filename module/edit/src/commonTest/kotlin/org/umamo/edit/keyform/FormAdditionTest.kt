package org.umamo.edit.keyform

import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.valuesFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Pins what each kind of form becomes when the difference between two others is added to it. */
class FormAdditionTest {
	private fun scalar(channel: FormChannel, onto: Float, from: Float, to: Float): Float =
		assertIs<ChannelValue.Scalar>(ChannelValueAddition(channel).added(ChannelValue.Scalar(onto), ChannelValue.Scalar(from), ChannelValue.Scalar(to))).value

	private fun scaleOf(onto: Float, from: Float, to: Float): Float =
		RotationPivotAddition.added(RotationPivotForm(0f, 0f, 0f, onto), RotationPivotForm(0f, 0f, 0f, from), RotationPivotForm(0f, 0f, 0f, to)).scale

	/** 0.9 + (0.2 - 0.9) is not 0.2 in 32 bits, and 0.1 * (0.9 / 0.1) is not 0.9. */
	@Test
	fun equalStartsGiveTheEndItself() {
		assertEquals(listOf(0.2f, 5f), MeshDeltaAddition.added(MeshDeltaForm(floatArrayOf(0.9f, 2f)), MeshDeltaForm(floatArrayOf(0.9f, 1f)), MeshDeltaForm(floatArrayOf(0.2f, 4f))).positionDeltas.toList())
		assertEquals(0.2f, scalar(FormChannel.OPACITY, 0.9f, 0.9f, 0.2f))
		assertEquals(0.9f, scaleOf(0.1f, 0.1f, 0.9f))
	}

	@Test
	fun aValueStopsAtTheLimitsOfItsChannel() {
		assertEquals(1f, scalar(FormChannel.OPACITY, 0.8f, 0f, 0.5f))
		assertEquals(0f, scalar(FormChannel.OPACITY, 0.2f, 1f, 0.5f))
		assertEquals(1000f, scalar(FormChannel.DRAW_ORDER, 900f, 500f, 700f))
		assertEquals(300f, scalar(FormChannel.DRAW_ORDER, 100f, 500f, 700f))
		assertEquals(
			ColorRgb(1f, 0f, 0.5f),
			assertIs<ChannelValue.Color>(
				ChannelValueAddition(FormChannel.MULTIPLY_COLOR).added(ChannelValue.Color(ColorRgb(0.9f, 0.1f, 0.25f)), ChannelValue.Color(ColorRgb(0f, 0.5f, 0.5f)), ChannelValue.Color(ColorRgb(0.5f, 0f, 0.75f))),
			).color,
		)
	}

	@Test
	fun aFlagThatDiffersTurnsTheOtherOver() {
		for (onto in listOf(false, true)) {
			for (from in listOf(false, true)) {
				val flip = ChannelValueAddition(FormChannel.FLIP_X)

				assertEquals(ChannelValue.Flag(onto), flip.added(ChannelValue.Flag(onto), ChannelValue.Flag(from), ChannelValue.Flag(from)))
				assertEquals(ChannelValue.Flag(!onto), flip.added(ChannelValue.Flag(onto), ChannelValue.Flag(from), ChannelValue.Flag(!from)))
			}
		}
	}

	/** Nothing times any ratio, and no ratio at all from nothing. */
	@Test
	fun aScaleWithNoRatioStaysAsItIs() {
		assertEquals(6f, scaleOf(3f, 0.5f, 1f))
		assertEquals(3f, scaleOf(3f, 0f, 2f))
		assertEquals(0f, scaleOf(3f, 1f, 0f))
	}

	@Test
	fun aLatticeAddsItsDepthAndIsFlatAgainWhenNothingIsLeftOfIt() {
		val points = FloatArray(4)
		val deep = WarpLatticeForm(points, LatticeDepth.PerPoint(floatArrayOf(1f, 2f)))
		val flat = WarpLatticeForm(points)

		assertEquals(listOf(2f, 4f), WarpLatticeAddition.added(deep, flat, deep).depth.valuesFor(2).toList())
		assertEquals(LatticeDepth.Flat, WarpLatticeAddition.added(deep, deep, flat).depth)
		assertEquals(LatticeDepth.Flat, WarpLatticeAddition.added(flat, flat, flat).depth)
	}
}