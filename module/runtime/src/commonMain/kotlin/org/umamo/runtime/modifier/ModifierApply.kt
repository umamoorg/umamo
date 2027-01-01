package org.umamo.runtime.modifier

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.carryingDeformers
import org.umamo.runtime.model.deformersWithAncestors
import org.umamo.runtime.model.geometry
import org.umamo.runtime.model.withGeometry

/**
 * Result of applying modifiers to a puppet via [withModifiersApplied].
 *
 * @property PuppetModel                       model           The evaluated puppet with all modifier stacks cleared.
 * @property List<ModifierProblem>             problems        Diagnostics for modifiers that could not apply.
 * @property List<UnevenSeam>                  unevenSeams     Seams split further on one glued mesh than its partner.
 * @property PuppetModel                       authored        The unmodified source puppet.
 * @property Map<DrawableId, ModifiedDrawable> drawablesById   Per-drawable evaluation records for meshes reached by modifiers.
 * @property Map<Glue, ModifiedGlue>           gluesByAuthored Per-glue records for glues on a mesh that gained midpoints.
 * @property List<GluedGroup>                  gluedGroups     Per-group records for glued meshes that gained midpoints.
 * @property Map<ModifierKey, RefusalCheck>    refusalChecks   Cached whole-modifier refusal verdicts from [ModifierKind.refusal].
 */
class ModifiedPuppet internal constructor(
	val model: PuppetModel,
	val problems: List<ModifierProblem>,
	val unevenSeams: List<UnevenSeam>,
	internal val authored: PuppetModel,
	internal val drawablesById: Map<DrawableId, ModifiedDrawable>,
	internal val gluesByAuthored: Map<Glue, ModifiedGlue>,
	internal val gluedGroups: List<GluedGroup>,
	internal val refusalChecks: Map<ModifierKey, RefusalCheck>,
)

/**
 * Evaluates all modifiers on a puppet and applies them to the meshes they reach.
 *
 * For each mesh, its own modifiers run first, then those of ancestor deformers from nearest to root, then those of
 * enclosing parts from innermost to root.  A modifier that fails or refuses leaves the mesh unchanged, and subsequent
 * modifiers still run.  Once all meshes finish, glues are propagated onto added midpoints, and midpoints are positioned to
 * preserve the default pose.
 *
 * When [previous] is supplied, only meshes whose inputs changed are recomputed; unchanged objects reuse their prior
 * instances.
 *
 * @param Map<ModifierKindId, ModifierKind> kinds    Registered modifier kinds.
 * @param ModifierUse                       use      Evaluation context determining which modifiers are enabled.
 * @param RestPose                          restPose Default-pose queries and midpoint placement.
 * @param ModifiedPuppet?                   previous Prior result produced with the same [restPose], or null for a full run.
 * @return ModifiedPuppet The evaluated puppet.  Its [ModifiedPuppet.model] is this instance when no object has modifiers.
 */
fun PuppetModel.withModifiersApplied(
	kinds: Map<ModifierKindId, ModifierKind>,
	use: ModifierUse,
	restPose: RestPose,
	previous: ModifiedPuppet? = null,
): ModifiedPuppet {
	if (modifiersByOwner().isEmpty()) {
		return ModifiedPuppet(this, problems = emptyList(), unevenSeams = emptyList(), authored = this, drawablesById = emptyMap(), gluesByAuthored = emptyMap(), gluedGroups = emptyList(), refusalChecks = emptyMap())
	}

	return ModifierRun(this, ModifierReach(this, kinds, use), restPose, previous).result()
}

/**
 * Tracks a drawable as modifiers reaching it are applied in order.
 *
 * @property Drawable          authored The unmodified source drawable.
 * @property ModifiedDrawable? last     The previous run's evaluation record, or null.
 */
private class DrawableSoFar(val authored: Drawable, val last: ModifiedDrawable?) {
	val authoredGeometry: DrawableGeometry? = authored.geometry()

	/** Current geometry after applied modifiers, or null for a meshless drawable. */
	var geometry: DrawableGeometry? = authoredGeometry
		private set

	val steps = ArrayList<ModifierStep>()

	/**
	 * Appends the next executed step and advances [geometry].
	 *
	 * @param ModifierStep step The step evaluated against [geometry].
	 */
	fun add(step: ModifierStep) {
		steps.add(step)
		geometry = step.returned
	}
}

/**
 * Stateful execution context for a single [withModifiersApplied] call.
 *
 * @property PuppetModel     authored The unmodified source puppet.
 * @property ModifierReach   reach    Which modifiers run, and on which drawables.
 * @property RestPose        restPose Default-pose queries and midpoint placement.
 * @property ModifiedPuppet? previous Prior result for incremental reuse, or null.
 */
