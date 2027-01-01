package org.umamo.runtime.modifier

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.PuppetModel
import kotlin.jvm.JvmInline

/** Identifier for a modifier, unique within its owning object's modifier stack. */
@JvmInline
value class ModifierId(val raw: String)

/**
 * Namespaced identifier for a modifier kind (for example, `"umamo.subdivide"` or a plugin's own prefix).  A document
 * may reference a kind that is not currently registered.
 */
@JvmInline
value class ModifierKindId(val raw: String)

/** Target context for modifier evaluation.  Each modifier is enabled independently per context. */
enum class ModifierUse {
	/** Evaluation for editor viewport rendering. */
	Viewport,

	/** Evaluation for model export. */
	Export,
}

/** Stored value for a modifier setting, represented as plain data independent of any registered [ModifierKind]. */
sealed interface ModifierValue {
	/**
	 * A numeric value.
	 *
	 * @property Double value The numeric value.
	 */
	data class Number(val value: Double) : ModifierValue

	/**
	 * A boolean value.
	 *
	 * @property Boolean value The boolean value.
	 */
	data class Toggle(val value: Boolean) : ModifierValue

	/**
	 * A string value or option identifier.
	 *
	 * @property String value The string value.
	 */
	data class Text(val value: String) : ModifierValue

	/**
	 * A value whose type is not recognized by this version, such as one written by a newer version.
	 * Modifier kinds treat it as missing.
	 *
	 * @property String stored The raw serialized text from the file.
	 */
	data class Unknown(val stored: String) : ModifierValue
}

/**
 * Entry in an object's modifier stack.  Modifiers transform the evaluated mesh for viewport display and export without
 * mutating the authored mesh.
 *
 * Modifiers store plain data only, so instances referencing an unregistered kind are preserved, copied, and serialized
 * normally.
 *
 * @property ModifierId                 id           Identifier unique within the owning object's modifier stack.
 * @property ModifierKindId             kindId       Identifier of the modifier kind to apply.
 * @property String                     name         Display name.
 * @property Boolean                    isInViewport Whether the modifier runs during viewport evaluation.
 * @property Boolean                    isInExport   Whether the modifier runs during export evaluation.
 * @property Map<String, ModifierValue> settings     Stored settings keyed by name.  Omitted keys fall back to the
 *                                                   kind's defaults.
 */
data class ObjectModifier(
	val id: ModifierId,
	val kindId: ModifierKindId,
	val name: String,
	val isInViewport: Boolean = true,
	val isInExport: Boolean = true,
	val settings: Map<String, ModifierValue> = emptyMap(),
) {
	/**
	 * Returns whether this modifier is enabled for [use].
	 *
	 * @param ModifierUse use The target evaluation context.
	 * @return Boolean True when the modifier applies to [use].
	 */
	fun appliesTo(use: ModifierUse): Boolean =
		when (use) {
			ModifierUse.Viewport -> isInViewport
			ModifierUse.Export -> isInExport
		}
}

/**
 * Returns a copy of this deformer with its modifiers replaced.
 *
 * @param List<ObjectModifier> modifiers The new modifiers, in application order.
 * @return Deformer The updated deformer.
 */
fun Deformer.withModifiers(modifiers: List<ObjectModifier>): Deformer =
	when (this) {
		is Deformer.Warp -> copy(modifiers = modifiers)
		is Deformer.Rotation -> copy(modifiers = modifiers)
	}

/**
 * Returns non-empty modifier stacks keyed by owner, ordered parts, then deformers, then drawables, each in model order.
 *
 * @return Map<ModifierOwner, List<ObjectModifier>> Non-empty modifier lists by owner.
 */
fun PuppetModel.modifiersByOwner(): Map<ModifierOwner, List<ObjectModifier>> =
	buildMap {
		for (part in parts) {
			if (part.modifiers.isNotEmpty()) {
				put(ModifierOwner.Part(part.id), part.modifiers)
			}
		}

		for (deformer in deformers) {
			if (deformer.modifiers.isNotEmpty()) {
				put(ModifierOwner.Deformer(deformer.id), deformer.modifiers)
			}
		}

		for (drawable in drawables) {
			if (drawable.modifiers.isNotEmpty()) {
				put(ModifierOwner.Drawable(drawable.id), drawable.modifiers)
			}
		}
	}