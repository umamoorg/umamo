package org.umamo.runtime.model

/**
 * The most deformers one vertex may be weighted to for a Cubism export, the drawable's own parent counted when it
 * keeps weight there: the format welds a vertex between two meshes, so a vertex under three has no exact form in it.
 * The model, the evaluation, and UMA hold any number.
 */
const val CUBISM_INFLUENCE_LIMIT = 2

/**
 * The parent weight under which a vertex leaves its parent none.  Three float32 weights that sum to 1 on paper
 * (2/24, 17/24, and 5/24) sum to one step short of it, and a parent weight of that size would bring the parent's
 * keyforms and its hiding back into a mesh its bones carry whole.  Two such weights always sum to exactly 1.
 */
const val SKIN_WEIGHT_TOLERANCE = 1e-5f

/**
 * One deformer's influence on a skinned drawable: the vertices weighted to it, each one's weight, and where each
 * rests in the deformer's own space.
 *
 * A member's rest position is to this influence what DrawableMesh.localPositions is to the drawable's parent: the
 * base [offsetGrid]'s deltas are measured from, stored and never derived from keys.  A vertex may be a member at
 * weight 0: membership says the deformer places the vertex, which a Cubism export writes as a vertex of that
 * deformer's mesh, and the weight says how far the vertex follows it.
 *
 * A plain `class`, not a `data class`, for [DrawableMesh]'s reason: the fields are arrays.
 *
 * @property DeformerId                  deformerId    The deformer: a bone, or a warp.
 * @property IntArray                    vertices      The member vertices as indices into the drawable's mesh, ascending.
 * @property FloatArray                  weights       One weight per member, from 0 to 1.
 * @property FloatArray                  restPositions Each member's rest position in the deformer's space, interleaved x then y.
 * @property KeyformGrid<MeshDeltaForm>? offsetGrid    Keyed offsets from the rest positions, two floats per member in
 *   each cell, or null when the members are unkeyed.
 */
class SkinInfluence(
	val deformerId: DeformerId,
	val vertices: IntArray,
	val weights: FloatArray,
	val restPositions: FloatArray,
	val offsetGrid: KeyformGrid<MeshDeltaForm>? = null,
) {
	/** How many vertices are weighted to the deformer. */
	val memberCount: Int get() = vertices.size

	/**
	 * This influence with the given fields replaced, every other one carried over.
	 *
	 * @param DeformerId                  deformerId    The deformer.
	 * @param IntArray                    vertices      The member vertices.
	 * @param FloatArray                  weights       One weight per member.
	 * @param FloatArray                  restPositions Each member's rest position.
	 * @param KeyformGrid<MeshDeltaForm>? offsetGrid    The keyed offsets.
	 * @return SkinInfluence The rewritten influence.
	 */
	fun copy(
		deformerId: DeformerId = this.deformerId,
		vertices: IntArray = this.vertices,
		weights: FloatArray = this.weights,
		restPositions: FloatArray = this.restPositions,
		offsetGrid: KeyformGrid<MeshDeltaForm>? = this.offsetGrid,
	): SkinInfluence = SkinInfluence(deformerId, vertices, weights, restPositions, offsetGrid)
}

/**
 * A drawable's bone weights: the deformers that move its vertices beside its own parent.
 *
 * The drawable keeps its parent, its base mesh, and its keyforms, and each vertex gives every influence it is a
 * member of that member's weight.  Whatever of a vertex's weight no influence takes stays with the parent, so a
 * vertex in no influence moves as it does without a skin:
 * `world(v) = parentWeight(v) · Parent(local(v) + Δ(v)) + Σᵢ wᵢ(v) · Dᵢ(restᵢ(v) + Δᵢ(v))`, where Dᵢ is influence
 * i's whole deformer chain.
 *
 * A plain `class`: a binding is referenced, and an edit builds a new one, so reference identity says whether it
 * changed.
 *
 * @property List<SkinInfluence> influences The influences, one per deformer, in the order the evaluation sums them.
 */
