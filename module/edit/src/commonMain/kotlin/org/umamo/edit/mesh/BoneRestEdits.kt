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
 * Commits an edit of one or more bones' rest as ONE undo step, and reports what under them it could not keep in
 * place: the edit stands, Ctrl+Z undoes it, and the notice says how many children's art moved.  An edit that changed
 * nothing records nothing and reports nothing.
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
 * Tells the rigger, near the cursor, how many children an edit of a bone's rest could not keep in place - a child
 * under a bone whose scale at rest is nothing has no place to be kept at, so it keeps its numbers and its art moves.
 * Says nothing for none.
 *
 * @param Int unconvertedCount How many children could not be kept in place.
 */
fun EditorSession.reportBoneChildrenMoved(unconvertedCount: Int) {
	if (unconvertedCount <= 0) {
		return
	}

	emitNotice("notice.edit.boneChildrenMoved", NoticePlacement.NearCursor, listOf(unconvertedCount.toString()))
}