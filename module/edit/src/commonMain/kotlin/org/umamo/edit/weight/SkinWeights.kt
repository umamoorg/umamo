package org.umamo.edit.weight

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.SkinShareWeights
import org.umamo.runtime.model.limitVertexShares
import org.umamo.runtime.model.memberIndexByVertex
import org.umamo.runtime.model.memberWeightsByVertex
import org.umamo.runtime.model.skinShareWeightsOf
import kotlin.math.abs

/*
 * The weight rules: what setting one deformer's weight on a vertex does to the vertex's other weights, and the edits
 * built on that.
 *
 * A vertex gives each influence it is a member of that member's weight, and its parent whatever is left
 * ([SkinBinding]).  So a vertex's bone weights may sum to less than 1 and never to more, and every edit here ends
 * with a skin that holds to that ([skinProblems]).  A deformer a rigger has locked keeps its weights through each of
 * them, and through [skinLimitedTo] where the caller passes the locks.
 *
 * A weight an edit brings to 0 stays a member at 0: the deformer still places the vertex.  Only an edit that takes
 * vertices out of a group ends a membership.
 *
 * The tools that rework weights a deformer already gives, such as Levels and Smooth, are in SkinWeightTools.kt.
 */

/**
 * One float step at 1: as far as rounding alone puts a vertex's summed weights from where they stand on paper.  Sums
 * that near are taken as equal, so an edit that asks for what a vertex already has changes nothing.
 */
internal const val WEIGHT_SUM_STEP = 1.1920929e-7f

/**
 * How an edit of one deformer's weight on a vertex treats the vertex's other weights.
 *
 * @property Boolean         autoNormalize Whether the vertex's other bone weights are scaled to fill what the edited
 *   one leaves, so the bones go on carrying the vertex whole.  Without it they are scaled only as far as the sum has
 *   to come down to 1, and the parent takes or gives the difference.
 * @property Set<DeformerId> locked        The deformers whose weights an edit leaves as they are.
 */
data class WeightEditRules(val autoNormalize: Boolean, val locked: Set<DeformerId> = emptySet())

/**
 * One deformer's weight on one vertex.
 *
 * @property DeformerId deformerId The deformer.
 * @property Float      weight     The weight, from 0 to 1.
 */
data class VertexWeight(val deformerId: DeformerId, val weight: Float)

/**
 * A vertex's other weights, as an edit of one of its weights reads them.
 *
 * @property Float     lockedSum   What the locked influences give the vertex together.
 * @property Float     unlockedSum What the unlocked ones give it together.
 * @property List<Int> unlocked    The unlocked influences that hold the vertex, by index.
 */
internal class OtherWeights(val lockedSum: Float, val unlockedSum: Float, val unlocked: List<Int>)

/**
 * A skin's weights laid out for editing: per influence one weight per mesh vertex, NaN where the vertex is not a
 * member.  It notes which influences an edit touched, so one that nothing touched comes back as the instance it was.
 *
 * @property SkinBinding binding     The skin being edited.
 * @property Int         vertexCount The mesh's vertex count.
 */
internal class WeightTable(private val binding: SkinBinding, private val vertexCount: Int) {
	private val rows: List<FloatArray> = binding.influences.map { influence -> memberWeightsByVertex(influence, vertexCount) }
	private val weightsChanged = BooleanArray(rows.size)
	private val membersChanged = BooleanArray(rows.size)

	/**
	 * An influence's weight on a vertex.
	 *
	 * @param Int influenceIndex The influence.
	 * @param Int vertexIndex    The vertex.
	 * @return Float The weight, or NaN when the vertex is not a member.
	 */
	fun weightAt(influenceIndex: Int, vertexIndex: Int): Float = rows[influenceIndex][vertexIndex]

	/**
	 * Sets an influence's weight on a vertex.  NaN takes the vertex out of the influence, and a weight on a vertex
	 * that was not a member makes it one.
	 *
	 * @param Int   influenceIndex The influence.
	 * @param Int   vertexIndex    The vertex.
	 * @param Float weight         The weight, or NaN.
	 */
	fun put(influenceIndex: Int, vertexIndex: Int, weight: Float) {
		val before = rows[influenceIndex][vertexIndex]

		if (before == weight || (before.isNaN() && weight.isNaN())) {
			return
		}

		if (before.isNaN() != weight.isNaN()) {
			membersChanged[influenceIndex] = true
		} else {
			weightsChanged[influenceIndex] = true
		}

		rows[influenceIndex][vertexIndex] = weight
	}

