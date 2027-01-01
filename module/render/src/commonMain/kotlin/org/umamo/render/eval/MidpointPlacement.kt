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
 * Where a midpoint has to be for the art to stay still at the default pose.
 *
 * The mesh as it was draws everything between two vertices on a straight edge, so that is where the vertex between them
 * goes.  Two things would take it elsewhere.  Halfway in a bent warp's space is drawn beside the edge.  And glue pulls the
 * ends of an edge, each by its own weight, while the midpoint has a weight of its own or none.
 */

/** How far from its place a midpoint may be drawn before it is moved, in pixels. */
private const val PLACED_TOLERANCE_PX = 0.05f

/** How often the places of glued midpoints are corrected at most.  A glue that closes a tenth less than its whole seam leaves nine tenths of the error each time. */
private const val GLUE_CORRECTIONS = 40

/**
 * Moves midpoints to where the default pose draws the middle of their edges before glue, in every space that holds them.
 * Keyed offsets are left as they are, so each midpoint still moves by the average of its ends.
 *
 * @param PuppetModel      model        The puppet, with the drawable as it was before the split.
 * @param DrawableId       drawableId   The drawable.
 * @param DrawableGeometry split        Its mesh with the midpoints added halfway in every space.
 * @param IntArray         midpointEnds Two vertices per added vertex, or [NOT_A_MIDPOINT] twice.
 * @return DrawableGeometry The mesh with its midpoints placed, or [split] itself when none has to move or the default pose
 *                          does not show the drawable.  A midpoint stays halfway where a deformer cannot reach its place.
 */
