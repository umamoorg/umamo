package org.umamo.interop.skinning

import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.CUBISM_INFLUENCE_LIMIT
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SKIN_WEIGHT_TOLERANCE
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.deformerChain
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * The cut: which deformer's mesh each vertex and each triangle of a skinned drawable goes to when the drawable is
 * written as the Skinning command leaves one (CMO3 §3 Skinning Chains).  A Cubism file welds a vertex between two
 * meshes at most, and draws a triangle from one mesh, so every triangle needs one deformer that all three of its
 * corners are held by.
 */

/** How far off a line a third anchor has to stand, as a share of the two spans' product, to fix an affine map. */
private const val COLLINEAR_SHARE = 1e-6

/**
 * One deformer's share of a skinned drawable: the vertices its segment holds, and what the segment holds for each.
 *
 * @property DeformerId?                       deformerId    The deformer, or null for the parent's share of a drawable under none.
 * @property Boolean                           isParent      Whether this is the share the drawable's own parent keeps.
 * @property IntArray                          vertices      The vertices held, as indices into the drawable's mesh, ascending.
 * @property FloatArray                        weights       One weight per vertex held.
 * @property FloatArray                        restPositions Each held vertex's rest position in the deformer's space, x then y.
 * @property KeyformGrid<MeshDeltaForm>?       offsetGrid    The keyed offsets, two floats per held vertex in each cell.
 * @property List<BlendShapeBinding<MeshForm>> blendShapes   The drawable's blend shapes over the held vertices.  The
 *   parent's share holds them whole, since they move what the parent places.  A deformer's share holds the ones
 *   that change how the drawable is seen, moving nothing ([seenBlendShapesOf]).
 */
internal class CutShare(
	val deformerId: DeformerId?,
	val isParent: Boolean,
	val vertices: IntArray,
	val weights: FloatArray,
	val restPositions: FloatArray,
	val offsetGrid: KeyformGrid<MeshDeltaForm>?,
	val blendShapes: List<BlendShapeBinding<MeshForm>>,
)

/**
 * A skinned drawable cut into shares.
 *
 * @property List<CutShare> shares        The shares, root first ([rootFirst]): the parent's and then the skin's influences
 *   in their order, any whose bone is above another's before it.
 * @property IntArray       triangleOwner The share each of the mesh's triangles is drawn by.
 * @property Boolean        isLimited     Whether a weight was given up to fit the format: a vertex held by more deformers than
 *   it can be welded between, or a triangle no share could take as the weights stood.
 */
internal class SkinCut(val shares: List<CutShare>, val triangleOwner: IntArray, val isLimited: Boolean)

/**
 * Where a share's hold on the mesh comes from: an influence of the skin, or the drawable's own parent.
 *
 * @property DeformerId?    deformerId The deformer.
 * @property SkinInfluence? influence  The influence, or null for the parent.
 * @property IntArray       memberOf   Per mesh vertex: its member index in the influence, or -1.
 */
private class ShareSource(val deformerId: DeformerId?, val influence: SkinInfluence?, val memberOf: IntArray)

/**
 * Cuts a skinned drawable into one share per deformer its vertices are weighted to.
 *
 * A vertex is held by each influence it is a member of, and by the parent where it leaves the parent weight.  A
 * triangle goes to the share that holds all three corners with the largest weight between them, the share nearer the
 * root on a tie ([trianglesByWeight]).  Where no share holds all three, a corner with room takes a copy in the best
 * share at weight 0, which changes nothing: welded at weights 0 and 1, the copy lands on the vertex's other copy.
 * Only what that cannot place gives weight up.  Shares that hold no vertex in common are joined by such a copy too
 * ([joinShares]), since a file's chain is found again by the glue between its meshes.
 *
 * @param PuppetModel puppet   The puppet the drawable is in, for where its deformers stand.
 * @param Drawable    drawable The drawable.
 * @return SkinCut? The cut, or null when the drawable has no mesh or no vertex an influence holds, so there is
 *   nothing to cut.
 */
