package org.umamo.runtime.modifier

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.carryingDeformers
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.geometry
import org.umamo.runtime.model.glueGroups
import org.umamo.runtime.model.parentPartByPart
import org.umamo.runtime.model.partByDrawable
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
 * Evaluation record for one drawable.
 *
 * @property Drawable           authored The unmodified source drawable.
 * @property List<ModifierStep> steps    Per-modifier steps executed in order.
 * @property Drawable           modified The resulting drawable, before glue midpoint placement.
 */
internal class ModifiedDrawable(
	val authored: Drawable,
	val steps: List<ModifierStep>,
	val modified: Drawable,
) {
	/**
	 * Returns the endpoint pairs of all vertices added by the steps, in order, matching [ModifierResult.Modified.midpointEnds].
	 *
	 * @return IntArray Two endpoint indices per added vertex, or an empty array if no step recorded midpoints.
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
 * @property DrawableGeometry           made         Raw geometry returned by the kind (equal to [given] when the modifier did not apply).
 * @property IntArray                   midpointEnds Endpoint pairs of the added vertices, as in [ModifierResult.Modified.midpointEnds].
 * @property PlacementSources?          placement    Dependencies for midpoint placement, or null when unplaced.
 * @property DrawableGeometry           returned     The output geometry: [made] with its midpoints placed.
 * @property ModifierProblemReason?     problem      Reason the modifier did not apply, or null on success.
 */
internal class ModifierStep(
	val kind: ModifierKind,
	val settings: Map<String, ModifierValue>,
	val given: DrawableGeometry,
	val rests: RestSources?,
	val made: DrawableGeometry,
	val midpointEnds: IntArray,
	val placement: PlacementSources?,
	val returned: DrawableGeometry,
	val problem: ModifierProblemReason?,
)

/**
 * Identifies a modifier within a puppet, since modifier ids are only unique within a single owner's stack.
 *
 * @property ModifierOwner owner      The owning object.
 * @property ModifierId    modifierId The modifier's id within the owner's stack.
 */
internal data class ModifierKey(val owner: ModifierOwner, val modifierId: ModifierId)

/**
 * Cached [ModifierKind.refusal] verdict for one modifier, reused while target mesh topology is unchanged.
 *
 * @property ModifierKind               kind     The modifier kind.
 * @property Map<String, ModifierValue> settings The modifier's settings map.
 * @property List<DrawableMesh>         meshes   The target meshes passed to the refusal check.
 * @property ModifierProblemReason?     problem  The refusal or failure reason, or null if permitted.
 */
internal class RefusalCheck(
	val kind: ModifierKind,
	val settings: Map<String, ModifierValue>,
	val meshes: List<DrawableMesh>,
	val problem: ModifierProblemReason?,
) {
	/**
	 * Returns whether this cached verdict still applies without re-running the check.
	 *
	 * @param RunnableModifier   runnable  The modifier to check.
	 * @param List<DrawableMesh> newMeshes The current target meshes.
	 * @return Boolean True when the kind, settings, and every mesh's topology match.
	 */
	fun holdsFor(runnable: RunnableModifier, newMeshes: List<DrawableMesh>): Boolean =
		kind === runnable.kind &&
			settings == runnable.modifier.settings &&
			meshes.size == newMeshes.size &&
			meshes.indices.all { index -> meshes[index].isConnectedLike(newMeshes[index]) }
}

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
 * Dependencies (other than mesh geometry) affecting where drawables are placed in the default pose.
 *
 * @property List<Drawable>  drawables  The drawables (opacity included).
 * @property List<Glue>      glues      The glues between them.
 * @property List<Deformer>  chains     Each carrying deformer and all its ancestors.
 * @property List<Parameter> parameters Model parameters defining the default pose.
 */
internal class PlacementSources(
	val drawables: List<Drawable>,
	val glues: List<Glue>,
	val chains: List<Deformer>,
	val parameters: List<Parameter>,
) {
	/**
	 * Returns whether [other] would produce identical default-pose placement.
	 *
	 * @param PlacementSources other The dependencies to compare against.
	 * @return Boolean True when all dependencies match.
	 */
	fun isSameAs(other: PlacementSources): Boolean =
		drawables.hasSameItemsAs(other.drawables) && glues.hasSameItemsAs(other.glues) && chains.hasSameItemsAs(other.chains) && parameters === other.parameters
}

/**
 * Cached midpoint-placement record for a connected group of glued meshes.
 *
 * @property PlacementSources          sources    Placement dependencies for the group's post-modifier drawables.
 * @property Map<DrawableId, Drawable> placedById Drawables whose midpoints were adjusted by glue placement.
 */
internal class GluedGroup(val sources: PlacementSources, val placedById: Map<DrawableId, Drawable>)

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
	val hasModifiers =
		parts.any { part -> part.modifiers.isNotEmpty() } ||
			deformers.any { deformer -> deformer.modifiers.isNotEmpty() } ||
			drawables.any { drawable -> drawable.modifiers.isNotEmpty() }

	if (!hasModifiers) {
		return ModifiedPuppet(this, problems = emptyList(), unevenSeams = emptyList(), authored = this, drawablesById = emptyMap(), gluesByAuthored = emptyMap(), gluedGroups = emptyList(), refusalChecks = emptyMap())
	}

	return ModifierRun(this, kinds, use, restPose, previous).result()
}

