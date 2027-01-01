package org.umamo.runtime.modifier

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.carryingDeformers
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.geometry
import org.umamo.runtime.model.parentPartByPart
import org.umamo.runtime.model.partByDrawable
import org.umamo.runtime.model.withGeometry

/**
 * A puppet with its modifiers applied, as [withModifiersApplied] made it.
 *
 * @property PuppetModel                       model         The modified puppet.  No object in it has a modifier.
 * @property List<ModifierProblem>             problems      The modifiers that did nothing, and to which meshes.
 * @property PuppetModel                       authored      The rigger's puppet it was made from.
 * @property Map<DrawableId, ModifiedDrawable> drawablesById How each drawable that a modifier reaches was made.
 */
class ModifiedPuppet internal constructor(
	val model: PuppetModel,
	val problems: List<ModifierProblem>,
	internal val authored: PuppetModel,
	internal val drawablesById: Map<DrawableId, ModifiedDrawable>,
)

/**
 * How one drawable was made.
 *
 * @property Drawable           authored The rigger's drawable.
 * @property List<ModifierStep> steps    What each modifier that reaches it did, in order.
 * @property Drawable           modified The result.
 */
internal class ModifiedDrawable(
	val authored: Drawable,
	val steps: List<ModifierStep>,
	val modified: Drawable,
)

/**
 * What one modifier did to one mesh, beside everything it was given, so the result can be used again while all of that
 * is the same.
 *
 * @property ModifierKind               kind     The kind that ran.
 * @property Map<String, ModifierValue> settings The modifier's settings.
 * @property DrawableGeometry           given    The mesh it was given.
 * @property RestSources?               rests    What its rest positions were worked out from, or null when it used none.
 * @property DrawableGeometry           returned The mesh after it: the one given, when it did nothing.
 * @property ModifierProblemReason?     problem  Why it did nothing, or null when it worked.
 */
internal class ModifierStep(
	val kind: ModifierKind,
	val settings: Map<String, ModifierValue>,
	val given: DrawableGeometry,
	val rests: RestSources?,
	val returned: DrawableGeometry,
	val problem: ModifierProblemReason?,
)

/**
 * What a mesh's rest positions in the space of some deformers depend on, apart from the mesh.
 *
 * @property Set<DeformerId>  requested  The deformers they were requested for.
 * @property List<DeformerId> carriers   The deformers that carry the mesh.
 * @property List<Deformer>   chains     Each of those deformers with every deformer above it.
 * @property List<Parameter>  parameters The parameters, for the default pose.
 */
internal class RestSources(
	val requested: Set<DeformerId>,
	val carriers: List<DeformerId>,
	val chains: List<Deformer>,
	val parameters: List<Parameter>,
) {
	/**
	 * Whether [other] would give the same rest positions.
	 *
	 * @param RestSources other The sources to compare with.
	 * @return Boolean True when nothing differs.
	 */
	fun isSameAs(other: RestSources): Boolean =
		requested == other.requested && carriers == other.carriers && chains.hasSameItemsAs(other.chains) && parameters === other.parameters
}

/**
 * The puppet with every object's modifiers applied to the meshes they reach.
 *
 * A mesh gets its own modifiers first, then those of the deformers above it from the nearest up, then those of its parts
 * from the innermost out.  A modifier that cannot run leaves the mesh as it was, and the ones after it still run.
 *
 * With [previous], only the meshes that changed since are worked out again, and everything else in the result is the
 * same instance as before.
 *
 * @param Map<ModifierKindId, ModifierKind> kinds    The registered kinds.
 * @param ModifierUse                       use      What the result is for, which decides the modifiers that are on.
 * @param Function                          restsOf  Where each vertex of a drawable rests in a deformer's space at the
 *                                                   default pose of a model, as [ModifierInput.restsOf] has it.
 * @param ModifiedPuppet?                   previous The last result made with the same [restsOf], or null to start over.
 * @return ModifiedPuppet The modified puppet.  Its model is this very instance when no object has a modifier.
 */