	/**
	 * What every influence but the ones being set gives a vertex.
	 *
	 * @param Int             vertexIndex The vertex.
	 * @param List<Int>       except      The influences left out, or none to read them all.
	 * @param Set<DeformerId> locked      The locked deformers.
	 * @return OtherWeights The sums, and the unlocked influences that hold the vertex.
	 */
	fun othersOf(vertexIndex: Int, except: List<Int>, locked: Set<DeformerId>): OtherWeights {
		var lockedSum = 0f
		var unlockedSum = 0f
		val unlocked = ArrayList<Int>()

		for (influenceIndex in rows.indices) {
			val weight = rows[influenceIndex][vertexIndex]

			if (weight.isNaN() || influenceIndex in except) {
				continue
			}

			if (binding.influences[influenceIndex].deformerId in locked) {
				lockedSum += weight
			} else {
				unlockedSum += weight
				unlocked.add(influenceIndex)
			}
		}

		return OtherWeights(lockedSum, unlockedSum, unlocked)
	}

	/**
	 * Scales the weights some influences give a vertex to sum to [target], each keeping its share of the sum.  The
	 * last one above 0 takes what the others leave, so the sum is exact, and a weight of 0 stays 0.
	 *
	 * @param List<Int> influenceIndices The influences.
	 * @param Int       vertexIndex      The vertex.
	 * @param Float     target           What they are to sum to.
	 */
	fun scaleTo(influenceIndices: List<Int>, vertexIndex: Int, target: Float) {
		val sum = influenceIndices.sumOf { influenceIndex -> rows[influenceIndex][vertexIndex].toDouble() }
		val lastAboveZero = influenceIndices.lastOrNull { influenceIndex -> rows[influenceIndex][vertexIndex] > 0f } ?: return
		var given = 0f

		for (influenceIndex in influenceIndices) {
			val weight = rows[influenceIndex][vertexIndex]
			val scaled = if (influenceIndex == lastAboveZero) (target - given).coerceAtLeast(0f) else (weight / sum * target).toFloat()
			put(influenceIndex, vertexIndex, scaled)
			given += scaled
		}
	}

	/**
	 * Fits a vertex's weights together once an edit has set the ones it is about.  Those are held to what the locked
	 * weights leave, scaled down together where they ask for more.  The vertex's other unlocked weights then fill the
	 * rest with [WeightEditRules.autoNormalize], and without it come down only where the sum would pass 1.  Whatever no
	 * influence takes is the parent's.
	 *
	 * @param Int             vertexIndex The vertex.
	 * @param List<Int>       edited      The influences the edit set, none of them locked.
	 * @param WeightEditRules rules       How the other weights are treated.
	 */
	fun settle(vertexIndex: Int, edited: List<Int>, rules: WeightEditRules) {
		val others = othersOf(vertexIndex, edited, rules.locked)
		val available = (1f - others.lockedSum).coerceAtLeast(0f)
		val holding = edited.filter { influenceIndex -> !rows[influenceIndex][vertexIndex].isNaN() }
		var taken = 0f

		for (influenceIndex in holding) {
			taken += rows[influenceIndex][vertexIndex]
		}

		if (taken > available) {
			scaleTo(holding, vertexIndex, available)
			taken = available
		}

		val room = (1f - taken - others.lockedSum).coerceAtLeast(0f)
		// The others fill the room when they are kept to the whole, and otherwise only come down to fit it.
		val othersScale = if (rules.autoNormalize) others.unlockedSum > 0f && abs(others.unlockedSum - room) > WEIGHT_SUM_STEP else others.unlockedSum > room + WEIGHT_SUM_STEP

		if (othersScale) {
			scaleTo(others.unlocked, vertexIndex, room)
		}
	}