internal fun skinCutOf(puppet: PuppetModel, drawable: Drawable): SkinCut? {
	val skin = drawable.skin ?: return null
	val mesh = drawable.mesh ?: return null
	val vertexCount = mesh.vertexCount
	val influences = skin.influences.filter { influence -> influence.memberCount > 0 }

	if (influences.isEmpty()) {
		return null
	}

	val parentWeights = skin.parentWeights(vertexCount)
	// The parent is listed even where it keeps no weight: it holds nothing then, and is left out below unless a
	// lone share needs it to be glued to.
	val parentSource = ShareSource(drawable.parentDeformerId, null, IntArray(0))
	val listed =
		buildList {
			add(parentSource)

			for (influence in influences) {
				val memberOf = IntArray(vertexCount) { -1 }

				for (memberIndex in 0 until influence.memberCount) {
					val vertexIndex = influence.vertices[memberIndex]

					if (vertexIndex in 0 until vertexCount) {
						memberOf[vertexIndex] = memberIndex
					}
				}

				add(ShareSource(influence.deformerId, influence, memberOf))
			}
		}
	val sources = rootFirst(puppet, listed, { source -> source.deformerId })
	// A share's weight per mesh vertex, NaN where it does not hold the vertex.
	val weights = sources.map { source -> FloatArray(vertexCount) { vertexIndex -> weightIn(source, vertexIndex, parentWeights) } }
	settleWeightSums(weights, vertexCount)
	var isLimited = limitVertices(weights, vertexCount)
	val owners = placedTriangles(mesh.indices, weights, vertexCount)
	isLimited = isLimited || owners.gaveWeightUp
	joinShares(weights, sources.indexOf(parentSource), mesh.indices, vertexCount)
	val kept = sources.indices.filter { shareIndex -> weights[shareIndex].any { weight -> !weight.isNaN() } }
	val keptIndexOf = IntArray(sources.size) { -1 }
	kept.forEachIndexed { keptIndex, shareIndex -> keptIndexOf[shareIndex] = keptIndex }
	val defaultValue = defaultValuesOf(puppet)

	return SkinCut(
		shares = kept.map { shareIndex -> shareOf(drawable, mesh, sources[shareIndex], weights[shareIndex], defaultValue) },
		triangleOwner = IntArray(owners.owner.size) { triangleIndex -> keptIndexOf[owners.owner[triangleIndex]] },
		isLimited = isLimited,
	)
}

/**
 * A chain's items listed root first: an item whose bone is above another's stands before it, and the items keep the
 * order they were given in wherever that leaves a choice.  An item's bone is the nearest rotation deformer at or
 * above its deformer.
 *
 * The cut lists a skin's shares this way and the lift a chain's segments, so the share listed first of two is the
 * one nearer the root wherever one is: it is the glue's mesh A (CMO3 §3 Skinning Chains, "The glue"), and it takes
 * a triangle the two weigh the same in.
 *
 * @param PuppetModel puppet       The puppet the deformers are in.
 * @param List<TItem> items        The items, in the order to keep where nothing else decides.
 * @param Function    deformerOf   The deformer an item hangs from, or null for none.
 * @param Function    standsBefore Whether the first item has to stand before the second for a reason other than its
 *   bone; nothing does unless given.
 * @return List<TItem> The items, root first.  Where the reasons given run in a ring, the items of the ring keep the
 *   order they were given in.
 */
