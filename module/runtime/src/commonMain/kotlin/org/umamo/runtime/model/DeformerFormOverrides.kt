package org.umamo.runtime.model

/**
 * Forms that stand in for deformers' grid blends at one pose: a warp's lattice or a bone's pivot, each in its
 * parent's space and before blend shapes, so each is exactly the form a key at that pose would store.  What a pose
 * edit holds until a key stores it, and what a gesture previews.
 *
 * One value for both kinds, so everything that carries the forms from the editing session to the evaluator carries
 * every kind, and a kind cannot be left behind on the way.
 *
 * @property Map<DeformerId, WarpLatticeForm>   lattices   The lattices, by warp.
 * @property Map<DeformerId, RotationPivotForm> pivots     The pivots, by bone.  A pivot's angle is the keyed angle alone:
 *                                                         the bone's base angle is added on top, as it is to a key's.
 * @property Map<DeformerId, Float>             baseAngles Base angles, by bone, each standing in for the bone's own.  Only a preview
 *                                                         of a bone moved whole holds one, beside its pivot, so the preview draws the bone where it lands over the model
 *                                                         before the move and after it alike.  A pose edit never does: no key stores a base angle.
 */
data class DeformerFormOverrides(
	val lattices: Map<DeformerId, WarpLatticeForm> = emptyMap(),
	val pivots: Map<DeformerId, RotationPivotForm> = emptyMap(),
	val baseAngles: Map<DeformerId, Float> = emptyMap(),
) {
	/** Whether no deformer has a form or a base angle here. */
	val isEmpty: Boolean get() = lattices.isEmpty() && pivots.isEmpty() && baseAngles.isEmpty()

	/** Every deformer with a form here, warps first. */
	val deformerIds: Set<DeformerId> get() = lattices.keys + pivots.keys

	/**
	 * These forms with [other]'s laid over them: a deformer both hold takes [other]'s form.
	 *
	 * @param DeformerFormOverrides other The forms that win.
	 * @return DeformerFormOverrides The merged forms; this or [other] itself when the other is empty.
	 */
	operator fun plus(other: DeformerFormOverrides): DeformerFormOverrides =
		when {
			other.isEmpty -> this
			isEmpty -> other
			else -> DeformerFormOverrides(lattices + other.lattices, pivots + other.pivots, baseAngles + other.baseAngles)
		}

	companion object {
		/** Empty overrides so every deformer evaluates from its own grid. */
		val Empty: DeformerFormOverrides = DeformerFormOverrides()
	}
}