	/**
	 * The skin with the table's weights.
	 *
	 * @param Function joinOffsetsOf The keyed offsets a vertex brings to a deformer whose influence it joins, two floats per
	 *   mesh vertex in each cell, or null for none.
	 * @param Function joinRestsOf   Where each mesh vertex rests in the space of a deformer whose influence gained members,
	 *   x then y; asked for none when no influence did.
	 * @return SkinBinding The edited skin, or the one the table was made from when nothing in it differs.
	 */
	fun rebuilt(joinOffsetsOf: (DeformerId) -> KeyformGrid<MeshDeltaForm>? = { null }, joinRestsOf: (DeformerId) -> FloatArray? = { null }): SkinBinding {
		var changed = false
		val influences =
			binding.influences.mapIndexed { influenceIndex, influence ->
				val edited =
					when {
						membersChanged[influenceIndex] -> influence.withMembersOf(rows[influenceIndex], joinRestsOf(influence.deformerId), joinOffsetsOf(influence.deformerId))
						weightsChanged[influenceIndex] -> influence.withWeightsOf(rows[influenceIndex])
						else -> influence
					}
				changed = changed || edited !== influence
				edited
			}

		return if (changed) SkinBinding(influences) else binding
	}
}

/**
 * This influence with its members' weights read from a per-vertex layout.
 *
 * @param FloatArray weightByVertex One weight per mesh vertex.
 * @return SkinInfluence The influence, or this one when no weight differs.
 */
private fun SkinInfluence.withWeightsOf(weightByVertex: FloatArray): SkinInfluence {
	val edited = FloatArray(weights.size) { memberIndex -> vertices.getOrNull(memberIndex)?.let { vertexIndex -> weightByVertex.getOrNull(vertexIndex) } ?: weights[memberIndex] }

	return if (edited.contentEquals(weights)) this else copy(weights = edited)
}

/**
 * Whether these rests have a place for a vertex to join a deformer's influence at.  Rests hold one place per mesh
 * vertex, x then y, and NaN for a vertex the deformer cannot reach, which must never be stored as where it rests.
 *
 * @param Int vertexIndex The vertex.
 * @param Int vertexCount The mesh's vertex count.
 * @return Boolean False with no rests, with rests for a mesh of another size, and for a vertex with no place.
 */
fun FloatArray?.hasRestFor(vertexIndex: Int, vertexCount: Int): Boolean =
	this != null && size == vertexCount * 2 && !this[vertexIndex * 2].isNaN() && !this[vertexIndex * 2 + 1].isNaN()

/**
 * Whether two keyform grids have the same keys: the same parameters in the same order, each keyed at the same values.
 *
 * @param KeyformGrid<*> other The other grid.
 * @return Boolean True when a cell of one stands where the same cell of the other does.
 */
private fun KeyformGrid<*>.hasKeysOf(other: KeyformGrid<*>): Boolean =
	axes.size == other.axes.size && axes.indices.all { axisIndex -> axes[axisIndex].parameterId == other.axes[axisIndex].parameterId && axes[axisIndex].keys.contentEquals(other.axes[axisIndex].keys) }

/**
 * This influence with its members read from a per-vertex layout: a vertex that left has its weight, its rest
 * position, and its keyed offsets taken out, and a vertex that joined rests where [joinRests] has it and moves as
 * [joinOffsets] has it where the keys allow.
 *
 * @param FloatArray                  weightByVertex One weight per mesh vertex, NaN where the vertex is not a member.
 * @param FloatArray?                 joinRests      Where each mesh vertex rests in the deformer's space, x then y, or null when no
 *   vertex joined.
 * @param KeyformGrid<MeshDeltaForm>? joinOffsets    The keyed offsets a joined vertex brings, two floats per mesh vertex
 *   in each cell, or null for none.
 * @return SkinInfluence The influence over the new members.
 */
