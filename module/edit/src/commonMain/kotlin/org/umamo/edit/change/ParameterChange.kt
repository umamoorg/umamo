package org.umamo.edit.change

import org.umamo.edit.ParameterMoveSubject
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId

/** Changes to a parameter (an animation axis). */
sealed interface ParameterChange : Change {
	/**
	 * Commits a parameter scrub: the live value (pose) of one or more parameters reached a new resting
	 * position.  The pose is ephemeral editor state (not document content), snapshotted so the scrub is
	 * undoable.  Coalescing is realized upstream, at the gesture boundary: a continuous slider / 2D-pad
	 * drag streams transient preview frames straight to the renderer and commits exactly one [SetValue]
	 * on release, so a whole drag is a single undo step while two separate drags are two.  Hence this is a
	 * plain [Undoability.Undoable] step (one per commit), not a history-side merge.
	 *
	 * @property List<ParameterId> ids The parameters whose live value this gesture moved.
	 */
	data class SetValue(val ids: List<ParameterId>) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.value"
	}

	/**
	 * Sets a parameter's range (minimum / maximum) and default.  Document content - it changes the model
	 * and marks the document dirty.  The default is clamped within the range, and the live pose value is
	 * brought back into the new range as part of the same undo step.
	 *
	 * @property ParameterId id      The parameter whose range changed.
	 * @property Float       min     The new minimum (normalized so it does not exceed [max]).
	 * @property Float       default The new default, clamped within [min]..[max].
	 * @property Float       max     The new maximum.
	 */
	data class SetRange(val id: ParameterId, val min: Float, val default: Float, val max: Float) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.range"
	}

	/**
	 * Turns a parameter's repeat on or off.  Document content - it changes the model and marks the document
	 * dirty.  The live pose is untouched: a value inside the range is valid on either kind of axis.
	 *
	 * @property ParameterId id     The parameter whose repeat changed.
	 * @property Boolean     repeat Whether the axis now wraps past its limits.
	 */
	data class SetRepeat(val id: ParameterId, val repeat: Boolean) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.repeat"
	}

	/**
	 * Sets a parameter's note field.
	 *
	 * @property ParameterId id   The parameter whose note changed.
	 * @property String      note The new note, empty for none.
	 */
	data class SetNote(val id: ParameterId, val note: String) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.note"
	}

	/**
	 * Links two adjacent parameters into one 2D pad, or removes that link.  Document content - it
	 * changes the model and marks the document dirty.  The live pose is untouched: both parameters
	 * keep their values, only the panel presentation folds into (or splits out of) a pad.
	 *
	 * @property ParameterId horizontal The X-axis (upper) parameter.
	 * @property ParameterId vertical   The Y-axis parameter (the next parameter below in panel order).
	 * @property Boolean     linked     True to create the link, false to remove it.
	 */
	data class SetLink(val horizontal: ParameterId, val vertical: ParameterId, val linked: Boolean) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (linked) "change.parameter.link" else "change.parameter.unlink"
	}

	/**
	 * Reorders a parameter row in the panel's group tree, or moves it into or out of a group.  Layout only
	 * - the flat parameters list and the links are untouched.  The subject is one or two adjacent parameter
	 * leaves (a slider or a linked pad) or a whole group.
	 *
	 * @property ParameterMoveSubject subject         The leaves or group being moved.
	 * @property ParameterGroupId?    toParentGroupId The destination group, or null for the root level.
	 */
	data class MoveNode(val subject: ParameterMoveSubject, val toParentGroupId: ParameterGroupId?) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.move"
	}

	/**
	 * Creates a new empty parameter group.
	 *
	 * @property ParameterGroupId id The minted id of the new group.
	 */
	data class CreateGroup(val id: ParameterGroupId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.groupAdd"
	}

	/**
	 * Deletes a parameter group by unwrapping it - its child parameters splice into the parent in place,
	 * so no parameter is lost.
	 *
	 * @property ParameterGroupId id The dissolved group.
	 */
	data class DeleteGroup(val id: ParameterGroupId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.groupDelete"
	}

	/**
	 * Renames a parameter group.
	 *
	 * @property ParameterGroupId id The renamed group.
	 * @property String           to The new display name.
	 */
	data class RenameGroup(val id: ParameterGroupId, val to: String) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.groupRename"
	}

	/**
	 * Creates a new animatable parameter (a fresh axis).
	 *
	 * @property ParameterId id The minted id of the new parameter.
	 */
	data class Create(val id: ParameterId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.create"
	}

	/**
	 * Gives bones an angle parameter each: a new parameter per bone, with the bone's angle keyed across its range.
	 *
	 * @property List<ParameterId> ids     The minted ids of the new parameters, in [boneIds] order.
	 * @property List<DeformerId>  boneIds The bones keyed on them.
	 */
	data class CreateBoneAngles(val ids: List<ParameterId>, val boneIds: List<DeformerId>) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.createBoneAngle"
	}

	/**
	 * Renames a parameter (its display name; the id is format-level and stays fixed).
	 *
	 * @property ParameterId id The renamed parameter.
	 * @property String      to The new display name.
	 */
	data class Rename(val id: ParameterId, val to: String) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.rename"
	}

	/**
	 * Deletes a parameter everywhere - the axis list, the panel tree, any link, the pose, and every
	 * object's keyform grid (that axis collapses to the parameter's default slice).
	 *
	 * @property ParameterId id The deleted parameter.
	 */
	data class Delete(val id: ParameterId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.delete"
	}
}