internal fun <TItem> rootFirst(puppet: PuppetModel, items: List<TItem>, deformerOf: (TItem) -> DeformerId?, standsBefore: (TItem, TItem) -> Boolean = { _, _ -> false }): List<TItem> {
	val bones = items.map { item -> deformerOf(item)?.let { deformerId -> nearestBone(puppet, deformerId) } }
	val bonesAbove = bones.map { bone -> if (bone == null) emptySet() else puppet.deformerChain(bone).drop(1).mapTo(HashSet()) { deformer -> deformer.id } }
	val waiting = items.indices.toMutableList()
	val ordered = ArrayList<TItem>(items.size)

	while (waiting.isNotEmpty()) {
		// The first item that nothing still waiting has to stand before.
		val next =
			waiting.firstOrNull { candidate -> waiting.none { other -> other != candidate && (bones[other] in bonesAbove[candidate] || standsBefore(items[other], items[candidate])) } }
				?: waiting.first()
		waiting.remove(next)
		ordered.add(items[next])
	}

	return ordered
}

/**
 * The weight a share's source gives a vertex before anything is limited.
 *
 * @param ShareSource source        The share's source.
 * @param Int         vertexIndex   The vertex.
 * @param FloatArray? parentWeights The parent's weight per vertex, or null when it keeps none.
 * @return Float The weight, or NaN when the source does not hold the vertex.
 */
private fun weightIn(source: ShareSource, vertexIndex: Int, parentWeights: FloatArray?): Float {
	val influence = source.influence

	if (influence == null) {
		val weight = parentWeights?.get(vertexIndex) ?: 0f

		return if (weight > 0f) weight else Float.NaN
	}

	val memberIndex = source.memberOf[vertexIndex]

	return if (memberIndex < 0) Float.NaN else influence.weights[memberIndex]
}

/**
 * Brings a vertex's weights to sum to 1 where the model already takes them to: influence weights within
 * [SKIN_WEIGHT_TOLERANCE] of 1 leave the parent nothing, and a file's glue puts a vertex's two copies at one place
 * only when its pair of weights sums to 1 (CMO3 §3 Skinning Chains, "The glue"), which the lift holds a pair to
 * within [WEIGHT_SUM_SLACK].  A sum already that near is left as it is.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @param Int              vertexCount The mesh's vertex count.
 */
private fun settleWeightSums(weights: List<FloatArray>, vertexCount: Int) {
	for (vertexIndex in 0 until vertexCount) {
		val holders = weights.indices.filter { shareIndex -> !weights[shareIndex][vertexIndex].isNaN() }

		if (holders.isEmpty()) {
			continue
		}

		// Summed in single precision and in order, as a reader sums a pair.
		var sum = 0f
		holders.forEach { shareIndex -> sum += weights[shareIndex][vertexIndex] }

		if (abs(sum - 1f) > WEIGHT_SUM_SLACK) {
			rescale(weights, holders, vertexIndex)
		}
	}
}

/**
 * Joins the shares into one chain: every share comes to hold a vertex in common with another, so glue reaches each
 * of their meshes from the first.  A file marks a chain by nothing but that glue, and meshes it does not reach are
 * read back as meshes of their own.
 *
 * Shares with no vertex in common are joined by a copy at weight 0, which changes nothing: welded at weights 0 and
 * 1, the copy lands on the vertex's other copy.  The parent takes the copy where it is one of the two, since it
 * holds a vertex by weight alone and the copy leaves the skin as it was when it is read back; otherwise the share
 * further from the root takes it.  A share that stands alone is joined to the parent, which takes the corners of
 * the mesh's first triangle: no file seen holds a mesh of fewer points.
 *
 * No triangle changes hands.  A share that takes one copy holds no other corner of a triangle that vertex is in, and
 * the parent's three corners weigh nothing against the share that carries them whole.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @param Int              parentShare The parent's place among the shares.
 * @param IntArray         triangles   The mesh's triangles.
 * @param Int              vertexCount The mesh's vertex count.
 */
