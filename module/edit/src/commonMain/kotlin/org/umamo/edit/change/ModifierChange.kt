package org.umamo.edit.change

import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.ModifierUse

/** Changes to an object's modifier list. */
sealed interface ModifierChange : Change {
	/** The object whose list changed. */
	val owner: ModifierOwner

	/** The affected modifier. */
	val modifierId: ModifierId

	/**
	 * Adds a modifier to the end of an object's list.
	 *
	 * @property ModifierOwner owner      The owning object.
	 * @property ModifierId    modifierId The added modifier.
	 */
	data class Add(override val owner: ModifierOwner, override val modifierId: ModifierId) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.add"
	}

	/**
	 * Removes a modifier.
	 *
	 * @property ModifierOwner owner      The owning object.
	 * @property ModifierId    modifierId The removed modifier.
	 */
	data class Remove(override val owner: ModifierOwner, override val modifierId: ModifierId) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.remove"
	}

	/**
	 * Renames a modifier.
	 *
	 * @property ModifierOwner owner      The owning object.
	 * @property ModifierId    modifierId The modifier.
	 * @property String        to         The new name.
	 */
	data class Rename(override val owner: ModifierOwner, override val modifierId: ModifierId, val to: String) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.rename"
	}

	/**
	 * Moves a modifier within its list.
	 *
	 * @property ModifierOwner owner      The owning object.
	 * @property ModifierId    modifierId The modifier.
	 * @property Int           toIndex    Zero-based target index after the move.
	 */
	data class Move(override val owner: ModifierOwner, override val modifierId: ModifierId, val toIndex: Int) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.move"
	}

	/**
	 * Enables or disables a modifier for the viewport or for export.
	 *
	 * @property ModifierOwner owner      The owning object.
	 * @property ModifierId    modifierId The modifier.
	 * @property ModifierUse   use        The target use (viewport or export).
	 * @property Boolean       isOn       Whether the modifier is enabled after the change.
	 */
	data class Switch(override val owner: ModifierOwner, override val modifierId: ModifierId, val use: ModifierUse, val isOn: Boolean) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (use) {
				ModifierUse.Viewport -> "change.modifier.viewport"
				ModifierUse.Export -> "change.modifier.export"
			}
	}

	/**
	 * Changes one of a modifier's settings.
	 *
	 * @property ModifierOwner owner       The owning object.
	 * @property ModifierId    modifierId  The modifier.
	 * @property String        settingName The storage key of the setting.
	 */
	data class SetSetting(override val owner: ModifierOwner, override val modifierId: ModifierId, val settingName: String) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.setting"
	}
}