class SkinBinding(
	val influences: List<SkinInfluence>,
) {
	/**
	 * Each vertex's summed influence weight, up to the highest member vertex.  A vertex past the end is a member of
	 * no influence.  PUBLICATION mode for KeyformGrid.cellsByLinearIndex's reason: the render thread reads it and
	 * must never take a lock.
	 */
	private val influenceWeightSums: FloatArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
		val coveredCount = influences.maxOfOrNull { influence -> (influence.vertices.maxOrNull() ?: -1) + 1 } ?: 0
		val sums = FloatArray(coveredCount)

		for (influence in influences) {
			val memberCount = minOf(influence.vertices.size, influence.weights.size)

			for (memberIndex in 0 until memberCount) {
				val vertexIndex = influence.vertices[memberIndex]

				if (vertexIndex >= 0) {
					sums[vertexIndex] += influence.weights[memberIndex]
				}
			}
		}

		sums
	}

	/** Whether every vertex up to the highest member vertex leaves the parent no weight. */
	private val coveredVerticesLeaveTheParentNone: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
		influenceWeightSums.all { sum -> parentWeightLeftBy(sum) == 0f }
	}

	/**
	 * The weight vertex [vertexIndex] leaves with the drawable's parent: 1 less what its influences take, and 0
	 * when that is under [SKIN_WEIGHT_TOLERANCE].
	 *
	 * @param Int vertexIndex The vertex.
	 * @return Float The parent's weight, from 0 to 1.
	 */
	fun parentWeightAt(vertexIndex: Int): Float = parentWeightLeftBy(influenceWeightSums.getOrElse(vertexIndex) { 0f })

	/**
	 * Whether any of the drawable's [vertexCount] vertices leaves the parent some weight.  With none, the parent
	 * places no vertex: the drawable's own keyforms move nothing and cannot hide it.
	 *
	 * @param Int vertexCount The mesh's vertex count.
	 * @return Boolean True when the parent keeps weight on some vertex.
	 */
	fun parentKeepsWeight(vertexCount: Int): Boolean = vertexCount > influenceWeightSums.size || !coveredVerticesLeaveTheParentNone

	/**
	 * The parent's weight per vertex, or null when no vertex leaves it any.
	 *
	 * @param Int vertexCount The mesh's vertex count.
	 * @return FloatArray? One weight per vertex (a fresh array), or null.
	 */
	fun parentWeights(vertexCount: Int): FloatArray? =
		if (parentKeepsWeight(vertexCount)) FloatArray(vertexCount) { vertexIndex -> parentWeightAt(vertexIndex) } else null

	/**
	 * The influence of deformer [deformerId], or null when the binding has none.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @return SkinInfluence? Its influence, or null.
	 */
	fun influenceOf(deformerId: DeformerId): SkinInfluence? = influences.firstOrNull { influence -> influence.deformerId == deformerId }

	/**
	 * This binding with each influence's members resting at its entry of [restPositions], in the influences' order:
	 * what a move of the drawable's vertices writes.  An entry that is the array its influence holds, or is not that
	 * array's length, leaves the influence as it is.
	 *
	 * @param List<FloatArray> restPositions One array per influence, each member's rest position in that influence's
	 *   deformer's space.
	 * @return SkinBinding The rewritten binding, or this one when the list has another count or changes no influence.
	 */
	fun withRestPositions(restPositions: List<FloatArray>): SkinBinding {
		if (restPositions.size != influences.size) {
			return this
		}

		var changed = false
		val rested =
			influences.mapIndexed { influenceIndex, influence ->
				val rest = restPositions[influenceIndex]

				if (rest === influence.restPositions || rest.size != influence.restPositions.size) {
					influence
				} else {
					changed = true
					influence.copy(restPositions = rest)
				}
			}

		return if (changed) SkinBinding(rested) else this
	}

	/**
	 * Whether this binding is [previous] with nothing changed but where some influences' members rest: the same
	 * deformers in the same order, each with the members, weights, and keyed offsets [previous] holds, by instance.
	 * The shape [withRestPositions] gives.
	 *
	 * @param SkinBinding previous The binding to compare with.
	 * @return Boolean True when only rest positions differ, or nothing does.
	 */
	fun differsOnlyInRestPositions(previous: SkinBinding): Boolean {
		if (this === previous) {
			return true
		}

		if (influences.size != previous.influences.size) {
			return false
		}

		return influences.indices.all { influenceIndex ->
			val next = influences[influenceIndex]
			val before = previous.influences[influenceIndex]

			next === before ||
				(
					next.deformerId == before.deformerId &&
						next.vertices === before.vertices &&
						next.weights === before.weights &&
						next.offsetGrid === before.offsetGrid &&
						next.restPositions.size == before.restPositions.size
				)
		}
	}

	/**
	 * How many deformers each vertex is weighted to: the influences it is a member of, and the parent where the
	 * parent keeps weight.
	 *
	 * @param Int vertexCount The mesh's vertex count.
	 * @return IntArray One count per vertex.
	 */
	fun influenceCounts(vertexCount: Int): IntArray {
		val counts = IntArray(vertexCount) { vertexIndex -> if (parentWeightAt(vertexIndex) > 0f) 1 else 0 }

		for (influence in influences) {
			for (vertexIndex in influence.vertices) {
				if (vertexIndex in 0 until vertexCount) {
					counts[vertexIndex]++
				}
			}
		}

		return counts
	}

	/**
	 * The vertices weighted to more deformers than [limit], which a Cubism export cannot write as they are.
	 *
	 * @param Int vertexCount The mesh's vertex count.
	 * @param Int limit       The most deformers a vertex may be weighted to.
	 * @return List<Int> The vertex indices over the limit, ascending.
	 */
	fun verticesOverInfluenceLimit(vertexCount: Int, limit: Int = CUBISM_INFLUENCE_LIMIT): List<Int> {
		val counts = influenceCounts(vertexCount)

		return counts.indices.filter { vertexIndex -> counts[vertexIndex] > limit }
	}
}

