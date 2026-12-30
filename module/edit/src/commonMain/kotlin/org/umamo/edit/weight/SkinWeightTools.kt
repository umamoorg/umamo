package org.umamo.edit.weight

import org.umamo.edit.WeightTool
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.memberWeightsByVertex
import kotlin.math.abs
import kotlin.math.floor

/*
 * The weight tools: each reads the weights a deformer gives a mesh, works out new ones from them, and sets those
 * through the one weight rule (WeightTable.settle, SkinWeights.kt).
 *
 * A tool over several deformers reads all of them as the skin stands before it sets any, so their order makes no
 * difference.  The deformers a tool runs over are all being set, so none of them gives way to fill what another left:
 * what they leave together is the parent's.
 */

/** Whether a vertex this tool brings to 0 leaves the deformer, rather than staying in it at 0. */
private val WeightTool.takesOutAtZero: Boolean
	get() = this is WeightTool.Smooth || (this is WeightTool.Invert && removeWeights)

/**
 * The weights this tool makes of one deformer's.  [WeightTool.Clean] sets no weight and gives them back as they are.
 *
 * @param FloatArray     weights   One weight per mesh vertex, NaN where the deformer does not hold the vertex.
 * @param List<Int>      vertices  The vertices the tool acts on.
 * @param List<IntArray> neighbors Each mesh vertex's neighbors, which Smooth alone reads.
 * @return FloatArray The new weights, NaN where the deformer is still not to hold the vertex.
 */
private fun WeightTool.reworked(weights: FloatArray, vertices: List<Int>, neighbors: List<IntArray>): FloatArray {
	/**
	 * The weights with each acted-on vertex the deformer holds given a new one.
	 *
	 * @param Function weightOf The new weight from the old, held to 0 to 1 afterwards.
	 * @return FloatArray The new weights.
	 */
	fun eachHeld(weightOf: (Float) -> Float): FloatArray {
		val reworked = weights.copyOf()

		for (vertexIndex in vertices) {
			if (!weights[vertexIndex].isNaN()) {
				reworked[vertexIndex] = weightOf(weights[vertexIndex]).coerceIn(0f, 1f)
			}
		}

		return reworked
	}

	return when (this) {
		WeightTool.Normalize -> {
			val largest = vertices.maxOf { vertexIndex -> weights[vertexIndex].takeUnless { weight -> weight.isNaN() } ?: 0f }

			if (largest > 0f) eachHeld { weight -> weight / largest } else weights
		}

		is WeightTool.Invert -> {
			val inverted = eachHeld { weight -> 1f - weight }

			if (addWeights) {
				for (vertexIndex in vertices) {
					if (weights[vertexIndex].isNaN()) {
						inverted[vertexIndex] = 1f
					}
				}
			}

			inverted
		}

		is WeightTool.Clean -> {
			weights
		}

		is WeightTool.Quantize -> {
			steps.coerceAtLeast(1).toFloat().let { stepCount -> eachHeld { weight -> floor(weight * stepCount + 0.5f) / stepCount } }
		}

		is WeightTool.Levels -> {
			eachHeld { weight -> (weight + offset) * gain }
		}

		is WeightTool.Smooth -> {
			smoothed(weights, vertices, neighbors)
		}
	}
}

/**
 * One deformer's weights smoothed.  Each time, every acted-on vertex reads its neighbors as the time before left them,
 * and a neighbor that is not acted on is read as well.  A vertex with no neighbor keeps its weight.
 *
 * @param FloatArray     weights   One weight per mesh vertex, NaN where the deformer does not hold the vertex.
 * @param List<Int>      vertices  The vertices to smooth.
 * @param List<IntArray> neighbors Each mesh vertex's neighbors.
 * @return FloatArray The new weights, a number on every acted-on vertex.
 */
