package org.umamo.interop.skinning

import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinProblem
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.partByDrawable
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/*
 * The checks a skinning chain must pass before it can lift into one weighted mesh.  The invariants the
 * Skinning command's output always keeps come first, then what one drawable can hold only once, which
 * the segments must therefore agree on.  Each failure is named, so a lift that refuses a chain can say why.
 */

/** How far `24 · weight` may sit from an integer and still count as on the grid. */
private const val WEIGHT_GRID_TOLERANCE = 1e-4f

/** One unit in the last place of 1f, the slack a pair's weight sum is allowed. */
const val WEIGHT_SUM_SLACK = 1.1920929e-7f

/** The keyed-delta difference that counts as a real disagreement between copies. */
private const val DELTA_DISAGREEMENT_PX = 0.5f

/**
 * One reason a chain cannot lift.
 */
sealed interface ChainViolation {
	/** A one-line account of the violation. */
	val description: String

	/**
	 * A segment the puppet does not hold, or holds with geometry other than the graph's.
	 *
	 * @property DrawableId segment The segment.
	 * @property String detail What differs.
	 */
	data class SegmentImportMismatch(val segment: DrawableId, val detail: String) : ChainViolation {
		override val description: String get() = "${segment.raw}: $detail"
	}

	/**
	 * A vertex in three or more segments.
	 *
	 * @property Int uid The vertex UID.
	 * @property Int segmentCount The segments holding it.
	 */
	data class VertexInManySegments(val uid: Int, val segmentCount: Int) : ChainViolation {
		override val description: String get() = "UID $uid is in $segmentCount segments"
	}

	/**
	 * A vertex shared by two segments that are not neighbors in the chain, so no glue joins them.
	 *
	 * @property Int uid The vertex UID.
	 */
	data class SharedAcrossNonNeighbors(val uid: Int) : ChainViolation {
		override val description: String get() = "UID $uid is shared by two segments that are not neighbors"
	}

	/**
	 * Two copies of one vertex that disagree on a stored field.
	 *
	 * @property Int uid The vertex UID.
	 * @property String fieldName The field that differs.
	 */
	data class CopiesDisagree(val uid: Int, val fieldName: String) : ChainViolation {
		override val description: String get() = "UID $uid: the copies differ in $fieldName"
	}

	/**
	 * Segments that sample different images.
	 *
	 * @property DrawableId segment The segment that differs from the root segment.
	 */
	data class DifferentImage(val segment: DrawableId) : ChainViolation {
		override val description: String get() = "${segment.raw} samples a different image"
	}

	/**
	 * A triangle two segments both draw.
	 *
	 * @property List<Int> uids The triangle's UIDs.
	 */
	data class TriangleInTwoSegments(val uids: List<Int>) : ChainViolation {
		override val description: String get() = "triangle $uids is in two segments"
	}

	/**
	 * A vertex two neighbors share that their glue does not pair.
	 *
	 * @property Int glueIndex The glue.
	 * @property Int uid The vertex UID.
	 */
	data class SharedVertexNotGlued(val glueIndex: Int, val uid: Int) : ChainViolation {
		override val description: String get() = "glue $glueIndex leaves shared UID $uid unpaired"
	}

	/**
	 * A glue pair whose vertex is not in both of the glue's segments.
	 *
	 * @property Int glueIndex The glue.
	 * @property Int uid The vertex UID.
	 */
	data class GluedVertexNotShared(val glueIndex: Int, val uid: Int) : ChainViolation {
		override val description: String get() = "glue $glueIndex pairs UID $uid, which its segments do not share"
	}

	/**
	 * A vertex copy in more than one pair.
	 *
	 * @property Int uid The vertex UID.
	 */
	data class CopyInTwoPairs(val uid: Int) : ChainViolation {
		override val description: String get() = "UID $uid is in more than one pair"
	}

	/**
	 * A pair whose weights do not sum to 1.
	 *
	 * @property Int glueIndex The glue.
	 * @property Int uid The vertex UID.
	 * @property Float sum The sum.
	 */
	data class WeightsDoNotSumToOne(val glueIndex: Int, val uid: Int, val sum: Float) : ChainViolation {
		override val description: String get() = "glue $glueIndex, UID $uid: the weights sum to $sum"
	}