/** What breaks a skin's own rules, each naming where. */
sealed interface SkinProblem {
	/** The drawable has a skin and no mesh for it to move. */
	data object DrawableHasNoMesh : SkinProblem

	/**
	 * An influence names the drawable's own parent, which already takes what the influences leave.
	 *
	 * @property DeformerId deformerId The deformer.
	 */
	data class InfluenceNamesTheParent(val deformerId: DeformerId) : SkinProblem

	/**
	 * Two influences name one deformer.
	 *
	 * @property DeformerId deformerId The deformer.
	 */
	data class InfluenceRepeated(val deformerId: DeformerId) : SkinProblem

	/**
	 * An influence's arrays disagree with its member count: its weights, its rest positions, or a cell of its offsets.
	 *
	 * @property DeformerId deformerId The influence's deformer.
	 */
	data class InfluenceSizesDisagree(val deformerId: DeformerId) : SkinProblem

	/**
	 * A member is not a vertex of the mesh.
	 *
	 * @property DeformerId deformerId  The influence's deformer.
	 * @property Int        vertexIndex The member's vertex index.
	 */
	data class MemberOutOfRange(val deformerId: DeformerId, val vertexIndex: Int) : SkinProblem

	/**
	 * An influence's members are not in ascending order, or one is listed twice.
	 *
	 * @property DeformerId deformerId The influence's deformer.
	 */
	data class MembersNotAscending(val deformerId: DeformerId) : SkinProblem

	/**
	 * A member's weight is not a number from 0 to 1.
	 *
	 * @property DeformerId deformerId  The influence's deformer.
	 * @property Int        vertexIndex The member's vertex index.
	 */
	data class WeightOutOfRange(val deformerId: DeformerId, val vertexIndex: Int) : SkinProblem

	/**
	 * A vertex's influence weights sum to more than 1, which would leave its parent less than nothing.
	 *
	 * @property Int vertexIndex The vertex.
	 */
	data class WeightsExceedOne(val vertexIndex: Int) : SkinProblem

	/**
	 * A rest position or an offset of an influence is not a finite number.
	 *
	 * @property DeformerId deformerId The influence's deformer.
	 */
	data class PositionNotFinite(val deformerId: DeformerId) : SkinProblem
}

