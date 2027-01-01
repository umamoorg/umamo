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
 * Edits to an object's modifiers.  None depends on the modifier's kind, so unregistered kinds
 * can still be renamed, moved, toggled, and removed.
 */

/**
 * Returns this selection target as a [ModifierOwner].
 *
 * @return ModifierOwner The corresponding modifier owner.
 */
fun SelectionTarget.toModifierOwner(): ModifierOwner =
	when (this) {
		is SelectionTarget.Part -> ModifierOwner.Part(id)
		is SelectionTarget.Drawable -> ModifierOwner.Drawable(id)
		is SelectionTarget.Deformer -> ModifierOwner.Deformer(id)
	}

/**
 * Returns this modifier owner as a [SelectionTarget].
 *
 * @return SelectionTarget The corresponding selection target.
 */
fun ModifierOwner.toSelectionTarget(): SelectionTarget =
	when (this) {
		is ModifierOwner.Part -> SelectionTarget.Part(id)
		is ModifierOwner.Drawable -> SelectionTarget.Drawable(id)
		is ModifierOwner.Deformer -> SelectionTarget.Deformer(id)
	}

/**
 * Returns the modifiers on [owner], in application order.
 *
 * @param ModifierOwner owner The owning object.
 * @return List<ObjectModifier>? The modifier list, or null when the model does not contain [owner].
 */
fun PuppetModel.modifiersOf(owner: ModifierOwner): List<ObjectModifier>? =
	when (owner) {
		is ModifierOwner.Part -> partById[owner.id]?.modifiers
		is ModifierOwner.Drawable -> drawables.firstOrNull { drawable -> drawable.id == owner.id }?.modifiers
		is ModifierOwner.Deformer -> deformerById[owner.id]?.modifiers
	}

/**
 * Returns a copy of this model with the modifiers of [owner] rewritten.
 *
 * @param ModifierOwner owner   The owning object.
 * @param Function      rewrite Maps the current modifier list to the new one.
 * @return PuppetModel The updated model, or [this] when unchanged or [owner] is absent.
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
 * Returns a copy of this deformer with [modifiers].
 *
 * @param List<ObjectModifier> modifiers The modifiers.
 * @return Deformer The updated deformer.
 */
private fun Deformer.holding(modifiers: List<ObjectModifier>): Deformer =
	when (this) {
		is Deformer.Warp -> copy(modifiers = modifiers)
		is Deformer.Rotation -> copy(modifiers = modifiers)
	}

/**
 * Returns a copy of this model with the modifier identified by [modifierId] rewritten.
 *
 * @param ModifierOwner owner      The owning object.
 * @param ModifierId    modifierId The modifier id.
 * @param Function      rewrite    Maps the current modifier to the new one.
 * @return PuppetModel The updated model, or [this] when unchanged or the modifier is absent.
 */
private fun PuppetModel.withModifier(owner: ModifierOwner, modifierId: ModifierId, rewrite: (ObjectModifier) -> ObjectModifier): PuppetModel =
	withModifiers(owner) { modifiers -> modifiers.map { modifier -> if (modifier.id == modifierId) rewrite(modifier) else modifier } }

/**
 * Creates a new modifier with an id and name unique within this list.
 *
 * @param ModifierKindId kindId The modifier's kind.
 * @param String         name   The base name.
 * @return ObjectModifier The new modifier, enabled for all uses with default settings.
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
 * Returns the active modifier on [owner] or the first if none are active.
 *
 * @param ModifierOwner owner The owning object.
 * @return ObjectModifier? The active modifier, or null when [owner] has none.
 */
fun EditorSession.activeModifierOf(owner: ModifierOwner): ObjectModifier? {
	val modifiers = model.value.modifiersOf(owner).orEmpty()
	val rememberedId = activeModifiers.value[owner]

	return modifiers.firstOrNull { modifier -> modifier.id == rememberedId } ?: modifiers.firstOrNull()
}

/**
 * Appends a modifier to [owner] as one undo step and makes it active.
 *
 * @param ModifierOwner  owner  The owning object.
 * @param ModifierKindId kindId The modifier kind.
 * @param String         name   The base name, suffixed if another modifier on [owner] already uses it.
 * @return ModifierId? The new modifier id, or null when the model does not contain [owner].
 */
fun EditorSession.addModifier(owner: ModifierOwner, kindId: ModifierKindId, name: String): ModifierId? {
	val added = model.value.modifiersOf(owner)?.newModifier(kindId, name) ?: return null

	mutate(ModifierChange.Add(owner, added.id)) { model -> model.withModifiers(owner) { modifiers -> modifiers + added } }
	setActiveModifier(owner, added.id)

	return added.id
}

/**
 * Removes a modifier as one undo step.  If it was active, selects the modifier that shifts into
 * its index, or the last remaining one.
 *
 * @param ModifierOwner owner      The owning object.
 * @param ModifierId    modifierId The modifier id.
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
 * Renames a modifier as one undo step.  Trims surrounding whitespace, permits duplicates, and ignores blank names.
 *
 * @param ModifierOwner owner      The owning object.
 * @param ModifierId    modifierId The modifier id.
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
 * Moves a modifier to a new index within its list as one undo step.
 *
 * @param ModifierOwner owner      The owning object.
 * @param ModifierId    modifierId The modifier id.
 * @param Int           toIndex    Zero-based target index; out-of-range values clamp to the nearest end.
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
 * Enables or disables a modifier for the viewport or for export as one undo step.
 *
 * @param ModifierOwner owner      The owning object.
 * @param ModifierId    modifierId The modifier id.
 * @param ModifierUse   use        The target use (viewport or export).
 * @param Boolean       isOn       Whether the modifier is enabled.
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
 * Sets a modifier setting value as one undo step.
 *
 * @param ModifierOwner owner       The owning object.
 * @param ModifierId    modifierId  The modifier id.
 * @param String        settingName The storage key of the setting.
 * @param ModifierValue value       The value.
 */
fun EditorSession.setModifierSetting(owner: ModifierOwner, modifierId: ModifierId, settingName: String, value: ModifierValue) {
	mutate(ModifierChange.SetSetting(owner, modifierId, settingName)) { model ->
		model.withModifier(owner, modifierId) { modifier -> modifier.copy(settings = modifier.settings + (settingName to value)) }
	}
}