package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId

/**
 * Diagnostic for a modifier that could not be applied to a mesh or at all.
 *
 * @property ModifierOwner         owner      The object owning the modifier.
 * @property ModifierId            modifierId The modifier's id within [owner]'s stack.
 * @property DrawableId?           drawableId The affected drawable, or null if the modifier never ran on any mesh.
 * @property ModifierProblemReason reason     The reason the modifier was skipped or rejected.
 */
data class ModifierProblem(
	val owner: ModifierOwner,
	val modifierId: ModifierId,
	val drawableId: DrawableId?,
	val reason: ModifierProblemReason,
)

/** Object owning a modifier stack. */
sealed interface ModifierOwner {
	/**
	 * A tree part.
	 *
	 * @property PartId id The part identifier.
	 */
	data class Part(val id: PartId) : ModifierOwner

	/**
	 * A drawable.
	 *
	 * @property DrawableId id The drawable identifier.
	 */
	data class Drawable(val id: DrawableId) : ModifierOwner

	/**
	 * A warp or rotation deformer.
	 *
	 * @property DeformerId id The deformer identifier.
	 */
	data class Deformer(val id: DeformerId) : ModifierOwner
}

/** Reason a modifier did not apply. */
sealed interface ModifierProblemReason {
	/** No [ModifierKind] is registered for the modifier's [ModifierKindId]. */
	data object UnknownKind : ModifierProblemReason

	/** The registered kind does not support the owning object's [ModifierOwnerKind]. */
	data object OwnerNotAccepted : ModifierProblemReason

	/**
	 * The kind refused to run on the mesh.
	 *
	 * @property String       messageKey Localization key describing the refusal.
	 * @property List<String> arguments  Placeholder arguments in order.
	 */
	data class Refused(val messageKey: String, val arguments: List<String>) : ModifierProblemReason

	/**
	 * The kind threw an exception or returned invalid geometry.
	 *
	 * @property String detail Diagnostic detail for logging.
	 */
	data class Failed(val detail: String) : ModifierProblemReason
}