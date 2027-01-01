package org.umamo.runtime.modifier

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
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
 * Result of applying modifiers to a puppet via [withModifiersApplied].
 *
 * @property PuppetModel                       model           The evaluated puppet with all modifier stacks cleared.
 * @property List<ModifierProblem>             problems        Diagnostics for modifiers that could not apply.
 * @property List<UnevenSeam>                  unevenSeams     Glued meshes whose seam was split further on one side.
 * @property PuppetModel                       authored        The unmodified source puppet.
 * @property Map<DrawableId, ModifiedDrawable> drawablesById   Per-drawable evaluation records for meshes reached by modifiers.
 * @property Map<Glue, ModifiedGlue>           gluesByAuthored Per-glue records for glues on a mesh that gained midpoints.
 */
class ModifiedPuppet internal constructor(
	val model: PuppetModel,
	val problems: List<ModifierProblem>,
	val unevenSeams: List<UnevenSeam>,
	internal val authored: PuppetModel,
	internal val drawablesById: Map<DrawableId, ModifiedDrawable>,
	internal val gluesByAuthored: Map<Glue, ModifiedGlue>,
)

/**
 * Evaluation record for one drawable.
 *
 * @property Drawable           authored The unmodified source drawable.
 * @property List<ModifierStep> steps    Per-modifier steps executed in order.
 * @property Drawable           modified The resulting drawable.
 */
internal class ModifiedDrawable(
	val authored: Drawable,
	val steps: List<ModifierStep>,
	val modified: Drawable,
) {
	/**
	 * Ends of every vertex the steps added, in order, as in [ModifierResult.Modified.midpointEnds].
	 *
	 * @return IntArray Two per added vertex, or none when no step named any.
	 */
	fun midpointEnds(): IntArray {
		if (steps.all { step -> step.midpointEnds.isEmpty() }) {
			return IntArray(0)
		}

		val authoredCount = steps.first().given.mesh.vertexCount
		val ends = IntArray((steps.last().returned.mesh.vertexCount - authoredCount) * 2) { NOT_A_MIDPOINT }

		for (step in steps) {
			step.midpointEnds.copyInto(ends, (step.given.mesh.vertexCount - authoredCount) * 2)
		}

		return ends
	}
}

/**
 * Cached record of a single modifier execution on one mesh, paired with its inputs so unchanged steps can be reused.
 *
 * @property ModifierKind               kind         The executed modifier kind.
 * @property Map<String, ModifierValue> settings     The modifier's settings map.
 * @property DrawableGeometry           given        The input geometry.
 * @property RestSources?               rests        Dependencies for any requested rest positions, or null if unused.
 * @property DrawableGeometry           returned     The output geometry (equal to [given] when the modifier did not apply).
 * @property IntArray                   midpointEnds Ends of the added vertices, as in [ModifierResult.Modified.midpointEnds].
 * @property ModifierProblemReason?     problem      Reason the modifier did not apply, or null on success.
 */
internal class ModifierStep(
	val kind: ModifierKind,
	val settings: Map<String, ModifierValue>,
	val given: DrawableGeometry,
	val rests: RestSources?,
	val returned: DrawableGeometry,
	val midpointEnds: IntArray,
	val problem: ModifierProblemReason?,
)

/**
 * Dependencies (other than the mesh itself) affecting a mesh's rest positions in deformer space.
 *
 * @property Set<DeformerId>  requested  Deformers whose spaces were queried.
 * @property List<DeformerId> carriers   Deformers carrying the mesh.
 * @property List<Deformer>   chains     Each carrier and requested deformer together with all its ancestors.
 * @property List<Parameter>  parameters Model parameters defining the default pose.
 */
internal class RestSources(
	val requested: Set<DeformerId>,
	val carriers: List<DeformerId>,
	val chains: List<Deformer>,
	val parameters: List<Parameter>,
) {
	/**
	 * Returns whether [other] would produce identical rest positions.
	 *
	 * @param RestSources other The dependencies to compare against.
	 * @return Boolean True when all dependencies match.
	 */
	fun isSameAs(other: RestSources): Boolean =
		requested == other.requested && carriers == other.carriers && chains.hasSameItemsAs(other.chains) && parameters === other.parameters
}