private fun joinShares(weights: List<FloatArray>, parentShare: Int, triangles: IntArray, vertexCount: Int) {
	/**
	 * The shares that hold a vertex.
	 *
	 * @param Int vertexIndex The vertex.
	 * @return List<Int> The shares, in order.
	 */
	fun holdersOf(vertexIndex: Int): List<Int> = weights.indices.filter { shareIndex -> !weights[shareIndex][vertexIndex].isNaN() }

	val holding = weights.indices.filter { shareIndex -> weights[shareIndex].any { weight -> !weight.isNaN() } }

	if (holding.size == 1 && holding.single() != parentShare) {
		val corners = if (triangles.size >= 3) triangles.take(3) else listOf(0)

		for (vertexIndex in corners.filter { vertexIndex -> vertexIndex in 0 until vertexCount }) {
			weights[parentShare][vertexIndex] = 0f
		}

		return
	}

	// Each share's group, by the first share in it.
	val group = IntArray(weights.size) { shareIndex -> shareIndex }

	/**
	 * Puts two shares' groups together under the earlier one.
	 *
	 * @param Int first  One share.
	 * @param Int second The other.
	 */
	fun join(first: Int, second: Int) {
		val into = minOf(group[first], group[second])
		val from = maxOf(group[first], group[second])

		for (shareIndex in group.indices) {
			if (group[shareIndex] == from) {
				group[shareIndex] = into
			}
		}
	}

	for (vertexIndex in 0 until vertexCount) {
		val holders = holdersOf(vertexIndex)
		holders.drop(1).forEach { shareIndex -> join(holders.first(), shareIndex) }
	}

	/**
	 * The first vertex of a group that only one share holds, so another can take a copy of it.
	 *
	 * @param Int groupId The group.
	 * @return Int The vertex, or -1 when every vertex of the group is held twice.
	 */
	fun freeVertexOf(groupId: Int): Int = (0 until vertexCount).firstOrNull { vertexIndex -> holdersOf(vertexIndex).let { holders -> holders.size == 1 && group[holders.single()] == groupId } } ?: -1

	val rootGroup = group[holding.first()]

	for (shareIndex in holding) {
		val apart = group[shareIndex]

		if (apart == rootGroup) {
			continue
		}

		val parentIsApart = parentShare in holding && group[parentShare] == apart
		val parentIsJoined = parentShare in holding && group[parentShare] == rootGroup
		// The share that takes the copy, and the group the copy's vertex is taken from.
		val wanted =
			when {
				parentIsJoined -> listOf(parentShare to apart)
				parentIsApart -> listOf(parentShare to rootGroup)
				else -> listOf(shareIndex to rootGroup, holding.first() to apart)
			}
		val (taker, vertexIndex) = wanted.map { (taker, from) -> taker to freeVertexOf(from) }.firstOrNull { (_, vertexIndex) -> vertexIndex >= 0 } ?: continue
		weights[taker][vertexIndex] = 0f
		join(holding.first(), shareIndex)
	}
}

/**
 * Holds every vertex to the most deformers a Cubism file can weld it between: a vertex held by more keeps its
 * largest weights, the earlier share winning a tie, scaled to sum to 1.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @param Int              vertexCount The mesh's vertex count.
 * @return Boolean True when a vertex gave a weight up.
 */
private fun limitVertices(weights: List<FloatArray>, vertexCount: Int): Boolean {
	var isLimited = false

	for (vertexIndex in 0 until vertexCount) {
		val holders = weights.indices.filter { shareIndex -> !weights[shareIndex][vertexIndex].isNaN() }

		if (holders.size <= CUBISM_INFLUENCE_LIMIT) {
			continue
		}

		isLimited = true
		val keepers = holders.sortedByDescending { shareIndex -> weights[shareIndex][vertexIndex] }.take(CUBISM_INFLUENCE_LIMIT)

		for (shareIndex in holders) {
			if (shareIndex !in keepers) {
				weights[shareIndex][vertexIndex] = Float.NaN
			}
		}

		rescale(weights, keepers.sorted(), vertexIndex)
	}

	return isLimited
}

/**
 * Scales the weights a vertex's holders give it to sum to 1, the last one taking what the others leave so the sum
 * is exact.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex; rewritten.
 * @param List<Int>        holders     The shares that hold the vertex.
 * @param Int              vertexIndex The vertex.
 */