	/**
	 * A pair weight off the 1/24 grid.
	 *
	 * @property Int glueIndex The glue.
	 * @property Int uid The vertex UID.
	 * @property Float weight The weight.
	 */
	data class WeightOffGrid(val glueIndex: Int, val uid: Int, val weight: Float) : ChainViolation {
		override val description: String get() = "glue $glueIndex, UID $uid: weight $weight is off the 1/24 grid"
	}

	/**
	 * A segment with no rotation deformer above it, so its place in the bone chain is unknown.
	 *
	 * @property DrawableId segment The segment.
	 */
	data class SegmentWithoutBone(val segment: DrawableId) : ChainViolation {
		override val description: String get() = "${segment.raw} has no rotation deformer above it"
	}

	/**
	 * A glue whose A bone is not an ancestor of its B bone.
	 *
	 * @property Int glueIndex The glue.
	 */
	data class NotRootToTip(val glueIndex: Int) : ChainViolation {
		override val description: String get() = "glue $glueIndex does not run root to tip"
	}

	/**
	 * A glue that does not weld fully at every keyform.
	 *
	 * @property Int glueIndex The glue.
	 * @property GlueIntensity intensity What it holds.
	 */
	data class GlueIntensityNotOne(val glueIndex: Int, val intensity: GlueIntensity) : ChainViolation {
		override val description: String get() = "glue $glueIndex intensity is $intensity"
	}

	/**
	 * A segment that differs from the root segment in something one drawable holds only once.
	 *
	 * @property DrawableId segment The segment.
	 * @property String fieldName The field.
	 */
	data class SegmentsDisagree(val segment: DrawableId, val fieldName: String) : ChainViolation {
		override val description: String get() = "${segment.raw} differs from the root segment in $fieldName"
	}

	/**
	 * A segment with mesh blend shapes, which the lift does not carry.
	 *
	 * @property DrawableId segment The segment.
	 */
	data class SegmentBlendShapes(val segment: DrawableId) : ChainViolation {
		override val description: String get() = "${segment.raw} has mesh blend shapes"
	}

	/**
	 * A drawable masked by some of the chain's segments but not all, which one merged mesh cannot express.
	 *
	 * @property DrawableId drawable The masked drawable.
	 */
	data class MaskedByPartOfChain(val drawable: DrawableId) : ChainViolation {
		override val description: String get() = "${drawable.raw} is masked by only some of the segments"
	}

	/**
	 * A part whose composite is masked by some of the chain's segments but not all.
	 *
	 * @property PartId part The masked part.
	 */
	data class CompositeMaskedByPartOfChain(val part: PartId) : ChainViolation {
		override val description: String get() = "the composite of ${part.raw} is masked by only some of the segments"
	}

	/**
	 * A glue of the chain that is not the one glue the puppet holds between its two segments.
	 *
	 * @property Int glueIndex The glue.
	 */
	data class GlueNotBetweenNeighbors(val glueIndex: Int) : ChainViolation {
		override val description: String get() = "glue $glueIndex is not the one glue between its two segments"
	}

	/**
	 * A segment with no mesh to merge.
	 *
	 * @property DrawableId segment The segment.
	 */
	data class SegmentWithoutMesh(val segment: DrawableId) : ChainViolation {
		override val description: String get() = "${segment.raw} has no mesh"
	}

	/**
	 * A segment no deformer parents, so no deformer can take its vertices' weight.
	 *
	 * @property DrawableId segment The segment.
	 */
	data class SegmentWithoutDeformer(val segment: DrawableId) : ChainViolation {
		override val description: String get() = "${segment.raw} has no parent deformer"
	}

	/**
	 * A segment under a deformer that already parents an earlier segment: a skin weights a vertex to a deformer once.
	 *
	 * @property DrawableId segment The later segment.
	 * @property DeformerId deformer The shared deformer.
	 */
	data class SegmentsShareDeformer(val segment: DrawableId, val deformer: DeformerId) : ChainViolation {
		override val description: String get() = "${segment.raw} hangs from ${deformer.raw}, as an earlier segment does"
	}

	/**
	 * Segments that do not stand side by side in one part, so one drawable cannot take their place in the draw order.
	 *
	 * @property DrawableId segment The first segment found away from the root segment's run.
	 */
	data class SegmentsApart(val segment: DrawableId) : ChainViolation {
		override val description: String get() = "${segment.raw} does not stand beside the other segments in one part"
	}

