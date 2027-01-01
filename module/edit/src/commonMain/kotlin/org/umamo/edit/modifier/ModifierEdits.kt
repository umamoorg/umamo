package org.umamo.edit.modifier

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ModifierChange
import org.umamo.edit.structure.firstFreeSuffixed
import org.umamo.edit.structure.firstFreeSuffixedId
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.ModifierUse
import org.umamo.runtime.modifier.ModifierValue
import org.umamo.runtime.modifier.ObjectModifier

/*
 * Edits to an object's modifiers.  None of them needs the modifier's kind, so a modifier of a kind that is not
 * registered can be renamed, moved, switched off, and removed like any other.
 */

/**
 * This selection target as the object that holds modifiers.
 *
 * @return ModifierOwner The object.
 */
fun SelectionTarget.toModifierOwner(): ModifierOwner =
	when (this) {
		is SelectionTarget.Part -> ModifierOwner.Part(id)
		is SelectionTarget.Drawable -> ModifierOwner.Drawable(id)
		is SelectionTarget.Deformer -> ModifierOwner.Deformer(id)
	}

/**
 * This object as a selection target.
 *
 * @return SelectionTarget The target.
 */
fun ModifierOwner.toSelectionTarget(): SelectionTarget =
	when (this) {
		is ModifierOwner.Part -> SelectionTarget.Part(id)
		is ModifierOwner.Drawable -> SelectionTarget.Drawable(id)
		is ModifierOwner.Deformer -> SelectionTarget.Deformer(id)
	}

/**
 * The modifiers of an object, in the order they apply.
 *
 * @param ModifierOwner owner The object.
 * @return List<ObjectModifier>? The modifiers, or null when the model does not have the object.
 */
fun PuppetModel.modifiersOf(owner: ModifierOwner): List<ObjectModifier>? =
	when (owner) {
		is ModifierOwner.Part -> partById[owner.id]?.modifiers
		is ModifierOwner.Drawable -> drawables.firstOrNull { drawable -> drawable.id == owner.id }?.modifiers
		is ModifierOwner.Deformer -> deformerById[owner.id]?.modifiers
	}

/**
 * This model with an object's modifiers rewritten.
 *
 * @param ModifierOwner owner   The object.
 * @param Function      rewrite Returns the new list from the current one.
 * @return PuppetModel The model, or [this] when the list comes out the same or the model does not have the object.
 */
internal fun PuppetModel.withModifiers(owner: ModifierOwner, rewrite: (List<ObjectModifier>) -> List<ObjectModifier>): PuppetModel {
	val current = modifiersOf(owner) ?: return this
	val modifiers = rewrite(current)

	if (modifiers == current) {
		return this
	}

	return when (owner) {
		is ModifierOwner.Part -> copy(parts = parts.map { part -> if (part.id == owner.id) part.copy(modifiers = modifiers) else part })
		is ModifierOwner.Drawable -> copy(drawables = drawables.map { drawable -> if (drawable.id == owner.id) drawable.copy(modifiers = modifiers) else drawable })
		is ModifierOwner.Deformer -> copy(deformers = deformers.map { deformer -> if (deformer.id == owner.id) deformer.holding(modifiers) else deformer })
	}
}

/**
 * This deformer with the given modifiers.
 *
 * @param List<ObjectModifier> modifiers The modifiers.
 * @return Deformer The deformer.
 */
private fun Deformer.holding(modifiers: List<ObjectModifier>): Deformer =
	when (this) {
		is Deformer.Warp -> copy(modifiers = modifiers)
		is Deformer.Rotation -> copy(modifiers = modifiers)
	}

/**
 * This model with one modifier rewritten.
 *
 * @param ModifierOwner owner      The object that holds it.
 * @param ModifierId    modifierId The modifier.
 * @param Function      rewrite    Returns the new modifier from the current one.
 * @return PuppetModel The model, or [this] when nothing changes or the modifier is not there.
 */
private fun PuppetModel.withModifier(owner: ModifierOwner, modifierId: ModifierId, rewrite: (ObjectModifier) -> ObjectModifier): PuppetModel =
	withModifiers(owner) { modifiers -> modifiers.map { modifier -> if (modifier.id == modifierId) rewrite(modifier) else modifier } }

/**
 * A new modifier whose id and name no other modifier in a list has.
 *
 * @param ModifierKindId kindId The modifier's kind.
 * @param String         name   The name to start from.
 * @return ObjectModifier The modifier, switched on for every use and with every setting at its default.
 */
private fun List<ObjectModifier>.newModifier(kindId: ModifierKindId, name: String): ObjectModifier {
	val baseId = kindId.raw.substringAfterLast('.')
	val isIdTaken = { candidate: String -> any { modifier -> modifier.id.raw == candidate } }
	val isNameTaken = { candidate: String -> any { modifier -> modifier.name == candidate } }

	return ObjectModifier(
		id = ModifierId(if (isIdTaken(baseId)) firstFreeSuffixedId(baseId, isIdTaken) else baseId),
		kindId = kindId,
		name = if (isNameTaken(name)) firstFreeSuffixed(name, isNameTaken) else name,
	)
}

