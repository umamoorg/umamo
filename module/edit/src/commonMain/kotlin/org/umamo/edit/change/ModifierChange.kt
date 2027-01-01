package org.umamo.edit.change

import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.ModifierUse

/** Changes to an object's list of modifiers. */
sealed interface ModifierChange : Change {
	/** The object whose list changed. */
	val owner: ModifierOwner

	/** The modifier the change is about. */
	val modifierId: ModifierId

	/**
	 * Adds a modifier to the end of an object's list.
	 *
	 * @property ModifierOwner owner      The object.
	 * @property ModifierId    modifierId The added modifier.
	 */
	data class Add(override val owner: ModifierOwner, override val modifierId: ModifierId) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.add"
	}

	/**
	 * Removes a modifier.
	 *
	 * @property ModifierOwner owner      The object.
	 * @property ModifierId    modifierId The removed modifier.
	 */
	data class Remove(override val owner: ModifierOwner, override val modifierId: ModifierId) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.remove"
	}

	/**
	 * Renames a modifier.
	 *
	 * @property ModifierOwner owner      The object.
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
	 * @property ModifierOwner owner      The object.
	 * @property ModifierId    modifierId The modifier.
	 * @property Int           toIndex    Its place in the list after the move, from 0.
	 */
	data class Move(override val owner: ModifierOwner, override val modifierId: ModifierId, val toIndex: Int) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.move"
	}

	/**
	 * Switches a modifier on or off for the viewport or for exports.
	 *
	 * @property ModifierOwner owner      The object.
	 * @property ModifierId    modifierId The modifier.
	 * @property ModifierUse   use        What it is switched for.
	 * @property Boolean       isOn       Whether it is on after the change.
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
	 * @property ModifierOwner owner       The object.
	 * @property ModifierId    modifierId  The modifier.
	 * @property String        settingName The name the setting is stored under.
	 */
	data class SetSetting(override val owner: ModifierOwner, override val modifierId: ModifierId, val settingName: String) : ModifierChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.modifier.setting"
	}
}