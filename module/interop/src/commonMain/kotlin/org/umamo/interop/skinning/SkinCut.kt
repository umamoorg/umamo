package org.umamo.interop.skinning

import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.memberIndexByVertex
import org.umamo.runtime.model.rootFirst
import org.umamo.runtime.model.skinShareWeightsOf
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
 * @property Boolean        isLimited     Whether a weight was given up to fit the format ([CubismSkinFit.losesWeight]).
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
 * A vertex is held by each influence it is a member of, and by the parent where it leaves the parent weight, and the
 * shares are held to what a file can hold ([fitToCubism]).  A triangle then goes to the share that holds all three
 * corners with the largest weight between them, the share nearer the root on a tie.  Shares that hold no vertex in
 * common are joined by a copy at weight 0 ([joinShares]), since a file's chain is found again by the glue between its
 * meshes.
 *
 * A vertex that has to join a deformer it is not a member of is given no weight there, since where it rests is only
 * estimated ([estimatedRestOf]) and any weight on an estimate would move the art.
 *
 * @param PuppetModel puppet   The puppet the drawable is in, for where its deformers stand.
 * @param Drawable    drawable The drawable.
 * @return SkinCut? The cut, or null when the drawable has no mesh or no vertex an influence holds, so there is
 *   nothing to cut.
 */
internal fun skinCutOf(puppet: PuppetModel, drawable: Drawable): SkinCut? {
	val mesh = drawable.mesh ?: return null
	val vertexCount = mesh.vertexCount
	val shareWeights = skinShareWeightsOf(puppet, drawable) ?: return null

	// With no influence that holds a vertex, the parent's share is the only one.
	if (shareWeights.shares.size == 1) {
		return null
	}

	// The parent is listed even where it keeps no weight: it holds nothing then, and is left out below unless a
	// lone share needs it to be glued to.
	val sources =
		shareWeights.shares.map { influence ->
			if (influence == null) {
				ShareSource(drawable.parentDeformerId, null, IntArray(0))
			} else {
				ShareSource(influence.deformerId, influence, memberIndexByVertex(influence, vertexCount))
			}
		}
	val weights = shareWeights.weights
	val fit = shareWeights.fitToCubism(mesh.indices)
	joinShares(weights, shareWeights.parentShare, mesh.indices, vertexCount)
	val kept = sources.indices.filter { shareIndex -> weights[shareIndex].any { weight -> !weight.isNaN() } }
	val keptIndexOf = IntArray(sources.size) { -1 }
	kept.forEachIndexed { keptIndex, shareIndex -> keptIndexOf[shareIndex] = keptIndex }
	val defaultValue = defaultValuesOf(puppet)

	return SkinCut(
		shares = kept.map { shareIndex -> shareOf(drawable, mesh, sources[shareIndex], weights[shareIndex], defaultValue) },
		triangleOwner = IntArray(fit.triangleOwner.size) { triangleIndex -> keptIndexOf[fit.triangleOwner[triangleIndex]] },
		isLimited = fit.losesWeight,
	)
}

/**
 * Joins the shares into one chain: every share comes to hold a vertex in common with another, so glue reaches each
 * of their meshes from the first.  Glue is what marks a chain in a file, and meshes it does not reach are read back
 * as meshes of their own unless they are together all of the hidden mesh they were cut from.
 *
 * Shares with no vertex in common are joined by a copy at weight 0, which changes nothing: welded at weights 0 and
 * 1, the copy lands on the vertex's other copy.  The parent takes the copy where it is one of the two and the other
 * has a vertex with room, since the parent holds a vertex by weight alone and the copy leaves the skin as it was when
 * it is read back; otherwise the share further from the root takes it.  A share that stands alone is joined to the
 * parent, which takes the corners of the mesh's first triangle: no file seen holds a mesh of fewer points.
 *
 * Two groups that both hold every vertex twice have no room for a copy and stay apart.  Joining them would take a
 * weight, and the hidden mesh says what they are part of.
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
		val byTheParent =
			when {
				parentIsJoined -> listOf(parentShare to apart)
				parentIsApart -> listOf(parentShare to rootGroup)
				else -> emptyList()
			}
		val wanted = byTheParent + listOf(shareIndex to rootGroup, holding.first() to apart)
		val (taker, vertexIndex) = wanted.map { (taker, from) -> taker to freeVertexOf(from) }.firstOrNull { (_, vertexIndex) -> vertexIndex >= 0 } ?: continue
		weights[taker][vertexIndex] = 0f
		join(holding.first(), shareIndex)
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