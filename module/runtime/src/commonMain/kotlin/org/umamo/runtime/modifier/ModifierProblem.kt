package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId

/**
 * A modifier that did nothing, to one mesh or at all.
 *
 * @property ModifierOwner         owner      The object that holds it.
 * @property ModifierId            modifierId The modifier, in that object's list.
 * @property DrawableId?           drawableId The mesh it did nothing to, or null when it was not run on any.
 * @property ModifierProblemReason reason     Why.
 */
data class ModifierProblem(
	val owner: ModifierOwner,
	val modifierId: ModifierId,
	val drawableId: DrawableId?,
	val reason: ModifierProblemReason,
)

/** The object whose list a modifier is in. */
sealed interface ModifierOwner {
	/**
	 * An organizational tree part.
	 *
	 * @property PartId id The part.
	 */
	data class Part(val id: PartId) : ModifierOwner

	/**
	 * A drawable.
	 *
	 * @property DrawableId id The drawable.
	 */
	data class Drawable(val id: DrawableId) : ModifierOwner

	/**
	 * A warp or a bone.
	 *
	 * @property DeformerId id The deformer.
	 */
	data class Deformer(val id: DeformerId) : ModifierOwner
}

/** Why a modifier did nothing. */
sealed interface ModifierProblemReason {
	/** No kind is registered under the modifier's kind id. */
	data object UnknownKind : ModifierProblemReason

	/** The kind cannot be used on the type of object that holds the modifier. */
	data object OwnerNotAccepted : ModifierProblemReason

	/**
	 * The kind said it cannot work on the mesh.
	 *
	 * @property String       messageKey The key of the message that says why.
	 * @property List<String> arguments  The message's arguments, in placeholder order.
	 */
	data class Refused(val messageKey: String, val arguments: List<String>) : ModifierProblemReason

	/**
	 * The kind has a bug: it threw, or returned geometry that cannot be used.
	 *
	 * @property String detail What went wrong, for the log.
	 */
	data class Failed(val detail: String) : ModifierProblemReason
}