private fun SkinInfluence.withMembersOf(weightByVertex: FloatArray, joinRests: FloatArray?, joinOffsets: KeyformGrid<MeshDeltaForm>?): SkinInfluence {
	val memberBefore = memberIndexByVertex(this, weightByVertex.size)
	val members = weightByVertex.indices.filter { vertexIndex -> !weightByVertex[vertexIndex].isNaN() }

	// A vertex an edit put in and took out again leaves the members as they were.
	if (members.toIntArray().contentEquals(vertices)) {
		return withWeightsOf(weightByVertex)
	}

	/**
	 * A per-member array of pairs carried over to the new members: a kept member's pair as it was, and a joined
	 * vertex's from [joined], or zeros when there is none.
	 *
	 * @param FloatArray  pairs  The pairs per member before.
	 * @param FloatArray? joined The pairs per mesh vertex that a joined vertex takes.
	 * @return FloatArray The pairs per new member.
	 */
	fun carried(pairs: FloatArray, joined: FloatArray?): FloatArray {
		val carriedPairs = FloatArray(members.size * 2)

		for ((memberIndex, vertexIndex) in members.withIndex()) {
			val before = memberBefore[vertexIndex]

			if (before >= 0) {
				pairs.copyInto(carriedPairs, memberIndex * 2, before * 2, before * 2 + 2)
			} else {
				joined?.copyInto(carriedPairs, memberIndex * 2, vertexIndex * 2, vertexIndex * 2 + 2)
			}
		}

		return carriedPairs
	}

	val joinsAnEmptyInfluence = members.isNotEmpty() && members.none { vertexIndex -> memberBefore[vertexIndex] >= 0 }
	// Offsets on other keys than the influence's have no cell to go to, so a vertex joins without them.  An influence that
	// keeps none of the members it had takes the brought keys for its own.
	val broughtOffsets = joinOffsets?.takeIf { brought -> joinsAnEmptyInfluence || offsetGrid?.hasKeysOf(brought) == true }
	// With nothing kept from before, there is no offset of the influence's own to carry over beside the brought ones.
	val keptGrid = if (joinsAnEmptyInfluence && broughtOffsets != null) broughtOffsets else offsetGrid
	val nothingKept = FloatArray(vertices.size * 2)

	return SkinInfluence(
		deformerId = deformerId,
		vertices = members.toIntArray(),
		weights = FloatArray(members.size) { memberIndex -> weightByVertex[members[memberIndex]] },
		restPositions = carried(restPositions, joinRests),
		offsetGrid =
			keptGrid?.let { grid ->
				KeyformGrid(
					grid.axes,
					grid.cells.map { cell ->
						val kept = if (grid === broughtOffsets) nothingKept else cell.form.positionDeltas
						val brought = broughtOffsets?.cellsByLinearIndex?.get(grid.linearIndexOf(cell.coordinate))?.form?.positionDeltas

						KeyformCell(cell.coordinate, MeshDeltaForm(carried(kept, brought)))
					},
				)
			},
	)
}

/**
 * The weight each deformer gives a vertex, one entry per influence the vertex is a member of, in the skin's order.
 * What the parent keeps is [SkinBinding.parentWeightAt].
 *
 * @param Int vertexIndex The vertex.
 * @return List<VertexWeight> The deformers and their weights.
 */
fun SkinBinding.weightsAt(vertexIndex: Int): List<VertexWeight> =
	influences.mapNotNull { influence ->
		val memberIndex = influence.vertices.indexOf(vertexIndex)

		if (memberIndex < 0 || memberIndex >= influence.weights.size) null else VertexWeight(influence.deformerId, influence.weights[memberIndex])
	}

/**
 * One deformer's weight on every vertex of the mesh.
 *
 * @param DeformerId deformerId  The deformer.
 * @param Int        vertexCount The mesh's vertex count.
 * @return FloatArray? One weight per vertex, NaN where the vertex is not a member, or null when the skin has no
 *   influence of the deformer.
 */
fun SkinBinding.groupWeights(deformerId: DeformerId, vertexCount: Int): FloatArray? = influenceOf(deformerId)?.let { influence -> memberWeightsByVertex(influence, vertexCount) }

/**
 * This skin with an influence of [deformerId] that holds no vertex yet.
 *
 * @param DeformerId deformerId The deformer.
 * @return SkinBinding The skin, or this one when it already has an influence of the deformer.
 */
fun SkinBinding.withGroup(deformerId: DeformerId): SkinBinding =
	if (influenceOf(deformerId) != null) {
		this
	} else {
		SkinBinding(influences + SkinInfluence(deformerId, IntArray(0), FloatArray(0), FloatArray(0)))
	}