	/**
	 * A glue outside the chain that welds one of its segments.
	 *
	 * @property DrawableId segment The segment.
	 */
	data class OtherGlueOnSegment(val segment: DrawableId) : ChainViolation {
		override val description: String get() = "${segment.raw} is welded by a glue outside the chain"
	}

	/**
	 * A glue whose pairs cannot join its two segments' vertices into one mesh.
	 *
	 * @property Int glueIndex The glue.
	 * @property String detail What is wrong with its pairs.
	 */
	data class PairsDoNotMerge(val glueIndex: Int, val detail: String) : ChainViolation {
		override val description: String get() = "glue $glueIndex: $detail"
	}

	/**
	 * A segment whose triangles the weights alone would give to another segment, so an export could not write the
	 * split back as it was read.
	 *
	 * @property DrawableId segment The segment.
	 * @property Int triangleCount How many of its triangles the weights give elsewhere.
	 */
	data class TriangleSplitNotByWeight(val segment: DrawableId, val triangleCount: Int) : ChainViolation {
		override val description: String get() = "$triangleCount triangles of ${segment.raw} would go to another segment by weight"
	}

	/**
	 * A merged skin that breaks one of the model's own rules.
	 *
	 * @property SkinProblem problem The rule and where it breaks.
	 */
	data class SkinNotSound(val problem: SkinProblem) : ChainViolation {
		override val description: String get() = "the merged skin is not sound: $problem"
	}
}

/**
 * How the merged mesh compares with the hidden original, which the command leaves behind and the editor
 * does not keep in step with the segments.
 *
 * @property Int missingFromOriginal UIDs the segments have and the original lacks.
 * @property Int extraInOriginal UIDs the original has and no segment holds.
 * @property Int trianglesDiffer Triangles over UIDs both hold that only one side draws.
 * @property Int positionsDiffer Shared UIDs whose canvas positions differ.
 * @property Int uvsDiffer Shared UIDs whose stored UVs differ.
 */
data class OriginalComparison(
	val missingFromOriginal: Int,
	val extraInOriginal: Int,
	val trianglesDiffer: Int,
	val positionsDiffer: Int,
	val uvsDiffer: Int,
) {
	/** Whether the original matches the merged mesh exactly. */
	val isExact: Boolean get() = missingFromOriginal == 0 && extraInOriginal == 0 && trianglesDiffer == 0 && positionsDiffer == 0 && uvsDiffer == 0
}

/**
 * What a chain's checks found.
 *
 * @property SkinningChain chain The chain.
 * @property List<ChainViolation> violations Every reason the chain cannot lift; empty when it can.
 * @property OriginalComparison? original The comparison with the hidden original, when one was found.
 * @property Int handPlacedGlueTouches Hand-placed glues welding a segment.  The lift leaves a chain with any as it is.
 * @property Boolean importedUvsAgree Whether the imported UVs of every shared vertex agree across copies.
 * @property Boolean sharedAtlasTile Whether every segment imports onto the same atlas tile.
 * @property Int comparableDeltaSamples Keyed vertex-cell samples where both copies are keyed on the same grid.
 * @property Int disagreeingDeltaSamples Those samples whose copies' keyed deltas differ by 0.5 px or more.
 * @property Float largestDeltaDisagreement The largest such difference.
 */
class ChainCheck(
	val chain: SkinningChain,
	val violations: List<ChainViolation>,
	val original: OriginalComparison?,
	val handPlacedGlueTouches: Int,
	val importedUvsAgree: Boolean,
	val sharedAtlasTile: Boolean,
	val comparableDeltaSamples: Int,
	val disagreeingDeltaSamples: Int,
	val largestDeltaDisagreement: Float,
)

/**
 * Runs every lift check over one chain.
 *
 * @param SkinningChain chain The chain.
 * @param SkinningSurvey survey The file's survey, for the hand-placed glue.
 * @param PuppetModel puppet The file's imported puppet.
 * @return ChainCheck What the checks found.
 */
