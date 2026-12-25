package org.umamo.edit

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable

/*
 * Per-drawable vertex group state (active group and locks) stored in session tool settings.  Edits live in
 * weight/VertexGroupEdits.kt.
 */

/** Default weight used by Assign. */
const val DEFAULT_VERTEX_GROUP_WEIGHT: Float = 1f

/** One of a drawable's vertex groups. */
sealed interface VertexGroupRef {
	/** The drawable parent's residual share (weight not assigned to any deformer group). */
	data object ParentShare : VertexGroupRef

	/**
	 * The vertex group for one deformer (bone or warp).
	 *
	 * @property DeformerId deformerId The deformer.
	 */
	data class OfDeformer(val deformerId: DeformerId) : VertexGroupRef
}

/**
 * Remembered active and locked vertex groups for one drawable.  Entries outlive removed groups so undo restores them;
 * readers filter against the live drawable ([activeVertexGroup], [lockedVertexGroups]).
 *
 * @property VertexGroupRef? active The active group, or null before one is chosen.
 * @property Set<DeformerId> locked The deformers whose groups are locked.
 */
data class VertexGroupState(val active: VertexGroupRef? = null, val locked: Set<DeformerId> = emptySet())

/**
 * Returns the active vertex group for this drawable: the remembered group if still present, otherwise the first
 * influence, otherwise [VertexGroupRef.ParentShare].
 *
 * @param VertexGroupState? state The remembered state for the drawable, or null.
 * @return VertexGroupRef The active group.
 */
fun Drawable.activeVertexGroup(state: VertexGroupState?): VertexGroupRef {
	val influences = skin?.influences.orEmpty()
	val remembered = state?.active
	val stillThere =
		when (remembered) {
			null -> false
			VertexGroupRef.ParentShare -> true
			is VertexGroupRef.OfDeformer -> influences.any { influence -> influence.deformerId == remembered.deformerId }
		}

	if (remembered != null && stillThere) {
		return remembered
	}

	return influences.firstOrNull()?.let { influence -> VertexGroupRef.OfDeformer(influence.deformerId) } ?: VertexGroupRef.ParentShare
}

/**
 * Returns the subset of remembered locked deformers that currently have a group on this drawable.
 *
 * @param VertexGroupState? state The remembered state for the drawable, or null.
 * @return Set<DeformerId> The locked deformers.
 */
fun Drawable.lockedVertexGroups(state: VertexGroupState?): Set<DeformerId> {
	val locked = state?.locked.orEmpty()

	if (locked.isEmpty()) {
		return emptySet()
	}

	return skin?.influences.orEmpty().mapNotNullTo(LinkedHashSet()) { influence -> influence.deformerId.takeIf { deformerId -> deformerId in locked } }
}