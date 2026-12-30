package org.umamo.interop.skinning

import org.umamo.interop.DrawableField
import org.umamo.interop.drawableFields
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.looseEdgesOf
import org.umamo.runtime.model.rootFirst
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.withDerivedRenderRoot

/** CMO3 §3 Skinning Chains, "The segments": what follows the cut mesh's name in the name of its first segment. */
internal const val FIRST_SEGMENT_MARK = "[0]"

/** How many of a refused chain's reasons its description spells out; a broken chain can break one rule per vertex. */
private const val DESCRIBED_REFUSAL_REASONS = 4

/*
 * The lift: a skinning chain's segments and glue merged into one drawable whose vertices are weighted to the
 * segments' deformers.  It reads only the imported puppet, so a CMO3's chains (found by vertex UID) and a MOC3's
 * (found by signature) merge through the same code.
 *
 * The weld a skinning glue makes is the weight: with a pair's two weights summing to 1, both copies land on
 * `wB · A + wA · B`, so mesh A's deformer takes the glue's B weight and mesh B's takes its A weight.
 */

/**
 * A chain's hidden original, matched vertex for vertex with its segments.
 *
 * The Skinning command hides the mesh it cut and leaves it in the file.  Where that mesh still holds exactly the
 * vertices its segments do, the lifted drawable is that mesh with its segments' weights added.
 *
 * @property DrawableId     drawableId       The original.
 * @property List<IntArray> vertexInOriginal Per segment, in the chain's order: the original's vertex that each of
 *                                           the segment's vertices is a copy of.
 */
class ChainOriginal(val drawableId: DrawableId, val vertexInOriginal: List<IntArray>)

/**
 * A skinning chain as the lift reads it, in the imported puppet's own terms.
 *
 * @property List<DrawableId>     segmentIds The segments, in any order: the lift lists them root first itself.
 * @property List<Glue>           glues      The glue between the segments: each welds two of them, and no two weld the same two.
 * @property ChainOriginal?       original   The hidden original, when the chain's detector found one that matches.
 * @property List<ChainViolation> violations What the chain's detector found against it; a chain with any is refused.
 */
class SegmentChain(
	val segmentIds: List<DrawableId>,
	val glues: List<Glue>,
	val original: ChainOriginal? = null,
	val violations: List<ChainViolation> = emptyList(),
)

/**
 * The record of one lifted chain: what the lifted drawable was made from.
 *
 * An export reads it to find the file's own objects behind a lifted drawable, and a test reads it to set a merged
 * mesh beside its segments.  It is worked out from the file each time it is wanted and stored nowhere.
 *
 * @property DrawableId       drawableId         The lifted drawable.
 * @property List<DrawableId> segmentIds         The segments it was merged from, root first: the one under the original's
 *                                               own parent, then the others, any whose bone is above another's before it.
 * @property List<IntArray>   segmentVertices    Per segment: the lifted mesh's vertex that each of the segment's
 *                                               vertices became.
 * @property DrawableId?      originalId         The hidden original the drawable is, or null when it is its first segment.
 * @property PartId?          removedPartId      The part taken out because the lift left it holding the drawable alone.
 * @property List<DeformerId> refiledDeformerIds The deformers the imported file keeps under the removed part.  The
 *                                               lifted puppet has them under the part that held it.
 * @property Set<PartId?>     childLists         The child lists the chain's objects stood in as read: the segments', the
 *                                               original's, and a removed part's.  Null is the root's list.
 */
class LiftedChain(
	val drawableId: DrawableId,
	val segmentIds: List<DrawableId>,
	val segmentVertices: List<IntArray>,
	val originalId: DrawableId?,
	val removedPartId: PartId?,
	val refiledDeformerIds: List<DeformerId>,
	val childLists: Set<PartId?>,
)

/**
 * A chain the lift left as segments and glue.
 *
 * @property List<DrawableId>     segmentIds The segments, as the chain was handed over.
 * @property List<ChainViolation> violations Why.
 */
class RefusedChain(val segmentIds: List<DrawableId>, val violations: List<ChainViolation>)

/**
 * Formats a log description for a refused chain using its segment names and violations.
 *
 * @param RefusedChain chain  The chain.
 * @param PuppetModel  puppet The imported puppet, for the segments' names.
 * @return String The log message.
 */
fun describeRefusedChain(chain: RefusedChain, puppet: PuppetModel): String {
	val nameById = puppet.drawables.filter { drawable -> drawable.id in chain.segmentIds }.associate { drawable -> drawable.id to drawable.name }
	val names = chain.segmentIds.joinToString { segmentId -> nameById[segmentId] ?: segmentId.raw }
	val reasons = chain.violations.take(DESCRIBED_REFUSAL_REASONS).joinToString("; ") { violation -> violation.description }
	val unlisted = chain.violations.size - DESCRIBED_REFUSAL_REASONS
	val tail = if (unlisted > 0) "; and $unlisted more" else ""

	return "the glued meshes $names were not merged into one mesh with bone weights: $reasons$tail"
}

/**
 * @property PuppetModel        puppet  The puppet with lifted chains merged; the input puppet when none lifted.
 * @property List<LiftedChain>  lifted  The chains that lifted.
 * @property List<RefusedChain> refused The chains left as segments and glue, each with its reasons.
 */
class SkinLift(val puppet: PuppetModel, val lifted: List<LiftedChain>, val refused: List<RefusedChain>)

/**
 * Where each segment's vertices land in the merged mesh, and the weight each gives its segment's deformer.
 *
 * @property List<IntArray>   segmentVertices Per segment: the merged vertex of each of its vertices.
 * @property List<FloatArray> segmentWeights  Per segment: the weight of each of its vertices.
 * @property Int              vertexCount     The merged vertex count.
 */
private class JoinedVertices(val segmentVertices: List<IntArray>, val segmentWeights: List<FloatArray>, val vertexCount: Int)

/**
 * A chain's hidden original, accepted as the lifted drawable.
 *
 * @property Drawable       drawable        The original.
 * @property List<IntArray> segmentVertices Per segment: the original's vertex of each of its vertices.
 * @property Int            parentSegment   The segment that hangs from the original's own parent and holds what that parent
 *                                          keeps of each vertex, or -1 when the chain has none.
 */
private class MatchedOriginal(val drawable: Drawable, val segmentVertices: List<IntArray>, val parentSegment: Int)

/**
 * A puppet with one chain replaced by its lifted drawable.
 *
 * @property PuppetModel puppet The puppet.
 * @property LiftedChain record The chain's record.
 */
private class PlacedChain(val puppet: PuppetModel, val record: LiftedChain)

/**
 * One chain merged, before it is put into the puppet.
 *
 * @property Drawable       drawable        The lifted drawable.
 * @property List<IntArray> segmentVertices Per segment: the lifted mesh's vertex of each of its vertices.
 * @property DrawableId?    originalId      The hidden original the drawable is, or null.
 * @property Boolean        isNamedByPart   Whether the drawable took the id its segments' part names, having no original.
 */
private class MergedChain(val drawable: Drawable, val segmentVertices: List<IntArray>, val originalId: DrawableId?, val isNamedByPart: Boolean)