fun PuppetModel.withModifiersApplied(
	kinds: Map<ModifierKindId, ModifierKind>,
	use: ModifierUse,
	restsOf: (PuppetModel, DrawableId, DeformerId) -> FloatArray?,
	previous: ModifiedPuppet? = null,
): ModifiedPuppet {
	val hasModifiers =
		parts.any { part -> part.modifiers.isNotEmpty() } ||
			deformers.any { deformer -> deformer.modifiers.isNotEmpty() } ||
			drawables.any { drawable -> drawable.modifiers.isNotEmpty() }

	if (!hasModifiers) {
		return ModifiedPuppet(this, problems = emptyList(), authored = this, drawablesById = emptyMap())
	}

	return ModifierRun(this, kinds, use, restsOf, previous).result()
}

/**
 * A modifier that is switched on and whose kind is there to run it.
 *
 * @property ModifierOwner  owner    The object that holds it.
 * @property ObjectModifier modifier The modifier.
 * @property ModifierKind   kind     Its kind.
 */
private class RunnableModifier(val owner: ModifierOwner, val modifier: ObjectModifier, val kind: ModifierKind)

/**
 * One call of [withModifiersApplied].
 *
 * @property PuppetModel     authored The rigger's puppet.
 * @property Map             kinds    The registered kinds.
 * @property ModifierUse     use      What the result is for.
 * @property Function        restsOf  Where a drawable's vertices rest in a deformer's space.
 * @property ModifiedPuppet? previous The last result, or null.
 */
