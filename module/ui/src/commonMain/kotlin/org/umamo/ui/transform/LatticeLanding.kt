package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.mesh.commitLatticeReshape
import org.umamo.edit.mesh.reportLatticeChildrenMoved
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.WarpLatticeForm

/*
 * Where a finished lattice edit lands, keyed on its ElementEditStage: either a rest reshape across every form
 * with children kept in place, or pending lattices at the pose.
 */

/** A lattice edit lowered for the stage it was made at. */
internal sealed interface LatticeLanding {
	/** The warps the edit shaped. */
	val deformerIds: List<DeformerId>

	/**
	 * Edit mode: the model with every shaped warp's forms reshaped and its children kept in place.
	 *
	 * @property List<DeformerId> deformerIds The reshaped warps.
	 * @property LatticeReshape   reshape     The reshaped model and the children it could not keep in place.
	 */
	class Reshape(
		override val deformerIds: List<DeformerId>,
		val reshape: LatticeReshape,
	) : LatticeLanding

	/**
	 * Pose mode: each shaped warp's lattice at the pose, held pending.
	 *
	 * @property Map<DeformerId, WarpLatticeForm> forms Each shaped warp's lattice in its parent's space, before blend
	 *                                                  shapes.
	 */
	class Posed(
		val forms: Map<DeformerId, WarpLatticeForm>,
	) : LatticeLanding {
		override val deformerIds: List<DeformerId> get() = forms.keys.toList()
	}
}

/**
 * Commits [landing] as one undo step labeled by [kind].
 *
 * @param LatticeLanding  landing The landing.
 * @param ElementEditKind kind    What the edit did to the points.
 * @return Boolean True when an undo step was recorded.
 */
internal fun EditorSession.commitLatticeLanding(
	landing: LatticeLanding,
	kind: ElementEditKind,
): Boolean =
	when (landing) {
		is LatticeLanding.Reshape -> {
			val before = model.value
			commitLatticeReshape(DeformerChange.ReshapeLattice(landing.deformerIds, kind), landing.reshape.model, landing.reshape.unconvertedCount)
			model.value !== before
		}

		is LatticeLanding.Posed -> {
			val before = pendingDeformerForms.value
			commitPendingDeformerForms(DeformerChange.PoseLattice(landing.deformerIds, kind), DeformerFormOverrides(lattices = landing.forms))
			pendingDeformerForms.value !== before
		}
	}

/**
 * Replaces the previous step's model or pending lattices for an operation strip adjustment.
 *
 * @param AdjustableOperation record  The record the rerun was given.
 * @param LatticeLanding      landing The recomputed landing.
 * @return Boolean True when the step was replaced.
 */
internal fun EditorSession.amendLatticeLanding(
	record: AdjustableOperation,
	landing: LatticeLanding,
): Boolean =
	when (landing) {
		is LatticeLanding.Reshape -> {
			amendLastCommit(record, landing.reshape.model).also { amended ->
				if (amended) {
					reportLatticeChildrenMoved(landing.reshape.unconvertedCount)
				}
			}
		}

		is LatticeLanding.Posed -> {
			amendLastPendingDeformerForms(record, DeformerFormOverrides(lattices = landing.forms))
		}
	}