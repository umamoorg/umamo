package org.umamo.edit.keyform

import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.latticeDepthOf
import org.umamo.runtime.model.valuesFor
import kotlin.math.abs

/** Minimum scale used as a ratio denominator; below this, a scale ratio is unreliable. */
private const val SMALLEST_SCALE = 1e-6f

/** Valid range for a scalar or color component on this channel; flag channels have no intermediate values. */
val FormChannel.valueRange: ClosedFloatingPointRange<Float>
	get() =
		when (this) {
			FormChannel.DRAW_ORDER -> 0f..1000f

			FormChannel.OPACITY,
			FormChannel.MULTIPLY_COLOR,
			FormChannel.SCREEN_COLOR,
			FormChannel.FLIP_X,
			FormChannel.FLIP_Y,
			FormChannel.GLUE_INTENSITY,
			-> 0f..1f
		}

/**
 * Applies the relative change from one form to another onto a third form, preserving a key's effect when applied to a
 * different base shape or value.
 *
 * @param TForm The form type.
 */
internal interface FormAddition<TForm> {
	/**
	 * Applies the change from [from] to [to] onto [onto].  Returns [to] directly when [onto] equals [from].
	 *
	 * @param TForm onto The base form to adjust.
	 * @param TForm from The source form where the change starts.
	 * @param TForm to   The source form where the change ends.
	 * @return TForm The adjusted form.
	 */
	fun added(onto: TForm, from: TForm, to: TForm): TForm
}

/**
 * Adds `to - from` to [onto], returning [to] directly when [onto] == [from] to avoid rounding drift.
 *
 * @param Float onto The value to adjust.
 * @param Float from Start of the delta.
 * @param Float to   End of the delta.
 * @return Float The adjusted value.
 */
private fun stepAdded(onto: Float, from: Float, to: Float): Float = if (onto == from) to else onto + (to - from)

/**
 * Element-wise [stepAdded] over three arrays.  Missing entries in shorter source arrays default to 0.
 *
 * @param FloatArray onto The values to adjust.
 * @param FloatArray from Start values of the delta.
 * @param FloatArray to   End values of the delta.
 * @return FloatArray The adjusted values.
 */
private fun stepsAdded(onto: FloatArray, from: FloatArray, to: FloatArray): FloatArray =
	FloatArray(onto.size) { componentIndex -> stepAdded(onto[componentIndex], from.getOrElse(componentIndex) { 0f }, to.getOrElse(componentIndex) { 0f }) }

/** Adds mesh vertex deltas. */
internal object MeshDeltaAddition : FormAddition<MeshDeltaForm> {
	override fun added(onto: MeshDeltaForm, from: MeshDeltaForm, to: MeshDeltaForm): MeshDeltaForm =
		MeshDeltaForm(stepsAdded(onto.positionDeltas, from.positionDeltas, to.positionDeltas))
}

/** Adds warp lattice control points and depths. */
internal object WarpLatticeAddition : FormAddition<WarpLatticeForm> {
	override fun added(onto: WarpLatticeForm, from: WarpLatticeForm, to: WarpLatticeForm): WarpLatticeForm {
		val pointCount = onto.controlPoints.size / 2
		val depth =
			if (onto.depth is LatticeDepth.Flat && from.depth is LatticeDepth.Flat && to.depth is LatticeDepth.Flat) {
				LatticeDepth.Flat
			} else {
				latticeDepthOf(stepsAdded(onto.depth.valuesFor(pointCount), from.depth.valuesFor(pointCount), to.depth.valuesFor(pointCount)))
			}

		return WarpLatticeForm(stepsAdded(onto.controlPoints, from.controlPoints, to.controlPoints), depth)
	}
}

/** Adds bone origin and angle deltas, and multiplies scale ratios. */
internal object RotationPivotAddition : FormAddition<RotationPivotForm> {
	override fun added(onto: RotationPivotForm, from: RotationPivotForm, to: RotationPivotForm): RotationPivotForm =
		RotationPivotForm(
			originX = stepAdded(onto.originX, from.originX, to.originX),
			originY = stepAdded(onto.originY, from.originY, to.originY),
			angle = stepAdded(onto.angle, from.angle, to.angle),
			scale =
				when {
					onto.scale == from.scale -> to.scale
					abs(from.scale) < SMALLEST_SCALE -> onto.scale
					else -> onto.scale * (to.scale / from.scale)
				},
		)
}

/**
 * Adds channel value deltas clamped to the channel's valid range.  Differing flag values invert the target flag.
 *
 * @property FormChannel channel The channel being updated.
 */
internal class ChannelValueAddition(private val channel: FormChannel) : FormAddition<ChannelValue> {
	override fun added(onto: ChannelValue, from: ChannelValue, to: ChannelValue): ChannelValue =
		when {
			onto is ChannelValue.Scalar && from is ChannelValue.Scalar && to is ChannelValue.Scalar -> {
				ChannelValue.Scalar(held(onto.value, from.value, to.value))
			}

			onto is ChannelValue.Color && from is ChannelValue.Color && to is ChannelValue.Color -> {
				ChannelValue.Color(
					ColorRgb(
						held(onto.color.red, from.color.red, to.color.red),
						held(onto.color.green, from.color.green, to.color.green),
						held(onto.color.blue, from.color.blue, to.color.blue),
					),
				)
			}

			onto is ChannelValue.Flag && from is ChannelValue.Flag && to is ChannelValue.Flag -> {
				ChannelValue.Flag(onto.flag != (from.flag != to.flag))
			}

			// Keep the existing value kind if a malformed track mixes value kinds.
			else -> {
				onto
			}
		}

	/**
	 * [stepAdded] clamped to [channel]'s value range.  Returns [to] unmodified when [onto] == [from].
	 *
	 * @param Float onto The value to adjust.
	 * @param Float from Start of the delta.
	 * @param Float to   End of the delta.
	 * @return Float The adjusted value.
	 */
	private fun held(onto: Float, from: Float, to: Float): Float = if (onto == from) to else stepAdded(onto, from, to).coerceIn(channel.valueRange)
}