/**
 * This skin without its influence of [deformerId]: what its members gave it goes back to the parent.
 *
 * @param DeformerId deformerId The deformer.
 * @return SkinBinding The skin, which may be left with no influence, or this one when it has none of the deformer.
 */
fun SkinBinding.withoutGroup(deformerId: DeformerId): SkinBinding = if (influenceOf(deformerId) == null) this else SkinBinding(influences.filterNot { influence -> influence.deformerId == deformerId })

/**
 * This skin with one deformer's weight set on some vertices, each vertex's other weights settled by [rules].
 *
 * The weight is held to what the vertex's locked weights leave.  With [WeightEditRules.autoNormalize] the vertex's
 * other unlocked bone weights are then scaled to fill the rest, and where none holds any, the parent takes it.
 * Without it they are scaled only where the sum would pass 1.  A vertex that is not a member joins, resting where
 * [joinRests] has it, and one it has no place for ([hasRestFor]) stays out.
 *
 * @param DeformerId      deformerId  The deformer whose weight is set.
 * @param IntArray        vertices    The vertices to set it on.
 * @param Int             vertexCount The mesh's vertex count.
 * @param WeightEditRules rules       How the other weights are treated.
 * @param FloatArray?     joinRests   Where each mesh vertex rests in the deformer's space, x then y, or null to set
 *   the weight on members alone.
 * @param Function        weightOf    The wanted weight of a vertex, given the vertex and its weight now, which is NaN for a
 *   vertex that is not a member; NaN leaves the vertex as it is.
 * @return SkinBinding The edited skin, or this one when nothing changes: no such influence, a locked one, or no
 *   vertex whose weight moves.
 */
fun SkinBinding.withGroupWeights(
	deformerId: DeformerId,
	vertices: IntArray,
	vertexCount: Int,
	rules: WeightEditRules,
	joinRests: FloatArray?,
	weightOf: (vertexIndex: Int, current: Float) -> Float,
): SkinBinding {
	val groupIndex = influences.indexOfFirst { influence -> influence.deformerId == deformerId }

	if (groupIndex < 0 || deformerId in rules.locked) {
		return this
	}

	val table = WeightTable(this, vertexCount)
	val edited = listOf(groupIndex)

	for (vertexIndex in vertices) {
		if (vertexIndex !in 0 until vertexCount) {
			continue
		}

		val current = table.weightAt(groupIndex, vertexIndex)

		if (current.isNaN() && !joinRests.hasRestFor(vertexIndex, vertexCount)) {
			continue
		}

		val wanted = weightOf(vertexIndex, current)

		if (wanted.isNaN()) {
			continue
		}

		table.put(groupIndex, vertexIndex, wanted.coerceIn(0f, 1f))
		table.settle(vertexIndex, edited, rules)
	}

	return table.rebuilt { joinRests }
}

/**
 * This skin with the weight some vertices leave their parent set: each vertex's unlocked bone weights are scaled to
 * what the parent's and the locked weights leave.  A vertex no unlocked bone holds weight on is left as it is, since
 * there is nothing to scale.
 *
 * @param IntArray        vertices    The vertices.
 * @param Int             vertexCount The mesh's vertex count.
 * @param Set<DeformerId> locked      The deformers whose weights stay as they are.
 * @param Function        weightOf    The parent's wanted weight on a vertex, given the vertex and the parent's weight now; NaN
 *   leaves the vertex as it is.
 * @return SkinBinding The edited skin, or this one when nothing changes.
 */
fun SkinBinding.withParentWeights(vertices: IntArray, vertexCount: Int, locked: Set<DeformerId>, weightOf: (vertexIndex: Int, current: Float) -> Float): SkinBinding {
	val table = WeightTable(this, vertexCount)

	for (vertexIndex in vertices) {
		if (vertexIndex !in 0 until vertexCount) {
			continue
		}

		val bones = table.othersOf(vertexIndex, emptyList(), locked)

		if (bones.unlockedSum <= 0f) {
			continue
		}

		val wanted = weightOf(vertexIndex, parentWeightAt(vertexIndex))

		if (wanted.isNaN()) {
			continue
		}

		val available = (1f - bones.lockedSum).coerceAtLeast(0f)
		table.scaleTo(bones.unlocked, vertexIndex, available - wanted.coerceIn(0f, available))
	}

	return table.rebuilt()
}