fun checkChain(chain: SkinningChain, survey: SkinningSurvey, puppet: PuppetModel): ChainCheck {
	val violations = ArrayList<ChainViolation>()
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
	val drawables = chain.segments.map { segment -> drawableById[segment.drawableId] }

	for ((segment, drawable) in chain.segments.zip(drawables)) {
		importMismatchOf(segment, drawable)?.let { detail -> violations.add(ChainViolation.SegmentImportMismatch(segment.drawableId, detail)) }
	}

	val membership = membershipOf(chain)
	violations.addAll(sharingViolations(chain, membership))
	violations.addAll(partitionViolations(chain))
	violations.addAll(pairingViolations(chain))
	violations.addAll(boneViolations(chain, drawables, puppet))

	for ((glueIndex, glue) in chain.glues.withIndex()) {
		if (glue.intensity != GlueIntensity.StaticOne) {
			violations.add(ChainViolation.GlueIntensityNotOne(glueIndex, glue.intensity))
		}
	}

	val imported = drawables.filterNotNull()

	if (imported.size == drawables.size) {
		violations.addAll(agreementViolations(imported, puppet))
	}

	val segmentIds = chain.segmentIds.toSet()
	val deltaDifferences = deltaSamples(chain, drawables)

	return ChainCheck(
		chain = chain,
		violations = violations,
		original = chain.original?.let { original -> compareWithOriginal(chain, original) },
		handPlacedGlueTouches = survey.handPlacedGlues.count { glue -> glue.meshA in segmentIds || glue.meshB in segmentIds },
		importedUvsAgree = imported.size == drawables.size && importedUvsAgree(chain, imported, membership),
		sharedAtlasTile = imported.map { drawable -> drawable.atlasTileId }.distinct().size == 1,
		comparableDeltaSamples = deltaDifferences.size,
		disagreeingDeltaSamples = deltaDifferences.count { difference -> difference >= DELTA_DISAGREEMENT_PX },
		largestDeltaDisagreement = deltaDifferences.maxOrNull() ?: 0f,
	)
}

/**
 * Each UID's segments, root first.
 *
 * @param SkinningChain chain The chain.
 * @return Map<Int, List<Int>> UID to the indices of the segments holding it.
 */
fun membershipOf(chain: SkinningChain): Map<Int, List<Int>> {
	val membership = HashMap<Int, MutableList<Int>>()

	for ((segmentIndex, segment) in chain.segments.withIndex()) {
		for (uid in segment.uids) {
			membership.getOrPut(uid) { ArrayList(2) }.add(segmentIndex)
		}
	}

	return membership
}

/**
 * Whether the imported drawable carries the graph's geometry in the graph's vertex order.
 *
 * @param GraphMesh segment The segment as the graph holds it.
 * @param Drawable? drawable The imported drawable.
 * @return String? What differs, or null when nothing does.
 */
private fun importMismatchOf(segment: GraphMesh, drawable: Drawable?): String? {
	val mesh = drawable?.mesh ?: return "not imported"

	return when {
		mesh.vertexCount != segment.uids.size -> "imports ${mesh.vertexCount} vertices against ${segment.uids.size} UIDs"
		!mesh.positions.contentEquals(segment.positions) -> "imported positions differ from the stored ones"
		!mesh.indices.contentEquals(segment.indices) -> "imported triangles differ from the stored ones"
		else -> null
	}
}

/**
 * The sharing invariants: every segment samples one image, a vertex sits in at most two segments, only
 * neighbors share, and its copies agree.
 *
 * @param SkinningChain chain The chain.
 * @param Map membership Each UID's segments.
 * @return List<ChainViolation> The violations.
 */
private fun sharingViolations(chain: SkinningChain, membership: Map<Int, List<Int>>): List<ChainViolation> {
	val violations = ArrayList<ChainViolation>()
	val rootImage = chain.segments.first().modelImageUuid

	for (segment in chain.segments.drop(1)) {
		if (segment.modelImageUuid != rootImage) {
			violations.add(ChainViolation.DifferentImage(segment.drawableId))
		}
	}

	for ((uid, members) in membership) {
		if (members.size > 2) {
			violations.add(ChainViolation.VertexInManySegments(uid, members.size))

			continue
		}

		if (members.size < 2) {
			continue
		}

		val (first, second) = members

		if (second != first + 1) {
			violations.add(ChainViolation.SharedAcrossNonNeighbors(uid))
		}

		val firstSegment = chain.segments[first]
		val secondSegment = chain.segments[second]
		val firstIndex = firstSegment.indexOfUid.getValue(uid)
		val secondIndex = secondSegment.indexOfUid.getValue(uid)

		if (!sameVertex(firstSegment.positions, firstIndex, secondSegment.positions, secondIndex)) {
			violations.add(ChainViolation.CopiesDisagree(uid, "canvas position"))
		}

		if (!sameVertex(firstSegment.uvs, firstIndex, secondSegment.uvs, secondIndex)) {
			violations.add(ChainViolation.CopiesDisagree(uid, "stored UV"))
		}
	}

	return violations
}

