package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry

/**
 * A kind of modifier, registered in a [ModifierKindRegistry].  It works on one mesh at a time, whichever object holds
 * the modifier.
 *
 * @property ModifierKindId           id       The namespaced id that modifiers name it by.
 * @property Set<ModifierOwnerKind>   owners   The kinds of object it can be added to.
 * @property List<ModifierSetting<*>> settings The settings it reads, in the order they are shown.
 * @property Function                 modify   The modifier's work on one mesh.  It gives the same result for the same
 *                                             input, and may run on any thread.
 */
class ModifierKind(
	val id: ModifierKindId,
	val owners: Set<ModifierOwnerKind>,
	val settings: List<ModifierSetting<*>> = emptyList(),
	val modify: (ModifierInput) -> ModifierResult,
)

/** The kinds of object that can hold a modifier. */
enum class ModifierOwnerKind {
	Part,
	Drawable,
	Warp,
	Bone,
}

/**
 * What a modifier kind is given for one mesh.  The arrays in the geometry belong to the rigger's model: a kind replaces
 * them and never writes into them.
 *
 * @property DrawableGeometry           geometry The mesh as the modifiers before this one left it.
 * @property Map<String, ModifierValue> settings The modifier's stored settings, read with [ModifierSetting.readFrom].
 * @property Function                   restsOf  Where each vertex of the mesh rests in a deformer's space, x then y, NaN
 *                                               for a vertex it cannot reach, or null when the default pose does not
 *                                               draw the mesh or the deformer.
 */
class ModifierInput(
	val geometry: DrawableGeometry,
	val settings: Map<String, ModifierValue>,
	val restsOf: (DeformerId) -> FloatArray?,
)

/** What a modifier kind returns for one mesh. */
sealed interface ModifierResult {
	/**
	 * The mesh after the modifier.
	 *
	 * The vertices it was given come first, in the same order, and added ones follow them.
	 *
	 * @property DrawableGeometry geometry The new geometry, or the instance given when the modifier changes nothing.
	 */
	class Modified(val geometry: DrawableGeometry) : ModifierResult

	/**
	 * The modifier cannot work on this mesh, which stays as it was.
	 *
	 * @property String       messageKey The key of the message that says why.
	 * @property List<String> arguments  The message's arguments, in placeholder order.
	 */
	class Refused(val messageKey: String, val arguments: List<String> = emptyList()) : ModifierResult
}