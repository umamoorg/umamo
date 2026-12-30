package org.umamo.edit.change

import org.umamo.edit.EditorMode
import org.umamo.edit.MeshSelectMode

/**
 * Changes to ephemeral editor state (selection and mode) stored in history snapshots alongside
 * [org.umamo.runtime.model.PuppetModel].
 */
sealed interface EditorStateChange : Change {
	/** An object selection gesture. */
	object SelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.selection"
	}

	/** A parameter selection gesture. */
	object ParameterSelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.parameter.select"
	}

	/** An Edit-mode element selection gesture. */
	object MeshSelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.select"
	}

	/** A keyform sheet key selection change. */
	object KeySelectionChanged : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.select"
	}

	/**
	 * An Edit-mode select-mode switch (vertex, edge, or face).
	 * Undoable so the snapshot restores the selection lost during lossy conversion.
	 *
	 * @property MeshSelectMode selectMode The new select mode.
	 */
	data class MeshSelectModeChanged(val selectMode: MeshSelectMode) : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mesh.selectMode"
	}

	/**
	 * A mode switch (Object, Edit, or Pose), recorded with the selection it seeded.
	 *
	 * @property EditorMode mode The new mode.
	 */
	data class ModeChanged(val mode: EditorMode) : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.mode"
	}

	/** Discards all unkeyed edits held at the current pose. */
	object PoseEditsCleared : EditorStateChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.pose.clearEdits"
	}
}