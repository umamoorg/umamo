package org.umamo.edit

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable

/*
 * A drawable's vertex groups as the weight tools hold them between edits: which group is the active one, and which
 * are locked.  The session's tool settings remember both per drawable, so the types sit beside them; the edits are in
 * weight/VertexGroupEdits.kt.
 */

/** The weight Assign sets until a rigger changes it: the whole vertex. */
const val DEFAULT_VERTEX_GROUP_WEIGHT: Float = 1f

/** One of a drawable's vertex groups. */
sealed interface VertexGroupRef {
	/** What the drawable's own parent keeps of each vertex: the weight no deformer's group takes. */
	data object ParentShare : VertexGroupRef

	/**
	 * The group of one deformer: the vertices weighted to it.
	 *
	 * @property DeformerId deformerId The deformer, a bone or a warp.
	 */
	data class OfDeformer(val deformerId: DeformerId) : VertexGroupRef
}

/**
 * What the weight tools remember about one drawable's groups.  An entry outlives the group it names, so an undo that
 * brings the group back finds it; what reads an entry fits it to the drawable as it stands ([activeVertexGroup],
 * [lockedVertexGroups]).
 *
 * @property VertexGroupRef? active The group the tools act on, or null before one is chosen.
 * @property Set<DeformerId> locked The deformers whose groups the tools leave as they are.
 */
data class VertexGroupState(val active: VertexGroupRef? = null, val locked: Set<DeformerId> = emptySet())

/**
 * The group the weight tools act on for this drawable: the remembered one while the drawable has it, else the
 * drawable's first group, else the parent's share.
 *
 * @param VertexGroupState? state What is remembered for the drawable, or null for nothing.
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
 * The deformers whose groups on this drawable are locked: the remembered ones the drawable has a group of.
 *
 * @param VertexGroupState? state What is remembered for the drawable, or null for nothing.
 * @return Set<DeformerId> The locked deformers.
 */
fun Drawable.lockedVertexGroups(state: VertexGroupState?): Set<DeformerId> {
	val locked = state?.locked.orEmpty()

	if (locked.isEmpty()) {
		return emptySet()
	}

	return skin?.influences.orEmpty().mapNotNullTo(LinkedHashSet()) { influence -> influence.deformerId.takeIf { deformerId -> deformerId in locked } }
}