private class ModifierRun(
	private val authored: PuppetModel,
	private val reach: ModifierReach,
	private val restPose: RestPose,
	private val previous: ModifiedPuppet?,
) {
	private val problems = ArrayList(reach.problems)
	private val refusalChecks = HashMap<ModifierKey, RefusalCheck>()

	/**
	 * Evaluates all modifiers and constructs the resulting [ModifiedPuppet].
	 *
	 * @return ModifiedPuppet The evaluated puppet.
	 */
	fun result(): ModifiedPuppet {
		val drawablesById = modifiedDrawables()
		val drawablesBeforeGlue = authored.drawables.map { drawable -> drawablesById[drawable.id]?.modified ?: drawable }
		val glued = ModifierGluePass(authored, restPose, previous).result(drawablesBeforeGlue, drawablesById)
		val model =
			authored.copy(
				parts = authored.parts.map { part -> withoutModifiers(part) }.orSameListOf(authored.parts, previous?.model?.parts),
				deformers = authored.deformers.map { deformer -> withoutModifiers(deformer) }.orSameListOf(authored.deformers, previous?.model?.deformers),
				drawables = glued.drawables.orSameListOf(authored.drawables, previous?.model?.drawables),
				glues = glued.glues.orSameListOf(authored.glues, previous?.model?.glues),
			)
		val unevenSeams = authored.glues.filter { glue -> glued.gluesByAuthored[glue]?.isUneven == true }.map { glue -> UnevenSeam(glue.meshA, glue.meshB) }.distinct()

		return ModifiedPuppet(model, problems, unevenSeams, authored, drawablesById, glued.gluesByAuthored, glued.gluedGroups, refusalChecks)
	}

	/**
	 * Runs modifiers across their reached drawables, one modifier at a time, so kinds can evaluate all target meshes
	 * together in [ModifierKind.refusal].
	 *
	 * @return Map<DrawableId, ModifiedDrawable> Evaluation records for drawables that have or are reached by modifiers.
	 */
	private fun modifiedDrawables(): Map<DrawableId, ModifiedDrawable> {
		val soFarById = LinkedHashMap<DrawableId, DrawableSoFar>()
		val reachedByOwner = HashMap<ModifierOwner, MutableList<DrawableSoFar>>()

		for (drawable in authored.drawables) {
			val owners = reach.ownersReaching(drawable)

			if (owners.isNotEmpty() || drawable.modifiers.isNotEmpty()) {
				val soFar = DrawableSoFar(drawable, previous?.drawablesById?.get(drawable.id))
				soFarById[drawable.id] = soFar
				owners.forEach { owner -> reachedByOwner.getOrPut(owner) { ArrayList() }.add(soFar) }
			}
		}

		for (owner in reach.ownersInOrder()) {
			// A drawable without a mesh has no geometry to modify.
			val reached = reachedByOwner[owner].orEmpty().filter { soFar -> soFar.geometry != null }

			for (runnable in reach.runnableOn(owner)) {
				val refusal = refusalOf(runnable, reached.mapNotNull { soFar -> soFar.geometry?.mesh })

				if (refusal == null) {
					reached.forEach { soFar -> apply(runnable, soFar) }
				} else {
					problems.add(ModifierProblem(runnable.owner, runnable.modifier.id, drawableId = null, refusal))
				}
			}
		}

		return soFarById.mapValues { (_, soFar) -> modified(soFar) }
	}

	/**
	 * Evaluates [ModifierKind.refusal] for [meshes], reusing the cached verdict when topology and settings match.
	 *
	 * @param RunnableModifier   runnable The modifier to check.
	 * @param List<DrawableMesh> meshes   The target meshes.
	 * @return ModifierProblemReason? The refusal or failure reason, or null if permitted.
	 */
	private fun refusalOf(runnable: RunnableModifier, meshes: List<DrawableMesh>): ModifierProblemReason? {
		val refusal = runnable.kind.refusal ?: return null

		if (meshes.isEmpty()) {
			return null
		}

		val key = ModifierKey(runnable.owner, runnable.modifier.id)
		val known = previous?.refusalChecks?.get(key)?.takeIf { check -> check.holdsFor(runnable, meshes) }
		val problem =
			if (known != null) {
				known.problem
			} else {
				problemIn { refusal(meshes, runnable.modifier.settings)?.toProblemReason() }
			}
		refusalChecks[key] = RefusalCheck(runnable.kind, runnable.modifier.settings, meshes, problem)

		return problem
	}

	/**
	 * Applies [runnable] to [soFar], reusing the cached step when eligible.
	 *
	 * @param RunnableModifier runnable The modifier to apply.
	 * @param DrawableSoFar    soFar    The drawable's accumulated state.
	 */
	private fun apply(runnable: RunnableModifier, soFar: DrawableSoFar) {
		val drawable = soFar.authored
		val given = soFar.geometry ?: return
		val known = soFar.last?.steps?.firstOrNull { step -> canReuse(step, runnable, drawable, given) }
		val step = withMidpointsPlaced(known ?: run(runnable, drawable, given), drawable)
		soFar.add(step)
		step.problem?.let { reason -> problems.add(ModifierProblem(runnable.owner, runnable.modifier.id, drawable.id, reason)) }
	}

	/**
	 * Finalizes the evaluation record and output drawable after all modifiers run.
	 *
	 * @param DrawableSoFar soFar The drawable's accumulated state.
	 * @return ModifiedDrawable The evaluation record and resulting drawable.
	 */
	private fun modified(soFar: DrawableSoFar): ModifiedDrawable {
		val drawable = soFar.authored
		val geometry = soFar.geometry
		val last = soFar.last
		val result =
			when {
				geometry == soFar.authoredGeometry && drawable.modifiers.isEmpty() -> drawable
				last != null && last.authored === drawable && last.modified.geometry() == geometry -> last.modified
				geometry == null -> drawable.copy(modifiers = emptyList())
				else -> drawable.withGeometry(geometry).copy(modifiers = emptyList())
			}

		return ModifiedDrawable(drawable, soFar.steps, result)
	}

	/**
	 * Returns whether [known] can be reused for [runnable] and [geometry] without re-running the modifier.  Midpoint
	 * placement is still re-checked separately.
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
	 * @return ModifierStep The recorded step prior to midpoint placement.
	 */
	private fun run(runnable: RunnableModifier, drawable: Drawable, geometry: DrawableGeometry): ModifierStep {
		val requested = LinkedHashSet<DeformerId>()
		val modelSoFar by lazy(LazyThreadSafetyMode.NONE) { modelWith(drawable, geometry) }
		val input =
			ModifierInput(geometry, runnable.modifier.settings) { deformerId ->
				requested.add(deformerId)
				restPose.restsOf(modelSoFar, drawable.id, deformerId)
			}
		var made = geometry
		var midpointEnds = IntArray(0)
		val problem =
			problemIn {
				when (val result = runnable.kind.modify(input)) {
					is ModifierResult.Refused -> {
						result.toProblemReason()
					}

					is ModifierResult.Modified -> {
						val isUnchanged = result.geometry == geometry && result.midpointEnds.isEmpty()
						val mistake = if (isUnchanged) null else mistakeInResult(geometry, result, drawable)

						if (mistake == null) {
							made = result.geometry
							midpointEnds = result.midpointEnds
							null
						} else {
							ModifierProblemReason.Failed(mistake)
						}
					}
				}
			}
		val rests = if (requested.isEmpty()) null else restSources(drawable, geometry, requested)

		return ModifierStep(runnable.kind, runnable.modifier.settings, geometry, rests, made, midpointEnds, placement = null, returned = made, problem)
	}

	/**
	 * Places a step's midpoints on the default-pose edge midpoints.
	 *
	 * When a dependency edit leaves positions unchanged (e.g., a keyform at a different pose), the prior geometry instance
	 * is retained so downstream steps can be reused.
	 *
	 * @param ModifierStep step     The step to update.
	 * @param Drawable     drawable The target drawable.
	 * @return ModifierStep The step with placed midpoints, or [step] when unchanged or without midpoints.
	 */
	private fun withMidpointsPlaced(step: ModifierStep, drawable: Drawable): ModifierStep {
		if (step.midpointEnds.isEmpty()) {
			return step
		}

		// Earlier modifiers may have added skin weights referencing additional deformers.
		val carriers = drawable.withGeometry(step.given).carryingDeformers()
		val sources = authored.placementSources(listOf(drawable), glues = emptyList(), carriers)

		if (step.placement?.isSameAs(sources) == true) {
			return step
		}

		val placed = restPose.placeMidpoints(modelWith(drawable, step.given), drawable.id, step.made, step.midpointEnds)
		val returned = if (placed.isPlacedLike(step.returned)) step.returned else placed

		return ModifierStep(step.kind, step.settings, step.given, step.rests, step.made, step.midpointEnds, sources, returned, step.problem)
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

		return RestSources(requested, carriers, authored.deformersWithAncestors(carriers + requested), authored.parameters)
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
			deformer.modifiers.isEmpty() -> deformer
			previous != null && previous.authored.deformerById[deformer.id] === deformer -> previous.model.deformerById.getValue(deformer.id)
			else -> deformer.withModifiers(emptyList())
		}
}

/**
 * Runs a kind's code, reporting an exception as a failure.  Kinds may be plugin-provided, so a fault in one must not break
 * document evaluation.
 *
 * @param Function block Calls the kind and returns why it did not apply, or null on success.
 * @return ModifierProblemReason? What [block] returned, or the failure it threw.
 */
private inline fun problemIn(block: () -> ModifierProblemReason?): ModifierProblemReason? =
	try {
		block()
	} catch (fault: Exception) {
		ModifierProblemReason.Failed(fault.toString())
	}

/**
 * Returns this refusal as the reason a modifier did not apply.
 *
 * @return ModifierProblemReason The reason, with the same message.
 */
private fun ModifierResult.Refused.toProblemReason(): ModifierProblemReason = ModifierProblemReason.Refused(messageKey, arguments)

/**
 * Returns the first list in [earlier] with identical element references and order, or this list if none match,
 * preserving list instance identity when unchanged.
 *
 * @param List<TItem>? earlier Candidate lists to reuse.
 * @return List<TItem> The reused list or this list.
 */
private fun <TItem> List<TItem>.orSameListOf(vararg earlier: List<TItem>?): List<TItem> = earlier.firstOrNull { candidate -> candidate != null && hasSameItemsAs(candidate) } ?: this