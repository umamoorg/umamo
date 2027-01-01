package org.umamo.runtime.modifier

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.parentPartByPart
import org.umamo.runtime.model.partByDrawable

/**
 * A modifier enabled for the current [ModifierUse] whose kind is registered and accepts its owner.
 *
 * @property ModifierOwner  owner    The owning object.
 * @property ObjectModifier modifier The modifier entry.
 * @property ModifierKind   kind     The resolved modifier kind.
 */
internal class RunnableModifier(val owner: ModifierOwner, val modifier: ObjectModifier, val kind: ModifierKind)

/**
 * Decides which of a puppet's modifiers run, which drawables each one reaches, and the order they run in.
 *
 * @property PuppetModel authored The unmodified source puppet.
 * @property Map         kinds    Registered modifier kinds.
 * @property ModifierUse use      Target evaluation context.
 */
internal class ModifierReach(
	private val authored: PuppetModel,
	private val kinds: Map<ModifierKindId, ModifierKind>,
	private val use: ModifierUse,
) {
	/** Enabled, valid modifiers grouped by owner; owners with none are omitted. */
	private val runnableByOwner = HashMap<ModifierOwner, List<RunnableModifier>>()

	private val partByDrawable = authored.partByDrawable()
	private val parentPartByPart = authored.parentPartByPart()

	init {
		for ((owner, modifiers) in authored.modifiersByOwner()) {
			findRunnable(owner, modifiers)
		}
	}

	/** Diagnostics for enabled modifiers that cannot run on any drawable. */
	val problems: List<ModifierProblem>
		field = ArrayList<ModifierProblem>()

	/**
	 * Returns the modifiers that run on [owner], in application order.
	 *
	 * @param ModifierOwner owner The owning object.
	 * @return List<RunnableModifier> The modifiers, or an empty list when none run.
	 */
	fun runnableOn(owner: ModifierOwner): List<RunnableModifier> = runnableByOwner[owner].orEmpty()

	/**
	 * Returns runnable modifier owners in evaluation order: drawables, then deformers, then parts, innermost first.
	 *
	 * @return List<ModifierOwner> Owners ordered so each precedes its ancestors on every mesh.
	 */
	fun ownersInOrder(): List<ModifierOwner> =
		buildList {
			authored.drawables.mapNotNullTo(this) { drawable -> ModifierOwner.Drawable(drawable.id).takeIf { owner -> owner in runnableByOwner } }
			authored.deformers
				.filter { deformer -> ModifierOwner.Deformer(deformer.id) in runnableByOwner }
				.sortedByDescending { deformer -> authored.deformerChain(deformer.id).size }
				.mapTo(this) { deformer -> ModifierOwner.Deformer(deformer.id) }
			authored.parts
				.filter { part -> ModifierOwner.Part(part.id) in runnableByOwner }
				.sortedByDescending { part -> partsFrom(part.id).size }
				.mapTo(this) { part -> ModifierOwner.Part(part.id) }
		}

	/**
	 * Collects the owners of the runnable modifiers reaching [drawable].  Meshes that are only weighted to a deformer are
	 * excluded.
	 *
	 * @param Drawable drawable The target drawable.
	 * @return List<ModifierOwner> The owners.
	 */
	fun ownersReaching(drawable: Drawable): List<ModifierOwner> {
		if (runnableByOwner.isEmpty()) {
			return emptyList()
		}

		return buildList {
			add(ModifierOwner.Drawable(drawable.id))
			drawable.parentDeformerId?.let { parentId -> authored.deformerChain(parentId) }.orEmpty().mapTo(this) { deformer -> ModifierOwner.Deformer(deformer.id) }
			partByDrawable[drawable.id]?.let(::partsFrom).orEmpty().mapTo(this) { partId -> ModifierOwner.Part(partId) }
			retainAll { owner -> owner in runnableByOwner }
		}
	}

	/**
	 * Partitions an object's enabled modifiers into runnable entries and diagnostics for those that cannot run.
	 *
	 * @param ModifierOwner        owner     The owning object.
	 * @param List<ObjectModifier> modifiers The owner's modifier stack.
	 */
	private fun findRunnable(owner: ModifierOwner, modifiers: List<ObjectModifier>) {
		val ownerKind = ownerKindOf(owner)
		val runnable = ArrayList<RunnableModifier>(modifiers.size)

		for (modifier in modifiers) {
			if (!modifier.appliesTo(use)) {
				continue
			}

			val kind = kinds[modifier.kindId]

			when {
				kind == null -> problems.add(ModifierProblem(owner, modifier.id, drawableId = null, ModifierProblemReason.UnknownKind))
				ownerKind !in kind.owners -> problems.add(ModifierProblem(owner, modifier.id, drawableId = null, ModifierProblemReason.OwnerNotAccepted))
				else -> runnable.add(RunnableModifier(owner, modifier, kind))
			}
		}

		if (runnable.isNotEmpty()) {
			runnableByOwner[owner] = runnable
		}
	}

	/**
	 * Returns what kind of object [owner] names.
	 *
	 * @param ModifierOwner owner An object in the puppet.
	 * @return ModifierOwnerKind Its kind.
	 */
	private fun ownerKindOf(owner: ModifierOwner): ModifierOwnerKind =
		when (owner) {
			is ModifierOwner.Part -> {
				ModifierOwnerKind.Part
			}

			is ModifierOwner.Drawable -> {
				ModifierOwnerKind.Drawable
			}

			is ModifierOwner.Deformer -> {
				when (authored.deformerById.getValue(owner.id)) {
					is Deformer.Warp -> ModifierOwnerKind.Warp
					is Deformer.Rotation -> ModifierOwnerKind.Bone
				}
			}
		}

	/**
	 * Returns [partId] and all enclosing ancestor parts, innermost first.
	 *
	 * @param PartId partId The starting part.
	 * @return Set<PartId> The part chain.
	 */
	private fun partsFrom(partId: PartId): Set<PartId> {
		// The set terminates the walk if the part hierarchy contains a cycle.
		val parts = LinkedHashSet<PartId>()
		var current: PartId? = partId

		while (current != null && parts.add(current)) {
			current = parentPartByPart[current]
		}

		return parts
	}
}