/**
 * Evaluates all modifiers on a puppet and applies them to the meshes they reach.
 *
 * For each mesh, its own modifiers run first, then those of ancestor deformers from nearest to root, then those of
 * enclosing parts from innermost to root.  A modifier that fails or refuses leaves the mesh unchanged, and subsequent
 * modifiers still run.  Glues are carried onto the new midpoints once every mesh is done.
 *
 * When [previous] is supplied, only meshes whose inputs changed are recomputed; unchanged objects reuse their prior
 * instances.
 *
 * @param Map<ModifierKindId, ModifierKind> kinds    Registered modifier kinds.
 * @param ModifierUse                       use      Evaluation context determining which modifiers are enabled.
 * @param Function                          restsOf  Computes rest positions for a drawable's vertices in a deformer's
 *                                                   space at the default pose, matching [ModifierInput.restsOf].
 * @param ModifiedPuppet?                   previous Prior result produced with the same [restsOf], or null for a full run.
 * @return ModifiedPuppet The evaluated puppet.  Its [ModifiedPuppet.model] is this instance when no object has modifiers.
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
		return ModifiedPuppet(this, problems = emptyList(), unevenSeams = emptyList(), authored = this, drawablesById = emptyMap(), gluesByAuthored = emptyMap())
	}

	return ModifierRun(this, kinds, use, restsOf, previous).result()
}

/**
 * A modifier enabled for the current [ModifierUse] whose kind is registered and accepts its owner.
 *
 * @property ModifierOwner  owner    The owning object.
 * @property ObjectModifier modifier The modifier entry.
 * @property ModifierKind   kind     The resolved modifier kind.
 */
private class RunnableModifier(val owner: ModifierOwner, val modifier: ObjectModifier, val kind: ModifierKind)

/**
 * Stateful execution context for a single [withModifiersApplied] call.
 *
 * @property PuppetModel     authored The unmodified source puppet.
 * @property Map             kinds    Registered modifier kinds.
 * @property ModifierUse     use      Target evaluation context.
 * @property Function        restsOf  Callback computing rest positions in deformer space.
 * @property ModifiedPuppet? previous Prior result for incremental reuse, or null.
 */