private class ModifierRun(
	private val authored: PuppetModel,
	private val kinds: Map<ModifierKindId, ModifierKind>,
	private val use: ModifierUse,
	private val restsOf: (PuppetModel, DrawableId, DeformerId) -> FloatArray?,
	private val previous: ModifiedPuppet?,
) {
	private val problems = ArrayList<ModifierProblem>()

	/** The modifiers that run, by the object that holds them.  An object with none is not in it. */
	private val runnableByOwner = HashMap<ModifierOwner, List<RunnableModifier>>()

	private val partByDrawable = authored.partByDrawable()
	private val parentPartByPart = authored.parentPartByPart()

	/**
	 * Applies every modifier.
	 *
	 * @return ModifiedPuppet The modified puppet.
	 */
	fun result(): ModifiedPuppet {
		for (part in authored.parts) {
			findRunnable(ModifierOwner.Part(part.id), ModifierOwnerKind.Part, part.modifiers)
		}

		for (deformer in authored.deformers) {
			findRunnable(ModifierOwner.Deformer(deformer.id), ownerKindOf(deformer), deformer.modifiers)
		}

		for (drawable in authored.drawables) {
			findRunnable(ModifierOwner.Drawable(drawable.id), ModifierOwnerKind.Drawable, drawable.modifiers)
		}

		val drawablesById = HashMap<DrawableId, ModifiedDrawable>()
		val drawables =
			authored.drawables.map { drawable ->
				val reaching = modifiersReaching(drawable)

				if (reaching.isEmpty() && drawable.modifiers.isEmpty()) {
					drawable
				} else {
					val made = modified(drawable, reaching)
					drawablesById[drawable.id] = made
					made.modified
				}
			}
		val model =
			authored.copy(
				parts = authored.parts.map { part -> withoutModifiers(part) }.orSameListOf(authored.parts, previous?.model?.parts),
				deformers = authored.deformers.map { deformer -> withoutModifiers(deformer) }.orSameListOf(authored.deformers, previous?.model?.deformers),
				drawables = drawables.orSameListOf(authored.drawables, previous?.model?.drawables),
			)

		return ModifiedPuppet(model, problems, authored, drawablesById)
	}

	/**
	 * Sorts out which of an object's modifiers run, and reports each that is switched on and cannot run anywhere.
	 *
	 * @param ModifierOwner        owner     The object.
	 * @param ModifierOwnerKind    ownerKind What type of object it is.
	 * @param List<ObjectModifier> modifiers Its modifiers.
	 */
	private fun findRunnable(owner: ModifierOwner, ownerKind: ModifierOwnerKind, modifiers: List<ObjectModifier>) {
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
	 * The modifiers that reach a drawable, in the order they apply.  A drawable that is only weighted to a deformer is not
	 * reached by it.
	 *
	 * @param Drawable drawable The drawable.
	 * @return List<RunnableModifier> The modifiers.
	 */
	private fun modifiersReaching(drawable: Drawable): List<RunnableModifier> {
		if (runnableByOwner.isEmpty()) {
			return emptyList()
		}

		// The set ends the walk at a part that is above itself.
		val partsAbove = LinkedHashSet<PartId>()
		var partId = partByDrawable[drawable.id]

		while (partId != null && partsAbove.add(partId)) {
			partId = parentPartByPart[partId]
		}

		return buildList {
			addAll(runnableByOwner[ModifierOwner.Drawable(drawable.id)].orEmpty())
			drawable.parentDeformerId?.let { parentId -> authored.deformerChain(parentId) }.orEmpty().forEach { deformer ->
				addAll(runnableByOwner[ModifierOwner.Deformer(deformer.id)].orEmpty())
			}
			partsAbove.forEach { above -> addAll(runnableByOwner[ModifierOwner.Part(above)].orEmpty()) }
		}
	}

	/**
	 * Applies the modifiers that reach a drawable.
	 *
	 * @param Drawable               drawable The rigger's drawable.
	 * @param List<RunnableModifier> reaching The modifiers, in order.
	 * @return ModifiedDrawable The result, with the instance of the last run when it came out the same.
	 */
	private fun modified(drawable: Drawable, reaching: List<RunnableModifier>): ModifiedDrawable {
		val last = previous?.drawablesById?.get(drawable.id)
		val authoredGeometry = drawable.geometry()
		val steps = ArrayList<ModifierStep>(reaching.size)
		var geometry = authoredGeometry

		for (runnable in reaching) {
			// A drawable with no mesh has nothing to modify.
			val given = geometry ?: break
			val step = last?.steps?.firstOrNull { known -> canReuse(known, runnable, drawable, given) } ?: run(runnable, drawable, given)
			steps.add(step)
			step.problem?.let { reason -> problems.add(ModifierProblem(runnable.owner, runnable.modifier.id, drawable.id, reason)) }
			geometry = step.returned
		}

		val result =
			when {
				geometry == authoredGeometry && drawable.modifiers.isEmpty() -> drawable
				last != null && last.authored === drawable && last.modified.geometry() == geometry -> last.modified
				geometry == null -> drawable.copy(modifiers = emptyList())
				else -> drawable.withGeometry(geometry).copy(modifiers = emptyList())
			}

		return ModifiedDrawable(drawable, steps, result)
	}

	/**
	 * Whether a result of the last run is what [runnable] would give for [geometry] now.
	 *
	 * @param ModifierStep     known    The earlier result.
	 * @param RunnableModifier runnable The modifier.
	 * @param Drawable         drawable The drawable.
	 * @param DrawableGeometry geometry The mesh the modifier would be given.
	 * @return Boolean True when running it again would give the same.
	 */
	private fun canReuse(known: ModifierStep, runnable: RunnableModifier, drawable: Drawable, geometry: DrawableGeometry): Boolean =
		known.kind === runnable.kind &&
			known.settings == runnable.modifier.settings &&
			known.given == geometry &&
			(known.rests == null || known.rests.isSameAs(restSources(drawable, geometry, known.rests.requested)))

	/**
	 * Runs a modifier on one mesh.
	 *
	 * @param RunnableModifier runnable The modifier.
	 * @param Drawable         drawable The drawable.
	 * @param DrawableGeometry geometry The mesh as the modifiers before this one left it.
	 * @return ModifierStep What it did.
	 */
	private fun run(runnable: RunnableModifier, drawable: Drawable, geometry: DrawableGeometry): ModifierStep {
		val requested = LinkedHashSet<DeformerId>()
		val modelSoFar by lazy(LazyThreadSafetyMode.NONE) { modelWith(drawable, geometry) }
		val input =
			ModifierInput(geometry, runnable.modifier.settings) { deformerId ->
				requested.add(deformerId)
				restsOf(modelSoFar, drawable.id, deformerId)
			}
		var returned = geometry
		var problem: ModifierProblemReason? = null

		// A kind may come from a plugin, and a fault in one must not take the document down with it.
		try {
			when (val result = runnable.kind.modify(input)) {
				is ModifierResult.Refused -> {
					problem = ModifierProblemReason.Refused(result.messageKey, result.arguments)
				}

				is ModifierResult.Modified -> {
					val mistake = if (result.geometry == geometry) null else mistakeInResult(geometry, result.geometry, drawable)

					if (mistake == null) {
						returned = result.geometry
					} else {
						problem = ModifierProblemReason.Failed(mistake)
					}
				}
			}
		} catch (fault: Exception) {
			problem = ModifierProblemReason.Failed(fault.toString())
		}

		val rests = if (requested.isEmpty()) null else restSources(drawable, geometry, requested)

		return ModifierStep(runnable.kind, runnable.modifier.settings, geometry, rests, returned, problem)
	}

	/**
	 * The rigger's puppet with one drawable's mesh as the modifiers so far left it.
	 *
	 * @param Drawable         drawable The drawable.
	 * @param DrawableGeometry geometry Its mesh so far.
	 * @return PuppetModel The model, the rigger's own instance when the mesh is still the rigger's.
	 */
	private fun modelWith(drawable: Drawable, geometry: DrawableGeometry): PuppetModel =
		if (geometry == drawable.geometry()) {
			authored
		} else {
			authored.copy(drawables = authored.drawables.map { candidate -> if (candidate.id == drawable.id) drawable.withGeometry(geometry) else candidate })
		}

	/**
	 * What the rest positions of a mesh depend on now.
	 *
	 * @param Drawable         drawable  The drawable.
	 * @param DrawableGeometry geometry  Its mesh.
	 * @param Set<DeformerId>  requested The deformers whose space the positions are in.
	 * @return RestSources The sources.
	 */
	private fun restSources(drawable: Drawable, geometry: DrawableGeometry, requested: Set<DeformerId>): RestSources {
		val carriers = drawable.withGeometry(geometry).carryingDeformers()

		return RestSources(requested, carriers, (carriers + requested).flatMap { deformerId -> authored.deformerChain(deformerId) }, authored.parameters)
	}

	/**
	 * A part with no modifiers, the last run's instance when the rigger's part is the same.
	 *
	 * @param Part part The rigger's part.
	 * @return Part The part, itself when it has none.
	 */
	private fun withoutModifiers(part: Part): Part =
		when {
			part.modifiers.isEmpty() -> part
			previous != null && previous.authored.partById[part.id] === part -> previous.model.partById.getValue(part.id)
			else -> part.copy(modifiers = emptyList())
		}

	/**
	 * A deformer with no modifiers, the last run's instance when the rigger's deformer is the same.
	 *
	 * @param Deformer deformer The rigger's deformer.
	 * @return Deformer The deformer, itself when it has none.
	 */
	private fun withoutModifiers(deformer: Deformer): Deformer =
		when {
			deformer.modifiers.isEmpty() -> {
				deformer
			}

			previous != null && previous.authored.deformerById[deformer.id] === deformer -> {
				previous.model.deformerById.getValue(deformer.id)
			}

			else -> {
				when (deformer) {
					is Deformer.Warp -> deformer.copy(modifiers = emptyList())
					is Deformer.Rotation -> deformer.copy(modifiers = emptyList())
				}
			}
		}
}

/**
 * The type of object a deformer is to a modifier kind.
 *
 * @param Deformer deformer The deformer.
 * @return ModifierOwnerKind Warp or Bone.
 */
private fun ownerKindOf(deformer: Deformer): ModifierOwnerKind =
	when (deformer) {
		is Deformer.Warp -> ModifierOwnerKind.Warp
		is Deformer.Rotation -> ModifierOwnerKind.Bone
	}

/**
 * Whether two lists hold the same instances in the same order.
 *
 * @param List<TItem> other The other list.
 * @return Boolean True when they do.
 */
private fun <TItem> List<TItem>.hasSameItemsAs(other: List<TItem>): Boolean = size == other.size && indices.all { index -> this[index] === other[index] }

/**
 * This list, or the first of [earlier] that holds the same instances, so that a list in which nothing changed stays the
 * same one.
 *
 * @param List<TItem>? earlier The lists to use instead.
 * @return List<TItem> The list.
 */
private fun <TItem> List<TItem>.orSameListOf(vararg earlier: List<TItem>?): List<TItem> = earlier.firstOrNull { candidate -> candidate != null && hasSameItemsAs(candidate) } ?: this