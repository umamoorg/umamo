package org.umamo.edit.mesh

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.change.DeformerChange
import org.umamo.runtime.model.PuppetModel

/*
 * The commit side of editing a bone's rest in Edit mode.  The edit itself - landing the head and the tail through the
 * bone's parent and keeping what is under the bone in place - needs the evaluator, which :edit cannot see, so the
 * caller computes the edited model and this records it.
 */

/**
 * Commits an edit of one or more bones' rest as one undo step and notifies if any direct children could not be kept
 * in place.
 *
 * @param DeformerChange.ReshapeBone change           The edit descriptor.
 * @param PuppetModel                edited           The model with the bones' rests edited and their children kept in place.
 * @param Int                        unconvertedCount How many direct children the edit could not keep in place.
 */
fun EditorSession.commitBoneRest(change: DeformerChange.ReshapeBone, edited: PuppetModel, unconvertedCount: Int) {
	val before = model.value

	// The move that pulls a just-extruded bone's tail out finishes that extrude, and lands on its step.
	if (!landAwaitedMove(edited)) {
		mutate(change) { edited }
	}

	if (model.value !== before) {
		reportBoneChildrenMoved(unconvertedCount)
	}
}

/**
 * Emits a near-cursor notice when [unconvertedCount] is positive, reporting how many children kept their local
 * coordinates because their parent bone had zero rest scale.
 *
 * @param Int unconvertedCount How many children could not be kept in place.
 */
fun EditorSession.reportBoneChildrenMoved(unconvertedCount: Int) {
	if (unconvertedCount <= 0) {
		return
	}

	emitNotice("notice.edit.boneChildrenMoved", NoticePlacement.NearCursor, listOf(unconvertedCount.toString()))
}