/**
 * Merges each chain into one skinned drawable, or leaves it as it is and says why.
 *
 * A lifted drawable stands where its segments stood.  It is the chain's matching original where the chain has one,
 * and otherwise its first segment under no deformer (docs/format/CMO3.md §3 Skinning Chains, "What Umamo's lift
 * takes").
 *
 * @param PuppetModel        puppet               The imported puppet.
 * @param List<SegmentChain> chains               The chains its detector found, sharing no segment.
 * @param Boolean            keepsStoredStructure Whether the puppet's parts and render order are stored in its file and named
 *                                                by others, as a MOC3's are: then the stored render tree loses the segments' nodes where a derived one is
 *                                                derived again, and a part is taken out only for a drawable named after it.
 * @return SkinLift The puppet with the chains that could be merged, the record of each, and the rest with reasons.
 */
fun liftSkinningChains(puppet: PuppetModel, chains: List<SegmentChain>, keepsStoredStructure: Boolean = false): SkinLift {
	var model = puppet
	val lifted = ArrayList<LiftedChain>()
	val refused = ArrayList<RefusedChain>()

	for (found in chains) {
		val violations = ArrayList<ChainViolation>(found.violations)

		if (violations.isNotEmpty()) {
			refused.add(RefusedChain(found.segmentIds, violations))

			continue
		}

		val chain = listedRootFirst(model, found)
		val merged = mergedChainOf(model, chain, keepsStoredStructure, violations)

		if (merged == null) {
			refused.add(RefusedChain(found.segmentIds, violations))

			continue
		}

		val placed = withChainReplaced(model, chain, merged, keepsStoredStructure)
		model = placed.puppet
		lifted.add(placed.record)
	}

	if (lifted.isEmpty()) {
		return SkinLift(puppet, lifted, refused)
	}

	return SkinLift(if (keepsStoredStructure) model else model.withDerivedRenderRoot(), lifted, refused)
}

/**
 * A chain with its segments listed as a lowering lists a skin's shares ([rootFirst]): the segment under the
 * original's own parent, then the others, any whose bone is above another's before it.  Listed the same way on both
 * sides, a chain's glue and its triangles can be held to the lowering's own rule.
 *
 * Where no bone decides between two segments, a glue between them does, its mesh A first, and where none does
 * either, the order they stand in their part.  The part's order alone cannot say, since it is also the order the
 * segments draw in.
 *
 * @param PuppetModel  puppet The puppet the chain is in.
 * @param SegmentChain chain  The chain as its detector handed it over.
 * @return SegmentChain The chain, its segments root first.
 */
private fun listedRootFirst(puppet: PuppetModel, chain: SegmentChain): SegmentChain {
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
	val placeInPanel = HashMap<DrawableId, Int>()

	for (children in listOf(puppet.rootChildren) + puppet.parts.map { part -> part.children }) {
		children.forEachIndexed { childIndex, child -> (child as? OrgChild.Drawable)?.let { entry -> placeInPanel[entry.id] = childIndex } }
	}

	val original = chain.original?.takeIf { candidate -> candidate.vertexInOriginal.size == chain.segmentIds.size }
	val originalDrawable = original?.let { candidate -> drawableById[candidate.drawableId] }

	/**
	 * Whether a segment is what the lifted drawable's own parent keeps of the mesh, so it is listed before the rest:
	 * the one under the original's parent, or with no original, when the drawable hangs from no deformer, the one
	 * under none that nothing but its base places.
	 *
	 * @param Int segmentIndex The segment's place in the chain as handed over.
	 * @return Boolean True when it does.
	 */
	fun hangsFromTheParent(segmentIndex: Int): Boolean =
		drawableById[chain.segmentIds[segmentIndex]]?.let { segment -> if (originalDrawable == null) restsOnItsBaseAlone(segment) else segment.parentDeformerId == originalDrawable.parentDeformerId } == true

	/**
	 * The deformer a segment hangs from.
	 *
	 * @param Int segmentIndex The segment's place in the chain as handed over.
	 * @return DeformerId? The deformer, or null for none.
	 */
	fun deformerOf(segmentIndex: Int): DeformerId? = drawableById[chain.segmentIds[segmentIndex]]?.parentDeformerId

	val inPanel = chain.segmentIds.indices.sortedBy { segmentIndex -> placeInPanel[chain.segmentIds[segmentIndex]] ?: Int.MAX_VALUE }
	val byGlue = rootFirst(puppet, inPanel, ::deformerOf) { before, after -> chain.glues.any { glue -> glue.meshA == chain.segmentIds[before] && glue.meshB == chain.segmentIds[after] } }
	// A lowering lists the parent's share first and knows no glue yet, so a glue it would write the other way round
	// is found by listing the segments as it will.
	val order = rootFirst(puppet, byGlue.sortedBy { segmentIndex -> !hangsFromTheParent(segmentIndex) }, ::deformerOf)

	return SegmentChain(
		segmentIds = order.map { segmentIndex -> chain.segmentIds[segmentIndex] },
		glues = chain.glues,
		original = original?.let { candidate -> ChainOriginal(candidate.drawableId, order.map { segmentIndex -> candidate.vertexInOriginal[segmentIndex] }) },
		violations = chain.violations,
	)
}

/**
 * Merges one chain's segments into its lifted drawable.
 *
 * @param PuppetModel                 puppet               The puppet the chain is in.
 * @param SegmentChain                chain                The chain, its segments root first.
 * @param Boolean                     keepsStoredStructure Whether the render tree is stored, so the segments must stand together in it too.
 * @param MutableList<ChainViolation> violations           Takes each reason the chain cannot merge.
 * @return MergedChain? The merged chain, or null when a reason was added.
 */