private fun WeightTool.Smooth.smoothed(weights: FloatArray, vertices: List<Int>, neighbors: List<IntArray>): FloatArray {
	val held = abs(expand).coerceAtMost(1f)
	val moved = factor.coerceIn(0f, 1f)
	var before = FloatArray(weights.size) { vertexIndex -> weights[vertexIndex].takeUnless { weight -> weight.isNaN() } ?: 0f }

	repeat(iterations.coerceAtLeast(0)) {
		val after = before.copyOf()

		for (vertexIndex in vertices) {
			val own = before[vertexIndex]
			var sum = 0f
			var count = 0f

			for (neighbor in neighbors.getOrNull(vertexIndex) ?: continue) {
				val other = before[neighbor]
				val pullsAgainst = if (expand > 0f) other < own else expand < 0f && other > own
				// A neighbor that pulls the other way from Expand counts for less, and reads nearer this vertex's own weight.
				val share = if (pullsAgainst) 1f - held else 1f
				sum += share * (if (pullsAgainst) own * held + other * (1f - held) else other)
				count += share
			}

			if (count > 0f) {
				after[vertexIndex] = (own * (1f - moved) + sum / count * moved).coerceIn(0f, 1f)
			}
		}

		before = after
	}

	return weights.copyOf().also { smoothed ->
		for (vertexIndex in vertices) {
			smoothed[vertexIndex] = before[vertexIndex]
		}
	}
}

/**
 * This skin with a weight tool run over some of its deformers' weights, each vertex's other weights settled by [rules].
 * A vertex whose weights the tool does not move is left whole as it is, the others included, so a tool at settings that
 * do nothing changes nothing.
 *
 * @param WeightTool      tool        The tool.
 * @param Set<DeformerId> deformerIds The deformers whose weights it works on; a locked one is passed over.
 * @param IntArray        vertices    The vertices it acts on.
 * @param Int             vertexCount The mesh's vertex count.
 * @param List<IntArray>  neighbors   Each mesh vertex's neighbors, for a Smooth; another tool may be given none.
 * @param WeightEditRules rules       How the other weights are treated.
 * @param Function        joinRestsOf Where each mesh vertex rests in the space of a deformer a vertex is to join, x then y,
 *                                    NaN for a vertex that cannot join it, or null when none can.  Asked once for each such deformer, and for no other.
 * @return SkinBinding The edited skin, or this one when nothing changes.
 */
fun SkinBinding.withWeightTool(
	tool: WeightTool,
	deformerIds: Set<DeformerId>,
	vertices: IntArray,
	vertexCount: Int,
	neighbors: List<IntArray>,
	rules: WeightEditRules,
	joinRestsOf: (DeformerId) -> FloatArray?,
): SkinBinding {
	val edited = influences.indices.filter { influenceIndex -> influences[influenceIndex].deformerId.let { deformerId -> deformerId in deformerIds && deformerId !in rules.locked } }
	val actedOn = vertices.filter { vertexIndex -> vertexIndex in 0 until vertexCount }

	if (edited.isEmpty() || actedOn.isEmpty()) {
		return this
	}

	if (tool is WeightTool.Clean) {
		return cleaned(tool, edited, actedOn, vertexCount, rules)
	}

	val table = WeightTable(this, vertexCount)
	val wanted = edited.map { influenceIndex -> tool.reworked(memberWeightsByVertex(influences[influenceIndex], vertexCount), actedOn, neighbors) }
	val restsAsked = HashMap<DeformerId, FloatArray?>()

	/**
	 * Whether a vertex can join an influence, asking for the influence's rests the first time one is to.
	 *
	 * @param DeformerId deformerId  The influence's deformer.
	 * @param Int        vertexIndex The vertex.
	 * @return Boolean True when there is a place for it to join at.
	 */
	fun canJoin(deformerId: DeformerId, vertexIndex: Int): Boolean {
		if (deformerId !in restsAsked) {
			restsAsked[deformerId] = joinRestsOf(deformerId)
		}

		return restsAsked[deformerId].hasRestFor(vertexIndex, vertexCount)
	}

	for (vertexIndex in actedOn) {
		var moved = false

		for ((position, influenceIndex) in edited.withIndex()) {
			val current = table.weightAt(influenceIndex, vertexIndex)
			val next = wanted[position][vertexIndex].let { weight -> if (weight == 0f && tool.takesOutAtZero) Float.NaN else weight }
			val moves = abs((if (next.isNaN()) 0f else next) - (if (current.isNaN()) 0f else current)) > WEIGHT_SUM_STEP

			if (current.isNaN() && (next.isNaN() || !canJoin(influences[influenceIndex].deformerId, vertexIndex))) {
				continue
			}

			if (moves || next.isNaN()) {
				table.put(influenceIndex, vertexIndex, next)
			}

			moved = moved || moves
		}

		// A vertex that only left at 0 gave nothing up, so there is nothing to settle.
		if (!moved) {
			continue
		}

		table.settle(vertexIndex, edited, rules)

		if (tool.takesOutAtZero) {
			edited.filter { influenceIndex -> table.weightAt(influenceIndex, vertexIndex) == 0f }.forEach { influenceIndex -> table.put(influenceIndex, vertexIndex, Float.NaN) }
		}
	}

	return table.rebuilt { deformerId -> restsAsked[deformerId] }
}