/**
 * The parent weight a vertex leaves when its influences take [influenceWeightSum].
 *
 * @param Float influenceWeightSum The vertex's summed influence weight.
 * @return Float The parent's weight: 0 when what is left is under [SKIN_WEIGHT_TOLERANCE].
 */
private fun parentWeightLeftBy(influenceWeightSum: Float): Float {
	val left = 1f - influenceWeightSum

	return if (left < SKIN_WEIGHT_TOLERANCE) 0f else left
}

/**
 * Every way this drawable's skin breaks the skin's rules, or an empty list for a drawable with no skin or a sound
 * one.  What builds a skin (an import, a bind, an edit) is held to these.
 *
 * @return List<SkinProblem> The problems, in influence order, then by vertex.
 */
fun Drawable.skinProblems(): List<SkinProblem> {
	val binding = skin ?: return emptyList()
	val vertexCount = mesh?.vertexCount ?: return listOf(SkinProblem.DrawableHasNoMesh)
	val problems = ArrayList<SkinProblem>()
	val seenDeformers = HashSet<DeformerId>()
	val sums = FloatArray(vertexCount)

	for (influence in binding.influences) {
		val deformerId = influence.deformerId

		if (deformerId == parentDeformerId) {
			problems.add(SkinProblem.InfluenceNamesTheParent(deformerId))
		}

		if (!seenDeformers.add(deformerId)) {
			problems.add(SkinProblem.InfluenceRepeated(deformerId))
		}

		val memberCount = influence.memberCount
		val offsetCells = influence.offsetGrid?.cells.orEmpty()

		if (
			influence.weights.size != memberCount ||
			influence.restPositions.size != memberCount * 2 ||
			offsetCells.any { cell -> cell.form.positionDeltas.size != memberCount * 2 }
		) {
			problems.add(SkinProblem.InfluenceSizesDisagree(deformerId))

			// The arrays do not line up, so nothing per member can be read from them.
			continue
		}

		if ((1 until memberCount).any { memberIndex -> influence.vertices[memberIndex] <= influence.vertices[memberIndex - 1] }) {
			problems.add(SkinProblem.MembersNotAscending(deformerId))
		}

		for (memberIndex in 0 until memberCount) {
			val vertexIndex = influence.vertices[memberIndex]
			val weight = influence.weights[memberIndex]

			if (vertexIndex !in 0 until vertexCount) {
				problems.add(SkinProblem.MemberOutOfRange(deformerId, vertexIndex))

				continue
			}

			if (!weight.isFinite() || weight < 0f || weight > 1f) {
				problems.add(SkinProblem.WeightOutOfRange(deformerId, vertexIndex))

				continue
			}

			sums[vertexIndex] += weight
		}

		if (!influence.restPositions.all { value -> value.isFinite() } || offsetCells.any { cell -> !cell.form.positionDeltas.all { value -> value.isFinite() } }) {
			problems.add(SkinProblem.PositionNotFinite(deformerId))
		}
	}

	for (vertexIndex in 0 until vertexCount) {
		if (sums[vertexIndex] > 1f + SKIN_WEIGHT_TOLERANCE) {
			problems.add(SkinProblem.WeightsExceedOne(vertexIndex))
		}
	}

	return problems
}

/**
 * The deformers that carry this drawable's vertices: its parent, then each influence of its skin.
 *
 * @return List<DeformerId> The deformers; empty for a drawable under none.
 */
fun Drawable.carryingDeformers(): List<DeformerId> =
	buildList {
		parentDeformerId?.let(::add)
		skin?.influences?.forEach { influence -> add(influence.deformerId) }
	}

/**
 * The drawables whose skin holds an influence of deformer [deformerId], in model order: the drawables the deformer
 * moves without being their parent.
 *
 * @param DeformerId deformerId The deformer.
 * @return List<Drawable> The influenced drawables.
 */
fun PuppetModel.drawablesInfluencedBy(deformerId: DeformerId): List<Drawable> =
	drawables.filter { drawable -> drawable.skin?.influenceOf(deformerId) != null }