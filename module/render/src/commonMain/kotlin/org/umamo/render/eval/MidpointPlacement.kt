package org.umamo.render.eval

import org.umamo.render.pointsHeld
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.carryingDeformers
import org.umamo.runtime.model.geometry
import org.umamo.runtime.model.withGeometry
import org.umamo.runtime.modifier.NOT_A_MIDPOINT
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/*
 * Midpoint placement at the default pose.
 *
 * Before subdivision, the mesh interpolates linearly along each edge, so a new midpoint must render
 * on that straight segment to avoid shifting the artwork.  Two effects move a naively interpolated
 * midpoint off its edge: a curved warp lattice maps the parametric midpoint off the straight segment,
 * and glue pulls each endpoint by its own weight while the midpoint has a different weight or none.
 */

/** Maximum rendered offset from the target edge position before a midpoint is adjusted, in pixels. */
private const val PLACED_TOLERANCE_PX = 0.05f

/** Maximum iterations for adjusting glued midpoint positions when convergence is slow. */
private const val GLUE_CORRECTIONS = 40

/**
 * Repositions midpoints so they render at the midpoint of their parent edges under the default
 * pose (before glue), updating every space that influences them.  Keyed offsets are left unchanged,
 * so each midpoint continues to move by the average of its endpoints.
 *
 * @param PuppetModel      model        The puppet containing the pre-split drawable.
 * @param DrawableId       drawableId   The drawable id.
 * @param DrawableGeometry split        The subdivided mesh with linearly interpolated midpoints.
 * @param IntArray         midpointEnds Two endpoint vertex indices per added vertex, or [NOT_A_MIDPOINT] twice.
 * @return DrawableGeometry The updated geometry, or [split] unchanged if no adjustment is needed or the
 *                          default pose hides the drawable.  Midpoints unreachable by a deformer stay interpolated.
 */
