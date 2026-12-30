package org.umamo.edit.mesh

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.NoticePlacement
import org.umamo.edit.change.DeformerChange
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel

/*
 * The commit side of rewriting a lattice at rest: reshaping it in Edit mode, resizing or subdividing it, and toggling
 * its Quad transform.  The rewrite itself - resampling or inverting the lattice and keeping its children in place -
 * needs the evaluator, which :edit cannot see, so the caller computes the rewritten model and this records it.
 */

/**
 * Commits a reshape of one or more warps' rest lattices as one undo step and notifies how many
 * children could not be kept in place.  A no-op records and reports nothing.
 *
 * @param DeformerChange.ReshapeLattice change           The edit descriptor.
 * @param PuppetModel                   reshaped         The model with the lattices reshaped and their children kept in place.
 * @param Int                           unconvertedCount How many direct children the reshape could not keep in place.
 */
fun EditorSession.commitLatticeReshape(change: DeformerChange.ReshapeLattice, reshaped: PuppetModel, unconvertedCount: Int) {
	val before = model.value
	mutate(change) { reshaped }

	if (model.value !== before) {
		reportLatticeChildrenMoved(unconvertedCount)
	}
}

/**
 * Commits a lattice rewrite (resize, subdivision, or Quad toggle) as one undo step, clearing
 * selection and remembered elements for renumbered warps.  Returns false on a no-op.
 *
 * @param DeformerChange         change           The edit descriptor.
 * @param PuppetModel            rewritten        The model with the lattices rewritten and their children kept in place.
 * @param Collection<DeformerId> renumbered       The warps whose lattice points the rewrite renumbered.
 * @param Int                    unconvertedCount How many direct children could not be kept in place.
 * @param Boolean                approximate      Whether a resample only approximated a warp's old map.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.commitLatticeRewrite(
	change: DeformerChange,
	rewritten: PuppetModel,
	renumbered: Collection<DeformerId>,
	unconvertedCount: Int,
	approximate: Boolean,
): Boolean {
	if (rewritten === model.value) {
		return false
	}

	val owners = renumbered.mapTo(HashSet()) { deformerId -> ElementOwner.Deformer(deformerId) }
	commitStep(change, model = rewritten, meshSelection = MeshSelectionOps.clearElementsOf(meshSelection.value, owners))
	elementMemory.forget(owners)
	reportLatticeRewrite(unconvertedCount, approximate)

	return true
}

/**
 * Lands an operation strip adjustment of a lattice rewrite, clearing element selection and remembered elements for
 * renumbered warps.
 *
 * @param AdjustableOperation    record           The record the rerun was given.
 * @param PuppetModel            rewritten        The model with the lattices rewritten and their children kept in place.
 * @param Collection<DeformerId> renumbered       The warps whose lattice points the rewrite renumbered.
 * @param Int                    unconvertedCount How many direct children could not be kept in place.
 * @param Boolean                approximate      Whether a resample only approximated a warp's old map.
 * @return Boolean True when the adjustment landed.
 */
fun EditorSession.amendLatticeRewrite(
	record: AdjustableOperation,
	rewritten: PuppetModel,
	renumbered: Collection<DeformerId>,
	unconvertedCount: Int,
	approximate: Boolean,
): Boolean {
	val before = model.value
	val owners = renumbered.mapTo(HashSet()) { deformerId -> ElementOwner.Deformer(deformerId) }

	if (!amendLastCommit(record, rewritten, MeshSelectionOps.clearElementsOf(meshSelection.value, owners))) {
		return false
	}

	if (model.value !== before) {
		elementMemory.forget(owners)
	}

	reportLatticeRewrite(unconvertedCount, approximate)

	return true
}

/**
 * Emits a near-cursor notice if a lattice rewrite approximated a warp's map or moved children.
 *
 * @param Int     unconvertedCount How many children could not be kept in place.
 * @param Boolean approximate      Whether a resample only approximated a warp's old map.
 */
fun EditorSession.reportLatticeRewrite(unconvertedCount: Int, approximate: Boolean) {
	when {
		approximate && unconvertedCount > 0 -> {
			emitNotice("notice.lattice.resampledChildrenMoved", NoticePlacement.NearCursor, listOf(unconvertedCount.toString()))
		}

		approximate -> {
			emitNotice("notice.lattice.resampled", NoticePlacement.NearCursor)
		}

		else -> {
			reportLatticeChildrenMoved(unconvertedCount)
		}
	}
}

/**
 * Emits a near-cursor notice naming how many children a lattice reshape could not keep in place.
 *
 * @param Int unconvertedCount How many children could not be kept in place.
 */
fun EditorSession.reportLatticeChildrenMoved(unconvertedCount: Int) {
	if (unconvertedCount <= 0) {
		return
	}

	emitNotice("notice.edit.latticeChildrenMoved", NoticePlacement.NearCursor, listOf(unconvertedCount.toString()))
}