private class ModifierRun(
	private val authored: PuppetModel,
	private val kinds: Map<ModifierKindId, ModifierKind>,
	private val use: ModifierUse,
	private val restsOf: (PuppetModel, DrawableId, DeformerId) -> FloatArray?,
	private val previous: ModifiedPuppet?,
) {
	private val problems = ArrayList<ModifierProblem>()

	/** Enabled, valid modifiers grouped by owner; owners with none are omitted. */
	private val runnableByOwner = HashMap<ModifierOwner, List<RunnableModifier>>()

	private val partByDrawable = authored.partByDrawable()
	private val parentPartByPart = authored.parentPartByPart()

	/**
	 * Evaluates all modifiers and constructs the resulting [ModifiedPuppet].
	 *
	 * @return ModifiedPuppet The evaluated puppet.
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
		val gluesByAuthored = modifiedGlues(drawables, drawablesById)
		val model =
			authored.copy(
				parts = authored.parts.map { part -> withoutModifiers(part) }.orSameListOf(authored.parts, previous?.model?.parts),
				deformers = authored.deformers.map { deformer -> withoutModifiers(deformer) }.orSameListOf(authored.deformers, previous?.model?.deformers),
				drawables = drawables.orSameListOf(authored.drawables, previous?.model?.drawables),
				glues = authored.glues.map { glue -> gluesByAuthored[glue]?.modified ?: glue }.orSameListOf(authored.glues, previous?.model?.glues),
			)
		val unevenSeams = authored.glues.filter { glue -> gluesByAuthored[glue]?.isUneven == true }.map { glue -> UnevenSeam(glue.meshA, glue.meshB) }.distinct()

		return ModifiedPuppet(model, problems, unevenSeams, authored, drawablesById, gluesByAuthored)
	}

	/**
	 * Carries each glue onto the midpoints its two meshes gained, reusing the previous run's pairs while neither mesh
	 * was split differently.
	 *
	 * @param List<Drawable>                    drawables     Every drawable after its modifiers.
	 * @param Map<DrawableId, ModifiedDrawable> drawablesById The records of the ones modifiers reached.
	 * @return Map<Glue, ModifiedGlue> A record per authored glue on a mesh that gained midpoints.
	 */
	private fun modifiedGlues(drawables: List<Drawable>, drawablesById: Map<DrawableId, ModifiedDrawable>): Map<Glue, ModifiedGlue> {
		val gluedIds = authored.glues.flatMapTo(HashSet()) { glue -> listOf(glue.meshA, glue.meshB) }
		val meshById = HashMap<DrawableId, GluedMesh>(gluedIds.size)

		for (drawable in drawables) {
			if (drawable.id in gluedIds) {
				drawable.mesh?.let { mesh -> meshById[drawable.id] = GluedMesh(mesh, drawablesById[drawable.id]?.midpointEnds() ?: IntArray(0)) }
			}
		}

		val modified = HashMap<Glue, ModifiedGlue>()

		for (glue in authored.glues) {
			val meshA = meshById[glue.meshA] ?: continue
			val meshB = meshById[glue.meshB] ?: continue

			if (meshA.midpointEnds.isEmpty() && meshB.midpointEnds.isEmpty()) {
				continue
			}

			val last = previous?.gluesByAuthored?.get(glue)

			modified[glue] =
				if (last != null && last.meshA.isSplitLike(meshA) && last.meshB.isSplitLike(meshB)) {
					// The record takes this run's meshes, so an old one is not kept alive by it.
					ModifiedGlue(meshA, meshB, last.modified, last.isUneven)
				} else {
					glue.onMidpoints(meshA, meshB)
				}
		}

		return modified
	}

	/**
	 * Partitions an object's enabled modifiers into runnable entries and diagnostics for those that cannot run.
	 *
	 * @param ModifierOwner        owner     The owning object.
	 * @param ModifierOwnerKind    ownerKind The owner's kind.
	 * @param List<ObjectModifier> modifiers The owner's modifier stack.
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
	 * Collects the runnable modifiers reaching [drawable] in evaluation order.  Meshes that are only weighted to a
	 * deformer are excluded.
	 *
	 * @param Drawable drawable The target drawable.
	 * @return List<RunnableModifier> The modifiers in application order.
	 */
	private fun modifiersReaching(drawable: Drawable): List<RunnableModifier> {
		if (runnableByOwner.isEmpty()) {
			return emptyList()
		}

		// The set terminates the walk if the part hierarchy contains a cycle.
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
	 * Applies [reaching] to [drawable], reusing prior results when unchanged.
	 *
	 * @param Drawable               drawable The authored drawable.
	 * @param List<RunnableModifier> reaching The modifiers in application order.
	 * @return ModifiedDrawable The evaluation record and resulting drawable.
	 */
	private fun modified(drawable: Drawable, reaching: List<RunnableModifier>): ModifiedDrawable {
		val last = previous?.drawablesById?.get(drawable.id)
		val authoredGeometry = drawable.geometry()
		val steps = ArrayList<ModifierStep>(reaching.size)
		var geometry = authoredGeometry

		for (runnable in reaching) {
			// Drawables without a mesh have no geometry to modify.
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
	 * Returns whether [known] can be reused for [runnable] and [geometry] without re-running the modifier.
	 *
	 * @param ModifierStep     known    The cached step from the previous run.
	 * @param RunnableModifier runnable The modifier to evaluate.
	 * @param Drawable         drawable The target drawable.
	 * @param DrawableGeometry geometry The input geometry for this step.
	 * @return Boolean True when inputs and rest-position dependencies match.
	 */
	private fun canReuse(known: ModifierStep, runnable: RunnableModifier, drawable: Drawable, geometry: DrawableGeometry): Boolean =
		known.kind === runnable.kind &&
			known.settings == runnable.modifier.settings &&
			known.given == geometry &&
			(known.rests == null || known.rests.isSameAs(restSources(drawable, geometry, known.rests.requested)))

	/**
	 * Executes a single modifier step on [geometry].
	 *
	 * @param RunnableModifier runnable The modifier to execute.
	 * @param Drawable         drawable The target drawable.
	 * @param DrawableGeometry geometry The input geometry from preceding steps.
	 * @return ModifierStep The recorded step.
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
		var midpointEnds = IntArray(0)
		var problem: ModifierProblemReason? = null

		// Kinds may be plugin-provided; isolate faults so they do not break document evaluation.
		try {
			when (val result = runnable.kind.modify(input)) {
				is ModifierResult.Refused -> {
					problem = ModifierProblemReason.Refused(result.messageKey, result.arguments)
				}

				is ModifierResult.Modified -> {
					val isUnchanged = result.geometry == geometry && result.midpointEnds.isEmpty()
					val mistake = if (isUnchanged) null else mistakeInResult(geometry, result, drawable)

					if (mistake == null) {
						returned = result.geometry
						midpointEnds = result.midpointEnds
					} else {
						problem = ModifierProblemReason.Failed(mistake)
					}
				}
			}
		} catch (fault: Exception) {
			problem = ModifierProblemReason.Failed(fault.toString())
		}

		val rests = if (requested.isEmpty()) null else restSources(drawable, geometry, requested)

		return ModifierStep(runnable.kind, runnable.modifier.settings, geometry, rests, returned, midpointEnds, problem)
	}

	/**
	 * Returns [authored] with [drawable]'s geometry replaced by [geometry], or [authored] itself when unchanged.
	 *
	 * @param Drawable         drawable The target drawable.
	 * @param DrawableGeometry geometry The current geometry.
	 * @return PuppetModel The resulting model.
	 */
	private fun modelWith(drawable: Drawable, geometry: DrawableGeometry): PuppetModel =
		if (geometry == drawable.geometry()) {
			authored
		} else {
			authored.copy(drawables = authored.drawables.map { candidate -> if (candidate.id == drawable.id) drawable.withGeometry(geometry) else candidate })
		}

	/**
	 * Captures the current dependencies for rest positions of [geometry] in [requested] deformer spaces.
	 *
	 * @param Drawable         drawable  The target drawable.
	 * @param DrawableGeometry geometry  The current geometry.
	 * @param Set<DeformerId>  requested Deformers whose spaces were queried.
	 * @return RestSources The captured dependencies.
	 */
	private fun restSources(drawable: Drawable, geometry: DrawableGeometry, requested: Set<DeformerId>): RestSources {
		val carriers = drawable.withGeometry(geometry).carryingDeformers()

		return RestSources(requested, carriers, (carriers + requested).flatMap { deformerId -> authored.deformerChain(deformerId) }, authored.parameters)
	}

	/**
	 * Returns [part] with its modifier stack cleared, reusing the previous run's instance when unchanged.
	 *
	 * @param Part part The authored part.
	 * @return Part The part without modifiers.
	 */
	private fun withoutModifiers(part: Part): Part =
		when {
			part.modifiers.isEmpty() -> part
			previous != null && previous.authored.partById[part.id] === part -> previous.model.partById.getValue(part.id)
			else -> part.copy(modifiers = emptyList())
		}

	/**
	 * Returns [deformer] with its modifier stack cleared, reusing the previous run's instance when unchanged.
	 *
	 * @param Deformer deformer The authored deformer.
	 * @return Deformer The deformer without modifiers.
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
 * Maps a [Deformer] subtype to its [ModifierOwnerKind].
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
 * Returns whether both lists contain the exact same object instances in the same order.
 *
 * @param List<TItem> other The list to compare against.
 * @return Boolean True when element references and order match.
 */
private fun <TItem> List<TItem>.hasSameItemsAs(other: List<TItem>): Boolean = size == other.size && indices.all { index -> this[index] === other[index] }

/**
 * Returns the first list in [earlier] with identical element references and order, or this list if none match,
 * preserving list instance identity when unchanged.
 *
 * @param List<TItem>? earlier Candidate lists to reuse.
 * @return List<TItem> The reused list or this list.
 */
private fun <TItem> List<TItem>.orSameListOf(vararg earlier: List<TItem>?): List<TItem> = earlier.firstOrNull { candidate -> candidate != null && hasSameItemsAs(candidate) } ?: this