private fun mergedChainOf(puppet: PuppetModel, chain: SegmentChain, keepsStoredStructure: Boolean, violations: MutableList<ChainViolation>): MergedChain? {
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
	val segments = segmentsOf(chain, drawableById, violations) ?: return null
	violations.addAll(deformerViolations(segments))
	violations.addAll(glueViolations(puppet, chain))
	violations.addAll(placeViolations(puppet, chain))

	if (keepsStoredStructure) {
		violations.addAll(storedOrderViolations(puppet, chain))
	}

	if (violations.isNotEmpty()) {
		return null
	}

	// With no original the drawable hangs from no deformer, and a segment under none that nothing keys is what no
	// deformer takes of the mesh.  Its vertices are numbered after the others', so the numbers a deformer's
	// segments give the mesh do not move when weight is left to no parent, or taken back.
	val restingSegment = segments.indexOfFirst(::restsOnItsBaseAlone)
	val joined = joinedVerticesOf(chain, segments, restingSegment, violations) ?: return null
	val defaultValue = defaultValuesOf(puppet)
	val original = chain.original?.let { candidate -> matchingOriginalOf(puppet, drawableById, candidate, segments, joined, defaultValue) }
	// The segment under the original's own parent is that parent's share of the mesh, and every other an influence.
	val parentSegment = original?.parentSegment ?: restingSegment
	val influenceSegments = segments.indices.filter { segmentIndex -> segmentIndex != parentSegment }
	val root = segments[influenceSegments.first()]

	for (segmentIndex in influenceSegments) {
		val segment = segments[segmentIndex]

		if (segment.parentDeformerId == null) {
			violations.add(ChainViolation.SegmentWithoutDeformer(segment.id))
		}
	}

	// With no original, what the drawable's blend shapes are is read from its first segment, so every segment has
	// to carry those, moving nothing: an influence holds where its deformer puts each vertex at each key, and a
	// shape of the drawable's can only change how it is seen.  A matching original was held to the same.
	if (original == null) {
		segments.filterNot { segment -> carriesTheSeenShapesOf(segment, root, defaultValue) }.mapTo(violations) { segment -> ChainViolation.SegmentBlendShapes(segment.id) }
	}

	if (violations.isNotEmpty()) {
		return null
	}

	// A matching original keeps its own vertex order, so its base positions and keyforms apply as they stand.
	val segmentVertices = original?.segmentVertices ?: joined.segmentVertices
	val vertexCount = joined.vertexCount
	val canvasPositions = FloatArray(vertexCount * 2)
	val uvs = FloatArray(vertexCount * 2)
	val isPlaced = BooleanArray(vertexCount)

	// The first-listed copy of a shared vertex gives the merged vertex its canvas position and UV.
	for ((segmentIndex, segment) in segments.withIndex()) {
		val mesh = checkNotNull(segment.mesh)

		for (vertexIndex in 0 until mesh.vertexCount) {
			val mergedIndex = segmentVertices[segmentIndex][vertexIndex]

			if (isPlaced[mergedIndex]) {
				continue
			}

			isPlaced[mergedIndex] = true
			mesh.positions.copyInto(canvasPositions, mergedIndex * 2, vertexIndex * 2, vertexIndex * 2 + 2)
			mesh.uvs.copyInto(uvs, mergedIndex * 2, vertexIndex * 2, vertexIndex * 2 + 2)
		}
	}

	// The triangles keep the order the segments drew in, back to front, so where a bent chain laps over itself
	// the piece that was on top stays on top.
	val drawIndexById = HashMap<DrawableId, Int>()
	puppet.drawables.forEachIndexed { drawIndex, drawable -> drawIndexById[drawable.id] = drawIndex }
	val triangles = ArrayList<Int>()
	val triangleSegment = ArrayList<Int>()

	for (segmentIndex in segments.indices.sortedBy { index -> drawIndexById.getValue(segments[index].id) }) {
		val indices = checkNotNull(segments[segmentIndex].mesh).indices

		for (vertexIndex in indices) {
			triangles.add(segmentVertices[segmentIndex][vertexIndex])
		}

		repeat(indices.size / 3) { triangleSegment.add(segmentIndex) }
	}

	val triangleArray = triangles.toIntArray()
	// Segments inherit loose edges from neighboring segments' triangles; merge and re-derive loose edges.
	// CMO3 §3 Skinning Chains, "The segments".
	val edges = ArrayList<Int>()
	original?.drawable?.mesh?.looseEdges?.let { ends -> edges.addAll(ends.asList()) }
	segments.forEachIndexed { segmentIndex, segment -> checkNotNull(segment.mesh).looseEdges.mapTo(edges) { end -> segmentVertices[segmentIndex][end] } }
	val looseEdges = looseEdgesOf(edges.toIntArray(), triangleArray, vertexCount)
	val binding = SkinBinding(influenceSegments.map { segmentIndex -> influenceOf(segments[segmentIndex], segmentVertices[segmentIndex], joined.segmentWeights[segmentIndex]) })
	violations.addAll(triangleSplitViolations(segments, segmentVertices, joined.segmentWeights, vertexCount, triangleArray, triangleSegment))

	val partsId = if (original == null) idNamedByPartOf(puppet, chain) else null
	val drawable =
		if (original == null) {
			root.copy(
				id = partsId ?: root.id,
				name = if (partsId == null) root.name else nameWithoutSegmentMark(root, partsId),
				// The file binds its art to the segment's id, which is no longer the drawable's.
				textureSourceId = if (partsId == null) root.textureSourceId else root.textureSourceId ?: root.id,
				parentDeformerId = null,
				mesh = DrawableMesh(canvasPositions, baseWithNoOriginal(canvasPositions, segments.getOrNull(parentSegment), segmentVertices.getOrNull(parentSegment)), uvs, triangleArray, looseEdges),
				geometryGrid = null,
				// What its segments' shapes show, over the whole mesh, which has no keys of its own to rest on.
				blendShapes = seenBlendShapesOf(root, FloatArray(canvasPositions.size), defaultValue),
				skin = binding,
			)
		} else {
			val hidden = original.drawable

			// The original keeps what places it (its parent, base, and own keyforms) and takes what is seen from
			// its segments, which agree on all of it.
			hidden.copy(
				blendMode = root.blendMode,
				alphaBlendMode = root.alphaBlendMode,
				maskedBy = root.maskedBy,
				invertMask = root.invertMask,
				mesh = DrawableMesh(positions = canvasPositions, localPositions = checkNotNull(hidden.mesh).localPositions, uvs = uvs, indices = triangleArray, looseEdges = looseEdges),
				channelGrids = root.channelGrids,
				drawOrder = root.drawOrder,
				opacity = root.opacity,
				multiplyColor = root.multiplyColor,
				screenColor = root.screenColor,
				culling = root.culling,
				isVisible = root.isVisible,
				isSelectable = root.isSelectable,
				skin = binding,
			)
		}

	violations.addAll(drawable.skinProblems().map { problem -> ChainViolation.SkinNotSound(problem) })

	return if (violations.isEmpty()) MergedChain(drawable, segmentVertices, original?.drawable?.id, partsId != null) else null
}

/**
 * Whether a segment under no deformer places its vertices as a lifted drawable with no original places its own: by
 * its base alone, with no keyform and no blend shape that moves them.  Such a segment is what the drawable's
 * parent, which is no deformer, keeps of the mesh, and its base is where that parent puts each vertex it holds.
 *
 * The base need not be the canvas mesh.  A project's canvas meshes are not always where its default pose draws
 * them, and a drawable opened from such a chain rests where it is drawn (SkinRest), so weight left to no parent is
 * written at that place.
 *
 * @param Drawable segment The segment.
 * @return Boolean True when it does.
 */
private fun restsOnItsBaseAlone(segment: Drawable): Boolean {
	if (segment.parentDeformerId != null || segment.mesh == null) {
		return false
	}

	// Judged as an export would judge it, so a segment a file gave one unkeyed form is the same as one with none.
	val unkeyed = segment.copy(geometryGrid = null, blendShapes = segment.blendShapes.movingNothing())
	val differing = drawableFields(unkeyed, segment)

	return DrawableField.GEOMETRY !in differing && DrawableField.BLEND_SHAPES !in differing
}

/**
 * The base of a lifted drawable with no original: its canvas mesh, but for the vertices a segment under no deformer
 * holds, which rest where that segment has them.
 *
 * @param FloatArray canvasPositions The merged mesh's canvas positions.
 * @param Drawable?  resting         The segment under no deformer, or null when the chain has none.
 * @param IntArray?  restingVertices The merged vertex of each of that segment's vertices.
 * @return FloatArray The base, x then y per merged vertex.
 */
private fun baseWithNoOriginal(canvasPositions: FloatArray, resting: Drawable?, restingVertices: IntArray?): FloatArray {
	val base = canvasPositions.copyOf()
	val held = resting?.mesh?.localPositions

	if (held == null || restingVertices == null) {
		return base
	}

	for ((vertexIndex, mergedIndex) in restingVertices.withIndex()) {
		held.copyInto(base, mergedIndex * 2, vertexIndex * 2, vertexIndex * 2 + 2)
	}

	return base
}

