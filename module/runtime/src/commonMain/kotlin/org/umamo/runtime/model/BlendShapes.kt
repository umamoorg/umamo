package org.umamo.runtime.model

/**
 * One point of a blend-weight limit curve: at [value] on the constraint parameter, the blend
 * shape's weight is capped to [weight].
 *
 * @property Float value  The constraint parameter's value this point sits at.
 * @property Float weight The weight cap at that value (0..1).
 */
data class BlendWeightLimitPoint(
	val value: Float,
	val weight: Float,
)

/**
 * A blend-weight limit ("blend shape limit" in the Cubism editor): a piecewise-linear, end-clamped
 * curve over another parameter's value that caps a blend shape's weight.  A binding's effective
 * multiplier is the minimum over all of its limits (1 when it has none).
 *
 * CMO3: MorphTargetBlendWeightConstraint - the flat (constraintParameterGuid,
 * constraintParameterValue, blendWeight) records grouped per constraint parameter into one curve.
 *
 * @property ParameterId parameterId The constraint parameter whose value drives this curve.
 * @property List        points      The curve points, sorted ascending by value.
 */
data class BlendWeightLimit(
	val parameterId: ParameterId,
	val points: List<BlendWeightLimitPoint>,
)

/**
 * A blend shape ("MorphTarget" in CMO3): an additive deformation on one object driven by one
 * parameter.  Unlike a keyform grid, which interpolates between absolute forms, a blend shape adds
 * a weighted delta on top of the grid result; multiple bindings stack by summation.
 *
 * [keys] always contains the neutral key at parameter value 0 (not at the parameter's default).
 * Ingest inserts the neutral when absent, leaving [forms] at [neutralIndex] null; the neutral key
 * always contributes zero.  A morph authored at a non-zero default is an ordinary non-neutral key.
 * Non-neutral forms use the same representation as the object's grid ([MeshForm] deltas are
 * relative to the rest mesh; [WarpForm] and [RotationForm] are absolute).
 *
 * CMO3: ACParameterControllableSource.keyformMorphTargetSet -> KeyFormMorphTargetSet - one
 * KeyFormMorphTarget per (parameterGuid, keyValue, keyformGuid); one binding groups a source's
 * morph targets sharing a driving parameter.
 *
 * @property ParameterId parameterId  The driving parameter.
 * @property FloatArray  keys         The parameter values the forms are keyed at, ascending,
 *                                    including the inserted neutral key.
 * @property Int         neutralIndex Index into [keys] of the zero-contribution (rest) key.
 * @property List        forms        One form per key, parallel to [keys]; null at the neutral
 *                                    key when the neutral was inserted rather than authored.
 * @property List        limits       Blend-weight limit curves; the effective weight multiplier is
 *                                    their minimum (1 when empty).
 */
data class BlendShapeBinding<TForm : Any>(
	val parameterId: ParameterId,
	val keys: FloatArray,
	val neutralIndex: Int,
	val forms: List<TForm?>,
	val limits: List<BlendWeightLimit> = emptyList(),
) {
	// Content equality for the FloatArray field; data-class defaults compare arrays by reference.
	override fun equals(other: Any?): Boolean {
		if (this === other) {
			return true
		}

		if (other !is BlendShapeBinding<*>) {
			return false
		}

		return parameterId == other.parameterId &&
			keys.contentEquals(other.keys) &&
			neutralIndex == other.neutralIndex &&
			forms == other.forms &&
			limits == other.limits
	}

	override fun hashCode(): Int {
		var hash = parameterId.hashCode()
		hash = 31 * hash + keys.contentHashCode()
		hash = 31 * hash + neutralIndex
		hash = 31 * hash + forms.hashCode()
		hash = 31 * hash + limits.hashCode()

		return hash
	}
}