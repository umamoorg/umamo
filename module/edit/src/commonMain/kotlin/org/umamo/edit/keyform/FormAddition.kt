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

/** The smallest scale a ratio is taken from.  Below it the ratio says nothing about the size a bone was given. */
private const val SMALLEST_SCALE = 1e-6f

/**
 * The values a scalar or a color component of this channel can have.  A flag has none in between and is not measured
 * against it.
 */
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
 * Adds the difference between two forms to a third, which is how a key keeps its effect where the shape or value it
 * started from is another one.
 *
 * @param TForm The form type.
 */
internal interface FormAddition<TForm> {
	/**
	 * [onto] changed the way [to] differs from [from].  Where [onto] equals [from] the result is exactly [to].
	 *
	 * @param TForm onto The form to change.
	 * @param TForm from The form the difference is measured from.
	 * @param TForm to   The form the difference leads to.
	 * @return TForm The changed form.
	 */
	fun added(onto: TForm, from: TForm, to: TForm): TForm
}

/**
 * [onto] plus the step from [from] to [to].  Equal starts give [to] itself, which the sum could miss by its rounding.
 *
 * @param Float onto The number to change.
 * @param Float from Where the step starts.
 * @param Float to   Where the step ends.
 * @return Float The changed number.
 */
private fun stepAdded(onto: Float, from: Float, to: Float): Float = if (onto == from) to else onto + (to - from)

/**
 * [stepAdded] over three arrays.  A shape can be stored with fewer numbers than its mesh has, and the missing ones are 0.
 *
 * @param FloatArray onto The numbers to change.
 * @param FloatArray from Where each step starts.
 * @param FloatArray to   Where each step ends.
 * @return FloatArray The changed numbers.
 */
private fun stepsAdded(onto: FloatArray, from: FloatArray, to: FloatArray): FloatArray =
	FloatArray(onto.size) { componentIndex -> stepAdded(onto[componentIndex], from.getOrElse(componentIndex) { 0f }, to.getOrElse(componentIndex) { 0f }) }

/** Adds a mesh's vertex offsets. */
internal object MeshDeltaAddition : FormAddition<MeshDeltaForm> {
	override fun added(onto: MeshDeltaForm, from: MeshDeltaForm, to: MeshDeltaForm): MeshDeltaForm =
		MeshDeltaForm(stepsAdded(onto.positionDeltas, from.positionDeltas, to.positionDeltas))
}

/** Adds a lattice's control points and their depths. */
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

/** Adds a bone's origin and angle, and multiplies its scale, so a bone of another size grows by the same share. */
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
 * Adds a channel's values and holds the sum to what the channel can have.  A flag that differs turns the other one over.
 *
 * @property FormChannel channel The channel the values are of.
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

			// Two kinds of value in one track is a malformed track, which keeps the kind it shows.
			else -> {
				onto
			}
		}

	/**
	 * [stepAdded], held to the channel's range.  Equal starts give [to] as it is, even one an import left out of range.
	 *
	 * @param Float onto The number to change.
	 * @param Float from Where the step starts.
	 * @param Float to   Where the step ends.
	 * @return Float The changed number.
	 */
	private fun held(onto: Float, from: Float, to: Float): Float = if (onto == from) to else stepAdded(onto, from, to).coerceIn(channel.valueRange)
}