/**
 * This skin with some vertices taken out of one deformer's influence.  With [WeightEditRules.autoNormalize] each
 * such vertex's other unlocked bone weights are scaled to fill what the locked ones leave; without it the parent
 * takes what the vertex gave the deformer.  A vertex the deformer had at weight 0 gave it nothing, so its other
 * weights stay as they are either way.
 *
 * @param DeformerId      deformerId  The deformer.
 * @param IntArray        vertices    The vertices to take out.
 * @param Int             vertexCount The mesh's vertex count.
 * @param WeightEditRules rules       How the other weights are treated.
 * @return SkinBinding The edited skin, or this one when nothing changes: no such influence, a locked one, or no
 *   member among the vertices.
 */
fun SkinBinding.withoutMembers(deformerId: DeformerId, vertices: IntArray, vertexCount: Int, rules: WeightEditRules): SkinBinding {
	val groupIndex = influences.indexOfFirst { influence -> influence.deformerId == deformerId }

	if (groupIndex < 0 || deformerId in rules.locked) {
		return this
	}

	val table = WeightTable(this, vertexCount)

	for (vertexIndex in vertices) {
		if (vertexIndex !in 0 until vertexCount) {
			continue
		}

		val given = table.weightAt(groupIndex, vertexIndex)

		if (given.isNaN()) {
			continue
		}

		table.put(groupIndex, vertexIndex, Float.NaN)

		if (rules.autoNormalize && given > 0f) {
			val others = table.othersOf(vertexIndex, listOf(groupIndex), rules.locked)
			table.scaleTo(others.unlocked, vertexIndex, (1f - others.lockedSum).coerceAtLeast(0f))
		}
	}

	return table.rebuilt()
}

/**
 * This skin with some vertices taken out of every influence that is not locked, so the parent carries what those
 * influences gave them.
 *
 * @param IntArray        vertices    The vertices to take out.
 * @param Int             vertexCount The mesh's vertex count.
 * @param Set<DeformerId> locked      The deformers whose members stay.
 * @return SkinBinding The edited skin, or this one when none of the vertices is a member of an unlocked influence.
 */
fun SkinBinding.withoutMembersOfAnyGroup(vertices: IntArray, vertexCount: Int, locked: Set<DeformerId>): SkinBinding {
	val table = WeightTable(this, vertexCount)

	for (vertexIndex in vertices) {
		if (vertexIndex !in 0 until vertexCount) {
			continue
		}

		for (influenceIndex in table.othersOf(vertexIndex, emptyList(), locked).unlocked) {
			table.put(influenceIndex, vertexIndex, Float.NaN)
		}
	}

	return table.rebuilt()
}

/**
 * This skin with some vertices' bone weights brought to sum to 1, so the parent keeps none of them: each vertex's
 * unlocked weights are scaled to fill what its locked ones leave.  A vertex whose unlocked weights are all 0 is left
 * as it is, since there is no share among them to scale by.
 *
 * @param IntArray        vertices    The vertices.
 * @param Int             vertexCount The mesh's vertex count.
 * @param Set<DeformerId> locked      The deformers whose weights stay as they are.
 * @return SkinBinding The edited skin, or this one when nothing changes.
 */
fun SkinBinding.normalizedAll(vertices: IntArray, vertexCount: Int, locked: Set<DeformerId>): SkinBinding {
	val table = WeightTable(this, vertexCount)

	for (vertexIndex in vertices) {
		if (vertexIndex !in 0 until vertexCount) {
			continue
		}

		val bones = table.othersOf(vertexIndex, emptyList(), locked)
		val target = (1f - bones.lockedSum).coerceAtLeast(0f)

		if (bones.unlockedSum > 0f && abs(bones.unlockedSum - target) > WEIGHT_SUM_STEP) {
			table.scaleTo(bones.unlocked, vertexIndex, target)
		}
	}

	return table.rebuilt()
}