/**
 * The name of a drawable that took its part's id in place of its first segment's: the segment's name as the cut mesh
 * had it.
 *
 * CMO3 §3 Skinning Chains, "The segments": a segment's name is the cut mesh's name and `[k]`, k from 0 at the root.
 *
 * @param Drawable   root    The chain's first segment.
 * @param DrawableId partsId The id the drawable takes.
 * @return String The new id where the segment was shown by its own, as a bake's are; the name without a closing
 *                `[0]`; or the name as it is, where a rigger gave the segment another.
 */
private fun nameWithoutSegmentMark(root: Drawable, partsId: DrawableId): String =
	if (root.name == root.id.raw) partsId.raw else root.name.removeSuffix(FIRST_SEGMENT_MARK).ifEmpty { root.name }

/**
 * The id a chain's part names, for a chain with no original to be: the part's id without the suffix the Skinning
 * command gives it, when no drawable holds that id.
 *
 * CMO3 §3 Skinning Chains, "The part": the part's id is the cut mesh's id followed by `_Skinning`.
 *
 * @param PuppetModel  puppet The puppet.
 * @param SegmentChain chain  The chain.
 * @return DrawableId? The id, or null when the segments' part is not named that way or the id is held.
 */
private fun idNamedByPartOf(puppet: PuppetModel, chain: SegmentChain): DrawableId? {
	val partId = childListHolding(puppet, chain.segmentIds.first())?.first ?: return null
	val named = partId.raw.removeSuffix(SKINNING_PART_ID_SUFFIX)

	if (named == partId.raw || named.isEmpty()) {
		return null
	}

	return DrawableId(named).takeIf { id -> puppet.drawables.none { drawable -> drawable.id == id } }
}

/**
 * The chain's segments as the puppet holds them, each with a mesh whose arrays agree.
 *
 * @param SegmentChain                chain        The chain.
 * @param Map<DrawableId, Drawable>   drawableById The puppet's drawables by id.
 * @param MutableList<ChainViolation> violations   Takes a reason per segment that cannot be merged.
 * @return List<Drawable>? The segments, root first, or null when a reason was added.
 */
private fun segmentsOf(chain: SegmentChain, drawableById: Map<DrawableId, Drawable>, violations: MutableList<ChainViolation>): List<Drawable>? {
	val segments = ArrayList<Drawable>()

	for (segmentId in chain.segmentIds) {
		val segment = drawableById[segmentId]
		val mesh = segment?.mesh

		if (segment == null || mesh == null) {
			violations.add(ChainViolation.SegmentWithoutMesh(segmentId))

			continue
		}

		val coordinateCount = mesh.positions.size

		when {
			mesh.uvs.size != coordinateCount -> {
				violations.add(ChainViolation.SegmentImportMismatch(segmentId, "its UVs are sized for another mesh"))
			}

			segment.geometryGrid?.cells.orEmpty().any { cell -> cell.form.positionDeltas.size != coordinateCount } -> {
				violations.add(ChainViolation.SegmentImportMismatch(segmentId, "a keyform is sized for another mesh"))
			}

			mesh.indices.any { vertexIndex -> vertexIndex !in 0 until mesh.vertexCount } -> {
				violations.add(ChainViolation.SegmentImportMismatch(segmentId, "a triangle names a vertex outside its mesh"))
			}

			segment.skin != null -> {
				violations.add(ChainViolation.SegmentImportMismatch(segmentId, "it already has bone weights"))
			}

			else -> {
				segments.add(segment)
			}
		}
	}

	return segments.takeIf { violations.isEmpty() }
}

/**
 * The deformer rule: no two segments hang from the same deformer, or from none, since each stands for one deformer's
 * hold on the mesh.
 *
 * @param List<Drawable> segments The segments.
 * @return List<ChainViolation> The violations.
 */
private fun deformerViolations(segments: List<Drawable>): List<ChainViolation> {
	val violations = ArrayList<ChainViolation>()
	val seen = HashSet<DeformerId?>()

	for ((id, _, deformerId) in segments) {
		if (!seen.add(deformerId)) {
			violations.add(if (deformerId == null) ChainViolation.SegmentWithoutDeformer(id) else ChainViolation.SegmentsShareDeformer(id, deformerId))
		}
	}

	return violations
}

/**
 * The glue rules: each glue is one the puppet holds between two of the segments, its mesh A the one listed first; no
 * two weld the same two; every segment is reached from the first through them, unless the chain has a hidden original;
 * and any other glue on a segment is one the lifted drawable can take in the segment's place.
 *
 * @param PuppetModel  puppet The puppet.
 * @param SegmentChain chain  The chain, its segments root first.
 * @return List<ChainViolation> The violations.
 */
private fun glueViolations(puppet: PuppetModel, chain: SegmentChain): List<ChainViolation> {
	val violations = ArrayList<ChainViolation>()
	val segmentIndexOf = chain.segmentIds.withIndex().associate { (segmentIndex, segmentId) -> segmentId to segmentIndex }

	if (chain.segmentIds.size < 2 || chain.glues.isEmpty()) {
		return listOf(ChainViolation.GlueNotBetweenNeighbors(chain.glues.size))
	}

	val welded = HashSet<Pair<Int, Int>>()
	// Each segment's group once the glue so far has joined them, by the lowest segment in it.
	val group = IntArray(chain.segmentIds.size) { segmentIndex -> segmentIndex }

	for ((glueIndex, glue) in chain.glues.withIndex()) {
		val segmentA = segmentIndexOf[glue.meshA]
		val segmentB = segmentIndexOf[glue.meshB]
		val joinsTwoSegments = segmentA != null && segmentB != null && segmentA != segmentB && puppet.glues.any { candidate -> candidate === glue }

		if (!joinsTwoSegments || !welded.add(minOf(segmentA, segmentB) to maxOf(segmentA, segmentB))) {
			violations.add(ChainViolation.GlueNotBetweenNeighbors(glueIndex))

			continue
		}

		// CMO3 §3 Skinning Chains, "The glue": mesh A is the segment nearer the root, which is the one listed first.
		if (segmentA > segmentB) {
			violations.add(ChainViolation.GlueWrongWayRound(glueIndex))
		}

		val joined = group[segmentB]
		val into = group[segmentA]

		for (segmentIndex in group.indices) {
			if (group[segmentIndex] == joined) {
				group[segmentIndex] = into
			}
		}
	}

	// Segments that hold exactly a hidden original's vertices are pieces of it whether or not glue joins them all.
	if (violations.isEmpty() && chain.original == null) {
		chain.segmentIds.indices.filter { segmentIndex -> group[segmentIndex] != group[0] }.mapTo(violations) { segmentIndex -> ChainViolation.SegmentNotGlued(chain.segmentIds[segmentIndex]) }
	}

	val vertexCountOf = puppet.drawables.associate { drawable -> drawable.id to (drawable.mesh?.vertexCount ?: 0) }
	val strays = LinkedHashSet<DrawableId>()

	for (glue in puppet.glues) {
		if (chain.glues.any { own -> own === glue }) {
			continue
		}

		// A glue between two segments that is not the chain's own would weld the lifted drawable to itself.
		if (glue.meshA in segmentIndexOf && glue.meshB in segmentIndexOf) {
			strays.add(glue.meshA)

			continue
		}

		// A pair has to name a vertex its segment holds to name one of the lifted mesh.
		if (glue.meshA in segmentIndexOf && glue.pairs.any { pair -> pair.indexA !in 0 until vertexCountOf.getValue(glue.meshA) }) {
			strays.add(glue.meshA)
		}

		if (glue.meshB in segmentIndexOf && glue.pairs.any { pair -> pair.indexB !in 0 until vertexCountOf.getValue(glue.meshB) }) {
			strays.add(glue.meshB)
		}
	}

	strays.mapTo(violations) { segmentId -> ChainViolation.OtherGlueOnSegment(segmentId) }

	return violations
}