private fun rescale(weights: List<FloatArray>, holders: List<Int>, vertexIndex: Int) {
	val total = holders.sumOf { shareIndex -> weights[shareIndex][vertexIndex].toDouble() }
	var given = 0f

	for ((holderIndex, shareIndex) in holders.withIndex()) {
		val isLast = holderIndex == holders.lastIndex
		// With nothing to scale by, the first holder takes the vertex whole.
		val share =
			if (total > 0.0) {
				(weights[shareIndex][vertexIndex] / total).toFloat()
			} else if (holderIndex == 0) {
				1f
			} else {
				0f
			}
		val weight = if (isLast) 1f - given else share
		weights[shareIndex][vertexIndex] = weight
		given += weight
	}
}

/**
 * Each triangle's share, and whether placing them cost a weight.
 *
 * @property IntArray owner        The share each triangle goes to.
 * @property Boolean  gaveWeightUp Whether a vertex gave a weight up for a triangle to be placed.
 */
private class PlacedTriangles(val owner: IntArray, val gaveWeightUp: Boolean)

/**
 * Gives every triangle a share that holds all three of its corners, adding copies at weight 0 where a triangle has
 * none.
 *
 * @param IntArray         triangles   The mesh's triangles.
 * @param List<FloatArray> weights     Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @param Int              vertexCount The mesh's vertex count.
 * @return PlacedTriangles Each triangle's share.
 */
private fun placedTriangles(triangles: IntArray, weights: List<FloatArray>, vertexCount: Int): PlacedTriangles {
	var gaveWeightUp = false
	// Each pass places one more triangle, so a mesh that takes more passes than it has triangles is going in circles.
	var passesLeft = triangles.size / 3 + 1

	while (true) {
		val owner = trianglesByWeight(triangles, weights.size) { vertexIndex, shareIndex -> weights[shareIndex][vertexIndex] }.owner
		val unplaced = owner.indexOfFirst { shareIndex -> shareIndex == NO_TRIANGLE_OWNER }

		if (unplaced < 0) {
			return PlacedTriangles(owner, gaveWeightUp)
		}

		if (passesLeft == 0) {
			giveAllToOneShare(weights, vertexCount)

			return PlacedTriangles(trianglesByWeight(triangles, weights.size) { vertexIndex, shareIndex -> weights[shareIndex][vertexIndex] }.owner, true)
		}

		passesLeft--
		gaveWeightUp = placeTriangle(triangles, unplaced, weights) || gaveWeightUp
	}
}

/**
 * Gives one triangle a share to be drawn by: the share its corners weigh most in, among those every other corner
 * has room to take a copy in, each such corner taking the copy at weight 0.  Where no share has that room, the
 * heaviest share takes the triangle and a corner with no room gives up its smaller weight for the copy.
 *
 * @param IntArray         triangles     The mesh's triangles.
 * @param Int              triangleIndex The triangle.
 * @param List<FloatArray> weights       Per share, its weight per vertex; rewritten.
 * @return Boolean True when a corner gave a weight up.
 */
