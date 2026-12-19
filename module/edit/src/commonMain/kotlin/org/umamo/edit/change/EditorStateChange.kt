package org.umamo.edit.change

import org.umamo.edit.EditorMode
import org.umamo.edit.MeshSelectMode

/**
 * Changes to ephemeral editor state — selection and mode — which ride alongside the document model in
 * a history snapshot rather than inside [org.umamo.runtime.model.PuppetModel].  Selection gestures are
 * full undo steps (the user's chosen Blender-faithful granularity); a mode toggle is transient.
 */
sealed interface EditorStateChange : Change {
	/** A selection gesture (click, deselect, range).  Its own undo step so a misclick is recoverable. */
	object SelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.selection"
	}

	/**
	 * A parameter-target gesture (clicking a parameter row).  Its own undo step, like the object and mesh
	 * selection gestures, so undoing back across a keyform edit restores the parameter it was made on.
	 */
	object ParameterSelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.select"
	}

	/**
	 * An Edit-mode element-selection gesture (click, box, deselect).  Its own undo step, like its
	 * object-mode counterpart [SelectionChanged], so a misclick that loses a selection is recoverable.
	 */
	object MeshSelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.select"
	}

	/**
	 * The keyform sheet's key selection changed (a click, a shift-click, a marquee, or a clear).
	 *
	 * @see MeshSelectionChanged for the same granularity in Edit mode.
	 */
	object KeySelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.select"
	}

	/**
	 * An Edit-mode select-mode switch (vertex / edge / face).  Its own undo step, so undoing back across
	 * the switch restores both the prior mode and the selection it converted - the flush-down / derive-up
	 * conversion is lossy by design (Blender-faithful), so only the snapshot can bring the set back.
	 *
	 * @property MeshSelectMode selectMode The new select mode.
	 */
	data class MeshSelectModeChanged(val selectMode: MeshSelectMode) : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.selectMode"
	}

	/**
	 * An Object/Edit mode toggle.  Its own undo step (like a selection gesture), so undoing back across a
	 * mode change restores the prior mode together with the vertex selection it seeded - the editor never
	 * ends up in Edit mode showing a state that was captured in Object mode.
	 *
	 * @property EditorMode mode The new mode.
	 */
	data class ModeChanged(val mode: EditorMode) : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mode"
	}

	/**
	 * Every unkeyed edit held at the pose discarded at once - the channel values and the Pose-mode lattices and
	 * pivots - with the pose and the model untouched.  Its own undo step, so undoing it brings the edits back.
	 */
	object PoseEditsCleared : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.pose.clearEdits"
	}
}