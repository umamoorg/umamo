package org.umamo.runtime.modifier

import org.umamo.runtime.model.PuppetModel
import kotlin.jvm.JvmInline

/** One modifier on an object, unique within that object's list alone. */
@JvmInline
value class ModifierId(val raw: String)

/**
 * A kind of modifier, namespaced by who provides it: "umamo.subdivide", or a plugin's own id in front.  A document may
 * name a kind that is not registered.
 */
@JvmInline
value class ModifierKindId(val raw: String)

/** What a modified model is for.  Each modifier is switched on or off for each use. */
enum class ModifierUse {
	/** What the editor draws. */
	Viewport,

	/** What a model export writes. */
	Export,
}

/** The stored value of one modifier setting, as plain data that can be kept without knowing the modifier's kind. */
sealed interface ModifierValue {
	/**
	 * A whole or decimal number.
	 *
	 * @property Double value The number.
	 */
	data class Number(val value: Double) : ModifierValue

	/**
	 * A switch.
	 *
	 * @property Boolean value Whether it is on.
	 */
	data class Toggle(val value: Boolean) : ModifierValue

	/**
	 * A text, or the name of a chosen option.
	 *
	 * @property String value The text.
	 */
	data class Text(val value: String) : ModifierValue

	/**
	 * A value of a type this version does not have, which a later version may have written.  A modifier kind reads it as
	 * missing.
	 *
	 * @property String stored The value as the text its file holds.
	 */
	data class Unknown(val stored: String) : ModifierValue
}

/**
 * One modifier in an object's list.  It changes what is shown and exported of every mesh it reaches, never the meshes
 * the rigger edits.
 *
 * It holds plain data and nothing of its kind's, so a modifier of an unregistered kind is kept, copied, and saved like
 * any other.
 *
 * @property ModifierId                 id           The modifier's id within its object.
 * @property ModifierKindId             kindId       What it does.
 * @property String                     name         The display name.
 * @property Boolean                    isInViewport Whether the viewport shows its result.
 * @property Boolean                    isInExport   Whether a model export writes its result.
 * @property Map<String, ModifierValue> settings     The settings by name.  One that is missing has its kind's default.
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
	 * Whether the modifier is switched on for [use].
	 *
	 * @param ModifierUse use What the modified model is for.
	 * @return Boolean True when it applies.
	 */
	fun appliesTo(use: ModifierUse): Boolean =
		when (use) {
			ModifierUse.Viewport -> isInViewport
			ModifierUse.Export -> isInExport
		}
}

/**
 * Every object that has modifiers, with its list: the parts, then the deformers, then the drawables, each in the
 * model's order.
 *
 * @return Map<ModifierOwner, List<ObjectModifier>> The lists, none of them empty.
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