private fun placeTriangle(triangles: IntArray, triangleIndex: Int, weights: List<FloatArray>): Boolean {
	val corners = IntArray(3) { corner -> triangles[triangleIndex * 3 + corner] }

	/**
	 * The shares that hold a vertex.
	 *
	 * @param Int vertexIndex The vertex.
	 * @return List<Int> The shares, in order.
	 */
	fun holdersOf(vertexIndex: Int): List<Int> = weights.indices.filter { shareIndex -> !weights[shareIndex][vertexIndex].isNaN() }

	/**
	 * What the corners that hold a share weigh in it together.
	 *
	 * @param Int shareIndex The share.
	 * @return Double The weight sum.
	 */
	fun scoreOf(shareIndex: Int): Double = corners.sumOf { vertexIndex -> weights[shareIndex][vertexIndex].let { weight -> if (weight.isNaN()) 0.0 else weight.toDouble() } }

	val candidates =
		weights.indices
			.filter { shareIndex -> corners.any { vertexIndex -> !weights[shareIndex][vertexIndex].isNaN() } }
			.sortedByDescending(::scoreOf)
	val roomy =
		candidates.firstOrNull { shareIndex ->
			corners.all { vertexIndex -> !weights[shareIndex][vertexIndex].isNaN() || holdersOf(vertexIndex).size < CUBISM_INFLUENCE_LIMIT }
		}
	val taker = roomy ?: candidates.first()
	var gaveWeightUp = false

	for (vertexIndex in corners) {
		if (!weights[taker][vertexIndex].isNaN()) {
			continue
		}

		val holders = holdersOf(vertexIndex)

		if (holders.size >= CUBISM_INFLUENCE_LIMIT) {
			// The smallest weight goes, the later share on a tie, and what is left carries the vertex whole.
			val dropped = holders.sortedWith(compareBy<Int> { shareIndex -> weights[shareIndex][vertexIndex] }.thenByDescending { shareIndex -> shareIndex }).take(holders.size - CUBISM_INFLUENCE_LIMIT + 1)

			for (shareIndex in dropped) {
				weights[shareIndex][vertexIndex] = Float.NaN
			}

			rescale(weights, holders - dropped.toSet(), vertexIndex)
			gaveWeightUp = true
		}

		weights[taker][vertexIndex] = 0f
	}

	return gaveWeightUp
}

/**
 * Gives every vertex whole to the share that carries the most weight, the cut a mesh falls back to when its
 * triangles cannot each be given a share: one segment always can be written.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex; rewritten.
 * @param Int              vertexCount The mesh's vertex count.
 */
private fun giveAllToOneShare(weights: List<FloatArray>, vertexCount: Int) {
	val heaviest = weights.indices.maxBy { shareIndex -> weights[shareIndex].sumOf { weight -> if (weight.isNaN()) 0.0 else weight.toDouble() } }

	for (shareIndex in weights.indices) {
		for (vertexIndex in 0 until vertexCount) {
			weights[shareIndex][vertexIndex] = if (shareIndex == heaviest) 1f else Float.NaN
		}
	}
}

/**
 * One share with what its segment holds for each of its vertices.
 *
 * @param Drawable     drawable     The skinned drawable.
 * @param DrawableMesh mesh         Its mesh.
 * @param ShareSource  source       Where the share's hold comes from.
 * @param FloatArray   weights      The share's weight per mesh vertex, NaN where it does not hold the vertex.
 * @param Function     defaultValue Default value per parameter id.
 * @return CutShare The share.
 */
