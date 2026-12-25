package org.umamo.runtime.model

/*
 * A skinned drawable's weights as shares: the parent's and each influence's, one weight per vertex.
 *
 * A Cubism file welds a vertex between two meshes at most (CMO3 §3 Skinning Chains), so an export holds every vertex
 * to two shares, and the weight tools hold a vertex to as many as they are asked to by the same steps.  Both read the
 * shares, their order, and the limit from here, so the export finds no vertex over the limit in a skin a tool has
 * limited.  A triangle can still cost a weight there: a file draws it from one mesh, and three corners that are each
 * within the limit may have no share in common.
 */

/**
 * A skinned drawable's shares and what each holds of every vertex.
 *
 * @property List<SkinInfluence?> shares  The shares, root first ([rootFirst]): the parent's, which is null, and each
 *   influence that holds a vertex.
 * @property List<FloatArray>     weights Per share, its weight per mesh vertex, NaN where it does not hold the vertex.
 *   The parent holds a vertex where the vertex leaves it weight.  [limitVertexShares] rewrites them.
 */
class SkinShareWeights(val shares: List<SkinInfluence?>, val weights: List<FloatArray>) {
	/** The parent's place among the shares. */
	val parentShare: Int get() = shares.indexOf(null)
}

/**
 * A skinned drawable's shares with the weight each holds of every vertex.
 *
 * @param PuppetModel puppet   The puppet the drawable is in, for where its deformers stand.
 * @param Drawable    drawable The drawable.
 * @return SkinShareWeights? The shares, or null when the drawable has no skin or no mesh.
 */
fun skinShareWeightsOf(puppet: PuppetModel, drawable: Drawable): SkinShareWeights? {
	val skin = drawable.skin ?: return null
	val vertexCount = drawable.mesh?.vertexCount ?: return null
	val listed =
		buildList<SkinInfluence?> {
			add(null)
			addAll(skin.influences.filter { influence -> influence.memberCount > 0 })
		}
	val shares = rootFirst(puppet, listed, { influence -> influence?.deformerId ?: drawable.parentDeformerId })
	val parentWeights = skin.parentWeights(vertexCount)
	val weights =
		shares.map { influence ->
			if (influence == null) {
				FloatArray(vertexCount) { vertexIndex -> (parentWeights?.get(vertexIndex) ?: 0f).let { weight -> if (weight > 0f) weight else Float.NaN } }
			} else {
				memberWeightsByVertex(influence, vertexCount)
			}
		}

	return SkinShareWeights(shares, weights)
}

/**
 * An influence's weights laid out per mesh vertex.
 *
 * @param SkinInfluence influence   The influence.
 * @param Int           vertexCount The mesh's vertex count.
 * @return FloatArray One weight per vertex, NaN where the vertex is not a member.
 */
fun memberWeightsByVertex(influence: SkinInfluence, vertexCount: Int): FloatArray {
	val weights = FloatArray(vertexCount) { Float.NaN }
	val memberCount = minOf(influence.vertices.size, influence.weights.size)

	for (memberIndex in 0 until memberCount) {
		val vertexIndex = influence.vertices[memberIndex]

		if (vertexIndex in 0 until vertexCount) {
			weights[vertexIndex] = influence.weights[memberIndex]
		}
	}

	return weights
}

/**
 * Where each mesh vertex sits among an influence's members.
 *
 * @param SkinInfluence influence   The influence.
 * @param Int           vertexCount The mesh's vertex count.
 * @return IntArray Per mesh vertex: its member index in the influence, or -1.
 */
fun memberIndexByVertex(influence: SkinInfluence, vertexCount: Int): IntArray {
	val memberOf = IntArray(vertexCount) { -1 }

	for (memberIndex in 0 until influence.memberCount) {
		val vertexIndex = influence.vertices[memberIndex]

		if (vertexIndex in 0 until vertexCount) {
			memberOf[vertexIndex] = memberIndex
		}
	}

	return memberOf
}

/**
 * The nearest rotation deformer at or above a deformer: the bone a share of a skin hangs from.
 *
 * @param PuppetModel puppet     The puppet.
 * @param DeformerId  deformerId The deformer.
 * @return DeformerId? The bone, or null when no rotation deformer is at or above it.
 */
fun nearestBone(puppet: PuppetModel, deformerId: DeformerId): DeformerId? = puppet.deformerChain(deformerId).firstOrNull { deformer -> deformer is Deformer.Rotation }?.id

/**
 * A chain's items listed root first: an item whose bone is above another's stands before it, and the items keep the
 * order they were given in wherever that leaves a choice.  An item's bone is the nearest rotation deformer at or
 * above its deformer.
 *
 * A skin's shares are listed this way, and so are the segments of a chain read from a file, so the share listed
 * first of two is the one nearer the root wherever one is: it is the glue's mesh A (CMO3 §3 Skinning Chains, "The
 * glue"), and it takes a triangle or a place under a limit that the two weigh the same in.
 *
 * @param PuppetModel puppet       The puppet the deformers are in.
 * @param List<TItem> items        The items, in the order to keep where nothing else decides.
 * @param Function    deformerOf   The deformer an item hangs from, or null for none.
 * @param Function    standsBefore Whether the first item has to stand before the second for a reason other than its
 *   bone; nothing does unless given.
 * @return List<TItem> The items, root first.  Where the reasons given run in a ring, the items of the ring keep the
 *   order they were given in.
 */
fun <TItem> rootFirst(puppet: PuppetModel, items: List<TItem>, deformerOf: (TItem) -> DeformerId?, standsBefore: (TItem, TItem) -> Boolean = { _, _ -> false }): List<TItem> {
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
 * Holds one vertex to [limit] shares.  Held by more, it keeps its largest weights, the earlier share winning a tie,
 * and the other shares let go of it.
 *
 * A share that holds the vertex at weight 0 lets go with nothing lost, and what is kept stands as it was.  Where a
 * weight above 0 goes, what is kept is scaled to sum to 1 ([rescaleVertexShares]).
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @param Int              vertexIndex The vertex.
 * @param Int              limit       The most shares that may hold the vertex.
 * @return Boolean True when the vertex gave up a weight above 0.
 */
fun limitVertexShares(weights: List<FloatArray>, vertexIndex: Int, limit: Int): Boolean {
	val holders = weights.indices.filter { shareIndex -> !weights[shareIndex][vertexIndex].isNaN() }

	if (holders.size <= limit) {
		return false
	}

	val keepers = holders.sortedByDescending { shareIndex -> weights[shareIndex][vertexIndex] }.take(limit)
	val gaveWeightUp = holders.any { shareIndex -> shareIndex !in keepers && weights[shareIndex][vertexIndex] > 0f }

	for (shareIndex in holders) {
		if (shareIndex !in keepers) {
			weights[shareIndex][vertexIndex] = Float.NaN
		}
	}

	if (gaveWeightUp) {
		rescaleVertexShares(weights, keepers.sorted(), vertexIndex)
	}

	return gaveWeightUp
}

/**
 * Scales the weights a vertex's holders give it to sum to 1, the last one taking what the others leave so the sum
 * is exact.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex; rewritten.
 * @param List<Int>        holders     The shares that hold the vertex.
 * @param Int              vertexIndex The vertex.
 */
fun rescaleVertexShares(weights: List<FloatArray>, holders: List<Int>, vertexIndex: Int) {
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