/**
 * The place rule: the segments are consecutive children of one child list, so one drawable can stand where they do
 * without changing what draws over what.
 *
 * @param PuppetModel  puppet The puppet.
 * @param SegmentChain chain  The chain.
 * @return List<ChainViolation> The violations.
 */
private fun placeViolations(puppet: PuppetModel, chain: SegmentChain): List<ChainViolation> {
	val segmentIds = chain.segmentIds.toSet()
	val children = childListHolding(puppet, chain.segmentIds.first())?.second ?: return listOf(ChainViolation.SegmentsApart(chain.segmentIds.first()))
	val positions = children.indices.filter { childIndex -> (children[childIndex] as? OrgChild.Drawable)?.id in segmentIds }
	val heldHere = positions.mapTo(HashSet()) { childIndex -> (children[childIndex] as OrgChild.Drawable).id }
	val elsewhere = chain.segmentIds.firstOrNull { segmentId -> segmentId !in heldHere }

	if (elsewhere != null) {
		return listOf(ChainViolation.SegmentsApart(elsewhere))
	}

	val isOneRun = positions.size == segmentIds.size && positions.last() - positions.first() == positions.size - 1

	return if (isOneRun) emptyList() else listOf(ChainViolation.SegmentsApart((children[positions.last()] as OrgChild.Drawable).id))
}

/**
 * The place rule for a stored render order: the segments' nodes are consecutive children of one render group, so
 * one node can take their place.
 *
 * @param PuppetModel  puppet The puppet.
 * @param SegmentChain chain  The chain.
 * @return List<ChainViolation> The violations.
 */
private fun storedOrderViolations(puppet: PuppetModel, chain: SegmentChain): List<ChainViolation> {
	val segmentIds = chain.segmentIds.toSet()
	val group = renderGroupHolding(puppet.renderRoot, chain.segmentIds.first()) ?: return listOf(ChainViolation.SegmentsApart(chain.segmentIds.first()))
	val positions = group.children.indices.filter { childIndex -> (group.children[childIndex] as? RenderDrawable)?.id in segmentIds }
	val heldHere = positions.mapTo(HashSet()) { childIndex -> (group.children[childIndex] as RenderDrawable).id }
	val elsewhere = chain.segmentIds.firstOrNull { segmentId -> segmentId !in heldHere }

	if (elsewhere != null) {
		return listOf(ChainViolation.SegmentsApart(elsewhere))
	}

	val isOneRun = positions.size == segmentIds.size && positions.last() - positions.first() == positions.size - 1

	return if (isOneRun) emptyList() else listOf(ChainViolation.SegmentsApart((group.children[positions.last()] as RenderDrawable).id))
}

/**
 * The render group a drawable's node is a child of.
 *
 * @param RenderGroup group      The group to search, with the groups under it.
 * @param DrawableId  drawableId The drawable.
 * @return RenderGroup? The group, or null when the tree does not place the drawable.
 */
private fun renderGroupHolding(group: RenderGroup, drawableId: DrawableId): RenderGroup? {
	if (RenderDrawable(drawableId) in group.children) {
		return group
	}

	return group.children.firstNotNullOfOrNull { child -> (child as? RenderGroup)?.let { inner -> renderGroupHolding(inner, drawableId) } }
}

/**
 * A stored render tree with a chain's nodes replaced: the lifted drawable's node where the segments' run began, the
 * other segments' nodes and a matching original's gone, and every composite mask that named the segments naming the
 * drawable.
 *
 * @param RenderGroup     group      The group, with the groups under it.
 * @param Set<DrawableId> segmentIds The segments.
 * @param DrawableId?     originalId The original the drawable is, or null.
 * @param DrawableId      liftedId   The lifted drawable.
 * @return RenderGroup The group, the same instance when nothing under it changed.
 */
private fun renderGroupWithChainReplaced(group: RenderGroup, segmentIds: Set<DrawableId>, originalId: DrawableId?, liftedId: DrawableId): RenderGroup {
	val children = ArrayList<RenderNode>(group.children.size)
	var isPlaced = false
	var isChanged = false

	for (child in group.children) {
		when (child) {
			is RenderGroup -> {
				val inner = renderGroupWithChainReplaced(child, segmentIds, originalId, liftedId)
				isChanged = isChanged || inner !== child
				children.add(inner)
			}

			is RenderDrawable -> {
				val isSegment = child.id in segmentIds

				if (isSegment && !isPlaced) {
					children.add(RenderDrawable(liftedId))
					isPlaced = true
					isChanged = isChanged || child.id != liftedId
				} else if (isSegment || child.id == originalId) {
					isChanged = true
				} else {
					children.add(child)
				}
			}
		}
	}

	val composite = group.composite
	val masks = composite?.let { held -> renamedMasks(held.maskedBy, segmentIds, liftedId) }

	if (!isChanged && masks === composite?.maskedBy) {
		return group
	}

	return group.copy(children = children, composite = if (composite == null || masks == null) composite else composite.copy(maskedBy = masks))
}

/**
 * A mask list with a chain's segments replaced by one entry for the lifted drawable.
 *
 * @param List<DrawableId> masks      The mask list.
 * @param Set<DrawableId>  segmentIds The segments.
 * @param DrawableId       liftedId   The lifted drawable.
 * @return List<DrawableId> The list, the same instance when it names no segment.
 */
private fun renamedMasks(masks: List<DrawableId>, segmentIds: Set<DrawableId>, liftedId: DrawableId): List<DrawableId> =
	if (masks.none { maskId -> maskId in segmentIds }) masks else masks.map { maskId -> if (maskId in segmentIds) liftedId else maskId }.distinct()

/**
 * The child list a drawable stands in.
 *
 * @param PuppetModel puppet     The puppet.
 * @param DrawableId  drawableId The drawable.
 * @return Pair<PartId?, List<OrgChild>>? The owning part (null for the root's list) and its children, or null when
 *                                        no list holds the drawable.
 */
private fun childListHolding(puppet: PuppetModel, drawableId: DrawableId): Pair<PartId?, List<OrgChild>>? {
	val child = OrgChild.Drawable(drawableId)

	if (child in puppet.rootChildren) {
		return null to puppet.rootChildren
	}

	return puppet.parts.firstOrNull { part -> child in part.children }?.let { part -> part.id to part.children }
}

/**
 * Joins the segments' vertices through the glue: a pair's two copies become one merged vertex, numbered in the
 * segments' order.
 *
 * @param SegmentChain                chain        The chain.
 * @param List<Drawable>              segments     The segments.
 * @param Int                         numberedLast A segment whose vertices are numbered after every other's, or -1 for none.
 * @param MutableList<ChainViolation> violations   Takes a reason when a glue's pairs cannot join its segments.
 * @return JoinedVertices? The merged numbering and each copy's weight, or null when a reason was added.
 */