private fun shareOf(drawable: Drawable, mesh: DrawableMesh, source: ShareSource, weights: FloatArray, defaultValue: (ParameterId) -> Float): CutShare {
	val vertices = weights.indices.filter { vertexIndex -> !weights[vertexIndex].isNaN() }.toIntArray()
	val heldWeights = FloatArray(vertices.size) { heldIndex -> weights[vertices[heldIndex]] }
	val influence =
		source.influence ?: // The parent reads the drawable's own base and keyforms, which hold every vertex.
			return CutShare(
				deformerId = source.deformerId,
				isParent = true,
				vertices = vertices,
				weights = heldWeights,
				restPositions = pairsAt(mesh.localPositions, vertices),
				offsetGrid = drawable.geometryGrid?.pickedAt(vertices),
				blendShapes = drawable.blendShapes.pickedAt(vertices),
			)

	val restPositions = FloatArray(vertices.size * 2)

	for ((heldIndex, vertexIndex) in vertices.withIndex()) {
		val memberIndex = source.memberOf[vertexIndex]

		if (memberIndex >= 0) {
			influence.restPositions.copyInto(restPositions, heldIndex * 2, memberIndex * 2, memberIndex * 2 + 2)
		} else {
			estimatedRestOf(mesh.positions, vertexIndex, influence).copyInto(restPositions, heldIndex * 2)
		}
	}

	val offsetGrid =
		influence.offsetGrid?.let { grid ->
			KeyformGrid(
				grid.axes,
				grid.cells.map { cell ->
					val deltas = FloatArray(vertices.size * 2)

					// A copy the cut added has no keyed offset of its own.
					for ((heldIndex, vertexIndex) in vertices.withIndex()) {
						val memberIndex = source.memberOf[vertexIndex]

						if (memberIndex >= 0) {
							cell.form.positionDeltas.copyInto(deltas, heldIndex * 2, memberIndex * 2, memberIndex * 2 + 2)
						}
					}

					KeyformCell(cell.coordinate, MeshDeltaForm(deltas))
				},
			)
		}

	return CutShare(
		deformerId = source.deformerId,
		isParent = false,
		vertices = vertices,
		weights = heldWeights,
		restPositions = restPositions,
		offsetGrid = offsetGrid,
		blendShapes = seenBlendShapesOf(drawable, restingDeltasOf(offsetGrid, vertices.size * 2, defaultValue), defaultValue),
	)
}

/**
 * This mesh keyform grid over the given vertices alone.
 *
 * @param IntArray vertices The vertices to pick, in order.
 * @return KeyformGrid<MeshDeltaForm> The grid, each cell holding the picked vertices' offsets.
 */
internal fun KeyformGrid<MeshDeltaForm>.pickedAt(vertices: IntArray): KeyformGrid<MeshDeltaForm> =
	KeyformGrid(axes, cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(pairsAt(cell.form.positionDeltas, vertices))) })

/**
 * These mesh blend shapes over the given vertices alone.
 *
 * @param IntArray vertices The vertices to pick, in order.
 * @return List<BlendShapeBinding<MeshForm>> The blend shapes, each form holding the picked vertices' offsets.
 */
internal fun List<BlendShapeBinding<MeshForm>>.pickedAt(vertices: IntArray): List<BlendShapeBinding<MeshForm>> =
	map { binding ->
		binding.copy(forms = binding.forms.map { form -> form?.let { held -> MeshForm(pairsAt(held.positionDeltas, vertices), held.drawOrder, held.opacity, held.multiplyColor, held.screenColor) } })
	}

/**
 * Picks the given vertices' pairs out of an interleaved array.
 *
 * @param FloatArray values   The interleaved values, two per mesh vertex.
 * @param IntArray   vertices The vertices to pick, in order.
 * @return FloatArray The picked pairs, interleaved.
 */
internal fun pairsAt(values: FloatArray, vertices: IntArray): FloatArray =
	FloatArray(vertices.size * 2) { componentIndex -> values[vertices[componentIndex / 2] * 2 + componentIndex % 2] }

/**
 * Where a vertex an influence does not hold would rest in that influence's deformer's space, judged from the
 * members nearest it on the canvas: the affine map their canvas and rest positions fix, or what fewer members fix.
 *
 * It is an estimate, since this module cannot run a deformer backward.  A copy added at weight 0 is welded onto
 * the vertex's other copy wherever it rests, so the estimate only says where the copy sits before the weld.
 *
 * @param FloatArray    canvas      The mesh's canvas positions.
 * @param Int           vertexIndex The vertex.
 * @param SkinInfluence influence   The influence.
 * @return FloatArray The rest position, x then y.
 */