/**
 * A modifier enabled for the current [ModifierUse] whose kind is registered and accepts its owner.
 *
 * @property ModifierOwner  owner    The owning object.
 * @property ObjectModifier modifier The modifier entry.
 * @property ModifierKind   kind     The resolved modifier kind.
 */
internal class RunnableModifier(val owner: ModifierOwner, val modifier: ObjectModifier, val kind: ModifierKind)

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
 * @property Map             kinds    Registered modifier kinds.
 * @property ModifierUse     use      Target evaluation context.
 * @property RestPose        restPose Default-pose queries and midpoint placement.
 * @property ModifiedPuppet? previous Prior result for incremental reuse, or null.
 */
private class ModifierRun(
	private val authored: PuppetModel,
	private val kinds: Map<ModifierKindId, ModifierKind>,
	private val use: ModifierUse,
	private val restPose: RestPose,
	private val previous: ModifiedPuppet?,
) {
	private val problems = ArrayList<ModifierProblem>()
	private val refusalChecks = HashMap<ModifierKey, RefusalCheck>()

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

		val drawablesById = modifiedDrawables()
		val drawablesBeforeGlue = authored.drawables.map { drawable -> drawablesById[drawable.id]?.modified ?: drawable }
		val gluedEndsById = gluedMidpointEnds(drawablesById)
		val gluesByAuthored = modifiedGlues(drawablesBeforeGlue, gluedEndsById)
		val glues = authored.glues.map { glue -> gluesByAuthored[glue]?.modified ?: glue }
		val gluedGroups = gluedGroups(drawablesBeforeGlue, glues, gluedEndsById)
		val placedById = HashMap<DrawableId, Drawable>()
		gluedGroups.forEach { group -> placedById.putAll(group.placedById) }
		val drawables = drawablesBeforeGlue.map { drawable -> placedById[drawable.id] ?: drawable }
		val model =
			authored.copy(
				parts = authored.parts.map { part -> withoutModifiers(part) }.orSameListOf(authored.parts, previous?.model?.parts),
				deformers = authored.deformers.map { deformer -> withoutModifiers(deformer) }.orSameListOf(authored.deformers, previous?.model?.deformers),
				drawables = drawables.orSameListOf(authored.drawables, previous?.model?.drawables),
				glues = glues.orSameListOf(authored.glues, previous?.model?.glues),
			)
		val unevenSeams = authored.glues.filter { glue -> gluesByAuthored[glue]?.isUneven == true }.map { glue -> UnevenSeam(glue.meshA, glue.meshB) }.distinct()

		return ModifiedPuppet(model, problems, unevenSeams, authored, drawablesById, gluesByAuthored, gluedGroups, refusalChecks)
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
			val owners = ownersReaching(drawable)

			if (owners.isNotEmpty() || drawable.modifiers.isNotEmpty()) {
				val soFar = DrawableSoFar(drawable, previous?.drawablesById?.get(drawable.id))
				soFarById[drawable.id] = soFar
				owners.forEach { owner -> reachedByOwner.getOrPut(owner) { ArrayList() }.add(soFar) }
			}
		}

		for (owner in ownersInOrder()) {
			// A drawable without a mesh has no geometry to modify.
			val reached = reachedByOwner[owner].orEmpty().filter { soFar -> soFar.geometry != null }

			for (runnable in runnableByOwner.getValue(owner)) {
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
	 * Returns runnable modifier owners in evaluation order: drawables, then deformers, then parts, innermost first.
	 *
	 * @return List<ModifierOwner> Owners ordered so each precedes its ancestors on every mesh.
	 */
	private fun ownersInOrder(): List<ModifierOwner> =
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
				try {
					refusal(meshes, runnable.modifier.settings)?.let { refused -> ModifierProblemReason.Refused(refused.messageKey, refused.arguments) }
				} catch (fault: Exception) {
					ModifierProblemReason.Failed(fault.toString())
				}
			}
		refusalChecks[key] = RefusalCheck(runnable.kind, runnable.modifier.settings, meshes, problem)

		return problem
	}

	/**
	 * Collects added-vertex endpoint pairs for each glued mesh that gained midpoints.
	 *
	 * @param Map<DrawableId, ModifiedDrawable> drawablesById Evaluation records for modified drawables.
	 * @return Map<DrawableId, IntArray> Endpoint pairs per glued drawable with added midpoints.
	 */
	private fun gluedMidpointEnds(drawablesById: Map<DrawableId, ModifiedDrawable>): Map<DrawableId, IntArray> =
		buildMap {
			for (drawableId in authored.glues.flatMapTo(LinkedHashSet()) { glue -> listOf(glue.meshA, glue.meshB) }) {
				val ends = drawablesById[drawableId]?.midpointEnds()

				if (ends != null && ends.isNotEmpty()) {
					put(drawableId, ends)
				}
			}
		}

	/**
	 * Propagates each glue onto added midpoints, reusing prior results while both meshes' splits match.
	 *
	 * @param List<Drawable>            drawables All drawables after modifier evaluation.
	 * @param Map<DrawableId, IntArray> endsById  Added-vertex endpoint pairs per glued drawable.
	 * @return Map<Glue, ModifiedGlue> Propagated glue records keyed by authored glue.
	 */
	private fun modifiedGlues(drawables: List<Drawable>, endsById: Map<DrawableId, IntArray>): Map<Glue, ModifiedGlue> {
		if (endsById.isEmpty()) {
			return emptyMap()
		}

		val meshById = HashMap<DrawableId, GluedMesh>()

		for (drawable in drawables) {
			drawable.mesh?.let { mesh -> meshById[drawable.id] = GluedMesh(mesh, endsById[drawable.id] ?: IntArray(0)) }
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
					// Replace mesh references so the cache does not retain superseded mesh instances.
					ModifiedGlue(meshA, meshB, last.modified, last.isUneven)
				} else {
					glue.onMidpoints(meshA, meshB)
				}
		}

		return modified
	}

	/**
	 * Positions midpoints for each connected group of glued meshes at the default pose, reusing unchanged groups.
	 *
	 * @param List<Drawable>            drawables All drawables after modifier evaluation.
	 * @param List<Glue>                glues     Glues propagated onto added midpoints.
	 * @param Map<DrawableId, IntArray> endsById  Added-vertex endpoint pairs per glued drawable.
	 * @return List<GluedGroup> Placement records for groups containing at least one split mesh.
	 */
	private fun gluedGroups(drawables: List<Drawable>, glues: List<Glue>, endsById: Map<DrawableId, IntArray>): List<GluedGroup> {
		if (endsById.isEmpty()) {
			return emptyList()
		}

		// Members of a connected group share a single Set instance.
		val groups = authored.glueGroups().values.distinct().filter { group -> group.any { drawableId -> drawableId in endsById } }

		return groups.map { group ->
			val sources = placementSources(drawables.filter { drawable -> drawable.id in group }, glues.filter { glue -> glue.meshA in group })
			val known = previous?.gluedGroups?.firstOrNull { last -> last.sources.isSameAs(sources) }

			known ?: gluedGroup(sources, endsById.filterKeys { drawableId -> drawableId in group })
		}
	}

	/**
	 * Places the midpoints of one group of glued meshes.
	 *
	 * @param PlacementSources          sources  Placement dependencies for the group.
	 * @param Map<DrawableId, IntArray> endsById Added-vertex endpoint pairs per split drawable in the group.
	 * @return GluedGroup The placement record.
	 */
	private fun gluedGroup(sources: PlacementSources, endsById: Map<DrawableId, IntArray>): GluedGroup {
		val geometryById = restPose.placeGluedMidpoints(authored.copy(drawables = sources.drawables, glues = sources.glues), endsById)
		val placedById = HashMap<DrawableId, Drawable>()

		for (drawable in sources.drawables) {
			geometryById[drawable.id]?.let { geometry -> placedById[drawable.id] = withPlacedGeometry(drawable, geometry) }
		}

		return GluedGroup(sources, placedById)
	}

	/**
	 * Applies glue-placed geometry to [drawable], reusing the prior instance when vertex positions are unchanged.
	 *
	 * @param Drawable         drawable The drawable before glue midpoint placement.
	 * @param DrawableGeometry geometry The geometry after glue midpoint placement.
	 * @return Drawable The drawable carrying the placed geometry.
	 */
	private fun withPlacedGeometry(drawable: Drawable, geometry: DrawableGeometry): Drawable {
		val last = previous?.gluedGroups?.firstOrNull { group -> drawable.id in group.placedById }
		val lastGiven = last?.sources?.drawables?.first { candidate -> candidate.id == drawable.id }
		val lastPlaced = last?.placedById?.get(drawable.id)
		val lastGeometry = lastPlaced?.geometry()

		return when {
			lastGeometry == null || lastGiven?.geometry() != drawable.geometry() || !lastGeometry.isPlacedLike(geometry) -> drawable.withGeometry(geometry)
			lastGiven === drawable -> lastPlaced
			else -> drawable.withGeometry(lastGeometry)
		}
	}

	/**
	 * Captures default-pose placement dependencies for [drawables] and [glues].
	 *
	 * @param List<Drawable> drawables The target drawables.
	 * @param List<Glue>     glues     The glues connecting them.
	 * @return PlacementSources The captured dependencies.
	 */
	private fun placementSources(drawables: List<Drawable>, glues: List<Glue>): PlacementSources {
		val carriers = drawables.flatMapTo(LinkedHashSet()) { drawable -> drawable.carryingDeformers() }

		return PlacementSources(drawables, glues, carriers.flatMap { deformerId -> authored.deformerChain(deformerId) }, authored.parameters)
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
	 * Collects the owners of the runnable modifiers reaching [drawable].  Meshes that are only weighted to a deformer are
	 * excluded.
	 *
	 * @param Drawable drawable The target drawable.
	 * @return List<ModifierOwner> The owners.
	 */
	private fun ownersReaching(drawable: Drawable): List<ModifierOwner> {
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
						made = result.geometry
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
		val chains = drawable.withGeometry(step.given).carryingDeformers().flatMap { deformerId -> authored.deformerChain(deformerId) }
		val sources = PlacementSources(listOf(drawable), glues = emptyList(), chains, authored.parameters)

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
 * Returns whether two geometries have identical vertex and rest positions.
 *
 * @param DrawableGeometry other The geometry to compare against.
 * @return Boolean True when every position and rest position matches.
 */
private fun DrawableGeometry.isPlacedLike(other: DrawableGeometry): Boolean {
	val influences = skin?.influences.orEmpty()
	val otherInfluences = other.skin?.influences.orEmpty()

	return mesh.positions.contentEquals(other.mesh.positions) &&
		mesh.localPositions.contentEquals(other.mesh.localPositions) &&
		mesh.defaultPositions.contentEquals(other.mesh.defaultPositions) &&
		influences.indices.all { index -> influences[index].restPositions.contentEquals(otherInfluences[index].restPositions) }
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