fun placeMidpointsAtRest(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry {
	val drawable = model.drawables.firstOrNull { candidate -> candidate.id == drawableId } ?: return split
	val before = withCarriersOf(model, listOf(drawable))
	val worldBefore = applyCpuDeform(before, preparePose(before, emptyMap())).worldPositions[drawableId] ?: return split
	val splitDrawable = drawable.withGeometry(split)
	val after = before.copy(drawables = listOf(splitDrawable))
	val inputs = preparePose(after, emptyMap())
	val worldAfter = applyCpuDeform(after, inputs).worldPositions[drawableId] ?: return split

	// Non-midpoint vertices keep their existing positions.
	val middles = worldAfter.copyOf()
	worldBefore.copyInto(middles)
	averageOverEnds(middles, midpointEnds)
	val corrections = correctionsTo(middles, worldAfter, midpointEnds)

	return if (corrections.vertices.isEmpty()) split else shifted(after, splitDrawable, split, inputs, corrections)
}

/**
 * Repositions midpoints of glued meshes so that, under the default pose, glue pulls each midpoint
 * by the average displacement of its endpoints.
 *
 * @param PuppetModel               model        The puppet containing one glue group and the glues within it.
 * @param Map<DrawableId, IntArray> midpointEnds Endpoint pairs for added vertices, keyed by drawable id.
 * @return Map<DrawableId, DrawableGeometry> Geometries whose midpoints moved, excluding meshes hidden at the default pose.
 */
fun placeGluedMidpointsAtRest(model: PuppetModel, midpointEnds: Map<DrawableId, IntArray>): Map<DrawableId, DrawableGeometry> {
	val group = withCarriersOf(model, model.drawables)
	val inputs = preparePose(group, emptyMap())
	val unglued = applyCpuDeform(group, PoseDeformInputs(inputs.drawables, glues = emptyList())).worldPositions
	// A mesh hidden at the default pose may rest far from its glue partner, producing an offset that
	// does not occur in any visible pose.
	val shownIds = inputs.drawables.filter { drawable -> drawable.opacity > 0f }.mapTo(HashSet()) { drawable -> drawable.drawableId }
	val endsByShown = midpointEnds.filterKeys { drawableId -> drawableId in unglued && drawableId in shownIds }
	val placed = placesBeforeGlue(unglued, inputs.glues, endsByShown)

	return buildMap {
		for (drawable in group.drawables) {
			val ends = endsByShown[drawable.id] ?: continue
			val geometry = drawable.geometry() ?: continue
			val corrections = correctionsTo(placed.getValue(drawable.id), unglued.getValue(drawable.id), ends)

			if (corrections.vertices.isNotEmpty()) {
				put(drawable.id, shifted(group, drawable, geometry, inputs, corrections))
			}
		}
	}
}

/**
 * Solves iteratively for pre-glue midpoint positions such that glue pulls each midpoint by the
 * average displacement of its endpoints.
 *
 * Because glued midpoints may pull on one another, each iteration adds the remaining error to the
 * pre-glue positions until the residual drops below tolerance.
 *
 * @param Map<DrawableId, FloatArray> unglued     Pre-glue vertex positions for the group, interleaved x, z.
 * @param List<GlueInputs>            glues       Glues active within the group.
 * @param Map<DrawableId, IntArray>   endsByShown Endpoint pairs for midpoints to adjust, keyed by drawable id.
 * @return Map<DrawableId, FloatArray> Adjusted pre-glue positions; non-midpoint vertices retain [unglued].
 */
private fun placesBeforeGlue(unglued: Map<DrawableId, FloatArray>, glues: List<GlueInputs>, endsByShown: Map<DrawableId, IntArray>): Map<DrawableId, FloatArray> {
	var places = unglued
	var drawn = glued(places, glues)
	var best = places
	var bestError = Float.MAX_VALUE
	// Only midpoints move, so the endpoint glue displacements remain constant across iterations.
	val wanted = endsByShown.mapValues { (drawableId, ends) -> pulledLikeTheirEnds(unglued.getValue(drawableId), drawn.getValue(drawableId), ends) }

	for (round in 0..GLUE_CORRECTIONS) {
		var error = 0f
		val corrected = places.toMutableMap()

		for ((drawableId, ends) in endsByShown) {
			val world = places.getValue(drawableId).copyOf()

			for (component in world.size - ends.size until world.size) {
				val missing = wanted.getValue(drawableId)[component] - drawn.getValue(drawableId)[component]
				world[component] += missing
				error = max(error, abs(missing))
			}

			corrected[drawableId] = world
		}

		// Diverging glue (e.g., over-weighted pairs that overshoot and swap vertices) gets worse if iteration continues.
		if (error >= bestError) {
			break
		}

		best = places
		bestError = error

		if (error <= PLACED_TOLERANCE_PX / 2f) {
			break
		}

		places = corrected
		drawn = glued(places, glues)
	}

	return best
}

/**
 * Applies glues to a copy of the group's vertex positions.
 *
 * @param Map<DrawableId, FloatArray> places Pre-glue vertex positions, interleaved x, z.
 * @param List<GlueInputs>            glues  Glues to apply.
 * @return Map<DrawableId, FloatArray> Post-glue vertex positions in new arrays.
 */
private fun glued(places: Map<DrawableId, FloatArray>, glues: List<GlueInputs>): Map<DrawableId, FloatArray> =
	places.mapValues { (_, world) -> world.copyOf() }.also { drawn -> applyGluesResolved(glues, drawn) }

/**
 * Computes target post-glue positions where each midpoint receives the average glue displacement of its endpoints.
 *
 * @param FloatArray unglued      Pre-glue vertex positions, interleaved x, z.
 * @param FloatArray glued        Post-glue vertex positions.
 * @param IntArray   midpointEnds Endpoint pairs for the added vertices.
 * @return FloatArray Target positions; non-midpoint vertices retain [glued].
 */
private fun pulledLikeTheirEnds(unglued: FloatArray, glued: FloatArray, midpointEnds: IntArray): FloatArray {
	val pull = FloatArray(glued.size) { component -> glued[component] - unglued[component] }
	averageOverEnds(pull, midpointEnds)

	return FloatArray(glued.size) { component -> unglued[component] + pull[component] }
}

/**
 * Replaces each midpoint's value in place with the average of its two endpoints, updating later midpoints after earlier ones.
 *
 * @param FloatArray values       Two components per vertex, with added vertices at the end.
 * @param IntArray   midpointEnds Endpoint pairs for the added vertices.
 */
private fun averageOverEnds(values: FloatArray, midpointEnds: IntArray) {
	val firstAdded = values.size - midpointEnds.size

	for (endsStart in midpointEnds.indices step 2) {
		val first = midpointEnds[endsStart]
		val second = midpointEnds[endsStart + 1]

		if (first != NOT_A_MIDPOINT) {
			values[firstAdded + endsStart] = (values[first * 2] + values[second * 2]) / 2f
			values[firstAdded + endsStart + 1] = (values[first * 2 + 1] + values[second * 2 + 1]) / 2f
		}
	}
}

/**
 * Builds a minimal puppet containing only [drawables], their carrier deformers, and the glues between them.
 *
 * @param PuppetModel    model     The source puppet.
 * @param List<Drawable> drawables The drawables to retain.
 * @return PuppetModel The restricted puppet.
 */
private fun withCarriersOf(model: PuppetModel, drawables: List<Drawable>): PuppetModel {
	val ids = drawables.mapTo(HashSet()) { drawable -> drawable.id }
	val carriers = drawables.flatMapTo(LinkedHashSet()) { drawable -> drawable.carryingDeformers() }
	val deformers = carriers.flatMapTo(LinkedHashSet()) { deformerId -> ancestorChain(model, deformerId) }

	return model.copy(drawables = drawables, deformers = deformers.toList(), glues = model.glues.filter { glue -> glue.meshA in ids && glue.meshB in ids })
}

/**
 * Added vertices whose rendered positions exceed [PLACED_TOLERANCE_PX] from their targets.
 *
 * @property IntArray   vertices Vertex indices, ascending.
 * @property FloatArray offsets  Required world-space offsets, interleaved x, z in [vertices] order.
 */
private class Corrections(val vertices: IntArray, val offsets: FloatArray)

/**
 * Computes world-space corrections for added vertices whose rendered error exceeds [PLACED_TOLERANCE_PX].
 *
 * @param FloatArray places       Target world-space positions.
 * @param FloatArray world        Current rendered world-space positions.
 * @param IntArray   midpointEnds Endpoint pairs for the added vertices.
 * @return Corrections Corrections exceeding the tolerance.
 */
private fun correctionsTo(places: FloatArray, world: FloatArray, midpointEnds: IntArray): Corrections {
	val vertices =
		((world.size - midpointEnds.size) / 2 until world.size / 2)
			.filter { vertexIndex -> hypot(places[vertexIndex * 2] - world[vertexIndex * 2], places[vertexIndex * 2 + 1] - world[vertexIndex * 2 + 1]) > PLACED_TOLERANCE_PX }
			.toIntArray()
	val offsets =
		FloatArray(vertices.size * 2) { slot ->
			val component = vertices[slot / 2] * 2 + slot % 2
			places[component] - world[component]
		}

	return Corrections(vertices, offsets)
}

/**
 * Vertices of a mesh positioned by a single deformer or its parent at the default pose.
 *
 * @property ParentSpaceMapping mapping      The deformer's parent-space mapping.
 * @property FloatArray         posed        Posed local-space positions, interleaved x, y.
 * @property IntArray           slotByVertex Mesh vertex index to slot in [posed], or -1 if absent.
 */
private class PlacedVertices(val mapping: ParentSpaceMapping, val posed: FloatArray, val slotByVertex: IntArray) {
	/**
	 * Computes the local-space shifts required to realize [corrections] in world space.
	 *
	 * @param Corrections corrections Required world-space offsets.
	 * @return FloatArray Local-space shifts interleaved in [Corrections.vertices] order: 0 for vertices
	 *                    not in this space, and NaN for vertices whose target is unreachable.
	 */
	fun shiftsFor(corrections: Corrections): FloatArray {
		val members = corrections.vertices.indices.filter { index -> slotByVertex[corrections.vertices[index]] >= 0 }
		val local = FloatArray(members.size * 2) { component -> posed[slotByVertex[corrections.vertices[members[component / 2]]] * 2 + component % 2] }
		val target = mapping.localToWorld(local)

		for (component in target.indices) {
			target[component] += corrections.offsets[members[component / 2] * 2 + component % 2]
		}

		val placed = mapping.worldToLocalLinearized(target, local, members.indices.toSet())
		val held = mapping.pointsHeld(placed, target)
		val shifts = FloatArray(corrections.offsets.size)

		for (component in placed.indices) {
			shifts[members[component / 2] * 2 + component % 2] = if (held[component / 2]) placed[component] - local[component] else Float.NaN
		}

		return shifts
	}

	/**
	 * Returns a copy of [positions] with [shifts] applied to the matching vertex slots.
	 *
	 * @param FloatArray  positions   Positions matching the layout of [posed].
	 * @param Corrections corrections Corrections supplying the vertex indices.
	 * @param FloatArray  shifts      Local-space shifts in [Corrections.vertices] order.
	 * @return FloatArray A new array with the shifts applied.
	 */
	fun moved(positions: FloatArray, corrections: Corrections, shifts: FloatArray): FloatArray {
		val moved = positions.copyOf()

		for ((index, vertexIndex) in corrections.vertices.withIndex()) {
			val slot = slotByVertex[vertexIndex]

			if (slot >= 0) {
				moved[slot * 2] += shifts[index * 2]
				moved[slot * 2 + 1] += shifts[index * 2 + 1]
			}
		}

		return moved
	}
}

/**
 * Applies [corrections] to [split] in both the parent space and each influencing deformer's space.
 *
 * @param PuppetModel      model       The puppet used to evaluate default parameter values.
 * @param Drawable         drawable    The drawable owning the split mesh.
 * @param DrawableGeometry split       The split geometry.
 * @param PoseDeformInputs inputs      Evaluated default pose inputs.
 * @param Corrections      corrections Required world-space offsets.
 * @return DrawableGeometry The geometry with corrected vertex positions.
 */
private fun shifted(model: PuppetModel, drawable: Drawable, split: DrawableGeometry, inputs: PoseDeformInputs, corrections: Corrections): DrawableGeometry {
	val skin = split.skin
	val paramValue = PoseParameters(model, emptyMap()).paramValue
	val parentPlaced = placedByParent(drawable, split, inputs, paramValue)
	val influencePlaced = skin?.influences.orEmpty().map { influence -> placedByInfluence(influence, split.mesh.vertexCount, inputs, paramValue) }
	val parentShifts = parentPlaced?.shiftsFor(corrections)
	val influenceShifts = influencePlaced.map { placed -> placed?.shiftsFor(corrections) }

	// Skip vertices unreachable in any influencing space so they are not shifted inconsistently across spaces.
	for (component in corrections.offsets.indices step 2) {
		val allShifts = influenceShifts + parentShifts

		if (allShifts.any { shifts -> shifts != null && (shifts[component].isNaN() || shifts[component + 1].isNaN()) }) {
			allShifts.forEach { shifts -> shifts?.fill(0f, component, component + 2) }
		}
	}

	val mesh = if (parentPlaced == null || parentShifts == null) split.mesh else split.mesh.withLocalMoved { positions -> parentPlaced.moved(positions, corrections, parentShifts) }
	val rests =
		skin?.influences.orEmpty().mapIndexed { index, influence ->
			val placed = influencePlaced[index]
			val shifts = influenceShifts[index]

			if (placed == null || shifts == null) influence.restPositions else placed.moved(influence.restPositions, corrections, shifts)
		}

	return split.copy(mesh = mesh, skin = skin?.withRestPositions(rests))
}

/**
 * Collects the vertices that retain nonzero weight on the drawable's parent deformer.
 *
 * @param Drawable         drawable   The drawable owning the split mesh.
 * @param DrawableGeometry split      The split geometry.
 * @param PoseDeformInputs inputs     Evaluated default pose inputs.
 * @param Function         paramValue Parameter id to default value lookup.
 * @return PlacedVertices? The parent-weighted vertices, or null if the parent is inactive at the default pose.
 */
private fun placedByParent(drawable: Drawable, split: DrawableGeometry, inputs: PoseDeformInputs, paramValue: (ParameterId) -> Float): PlacedVertices? {
	val mapping = mappingOver(drawable) { deformerId -> inputs.deformerWorlds[deformerId] } ?: return null
	val posed = localPosedOver(drawable, paramValue) ?: return null
	val skin = split.skin

	return PlacedVertices(mapping, posed, IntArray(split.mesh.vertexCount) { vertexIndex -> if (skin == null || skin.parentWeightAt(vertexIndex) > 0f) vertexIndex else -1 })
}

/**
 * Collects the vertices weighted to a single skin influence.
 *
 * @param SkinInfluence    influence   The deformer influence.
 * @param Int              vertexCount The mesh's vertex count.
 * @param PoseDeformInputs inputs      Evaluated default pose inputs.
 * @param Function         paramValue  Parameter id to default value lookup.
 * @return PlacedVertices? The influence's vertices, or null if the deformer is inactive at the default pose.
 */
private fun placedByInfluence(influence: SkinInfluence, vertexCount: Int, inputs: PoseDeformInputs, paramValue: (ParameterId) -> Float): PlacedVertices? {
	val world = inputs.deformerWorlds[influence.deformerId] ?: return null
	val grid = influence.offsetGrid
	val posed = if (grid == null) influence.restPositions else sampleMeshLocal(grid, influence.restPositions, paramValue) ?: return null
	val slotByVertex = IntArray(vertexCount) { -1 }
	influence.vertices.forEachIndexed { memberIndex, vertexIndex -> slotByVertex[vertexIndex] = memberIndex }

	return PlacedVertices(ParentSpaceMapping(world), posed, slotByVertex)
}

/**
 * Returns a copy of this mesh with [move] applied to its keyform-space base and default positions,
 * and to canvas positions when they alias the base array.
 *
 * @param Function move Returns a shifted copy of a position array.
 * @return DrawableMesh The updated mesh.
 */
private fun DrawableMesh.withLocalMoved(move: (FloatArray) -> FloatArray): DrawableMesh {
	val movedLocal = move(localPositions)

	return withPositions(if (positions === localPositions) movedLocal else positions, movedLocal, defaultMovedWith(movedLocal, move))
}