/**
 * The partition invariant: no triangle is drawn by two segments.
 *
 * @param SkinningChain chain The chain.
 * @return List<ChainViolation> The violations.
 */
private fun partitionViolations(chain: SkinningChain): List<ChainViolation> {
	val seen = HashSet<List<Int>>()
	val violations = ArrayList<ChainViolation>()

	for (segment in chain.segments) {
		for (triangle in triangleUidsOf(segment)) {
			val key = triangle.sorted()

			if (!seen.add(key)) {
				violations.add(ChainViolation.TriangleInTwoSegments(key))
			}
		}
	}

	return violations
}

/**
 * The pairing and unity invariants: each glue pairs exactly what its segments share, once per copy, with
 * weights summing to 1 on the 1/24 grid.
 *
 * @param SkinningChain chain The chain.
 * @return List<ChainViolation> The violations.
 */
private fun pairingViolations(chain: SkinningChain): List<ChainViolation> {
	val violations = ArrayList<ChainViolation>()
	val pairedCopies = HashSet<Pair<Int, Int>>()

	for ((glueIndex, glue) in chain.glues.withIndex()) {
		val segmentA = chain.segments[glueIndex]
		val segmentB = chain.segments[glueIndex + 1]
		val shared = segmentA.uids.toSet() intersect segmentB.uids.toSet()
		val paired = glue.uidsA.toSet()

		for (uid in shared - paired) {
			violations.add(ChainViolation.SharedVertexNotGlued(glueIndex, uid))
		}

		for (uid in paired - shared) {
			violations.add(ChainViolation.GluedVertexNotShared(glueIndex, uid))
		}

		for (pairIndex in 0 until glue.pairCount) {
			val uid = glue.uidsA[pairIndex]

			if (!pairedCopies.add(glueIndex to uid) || !pairedCopies.add(glueIndex + 1 to uid)) {
				violations.add(ChainViolation.CopyInTwoPairs(uid))
			}

			val weightA = glue.weightsA[pairIndex]
			val weightB = glue.weightsB[pairIndex]

			if (abs(weightA + weightB - 1f) > WEIGHT_SUM_SLACK) {
				violations.add(ChainViolation.WeightsDoNotSumToOne(glueIndex, uid, weightA + weightB))
			}

			for (weight in floatArrayOf(weightA, weightB)) {
				if (!isOnWeightGrid(weight)) {
					violations.add(ChainViolation.WeightOffGrid(glueIndex, uid, weight))
				}
			}
		}
	}

	return violations
}

/**
 * The orientation invariant: each glue's A bone is an ancestor of its B bone.
 *
 * @param SkinningChain chain The chain.
 * @param List<Drawable?> drawables The segments as imported, in chain order.
 * @param PuppetModel puppet The puppet.
 * @return List<ChainViolation> The violations.
 */
private fun boneViolations(chain: SkinningChain, drawables: List<Drawable?>, puppet: PuppetModel): List<ChainViolation> {
	val violations = ArrayList<ChainViolation>()
	val bones = drawables.map { drawable -> drawable?.parentDeformerId?.let { parentId -> nearestBone(puppet, parentId) } }

	for ((segment, bone) in chain.segments.zip(bones)) {
		if (bone == null) {
			violations.add(ChainViolation.SegmentWithoutBone(segment.drawableId))
		}
	}

	for (glueIndex in chain.glues.indices) {
		val boneA = bones[glueIndex] ?: continue
		val boneB = bones[glueIndex + 1] ?: continue

		if (puppet.deformerChain(boneB).drop(1).none { ancestor -> ancestor.id == boneA }) {
			violations.add(ChainViolation.NotRootToTip(glueIndex))
		}
	}

	return violations
}

/**
 * The nearest rotation deformer at or above a deformer: the bone a segment hangs from.
 *
 * @param PuppetModel puppet The puppet.
 * @param DeformerId deformerId The segment's parent deformer.
 * @return DeformerId? The bone, or null when no rotation deformer is at or above it.
 */