fun placeMidpointsAtRest(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry {
	val drawable = model.drawables.firstOrNull { candidate -> candidate.id == drawableId } ?: return split
	val before = withCarriersOf(model, listOf(drawable))
	val worldBefore = applyCpuDeform(before, preparePose(before, emptyMap())).worldPositions[drawableId] ?: return split
	val splitDrawable = drawable.withGeometry(split)
	val after = before.copy(drawables = listOf(splitDrawable))
	val inputs = preparePose(after, emptyMap())
	val worldAfter = applyCpuDeform(after, inputs).worldPositions[drawableId] ?: return split

	// A vertex that is no midpoint stays where the kind put it.
	val middles = worldAfter.copyOf()
	worldBefore.copyInto(middles)
	averageOverEnds(middles, midpointEnds)
	val corrections = correctionsTo(middles, worldAfter, midpointEnds)

	return if (corrections.vertices.isEmpty()) split else shifted(after, splitDrawable, split, inputs, corrections)
}

/**
 * Moves the midpoints of glued meshes so that, at the default pose, glue pulls each by the average of what it pulls the
 * two ends.
 *
 * @param PuppetModel               model        The puppet, holding only the meshes of one group and the glues between them.
 * @param Map<DrawableId, IntArray> midpointEnds The ends of the vertices added to each mesh that has midpoints.
 * @return Map<DrawableId, DrawableGeometry> The meshes of which a midpoint had to move, none that the default pose hides.
 */
fun placeGluedMidpointsAtRest(model: PuppetModel, midpointEnds: Map<DrawableId, IntArray>): Map<DrawableId, DrawableGeometry> {
	val group = withCarriersOf(model, model.drawables)
	val inputs = preparePose(group, emptyMap())
	val unglued = applyCpuDeform(group, PoseDeformInputs(inputs.drawables, glues = emptyList())).worldPositions
	// A mesh that fades in at another pose may rest far from what it is glued to, and its glue then pulls it by a distance
	// that no pose showing it has.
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
 * Finds where midpoints have to be before glue pulls at them to end up pulled by the average of their ends.
 *
 * A glued midpoint is pulled toward another that is being placed too, so the places are corrected by what is still wrong
 * until little is.
 *
 * @param Map<DrawableId, FloatArray> unglued     Every vertex of the group before glue, interleaved x, z.
 * @param List<GlueInputs>            glues       The glues of the group.
 * @param Map<DrawableId, IntArray>   endsByShown The ends of the midpoints to place, by mesh.
 * @return Map<DrawableId, FloatArray> The places before glue, [unglued]'s own for everything that is no such midpoint.
 */
private fun placesBeforeGlue(unglued: Map<DrawableId, FloatArray>, glues: List<GlueInputs>, endsByShown: Map<DrawableId, IntArray>): Map<DrawableId, FloatArray> {
	var places = unglued
	var drawn = glued(places, glues)
	var best = places
	var bestError = Float.MAX_VALUE
	// Only midpoints are moved, so what glue does to the ends holds for every round.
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

		// Glue that swaps its two vertices rather than closing the gap is pushed further off by this.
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
 * Where glue puts the vertices of a group.
 *
 * @param Map<DrawableId, FloatArray> places The vertices before glue, interleaved x, z.
 * @param List<GlueInputs>            glues  The glues.
 * @return Map<DrawableId, FloatArray> The vertices after it, in new arrays.
 */
private fun glued(places: Map<DrawableId, FloatArray>, glues: List<GlueInputs>): Map<DrawableId, FloatArray> =
	places.mapValues { (_, world) -> world.copyOf() }.also { drawn -> applyGluesResolved(glues, drawn) }

/**
 * Where the vertices of a mesh go when glue pulls every midpoint by the average of its ends.
 *
 * @param FloatArray unglued      The vertices before glue, interleaved x, z.
 * @param FloatArray glued        The same vertices after it.
 * @param IntArray   midpointEnds The ends of the added vertices.
 * @return FloatArray The places: [glued]'s own for every vertex that is no midpoint.
 */
private fun pulledLikeTheirEnds(unglued: FloatArray, glued: FloatArray, midpointEnds: IntArray): FloatArray {
	val pull = FloatArray(glued.size) { component -> glued[component] - unglued[component] }
	averageOverEnds(pull, midpointEnds)

	return FloatArray(glued.size) { component -> unglued[component] + pull[component] }
}

/**
 * Sets every midpoint's value to the average of its ends, the later ones on top of the earlier.
 *
 * @param FloatArray values       Two components per vertex, the added ones last.
 * @param IntArray   midpointEnds The ends of the added vertices.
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
 * A puppet with only some drawables and the deformers that carry them, to evaluate no more than that.
 *
 * @param PuppetModel    model     The puppet.
 * @param List<Drawable> drawables The drawables.
 * @return PuppetModel The smaller puppet, with the glues between them.
 */
private fun withCarriersOf(model: PuppetModel, drawables: List<Drawable>): PuppetModel {
	val ids = drawables.mapTo(HashSet()) { drawable -> drawable.id }
	val carriers = drawables.flatMapTo(LinkedHashSet()) { drawable -> drawable.carryingDeformers() }
	val deformers = carriers.flatMapTo(LinkedHashSet()) { deformerId -> ancestorChain(model, deformerId) }

	return model.copy(drawables = drawables, deformers = deformers.toList(), glues = model.glues.filter { glue -> glue.meshA in ids && glue.meshB in ids })
}

/**
 * The added vertices that are not drawn where they belong.
 *
 * @property IntArray   vertices The vertices, ascending.
 * @property FloatArray offsets  How far each has to move on screen, interleaved x, z in the order of [vertices].
 */
private class Corrections(val vertices: IntArray, val offsets: FloatArray)

/**
 * Compares where the added vertices are drawn with where they belong.
 *
 * @param FloatArray places       Where each vertex belongs.
 * @param FloatArray world        Where each is drawn.
 * @param IntArray   midpointEnds The ends of the added vertices.
 * @return Corrections The moves past the tolerance.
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
 * The vertices of a mesh that one deformer places, or its parent, at the default pose.
 *
 * @property ParentSpaceMapping mapping      The deformer's space.
 * @property FloatArray         posed        The vertices in it, interleaved.
 * @property IntArray           slotByVertex Each mesh vertex's index in [posed], or -1 for one that is not there.
 */
private class PlacedVertices(val mapping: ParentSpaceMapping, val posed: FloatArray, val slotByVertex: IntArray) {
	/**
	 * How far each vertex has to move within the space to move by its correction on screen.
	 *
	 * @param Corrections corrections The moves on screen.
	 * @return FloatArray The moves, interleaved in the order of [Corrections.vertices]: 0 for a vertex that is not in the
	 *                    space, and NaN for one whose place the space does not reach.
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
	 * Adds [shifts] to one set of positions.
	 *
	 * @param FloatArray  positions   The positions, one per vertex of [posed].
	 * @param Corrections corrections The moves on screen.
	 * @param FloatArray  shifts      The moves within the space.
	 * @return FloatArray The moved positions, a new array.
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
 * Moves the vertices of a split mesh by their corrections, in the parent's space and in that of each deformer they are
 * weighted to.
 *
 * @param PuppetModel      model       The puppet the inputs were prepared from, for its parameters.
 * @param Drawable         drawable    The drawable with the split mesh.
 * @param DrawableGeometry split       That mesh.
 * @param PoseDeformInputs inputs      The default pose.
 * @param Corrections      corrections The moves on screen.
 * @return DrawableGeometry The mesh with the vertices moved.
 */
private fun shifted(model: PuppetModel, drawable: Drawable, split: DrawableGeometry, inputs: PoseDeformInputs, corrections: Corrections): DrawableGeometry {
	val skin = split.skin
	val paramValue = PoseParameters(model, emptyMap()).paramValue
	val parentPlaced = placedByParent(drawable, split, inputs, paramValue)
	val influencePlaced = skin?.influences.orEmpty().map { influence -> placedByInfluence(influence, split.mesh.vertexCount, inputs, paramValue) }
	val parentShifts = parentPlaced?.shiftsFor(corrections)
	val influenceShifts = influencePlaced.map { placed -> placed?.shiftsFor(corrections) }

	// A vertex moved in some of its spaces and not in the others would be torn between them.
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
 * The vertices a drawable's parent keeps weight on.
 *
 * @param Drawable         drawable   The drawable with the split mesh.
 * @param DrawableGeometry split      That mesh.
 * @param PoseDeformInputs inputs     The default pose.
 * @param Function         paramValue Parameter id to value at the default pose.
 * @return PlacedVertices? The vertices, or null when the default pose does not show the parent.
 */
private fun placedByParent(drawable: Drawable, split: DrawableGeometry, inputs: PoseDeformInputs, paramValue: (ParameterId) -> Float): PlacedVertices? {
	val mapping = mappingOver(drawable) { deformerId -> inputs.deformerWorlds[deformerId] } ?: return null
	val posed = localPosedOver(drawable, paramValue) ?: return null
	val skin = split.skin

	return PlacedVertices(mapping, posed, IntArray(split.mesh.vertexCount) { vertexIndex -> if (skin == null || skin.parentWeightAt(vertexIndex) > 0f) vertexIndex else -1 })
}

/**
 * The vertices weighted to one deformer.
 *
 * @param SkinInfluence    influence   The deformer's influence.
 * @param Int              vertexCount The mesh's vertex count.
 * @param PoseDeformInputs inputs      The default pose.
 * @param Function         paramValue  Parameter id to value at the default pose.
 * @return PlacedVertices? The vertices, or null when the default pose does not show the deformer.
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
 * This mesh with its keyform-space base and default form moved, and its canvas positions too where they are that base.
 *
 * @param Function move Moves one set of positions, as a fresh array.
 * @return DrawableMesh The moved mesh.
 */
private fun DrawableMesh.withLocalMoved(move: (FloatArray) -> FloatArray): DrawableMesh {
	val movedLocal = move(localPositions)

	return withPositions(if (positions === localPositions) movedLocal else positions, movedLocal, defaultMovedWith(movedLocal, move))
}