private fun estimatedRestOf(canvas: FloatArray, vertexIndex: Int, influence: SkinInfluence): FloatArray {
	val targetX = canvas[vertexIndex * 2].toDouble()
	val targetY = canvas[vertexIndex * 2 + 1].toDouble()

	/**
	 * A member's canvas position.
	 *
	 * @param Int memberIndex The member.
	 * @return DoubleArray The position, x then y.
	 */
	fun canvasOf(memberIndex: Int): DoubleArray = doubleArrayOf(canvas[influence.vertices[memberIndex] * 2].toDouble(), canvas[influence.vertices[memberIndex] * 2 + 1].toDouble())

	/**
	 * A member's rest position.
	 *
	 * @param Int memberIndex The member.
	 * @return DoubleArray The position, x then y.
	 */
	fun restOf(memberIndex: Int): DoubleArray = doubleArrayOf(influence.restPositions[memberIndex * 2].toDouble(), influence.restPositions[memberIndex * 2 + 1].toDouble())

	val nearest =
		(0 until influence.memberCount)
			.filter { memberIndex -> influence.vertices[memberIndex] * 2 + 1 < canvas.size }
			.sortedBy { memberIndex -> canvasOf(memberIndex).let { position -> (position[0] - targetX) * (position[0] - targetX) + (position[1] - targetY) * (position[1] - targetY) } }
	val first = nearest.firstOrNull() ?: return floatArrayOf(targetX.toFloat(), targetY.toFloat())
	val firstCanvas = canvasOf(first)
	val firstRest = restOf(first)
	val offsetX = targetX - firstCanvas[0]
	val offsetY = targetY - firstCanvas[1]
	val second = nearest.firstOrNull { memberIndex -> canvasOf(memberIndex).let { position -> position[0] != firstCanvas[0] || position[1] != firstCanvas[1] } }

	if (second == null) {
		return floatArrayOf((firstRest[0] + offsetX).toFloat(), (firstRest[1] + offsetY).toFloat())
	}

	val secondCanvas = canvasOf(second)
	val secondRest = restOf(second)
	val edgeX = secondCanvas[0] - firstCanvas[0]
	val edgeY = secondCanvas[1] - firstCanvas[1]
	val edgeLength = sqrt(edgeX * edgeX + edgeY * edgeY)
	val third =
		nearest.firstOrNull { memberIndex ->
			val position = canvasOf(memberIndex)
			val spanX = position[0] - firstCanvas[0]
			val spanY = position[1] - firstCanvas[1]

			abs(edgeX * spanY - edgeY * spanX) > COLLINEAR_SHARE * edgeLength * sqrt(spanX * spanX + spanY * spanY)
		}

	if (third == null) {
		// Two anchors fix a turn, a scale, and a shift: the rest edge over the canvas edge, as one complex ratio.
		val squaredLength = edgeX * edgeX + edgeY * edgeY
		val restEdgeX = secondRest[0] - firstRest[0]
		val restEdgeY = secondRest[1] - firstRest[1]
		val ratioReal = (restEdgeX * edgeX + restEdgeY * edgeY) / squaredLength
		val ratioImaginary = (restEdgeY * edgeX - restEdgeX * edgeY) / squaredLength

		return floatArrayOf(
			(firstRest[0] + ratioReal * offsetX - ratioImaginary * offsetY).toFloat(),
			(firstRest[1] + ratioImaginary * offsetX + ratioReal * offsetY).toFloat(),
		)
	}

	val thirdCanvas = canvasOf(third)
	val thirdRest = restOf(third)
	val spanX = thirdCanvas[0] - firstCanvas[0]
	val spanY = thirdCanvas[1] - firstCanvas[1]
	val determinant = edgeX * spanY - edgeY * spanX
	// The vertex as a sum of the two canvas edges, carried over to the two rest edges.
	val alongEdge = (offsetX * spanY - offsetY * spanX) / determinant
	val alongSpan = (edgeX * offsetY - edgeY * offsetX) / determinant

	return floatArrayOf(
		(firstRest[0] + alongEdge * (secondRest[0] - firstRest[0]) + alongSpan * (thirdRest[0] - firstRest[0])).toFloat(),
		(firstRest[1] + alongEdge * (secondRest[1] - firstRest[1]) + alongSpan * (thirdRest[1] - firstRest[1])).toFloat(),
	)
}