private fun joinedVerticesOf(chain: SegmentChain, segments: List<Drawable>, numberedLast: Int, violations: MutableList<ChainViolation>): JoinedVertices? {
	val segmentIndexOf = chain.segmentIds.withIndex().associate { (segmentIndex, segmentId) -> segmentId to segmentIndex }
	val vertexCounts = segments.map { segment -> checkNotNull(segment.mesh).vertexCount }
	val segmentWeights = vertexCounts.map { vertexCount -> FloatArray(vertexCount) { 1f } }
	// Each copy's other copy: the segment that holds it and its vertex there, or -1 for a vertex one segment holds.
	val partnerSegment = vertexCounts.map { vertexCount -> IntArray(vertexCount) { -1 } }
	val partnerVertex = vertexCounts.map { vertexCount -> IntArray(vertexCount) { -1 } }

	for ((glueIndex, glue) in chain.glues.withIndex()) {
		val segmentA = segmentIndexOf.getValue(glue.meshA)
		val segmentB = segmentIndexOf.getValue(glue.meshB)

		for (pair in glue.pairs) {
			val detail =
				when {
					pair.indexA !in 0 until vertexCounts[segmentA] || pair.indexB !in 0 until vertexCounts[segmentB] -> "a pair names a vertex outside its mesh"

					partnerSegment[segmentA][pair.indexA] == segmentB || partnerSegment[segmentB][pair.indexB] == segmentA -> "a vertex is in two pairs"

					// A vertex welded to two other segments would sit in three, which two-way welds do not blend to
					// one point.
					partnerSegment[segmentA][pair.indexA] >= 0 || partnerSegment[segmentB][pair.indexB] >= 0 -> "a vertex is welded to two other segments"

					// One merged vertex samples one point of the art.
					!sameVertex(checkNotNull(segments[segmentA].mesh).uvs, pair.indexA, checkNotNull(segments[segmentB].mesh).uvs, pair.indexB) -> "the two copies of a vertex have different UVs"

					else -> null
				}

			if (detail != null) {
				violations.add(ChainViolation.PairsDoNotMerge(glueIndex, detail))

				return null
			}

			partnerSegment[segmentA][pair.indexA] = segmentB
			partnerVertex[segmentA][pair.indexA] = pair.indexB
			partnerSegment[segmentB][pair.indexB] = segmentA
			partnerVertex[segmentB][pair.indexB] = pair.indexA
			// Both copies land on `wB · A + wA · B`: mesh A's deformer carries wB of the vertex.
			segmentWeights[segmentA][pair.indexA] = pair.weightB
			segmentWeights[segmentB][pair.indexB] = pair.weightA
		}
	}

	val segmentVertices = vertexCounts.map { vertexCount -> IntArray(vertexCount) { -1 } }
	var vertexCount = 0

	for (segmentIndex in segments.indices.sortedBy { segmentIndex -> segmentIndex == numberedLast }) {
		for (vertexIndex in 0 until vertexCounts[segmentIndex]) {
			val other = partnerSegment[segmentIndex][vertexIndex]
			// The number its other copy was given, when that copy's segment has been numbered.
			val given = if (other < 0) -1 else segmentVertices[other][partnerVertex[segmentIndex][vertexIndex]]

			segmentVertices[segmentIndex][vertexIndex] = if (given >= 0) given else vertexCount++
		}
	}

	return JoinedVertices(segmentVertices, segmentWeights, vertexCount)
}

/**
 * The chain's hidden original and the segments' vertices in its numbering, when the original can be the lifted
 * drawable: hidden, holding exactly the merged vertices at the same canvas positions and UVs, on the segments' art,
 * masked as they are, and named by nothing that would then see a shown, skinned mesh.  A segment under the
 * original's own parent has to hold the original's own base, keyforms, and blend shapes at its vertices: the lifted
 * drawable keeps the original's, and they have to place those vertices as the segment did.  Every other segment has
 * to hold what the original's blend shapes do to how the drawable is seen, and no shape besides
 * ([seenBlendShapesOf]): the lifted drawable shows what the original's shapes show, over all of it.
 *
 * @param PuppetModel               puppet       The puppet.
 * @param Map<DrawableId, Drawable> drawableById The puppet's drawables by id.
 * @param ChainOriginal             candidate    The original its detector matched.
 * @param List<Drawable>            segments     The segments, root first.
 * @param JoinedVertices            joined       The merged numbering.
 * @param Function                  defaultValue Default value per parameter id.
 * @return MatchedOriginal? The original and each segment's vertices in the original's numbering, or null when the
 *                          original does not match.
 */
private fun matchingOriginalOf(
	puppet: PuppetModel,
	drawableById: Map<DrawableId, Drawable>,
	candidate: ChainOriginal,
	segments: List<Drawable>,
	joined: JoinedVertices,
	defaultValue: (ParameterId) -> Float,
): MatchedOriginal? {
	val original = drawableById[candidate.drawableId] ?: return null
	val originalMesh = original.mesh ?: return null
	val root = segments.first()
	val parentSegment = segments.indexOfFirst { segment -> segment.parentDeformerId == original.parentDeformerId }
	val isNamedElsewhere =
		puppet.drawables.any { drawable -> original.id in drawable.maskedBy } ||
			puppet.parts.any { part -> original.id in part.composite.maskedBy } ||
			puppet.glues.any { glue -> glue.meshA == original.id || glue.meshB == original.id }
	val standsApartFromItsSegments =
		original.isVisible ||
			original.skin != null ||
			segments.any { segment -> segment.id == original.id } ||
			original.atlasTileId != root.atlasTileId ||
			original.texturePage != root.texturePage ||
			original.textureSourceId != root.textureSourceId ||
			original.maskedBy != root.maskedBy ||
			original.invertMask != root.invertMask

	if (
		isNamedElsewhere ||
		standsApartFromItsSegments ||
		originalMesh.vertexCount != joined.vertexCount ||
		candidate.vertexInOriginal.size != segments.size
	) {
		return null
	}

	// Every merged vertex is one original vertex, and every original vertex is taken once.
	val originalOfMerged = IntArray(joined.vertexCount) { -1 }
	val isTaken = BooleanArray(joined.vertexCount)

	for ((segmentIndex, segment) in segments.withIndex()) {
		val mesh = checkNotNull(segment.mesh)
		val inOriginal = candidate.vertexInOriginal[segmentIndex]

		if (inOriginal.size != mesh.vertexCount) {
			return null
		}

		for (vertexIndex in 0 until mesh.vertexCount) {
			val originalIndex = inOriginal[vertexIndex]
			val mergedIndex = joined.segmentVertices[segmentIndex][vertexIndex]

			if (originalIndex !in 0 until joined.vertexCount) {
				return null
			}

			if (originalOfMerged[mergedIndex] < 0) {
				if (isTaken[originalIndex]) {
					return null
				}

				originalOfMerged[mergedIndex] = originalIndex
				isTaken[originalIndex] = true
			} else if (originalOfMerged[mergedIndex] != originalIndex) {
				return null
			}

			if (!sameVertex(mesh.positions, vertexIndex, originalMesh.positions, originalIndex) || !sameVertex(mesh.uvs, vertexIndex, originalMesh.uvs, originalIndex)) {
				return null
			}
		}
	}

	if (parentSegment >= 0 && !placedAsOriginal(segments[parentSegment], original, originalMesh, candidate.vertexInOriginal[parentSegment])) {
		return null
	}

	// The original as the lifted drawable is seen: with what its segments show at rest.
	val seen = original.copy(channelGrids = root.channelGrids, drawOrder = root.drawOrder, opacity = root.opacity, multiplyColor = root.multiplyColor, screenColor = root.screenColor)

	if (segments.indices.any { segmentIndex -> segmentIndex != parentSegment && !carriesTheSeenShapesOf(segments[segmentIndex], seen, defaultValue) }) {
		return null
	}

	return MatchedOriginal(original, joined.segmentVertices.map { vertices -> IntArray(vertices.size) { vertexIndex -> originalOfMerged[vertices[vertexIndex]] } }, parentSegment)
}