/**
 * This skin with one vertex's weights given to others: each of [vertices] ends in the groups [fromVertex] is in, at
 * its weights, and out of the ones it is not, so its parent keeps what [fromVertex]'s does.
 *
 * A locked influence keeps its weights on every vertex, and what is copied beside it comes down to the room it leaves.
 * A vertex that would have to join an influence with no rest at hand is left as it is, rather than given part of the
 * weights.
 *
 * @param Int                         fromVertex  The vertex the weights are read from.
 * @param IntArray                    vertices    The vertices to give them to; [fromVertex] among them is passed over.
 * @param Int                         vertexCount The mesh's vertex count.
 * @param Set<DeformerId>             locked      The deformers whose weights stay as they are.
 * @param Map<DeformerId, FloatArray> joinRests   Where each mesh vertex rests in a deformer's space, x then y, for each
 *   deformer a vertex may have to join.
 * @return SkinBinding The edited skin, or this one when nothing changes.
 */
fun SkinBinding.withWeightsCopied(fromVertex: Int, vertices: IntArray, vertexCount: Int, locked: Set<DeformerId>, joinRests: Map<DeformerId, FloatArray>): SkinBinding {
	if (fromVertex !in 0 until vertexCount) {
		return this
	}

	val table = WeightTable(this, vertexCount)
	val copied = influences.indices.filter { influenceIndex -> influences[influenceIndex].deformerId !in locked }

	for (vertexIndex in vertices) {
		if (vertexIndex !in 0 until vertexCount || vertexIndex == fromVertex) {
			continue
		}

		val cannotJoin =
			copied.any { influenceIndex ->
				val joins = !table.weightAt(influenceIndex, fromVertex).isNaN() && table.weightAt(influenceIndex, vertexIndex).isNaN()

				joins && !joinRests[influences[influenceIndex].deformerId].hasRestFor(vertexIndex, vertexCount)
			}

		if (cannotJoin) {
			continue
		}

		for (influenceIndex in copied) {
			table.put(influenceIndex, vertexIndex, table.weightAt(influenceIndex, fromVertex))
		}

		val bones = table.othersOf(vertexIndex, emptyList(), locked)
		val room = (1f - bones.lockedSum).coerceAtLeast(0f)

		if (bones.unlockedSum > room + WEIGHT_SUM_STEP) {
			table.scaleTo(bones.unlocked, vertexIndex, room)
		}
	}

	return table.rebuilt { deformerId -> joinRests[deformerId] }
}

/**
 * A rule a caller holds a limited skin to as well, for something the limit on each vertex alone does not settle, such as
 * what the skin has to be for a file it is bound for.
 */
fun interface SkinShareRule {
	/**
	 * Rewrites the shares' weights.
	 *
	 * @param DrawableMesh     mesh          The skinned drawable's mesh.
	 * @param SkinShareWeights shareWeights  The shares, each vertex asked for held to the limit; rewritten in place.
	 * @param IntArray         vertices      The vertices whose weights the rule may change.
	 * @param Int              limit         The most shares that may hold a vertex.
	 * @param Function         carriesWeight Whether a share (first argument) can carry weight on a vertex (second) that joins
	 *   it.  The rule adds a vertex to no other.
	 */
	fun apply(mesh: DrawableMesh, shareWeights: SkinShareWeights, vertices: IntArray, limit: Int, carriesWeight: (shareIndex: Int, vertexIndex: Int) -> Boolean)
}

/**
 * Holds one vertex to [limit] shares, some of them locked.  The locked ones keep their weights, and of the rest the
 * largest stay for as many places as are left, taking the weight of the ones that go.  At least one stays where the
 * locked ones leave weight, over the limit or not, since something has to carry it.
 *
 * @param List<FloatArray> weights      Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @param Int              vertexIndex  The vertex.
 * @param Int              limit        The most shares that may hold the vertex.
 * @param List<Int>        lockedShares The shares that keep what they give.
 */
