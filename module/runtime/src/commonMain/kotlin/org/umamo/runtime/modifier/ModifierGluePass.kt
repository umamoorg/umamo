package org.umamo.runtime.modifier

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.geometry
import org.umamo.runtime.model.glueGroups
import org.umamo.runtime.model.withGeometry

/**
 * A puppet's drawables and glues once glue covers the added midpoints.
 *
 * @property List<Drawable>          drawables       All drawables, with the midpoints of glued meshes placed.
 * @property List<Glue>              glues           All glues, propagated onto added midpoints.
 * @property Map<Glue, ModifiedGlue> gluesByAuthored Per-glue records for glues on a mesh that gained midpoints.
 * @property List<GluedGroup>        gluedGroups     Per-group records for glued meshes that gained midpoints.
 */
internal class GluedResult(
	val drawables: List<Drawable>,
	val glues: List<Glue>,
	val gluesByAuthored: Map<Glue, ModifiedGlue>,
	val gluedGroups: List<GluedGroup>,
)

/**
 * Propagates glues onto added midpoints and places the midpoints of glued meshes.  Runs after every mesh is split, since
 * both need all the meshes a glue joins.
 *
 * @property PuppetModel     authored The unmodified source puppet.
 * @property RestPose        restPose Default-pose queries and midpoint placement.
 * @property ModifiedPuppet? previous Prior result for incremental reuse, or null.
 */
internal class ModifierGluePass(
	private val authored: PuppetModel,
	private val restPose: RestPose,
	private val previous: ModifiedPuppet?,
) {
	/**
	 * Runs the pass over the puppet's drawables.
	 *
	 * @param List<Drawable>                    drawables     All drawables after modifier evaluation.
	 * @param Map<DrawableId, ModifiedDrawable> drawablesById Evaluation records for modified drawables.
	 * @return GluedResult The drawables and glues, with the records the next run reuses.
	 */
	fun result(drawables: List<Drawable>, drawablesById: Map<DrawableId, ModifiedDrawable>): GluedResult {
		val endsById = gluedMidpointEnds(drawablesById)
		val gluesByAuthored = modifiedGlues(drawables, endsById)
		val glues = authored.glues.map { glue -> gluesByAuthored[glue]?.modified ?: glue }
		val gluedGroups = gluedGroups(drawables, glues, endsById)
		val placedById = HashMap<DrawableId, Drawable>()
		gluedGroups.forEach { group -> placedById.putAll(group.placedById) }

		return GluedResult(drawables.map { drawable -> placedById[drawable.id] ?: drawable }, glues, gluesByAuthored, gluedGroups)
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
			val sources = authored.placementSources(drawables.filter { drawable -> drawable.id in group }, glues.filter { glue -> glue.meshA in group })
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
}