fun nearestBone(puppet: PuppetModel, deformerId: DeformerId): DeformerId? = puppet.deformerChain(deformerId).firstOrNull { deformer -> deformer is Deformer.Rotation }?.id

/**
 * The weld invariant, read from the imported glue: every glue welds fully at every key, so its two weights alone say
 * where a shared vertex lands.
 *
 * @param List<Glue> glues The chain's glues, in chain order.
 * @return List<ChainViolation> The violations.
 */
internal fun intensityViolations(glues: List<Glue>): List<ChainViolation> {
	val violations = ArrayList<ChainViolation>()

	for ((glueIndex, glue) in glues.withIndex()) {
		val keyed = glue.channelGrids.gridsByChannel[FormChannel.GLUE_INTENSITY]?.cells.orEmpty().mapNotNull { cell -> (cell.form as? ChannelValue.Scalar)?.value }
		val intensities = (keyed.ifEmpty { listOf(glue.intensity) }).distinct()

		if (intensities != listOf(1f)) {
			violations.add(ChainViolation.GlueIntensityNotOne(glueIndex, if (intensities.size == 1) GlueIntensity.StaticOther(intensities.single()) else GlueIntensity.Keyed(intensities)))
		}
	}

	return violations
}

/**
 * What one drawable can hold only once: every segment must match the root segment.
 *
 * @param List<Drawable> segments The segments as imported, root first.
 * @param PuppetModel puppet The puppet.
 * @return List<ChainViolation> The violations.
 */
internal fun agreementViolations(segments: List<Drawable>, puppet: PuppetModel): List<ChainViolation> {
	val violations = ArrayList<ChainViolation>()
	val partOf = puppet.partByDrawable()
	val parameterById = puppet.parameters.associateBy { parameter -> parameter.id }
	val root = segments.first()

	/**
	 * The parameter range a segment shows over: its keyed span on each axis it keys, the full range elsewhere.
	 *
	 * @param Drawable drawable The segment.
	 * @param Set<ParameterId> parameters The parameters any segment keys.
	 * @return Map<ParameterId, ClosedFloatingPointRange<Float>> The shown range per parameter.
	 */
	fun shownRanges(drawable: Drawable, parameters: Set<ParameterId>): Map<ParameterId, ClosedFloatingPointRange<Float>> =
		parameters.associateWith { parameterId ->
			val parameter = parameterById[parameterId]
			val keys = drawable.geometryGrid?.axes?.firstOrNull { axis -> axis.parameterId == parameterId }?.keys
			val low = maxOf(keys?.first() ?: Float.NEGATIVE_INFINITY, parameter?.min ?: Float.NEGATIVE_INFINITY)
			val high = minOf(keys?.last() ?: Float.POSITIVE_INFINITY, parameter?.max ?: Float.POSITIVE_INFINITY)
			low..high
		}

	val keyedParameters = segments.flatMapTo(HashSet()) { drawable -> drawable.geometryGrid?.axes?.map { axis -> axis.parameterId }.orEmpty() }
	val rootRanges = shownRanges(root, keyedParameters)

	for (segment in segments.drop(1)) {
		val differing =
			listOfNotNull(
				"draw order".takeIf { segment.drawOrder != root.drawOrder },
				"opacity".takeIf { segment.opacity != root.opacity },
				"multiply color".takeIf { segment.multiplyColor != root.multiplyColor },
				"screen color".takeIf { segment.screenColor != root.screenColor },
				"keyed channels".takeIf { !channelGridsEqual(segment.channelGrids, root.channelGrids) },
				"blend mode".takeIf { segment.blendMode != root.blendMode || segment.alphaBlendMode != root.alphaBlendMode },
				"masks".takeIf { segment.maskedBy != root.maskedBy || segment.invertMask != root.invertMask },
				"culling".takeIf { segment.culling != root.culling },
				"visibility".takeIf { segment.isVisible != root.isVisible },
				"art".takeIf { segment.atlasTileId != root.atlasTileId || segment.texturePage != root.texturePage || segment.textureSourceId != root.textureSourceId },
				"parent part".takeIf { partOf[segment.id] != partOf[root.id] },
				"keyed span".takeIf { shownRanges(segment, keyedParameters) != rootRanges },
			)

		for (field in differing) {
			violations.add(ChainViolation.SegmentsDisagree(segment.id, field))
		}
	}

	for (segment in segments) {
		if (segment.blendShapes.isNotEmpty()) {
			violations.add(ChainViolation.SegmentBlendShapes(segment.id))
		}
	}

	val segmentIds = segments.map { drawable -> drawable.id }.toSet()

	for (drawable in puppet.drawables) {
		val maskingSegments = drawable.maskedBy.filter { maskId -> maskId in segmentIds }.toSet()

		if (maskingSegments.isNotEmpty() && maskingSegments != segmentIds) {
			violations.add(ChainViolation.MaskedByPartOfChain(drawable.id))
		}
	}

	for (part in puppet.parts) {
		val maskingSegments = part.composite.maskedBy.filter { maskId -> maskId in segmentIds }.toSet()

		if (maskingSegments.isNotEmpty() && maskingSegments != segmentIds) {
			violations.add(ChainViolation.CompositeMaskedByPartOfChain(part.id))
		}
	}

	return violations
}

