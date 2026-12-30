package org.umamo.ui.workspace.spaces.parameters

import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.model.LiveParamsHandle

/**
 * Writes pose previews and commits for the Parameters panel.
 *
 * Pose writes are locked while in Edit mode, which pins the rig to its neutral pose; [locked] is
 * captured at construction so callbacks cannot observe a stale mode change.  Document edits (range,
 * link, rename, create, delete) do not pass through this writer.
 *
 * @param LiveParamsHandle? liveParams       The pose seam, or null with no posable document.
 * @param Boolean           locked           Whether pose writes are refused.
 * @param Function          recordLocalValue Called with each previewed (id, value) ahead of the seam.
 */
internal class ParameterPoseWriter(
	private val liveParams: LiveParamsHandle?,
	private val locked: Boolean,
	private val recordLocalValue: (ParameterId, Float) -> Unit = { _, _ -> },
) {
	/**
	 * Records a preview value locally and streams it to the renderer without creating an undo step.
	 *
	 * @param ParameterId id       The parameter to move.
	 * @param Float       newValue The value to show.
	 */
	fun preview(id: ParameterId, newValue: Float) {
		if (locked) {
			return
		}

		recordLocalValue(id, newValue)
		liveParams?.preview(id, newValue)
	}

	/**
	 * Commits the current values of [ids] as one undo step, ending a scrub gesture.
	 *
	 * @param Set<ParameterId> ids The parameters the gesture moved.
	 */
	fun commitGesture(ids: Set<ParameterId>) {
		if (locked) {
			return
		}

		liveParams?.commit(ids)
	}

	/**
	 * A discrete value edit (a typed field, a reset): previews it, then commits it as one step.
	 *
	 * @param ParameterId id       The parameter to set.
	 * @param Float       newValue The value to set it to.
	 */
	fun commitValue(id: ParameterId, newValue: Float) {
		preview(id, newValue)
		commitGesture(setOf(id))
	}

	/**
	 * Returns every parameter to its default in one undo step: a preview of each default, then one commit
	 * over all of them.
	 *
	 * @param List<Parameter> parameters The document's parameters.
	 */
	fun resetAll(parameters: List<Parameter>) {
		parameters.forEach { parameter -> preview(parameter.id, parameter.default) }
		commitGesture(parameters.map { parameter -> parameter.id }.toSet())
	}
}

/**
 * Updates [values] to match [pose], writing only changed entries and dropping absent keys.
 *
 * @param MutableMap<ParameterId, Float> values The displayed values, updated in place.
 * @param Map<ParameterId, Float>        pose   The pose to follow.
 */
internal fun followPose(values: MutableMap<ParameterId, Float>, pose: Map<ParameterId, Float>) {
	values.keys.retainAll(pose.keys)
	pose.forEach { (id, value) ->
		if (values[id] != value) {
			values[id] = value
		}
	}
}