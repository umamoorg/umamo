package org.umamo.runtime.keyform

import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.latticeDepthsEqual
import org.umamo.runtime.model.valuesFor

/*
 * The single interpolation primitive for the grid algebra: a 1-D blend between two adjacent slices
 * of one axis.  N-D blending lives in runtime.eval so the deformation math has a single definition.
 * Key insertion, export refinement, and compaction all reduce to this operation.
 */

/**
 * Blends a form between two adjacent slices of one axis, and tests two stored forms for exact equality.
 *
 * [interpolate] must compute `(1 - fraction) * lower + fraction * upper`, matching `gridCorners`
 * in the evaluator.  Compaction and refinement rely on sharing that exact IEEE-754 expression so
 * dropped keys restore bit-identically; an algebraically equivalent form such as
 * `lower + (upper - lower) * fraction` breaks that inverse property.
 *
 * @param TForm The cell payload type this interpolator handles.
 */
interface FormInterpolator<TForm> {
	/**
	 * The form [fraction] of the way from [lower] to [upper].
	 *
	 * @param TForm lower    The form at the lower key.
	 * @param TForm upper    The form at the next key up.
	 * @param Float fraction The blend position in 0..1 (0 yields [lower], 1 yields [upper]).
	 * @return TForm The blended form.
	 */
	fun interpolate(lower: TForm, upper: TForm, fraction: Float): TForm

	/**
	 * Whether two stored forms are bit-equal (never an epsilon compare).
	 *
	 * Compaction gates on this so a value close to its neighbors is never silently altered.
	 *
	 * @param TForm left  The first form.
	 * @param TForm right The second form.
	 * @return Boolean True when the two forms are exactly equal.
	 */
	fun isExactlyEqual(left: TForm, right: TForm): Boolean
}

/**
 * Blends two floats with the evaluator's own corner-weight expression.
 *
 * @param Float lower    The lower key's value.
 * @param Float upper    The upper key's value.
 * @param Float fraction The blend position in 0..1.
 * @return Float The blended value.
 */
internal fun blendScalar(lower: Float, upper: Float, fraction: Float): Float = (1f - fraction) * lower + fraction * upper

/**
 * Blends two interleaved float arrays component-wise.
 *
 * On a length mismatch (a malformed grid), uses the shorter length to match the evaluator's blend
 * sites and let callers' vertex-count guards report it.
 *
 * @param FloatArray lower    The lower key's components.
 * @param FloatArray upper    The upper key's components.
 * @param Float      fraction The blend position in 0..1.
 * @return FloatArray The blended components.
 */
internal fun blendComponents(lower: FloatArray, upper: FloatArray, fraction: Float): FloatArray {
	val length = minOf(lower.size, upper.size)
	val blended = FloatArray(length)

	for (componentIndex in 0 until length) {
		blended[componentIndex] = blendScalar(lower[componentIndex], upper[componentIndex], fraction)
	}

	return blended
}

/** Interpolates a drawable's per-vertex position deltas. */
object MeshDeltaInterpolator : FormInterpolator<MeshDeltaForm> {
	override fun interpolate(lower: MeshDeltaForm, upper: MeshDeltaForm, fraction: Float): MeshDeltaForm =
		MeshDeltaForm(blendComponents(lower.positionDeltas, upper.positionDeltas, fraction))

	override fun isExactlyEqual(left: MeshDeltaForm, right: MeshDeltaForm): Boolean =
		left.positionDeltas.contentEquals(right.positionDeltas)
}

/**
 * Interpolates a warp deformer's absolute lattice control points and their depths, so two keys that differ only in
 * depth are never taken for one.
 */
object WarpLatticeInterpolator : FormInterpolator<WarpLatticeForm> {
	override fun interpolate(lower: WarpLatticeForm, upper: WarpLatticeForm, fraction: Float): WarpLatticeForm {
		val controlPoints = blendComponents(lower.controlPoints, upper.controlPoints, fraction)

		return WarpLatticeForm(controlPoints, blendDepth(lower.depth, upper.depth, controlPoints.size / 2, fraction))
	}

	override fun isExactlyEqual(left: WarpLatticeForm, right: WarpLatticeForm): Boolean =
		left.controlPoints.contentEquals(right.controlPoints) && latticeDepthsEqual(left.depth, right.depth, left.controlPoints.size / 2)
}

/**
 * Blends two lattices' depths over [pointCount] control points with the evaluator's corner-weight expression: two
 * flat lattices stay flat, and anything else blends point by point, a flat one reading as all 0.
 *
 * @param LatticeDepth lower      The lower key's depth.
 * @param LatticeDepth upper      The upper key's depth.
 * @param Int          pointCount How many control points the lattice has.
 * @param Float        fraction   The blend position in 0..1.
 * @return LatticeDepth The blended depth.
 */
internal fun blendDepth(lower: LatticeDepth, upper: LatticeDepth, pointCount: Int, fraction: Float): LatticeDepth {
	if (lower is LatticeDepth.Flat && upper is LatticeDepth.Flat) {
		return LatticeDepth.Flat
	}

	return LatticeDepth.PerPoint(blendComponents(lower.valuesFor(pointCount), upper.valuesFor(pointCount), fraction))
}

/** Interpolates a rotation deformer's absolute pivot transform (its flags are FLAG channels, not geometry). */
object RotationPivotInterpolator : FormInterpolator<RotationPivotForm> {
	override fun interpolate(lower: RotationPivotForm, upper: RotationPivotForm, fraction: Float): RotationPivotForm =
		RotationPivotForm(
			originX = blendScalar(lower.originX, upper.originX, fraction),
			originY = blendScalar(lower.originY, upper.originY, fraction),
			angle = blendScalar(lower.angle, upper.angle, fraction),
			scale = blendScalar(lower.scale, upper.scale, fraction),
		)

	override fun isExactlyEqual(left: RotationPivotForm, right: RotationPivotForm): Boolean =
		left.originX == right.originX &&
			left.originY == right.originY &&
			left.angle == right.angle &&
			left.scale == right.scale
}

/**
 * Interpolates a channel track's value.
 *
 * Scalars and colors blend linearly; a flag snaps to [lower], matching `flagAt` reading the
 * all-lower corner (`corners[0]`).  On a kind mismatch, [lower] wins so the track keeps its kind.
 */
object ChannelValueInterpolator : FormInterpolator<ChannelValue> {
	override fun interpolate(lower: ChannelValue, upper: ChannelValue, fraction: Float): ChannelValue =
		when (lower) {
			is ChannelValue.Scalar -> {
				if (upper is ChannelValue.Scalar) {
					ChannelValue.Scalar(blendScalar(lower.value, upper.value, fraction))
				} else {
					lower
				}
			}

			is ChannelValue.Color -> {
				if (upper is ChannelValue.Color) {
					ChannelValue.Color(
						ColorRgb(
							blendScalar(lower.color.red, upper.color.red, fraction),
							blendScalar(lower.color.green, upper.color.green, fraction),
							blendScalar(lower.color.blue, upper.color.blue, fraction),
						),
					)
				} else {
					lower
				}
			}

			// A boolean has no midpoint: the floor cell wins for the whole span, matching the evaluator.
			is ChannelValue.Flag -> {
				lower
			}
		}

	override fun isExactlyEqual(left: ChannelValue, right: ChannelValue): Boolean = left == right
}