/**
 * Whether two drawables key the same channels on the same axes to the same values.
 *
 * @param ChannelGrids left One drawable's channels.
 * @param ChannelGrids right The other's.
 * @return Boolean True when they are equal.
 */
private fun channelGridsEqual(left: ChannelGrids, right: ChannelGrids): Boolean =
	left.gridsByChannel.keys == right.gridsByChannel.keys &&
		left.gridsByChannel.all { (channel, grid) -> gridsEqual(grid, right.gridsByChannel.getValue(channel)) }

/**
 * Whether two channel grids have the same axes and the same value in every cell.
 *
 * @param KeyformGrid left One grid.
 * @param KeyformGrid right The other.
 * @return Boolean True when they are equal.
 */
private fun gridsEqual(left: KeyformGrid<ChannelValue>, right: KeyformGrid<ChannelValue>): Boolean {
	val axesEqual =
		left.axes.size == right.axes.size &&
			left.axes.zip(right.axes).all { (leftAxis, rightAxis) -> leftAxis.parameterId == rightAxis.parameterId && leftAxis.keys.contentEquals(rightAxis.keys) }

	return axesEqual && left.cellsByLinearIndex.mapValues { (_, cell) -> cell.form } == right.cellsByLinearIndex.mapValues { (_, cell) -> cell.form }
}

/**
 * Compares the merged mesh, built from the segments by UID, with the hidden original.
 *
 * @param SkinningChain chain The chain.
 * @param GraphMesh original The hidden original.
 * @return OriginalComparison The comparison.
 */
private fun compareWithOriginal(chain: SkinningChain, original: GraphMesh): OriginalComparison {
	val mergedUids = chain.segments.flatMapTo(HashSet()) { segment -> segment.uids.asList() }
	val originalUids = original.uids.toSet()
	val shared = mergedUids intersect originalUids
	val mergedTriangles = chain.segments.flatMapTo(HashSet()) { segment -> triangleUidsOf(segment).map(::canonicalTriangle) }
	val originalTriangles = triangleUidsOf(original).mapTo(HashSet(), ::canonicalTriangle)
	val comparable = { triangle: List<Int> -> triangle.all { uid -> uid in shared } }
	val trianglesDiffer = (mergedTriangles.filter(comparable).toSet() - originalTriangles).size + (originalTriangles.filter(comparable).toSet() - mergedTriangles).size
	var positionsDiffer = 0
	var uvsDiffer = 0

	for (uid in shared) {
		val segment = chain.segments.first { candidate -> uid in candidate.indexOfUid }
		val segmentIndex = segment.indexOfUid.getValue(uid)
		val originalIndex = original.indexOfUid.getValue(uid)

		if (!sameVertex(segment.positions, segmentIndex, original.positions, originalIndex)) {
			positionsDiffer++
		}

		if (!sameVertex(segment.uvs, segmentIndex, original.uvs, originalIndex)) {
			uvsDiffer++
		}
	}

	return OriginalComparison(
		missingFromOriginal = (mergedUids - originalUids).size,
		extraInOriginal = (originalUids - mergedUids).size,
		trianglesDiffer = trianglesDiffer,
		positionsDiffer = positionsDiffer,
		uvsDiffer = uvsDiffer,
	)
}

/**
 * Whether every shared vertex's copies import with the same UVs, as one merged mesh would need.
 *
 * @param SkinningChain chain The chain.
 * @param List<Drawable> drawables The segments as imported, root first.
 * @param Map membership Each UID's segments.
 * @return Boolean True when every pair of copies agrees.
 */