/**
 * This skin with the vertices of little weight taken out of some influences (Clean).  What a vertex gave up goes where
 * taking it out by hand would send it ([withoutMembers]); a vertex that leaves at 0 gave up nothing, so its other
 * weights stay as they are.
 *
 * @param WeightTool.Clean tool        The tool.
 * @param List<Int>        edited      The influences to clean, none of them locked.
 * @param List<Int>        vertices    The vertices to act on.
 * @param Int              vertexCount The mesh's vertex count.
 * @param WeightEditRules  rules       How the other weights are treated.
 * @return SkinBinding The cleaned skin, or this one when no vertex leaves an influence.
 */
private fun SkinBinding.cleaned(tool: WeightTool.Clean, edited: List<Int>, vertices: List<Int>, vertexCount: Int, rules: WeightEditRules): SkinBinding {
	val table = WeightTable(this, vertexCount)

	for (vertexIndex in vertices) {
		// A weight that is not there is NaN, which is within no limit.
		val small = edited.filter { influenceIndex -> table.weightAt(influenceIndex, vertexIndex) <= tool.limit }
		val leavesEveryGroup = small.size == influences.indices.count { influenceIndex -> !table.weightAt(influenceIndex, vertexIndex).isNaN() }
		val leaving = if (tool.keepSingle && leavesEveryGroup && small.isNotEmpty()) small.minusElement(small.maxBy { influenceIndex -> table.weightAt(influenceIndex, vertexIndex) }) else small
		val givesUpWeight = leaving.any { influenceIndex -> table.weightAt(influenceIndex, vertexIndex) > 0f }

		for (influenceIndex in leaving) {
			table.put(influenceIndex, vertexIndex, Float.NaN)
		}

		if (rules.autoNormalize && givesUpWeight) {
			val others = table.othersOf(vertexIndex, emptyList(), rules.locked)
			table.scaleTo(others.unlocked, vertexIndex, (1f - others.lockedSum).coerceAtLeast(0f))
		}
	}

	return table.rebuilt()
}

/**
 * This skin with a weight tool run over what its vertices leave their parent.  The parent has no members to add or take
 * out, so each new weight is set by scaling the vertex's bone weights ([withParentWeights]), and one Clean takes out
 * goes to the bones whole.  A vertex no unlocked bone holds weight on is left as it is.
 *
 * @param WeightTool      tool        The tool.
 * @param IntArray        vertices    The vertices it acts on.
 * @param Int             vertexCount The mesh's vertex count.
 * @param List<IntArray>  neighbors   Each mesh vertex's neighbors, for a Smooth; another tool may be given none.
 * @param Set<DeformerId> locked      The deformers whose weights stay as they are.
 * @return SkinBinding The edited skin, or this one when nothing changes.
 */
fun SkinBinding.withWeightToolOnParent(tool: WeightTool, vertices: IntArray, vertexCount: Int, neighbors: List<IntArray>, locked: Set<DeformerId>): SkinBinding {
	val actedOn = vertices.filter { vertexIndex -> vertexIndex in 0 until vertexCount }

	if (actedOn.isEmpty()) {
		return this
	}

	val weights = FloatArray(vertexCount) { vertexIndex -> parentWeightAt(vertexIndex) }
	val wanted =
		if (tool is WeightTool.Clean) {
			FloatArray(vertexCount) { vertexIndex -> weights[vertexIndex].let { weight -> if (weight <= tool.limit) 0f else weight } }
		} else {
			tool.reworked(weights, actedOn, neighbors)
		}

	return withParentWeights(vertices, vertexCount, locked) { vertexIndex, current -> wanted[vertexIndex].takeUnless { weight -> abs(weight - current) <= WEIGHT_SUM_STEP } ?: Float.NaN }
}