private fun limitVertexAroundLocks(weights: List<FloatArray>, vertexIndex: Int, limit: Int, lockedShares: List<Int>) {
	val holders = weights.indices.filter { shareIndex -> !weights[shareIndex][vertexIndex].isNaN() }
	val unlocked = holders.filter { shareIndex -> shareIndex !in lockedShares }

	if (holders.size <= limit || unlocked.isEmpty()) {
		return
	}

	val carried = unlocked.sumOf { shareIndex -> weights[shareIndex][vertexIndex].toDouble() }
	val places = maxOf(limit - (holders.size - unlocked.size), if (carried > 0.0) 1 else 0)
	val keepers = unlocked.sortedByDescending { shareIndex -> weights[shareIndex][vertexIndex] }.take(places)
	val kept = keepers.sumOf { shareIndex -> weights[shareIndex][vertexIndex].toDouble() }

	for (shareIndex in unlocked) {
		if (shareIndex !in keepers) {
			weights[shareIndex][vertexIndex] = Float.NaN
		} else if (kept > 0.0) {
			weights[shareIndex][vertexIndex] = (weights[shareIndex][vertexIndex] / kept * carried).toFloat()
		}
	}
}

/**
 * A drawable's skin with some vertices held to [limit] deformers each, its own parent counted where the vertex leaves
 * it weight ([limitVertexShares]).  A vertex over the limit keeps its largest weights, scaled to sum to 1, and leaves
 * the other influences.
 *
 * A [locked] group keeps its members and their weights.  A vertex it holds is limited around it, which may leave the
 * vertex over the limit, and [rule] is not given that vertex.
 *
 * @param Drawable       drawable    The skinned drawable, one of this puppet's.
 * @param IntArray       vertices    The vertices to limit.
 * @param Int            limit       The most deformers a vertex may be weighted to, at least 1.
 * @param SkinShareRule? rule        What the limited skin is held to as well, or null for the limit alone.
 * @param Set            locked      The deformers whose groups stay as they are; none unless given.
 * @param Function       joinRestsOf Where each mesh vertex rests in the space of a deformer whose group the rule has a
 *   vertex join, x then y, NaN for a vertex that cannot, or null when none can.
 * @return SkinBinding? The limited skin, the drawable's own when nothing in it changes, or null for a drawable with no
 *   skin.
 */
fun PuppetModel.skinLimitedTo(
	drawable: Drawable,
	vertices: IntArray,
	limit: Int,
	rule: SkinShareRule? = null,
	locked: Set<DeformerId> = emptySet(),
	joinRestsOf: (DeformerId) -> FloatArray? = { null },
): SkinBinding? {
	val binding = drawable.skin ?: return null
	val mesh = drawable.mesh ?: return binding
	val shareWeights = skinShareWeightsOf(this, drawable) ?: return binding
	val most = limit.coerceAtLeast(1)
	val limited = vertices.filter { vertexIndex -> vertexIndex in 0 until mesh.vertexCount }
	val lockedShares = shareWeights.shares.indices.filter { shareIndex -> shareWeights.shares[shareIndex]?.let { influence -> influence.deformerId in locked } == true }
	val (aroundLocks, free) = limited.partition { vertexIndex -> lockedShares.any { shareIndex -> !shareWeights.weights[shareIndex][vertexIndex].isNaN() } }

	for (vertexIndex in free) {
		limitVertexShares(shareWeights.weights, vertexIndex, most)
	}

	for (vertexIndex in aroundLocks) {
		limitVertexAroundLocks(shareWeights.weights, vertexIndex, most, lockedShares)
	}

	rule?.apply(mesh, shareWeights, free.toIntArray(), most) { shareIndex, vertexIndex ->
		// The parent's base holds every vertex.
		val influence = shareWeights.shares[shareIndex]
		influence == null || (influence.deformerId !in locked && joinRestsOf(influence.deformerId).hasRestFor(vertexIndex, mesh.vertexCount))
	}

	val table = WeightTable(binding, mesh.vertexCount)

	for ((shareIndex, share) in shareWeights.shares.withIndex()) {
		val influenceIndex = binding.influences.indexOfFirst { influence -> influence === share }

		if (influenceIndex >= 0) {
			limited.forEach { vertexIndex -> table.put(influenceIndex, vertexIndex, shareWeights.weights[shareIndex][vertexIndex]) }
		}
	}

	return table.rebuilt(joinRestsOf = joinRestsOf)
}