/**
 * Whether a segment places its vertices as the original places them: the original's base positions, keyforms, and
 * blend shapes over the segment's vertices are the segment's own, as an export would judge them.
 *
 * @param Drawable     segment      The segment under the original's own parent.
 * @param Drawable     original     The original.
 * @param DrawableMesh originalMesh The original's mesh.
 * @param IntArray     inOriginal   The original's vertex of each of the segment's vertices.
 * @return Boolean True when they agree.
 */
private fun placedAsOriginal(segment: Drawable, original: Drawable, originalMesh: DrawableMesh, inOriginal: IntArray): Boolean {
	val mesh = checkNotNull(segment.mesh)
	val originalBase = pairsAt(originalMesh.localPositions, inOriginal)
	val asOriginal =
		segment.copy(
			mesh = mesh.withPositions(mesh.positions, originalBase, originalBase),
			geometryGrid = original.geometryGrid?.pickedAt(inOriginal),
			blendShapes = original.blendShapes.pickedAt(inOriginal),
		)
	val differing = drawableFields(asOriginal, segment)

	return DrawableField.GEOMETRY !in differing && DrawableField.BLEND_SHAPES !in differing
}

/**
 * One segment as an influence: its vertices as members in merged order, each with its weight, its rest position in
 * the segment's deformer's space, and its keyed offsets.
 *
 * @param Drawable   segment        The segment.
 * @param IntArray   mergedVertices The merged vertex of each of the segment's vertices.
 * @param FloatArray weights        The weight of each of the segment's vertices.
 * @return SkinInfluence The influence.
 */
private fun influenceOf(segment: Drawable, mergedVertices: IntArray, weights: FloatArray): SkinInfluence {
	val mesh = checkNotNull(segment.mesh)
	val memberOrder = mergedVertices.indices.sortedBy { vertexIndex -> mergedVertices[vertexIndex] }

	return SkinInfluence(
		deformerId = checkNotNull(segment.parentDeformerId),
		vertices = IntArray(memberOrder.size) { memberIndex -> mergedVertices[memberOrder[memberIndex]] },
		weights = FloatArray(memberOrder.size) { memberIndex -> weights[memberOrder[memberIndex]] },
		restPositions = gathered(mesh.localPositions, memberOrder),
		offsetGrid =
			segment.geometryGrid?.let { grid ->
				KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(gathered(cell.form.positionDeltas, memberOrder))) })
			},
	)
}

/**
 * The split rule: each segment's triangles are the ones the weights alone give its deformer, so the split need not
 * be stored for an export to write it back.
 *
 * @param List<Drawable>   segments        The segments, root first.
 * @param List<IntArray>   segmentVertices Per segment: the merged vertex of each of its vertices.
 * @param List<FloatArray> segmentWeights  Per segment: the weight of each of its vertices.
 * @param Int              vertexCount     The merged vertex count.
 * @param IntArray         triangles       The merged triangles.
 * @param List<Int>        triangleSegment The segment each merged triangle came from.
 * @return List<ChainViolation> One violation per segment whose triangles the weights give elsewhere.
 */
private fun triangleSplitViolations(
	segments: List<Drawable>,
	segmentVertices: List<IntArray>,
	segmentWeights: List<FloatArray>,
	vertexCount: Int,
	triangles: IntArray,
	triangleSegment: List<Int>,
): List<ChainViolation> {
	val weightBySegment =
		segments.indices.map { segmentIndex ->
			val weights = FloatArray(vertexCount) { Float.NaN }

			for (vertexIndex in segmentVertices[segmentIndex].indices) {
				weights[segmentVertices[segmentIndex][vertexIndex]] = segmentWeights[segmentIndex][vertexIndex]
			}

			weights
		}
	val byWeight = trianglesByWeight(triangles, segments.size) { vertexIndex, influenceIndex -> weightBySegment[influenceIndex][vertexIndex] }
	val misplaced = IntArray(segments.size)

	for (triangleIndex in triangleSegment.indices) {
		if (byWeight.owner[triangleIndex] != triangleSegment[triangleIndex]) {
			misplaced[triangleSegment[triangleIndex]]++
		}
	}

	return segments.indices.filter { segmentIndex -> misplaced[segmentIndex] > 0 }.map { segmentIndex -> ChainViolation.TriangleSplitNotByWeight(segments[segmentIndex].id, misplaced[segmentIndex]) }
}

/**
 * Puts a merged chain into the puppet: the lifted drawable where its segments stood, the segments, a matching
 * original's own slot, and the chain's glue gone, and every mask and every other glue that named a segment naming
 * the drawable.
 *
 * @param PuppetModel  puppet               The puppet.
 * @param SegmentChain chain                The chain.
 * @param MergedChain  merged               The merged chain.
 * @param Boolean      keepsStoredStructure Whether the parts are stored in the puppet's file, so the segments' part is
 *                                          taken out only when the drawable took the id the part names.
 * @return PlacedChain The puppet with the chain replaced, and the chain's record.
 */
