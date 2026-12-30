package org.umamo.edit.change

import org.umamo.edit.ParameterMoveSubject
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId

/** Changes to a parameter (an animation axis). */
sealed interface ParameterChange : Change {
	/**
	 * Commits a parameter scrub to the live pose.  Continuous drags stream transient preview frames and
	 * commit one [SetValue] on release, so this uses [Undoability.Undoable] directly.
	 *
	 * @property List<ParameterId> ids The parameters whose live value this gesture moved.
	 */
	data class SetValue(val ids: List<ParameterId>) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.value"
	}

	/**
	 * Sets a parameter's range and default, clamping the default and live pose into the new range.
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
	 * Turns a parameter's repeat on or off.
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
	 * Links two adjacent parameters into one 2D pad, or removes that link.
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
	 * Reorders or reparents a parameter row or group in the panel tree without changing parameter order or links.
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
	 * Deletes a parameter group by splicing its children into its parent.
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
	 * Deletes a parameter from the model, panel tree, links, pose, and all keyform grids.
	 *
	 * @property ParameterId id The deleted parameter.
	 */
	data class Delete(val id: ParameterId) : ParameterChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.delete"
	}
}