private fun importedUvsAgree(chain: SkinningChain, drawables: List<Drawable>, membership: Map<Int, List<Int>>): Boolean =
	membership.all { (uid, members) ->
		members.size < 2 ||
			sameVertex(
				drawables[members[0]].mesh?.uvs ?: FloatArray(0),
				chain.segments[members[0]].indexOfUid.getValue(uid),
				drawables[members[1]].mesh?.uvs ?: FloatArray(0),
				chain.segments[members[1]].indexOfUid.getValue(uid),
			)
	}

/**
 * The keyed-delta differences between the two copies of each glued vertex, for every cell both copies'
 * segments key on the same grid.  Deltas are compared in each copy's own parent space, which lines up
 * where the bones are unrotated at rest.
 *
 * @param SkinningChain chain The chain.
 * @param List<Drawable?> drawables The segments as imported, root first.
 * @return List<Float> One difference per comparable vertex-cell sample.
 */
private fun deltaSamples(chain: SkinningChain, drawables: List<Drawable?>): List<Float> {
	val samples = ArrayList<Float>()

	for ((glueIndex, glue) in chain.glues.withIndex()) {
		val gridA = drawables[glueIndex]?.geometryGrid ?: continue
		val gridB = drawables[glueIndex + 1]?.geometryGrid ?: continue
		val sameAxes = gridA.axes.size == gridB.axes.size && gridA.axes.zip(gridB.axes).all { (axisA, axisB) -> axisA.parameterId == axisB.parameterId && axisA.keys.contentEquals(axisB.keys) }

		if (!sameAxes) {
			continue
		}

		val segmentA = chain.segments[glueIndex]
		val segmentB = chain.segments[glueIndex + 1]

		for ((linearIndex, cellA) in gridA.cellsByLinearIndex) {
			val cellB = gridB.cellsByLinearIndex[linearIndex] ?: continue

			for (uid in glue.uidsA) {
				val indexA = segmentA.indexOfUid.getValue(uid) * 2
				val indexB = segmentB.indexOfUid.getValue(uid) * 2
				val deltasA = cellA.form.positionDeltas
				val deltasB = cellB.form.positionDeltas
				samples.add(hypot(deltasA[indexA] - deltasB[indexB], deltasA[indexA + 1] - deltasB[indexB + 1]))
			}
		}
	}

	return samples
}

/**
 * A mesh's triangles as UID triples, winding kept.
 *
 * @param GraphMesh mesh The mesh.
 * @return List<List<Int>> The triangles.
 */
fun triangleUidsOf(mesh: GraphMesh): List<List<Int>> =
	(0 until mesh.indices.size / 3).map { triangleIndex -> List(3) { corner -> mesh.uids[mesh.indices[triangleIndex * 3 + corner]] } }

/**
 * A triangle rotated so its smallest UID comes first, which keeps its winding and makes equal triangles equal.
 *
 * @param List<Int> triangle The UID triple.
 * @return List<Int> The rotated triple.
 */
fun canonicalTriangle(triangle: List<Int>): List<Int> {
	val start = triangle.indices.minBy { corner -> triangle[corner] }

	return List(3) { corner -> triangle[(start + corner) % 3] }
}

/**
 * Whether one interleaved vertex equals another, bit for bit.
 *
 * @param FloatArray left The first array.
 * @param Int leftIndex The vertex in it.
 * @param FloatArray right The second array.
 * @param Int rightIndex The vertex in it.
 * @return Boolean True when both coordinates match.
 */
fun sameVertex(left: FloatArray, leftIndex: Int, right: FloatArray, rightIndex: Int): Boolean =
	left.size > leftIndex * 2 + 1 &&
		right.size > rightIndex * 2 + 1 &&
		left[leftIndex * 2].toRawBits() == right[rightIndex * 2].toRawBits() &&
		left[leftIndex * 2 + 1].toRawBits() == right[rightIndex * 2 + 1].toRawBits()

/**
 * Whether a weight is a multiple of 1/24.
 *
 * @param Float weight The weight.
 * @return Boolean True on the grid.
 */
fun isOnWeightGrid(weight: Float): Boolean = abs(weight * 24f - (weight * 24f).roundToInt()) <= WEIGHT_GRID_TOLERANCE