private fun withChainReplaced(puppet: PuppetModel, chain: SegmentChain, merged: MergedChain, keepsStoredStructure: Boolean): PlacedChain {
	val liftedId = merged.drawable.id
	val segmentIds = chain.segmentIds.toSet()
	val segmentIndexOf = chain.segmentIds.withIndex().associate { (segmentIndex, segmentId) -> segmentId to segmentIndex }
	val leaving = if (merged.originalId == null) segmentIds else segmentIds + merged.originalId
	val segmentList = checkNotNull(childListHolding(puppet, chain.segmentIds.first())).first
	val originalList = merged.originalId?.let { originalId -> childListHolding(puppet, originalId)?.first }

	/**
	 * A mask list with the segments' entries replaced by one for the lifted drawable.
	 *
	 * @param List<DrawableId> masks The mask list.
	 * @return List<DrawableId> The list, the same instance when it names no segment.
	 */
	fun renamed(masks: List<DrawableId>): List<DrawableId> = renamedMasks(masks, segmentIds, liftedId)

	/**
	 * A child list with the original's own slot gone and the segments' run replaced by the lifted drawable.
	 *
	 * @param List<OrgChild> children The child list.
	 * @return List<OrgChild> The list, the same instance when it holds none of them.
	 */
	fun replaced(children: List<OrgChild>): List<OrgChild> {
		if (children.none { child -> child is OrgChild.Drawable && child.id in leaving }) {
			return children
		}

		val kept = ArrayList<OrgChild>()
		var isPlaced = false

		for (child in children) {
			val isSegment = child is OrgChild.Drawable && child.id in segmentIds

			if (isSegment && !isPlaced) {
				kept.add(OrgChild.Drawable(liftedId))
				isPlaced = true
			} else if (!isSegment && !(child is OrgChild.Drawable && child.id == merged.originalId)) {
				kept.add(child)
			}
		}

		return kept
	}

	/**
	 * A glue outside the chain with each side on a segment moved onto the lifted mesh.
	 *
	 * @param Glue glue The glue.
	 * @return Glue The glue, the same instance when it names no segment.
	 */
	fun rewelded(glue: Glue): Glue {
		val segmentA = segmentIndexOf[glue.meshA]
		val segmentB = segmentIndexOf[glue.meshB]

		if (segmentA == null && segmentB == null) {
			return glue
		}

		return Glue(
			meshA = if (segmentA == null) glue.meshA else liftedId,
			meshB = if (segmentB == null) glue.meshB else liftedId,
			pairs =
				glue.pairs.map { pair ->
					GluePair(
						indexA = if (segmentA == null) pair.indexA else merged.segmentVertices[segmentA][pair.indexA],
						indexB = if (segmentB == null) pair.indexB else merged.segmentVertices[segmentB][pair.indexB],
						weightA = pair.weightA,
						weightB = pair.weightB,
					)
				},
			channelGrids = glue.channelGrids,
			intensity = glue.intensity,
			id = glue.id,
		)
	}

	val drawables = ArrayList<Drawable>(puppet.drawables.size)
	var isListed = false

	for (drawable in puppet.drawables) {
		if (drawable.id in leaving) {
			// The lifted drawable takes the backmost segment's place in the list.
			if (drawable.id in segmentIds && !isListed) {
				drawables.add(merged.drawable.copy(maskedBy = renamed(merged.drawable.maskedBy)))
				isListed = true
			}

			continue
		}

		val masks = renamed(drawable.maskedBy)
		drawables.add(if (masks === drawable.maskedBy) drawable else drawable.copy(maskedBy = masks))
	}

	val parts =
		puppet.parts.map { part ->
			val children = replaced(part.children)
			val masks = renamed(part.composite.maskedBy)

			if (children === part.children && masks === part.composite.maskedBy) part else part.copy(children = children, composite = part.composite.copy(maskedBy = masks))
		}
	val replacedModel =
		puppet.copy(
			drawables = drawables,
			parts = parts,
			rootChildren = replaced(puppet.rootChildren),
			glues = puppet.glues.filterNot { glue -> chain.glues.any { own -> own === glue } }.map(::rewelded),
			renderRoot = renderGroupWithChainReplaced(puppet.renderRoot, segmentIds, merged.originalId, liftedId),
		)
	// A part others name by its stored id stays, but for the one the drawable is named after: the two are one item.
	val emptiedPart =
		if (keepsStoredStructure && !merged.isNamedByPart) {
			null
		} else {
			segmentList?.let { partId -> replacedModel.parts.firstOrNull { part -> part.id == partId } }?.takeIf { part -> holdsTheDrawableAlone(replacedModel, part, liftedId) }
		}
	val refiledDeformerIds = if (emptiedPart == null) emptyList() else replacedModel.deformers.filter { deformer -> deformer.partId == emptiedPart.id }.map { deformer -> deformer.id }
	val model = if (emptiedPart == null) replacedModel else withPartTakenOut(replacedModel, emptiedPart, liftedId)
	val childLists =
		buildSet {
			add(segmentList)

			if (merged.originalId != null) {
				add(originalList)
			}

			if (emptiedPart != null) {
				add(childListHoldingPart(puppet, emptiedPart.id))
			}
		}

	return PlacedChain(model, LiftedChain(liftedId, chain.segmentIds, merged.segmentVertices, merged.originalId, emptiedPart?.id, refiledDeformerIds, childLists))
}

/**
 * Whether a part does nothing but hold the lifted drawable: it groups nothing, hides nothing, keys nothing, and no
 * part mask names it, so the drawable can take its slot with no change to what is drawn or kept.  Deformers filed
 * under it do not keep it, since they can be filed under the part that holds it.
 *
 * @param PuppetModel puppet   The puppet.
 * @param Part        part     The part.
 * @param DrawableId  liftedId The lifted drawable.
 * @return Boolean True when the part can be taken out.
 */
private fun holdsTheDrawableAlone(puppet: PuppetModel, part: Part, liftedId: DrawableId): Boolean =
	part.children == listOf<OrgChild>(OrgChild.Drawable(liftedId)) &&
		part.groupMode is PartGroupMode.PassThrough &&
		part.isVisible &&
		part.isSelectable &&
		!part.isSketch &&
		part.channelGrids.isEmpty &&
		part.blendShapes.isEmpty() &&
		part.id != puppet.rootPartId &&
		puppet.parts.none { other -> part.id in other.composite.maskedByParts }

/**
 * The puppet without a part that held the lifted drawable alone: the drawable stands in the part's slot, and the
 * deformers filed under the part are filed under the part that held it, as they are when a part is ungrouped.
 *
 * @param PuppetModel puppet   The puppet.
 * @param Part        part     The part to take out.
 * @param DrawableId  liftedId The lifted drawable.
 * @return PuppetModel The puppet without the part.
 */
private fun withPartTakenOut(puppet: PuppetModel, part: Part, liftedId: DrawableId): PuppetModel {
	val slot = OrgChild.Part(part.id)
	val holderId = childListHoldingPart(puppet, part.id)

	/**
	 * A child list with the part's slot given to the lifted drawable.
	 *
	 * @param List<OrgChild> children The child list.
	 * @return List<OrgChild> The list, the same instance when it does not hold the part.
	 */
	fun reslotted(children: List<OrgChild>): List<OrgChild> = if (slot in children) children.map { child -> if (child == slot) OrgChild.Drawable(liftedId) else child } else children

	return puppet.copy(
		parts = puppet.parts.filterNot { other -> other.id == part.id }.map { other -> reslotted(other.children).let { children -> if (children === other.children) other else other.copy(children = children) } },
		rootChildren = reslotted(puppet.rootChildren),
		deformers = puppet.deformers.map { deformer -> if (deformer.partId == part.id) deformer.filedUnder(holderId) else deformer },
	)
}

/**
 * This deformer filed under another part.
 *
 * @param PartId? partId The part, or null for no part.
 * @return Deformer The deformer, filed there.
 */
internal fun Deformer.filedUnder(partId: PartId?): Deformer =
	when (this) {
		is Deformer.Warp -> copy(partId = partId)
		is Deformer.Rotation -> copy(partId = partId)
	}

/**
 * The child list a part stands in.
 *
 * @param PuppetModel puppet The puppet.
 * @param PartId      partId The part.
 * @return PartId? The owning part, or null for the root's list or a part no list holds.
 */
private fun childListHoldingPart(puppet: PuppetModel, partId: PartId): PartId? = puppet.parts.firstOrNull { part -> OrgChild.Part(partId) in part.children }?.id

/**
 * The values of the listed vertices, in list order.
 *
 * @param FloatArray values   Per vertex, interleaved x then y.
 * @param List<Int>  vertices The vertices to take.
 * @return FloatArray Their values, interleaved x then y.
 */
private fun gathered(values: FloatArray, vertices: List<Int>): FloatArray =
	FloatArray(vertices.size * 2) { componentIndex -> values[vertices[componentIndex / 2] * 2 + componentIndex % 2] }