/**
 * The object's active modifier: the one last made active while the object still has it, else the first.
 *
 * @param ModifierOwner owner The object.
 * @return ObjectModifier? The active modifier, or null for an object with none.
 */
fun EditorSession.activeModifierOf(owner: ModifierOwner): ObjectModifier? {
	val modifiers = model.value.modifiersOf(owner).orEmpty()
	val rememberedId = activeModifiers.value[owner]

	return modifiers.firstOrNull { modifier -> modifier.id == rememberedId } ?: modifiers.firstOrNull()
}

/**
 * Adds a modifier to the end of an object's list as one undo step, and makes it the active one.
 *
 * @param ModifierOwner  owner  The object.
 * @param ModifierKindId kindId The kind of modifier.
 * @param String         name   The name, numbered when another modifier of the object has it.
 * @return ModifierId? The new modifier, or null when the document does not have the object.
 */
fun EditorSession.addModifier(owner: ModifierOwner, kindId: ModifierKindId, name: String): ModifierId? {
	val added = model.value.modifiersOf(owner)?.newModifier(kindId, name) ?: return null

	mutate(ModifierChange.Add(owner, added.id)) { model -> model.withModifiers(owner) { modifiers -> modifiers + added } }
	setActiveModifier(owner, added.id)

	return added.id
}

/**
 * Removes a modifier as one undo step.  When it was the active one, the modifier that takes its place becomes active, or
 * the last one left.
 *
 * @param ModifierOwner owner      The object that holds it.
 * @param ModifierId    modifierId The modifier.
 */
fun EditorSession.removeModifier(owner: ModifierOwner, modifierId: ModifierId) {
	val modifiers = model.value.modifiersOf(owner).orEmpty()
	val index = modifiers.indexOfFirst { modifier -> modifier.id == modifierId }

	if (index < 0) {
		return
	}

	val left = modifiers.filterNot { modifier -> modifier.id == modifierId }
	val nextActive = if (activeModifierOf(owner)?.id == modifierId) left.getOrNull(index) ?: left.lastOrNull() else null

	mutate(ModifierChange.Remove(owner, modifierId)) { model -> model.withModifiers(owner) { left } }
	nextActive?.let { modifier -> setActiveModifier(owner, modifier.id) }
}

/**
 * Renames a modifier as one undo step.  The name is kept as typed, also when another modifier has it, and a blank one
 * changes nothing.
 *
 * @param ModifierOwner owner      The object that holds it.
 * @param ModifierId    modifierId The modifier.
 * @param String        newName    The new name.
 */
fun EditorSession.renameModifier(owner: ModifierOwner, modifierId: ModifierId, newName: String) {
	val trimmed = newName.trim()

	if (trimmed.isEmpty()) {
		return
	}

	mutate(ModifierChange.Rename(owner, modifierId, trimmed)) { model -> model.withModifier(owner, modifierId) { modifier -> modifier.copy(name = trimmed) } }
}

/**
 * Moves a modifier to another place in its list as one undo step.
 *
 * @param ModifierOwner owner      The object that holds it.
 * @param ModifierId    modifierId The modifier.
 * @param Int           toIndex    Its place after the move, from 0.  One past either end means that end.
 */
fun EditorSession.moveModifier(owner: ModifierOwner, modifierId: ModifierId, toIndex: Int) {
	val modifiers = model.value.modifiersOf(owner).orEmpty()
	val moved = modifiers.firstOrNull { modifier -> modifier.id == modifierId } ?: return
	val landingIndex = toIndex.coerceIn(modifiers.indices)

	mutate(ModifierChange.Move(owner, modifierId, landingIndex)) { model ->
		model.withModifiers(owner) { current -> (current - moved).toMutableList().apply { add(landingIndex, moved) } }
	}
}

/**
 * Switches a modifier on or off for the viewport or for exports, as one undo step.
 *
 * @param ModifierOwner owner      The object that holds it.
 * @param ModifierId    modifierId The modifier.
 * @param ModifierUse   use        What to switch it for.
 * @param Boolean       isOn       Whether it is on.
 */
fun EditorSession.setModifierSwitch(owner: ModifierOwner, modifierId: ModifierId, use: ModifierUse, isOn: Boolean) {
	mutate(ModifierChange.Switch(owner, modifierId, use, isOn)) { model ->
		model.withModifier(owner, modifierId) { modifier ->
			when (use) {
				ModifierUse.Viewport -> modifier.copy(isInViewport = isOn)
				ModifierUse.Export -> modifier.copy(isInExport = isOn)
			}
		}
	}
}

/**
 * Stores a value for one of a modifier's settings, as one undo step.
 *
 * @param ModifierOwner owner       The object that holds it.
 * @param ModifierId    modifierId  The modifier.
 * @param String        settingName The name the setting is stored under.
 * @param ModifierValue value       The value.
 */
fun EditorSession.setModifierSetting(owner: ModifierOwner, modifierId: ModifierId, settingName: String, value: ModifierValue) {
	mutate(ModifierChange.SetSetting(owner, modifierId, settingName)) { model ->
		model.withModifier(owner, modifierId) { modifier -> modifier.copy(settings = modifier.settings + (settingName to value)) }
	}
}