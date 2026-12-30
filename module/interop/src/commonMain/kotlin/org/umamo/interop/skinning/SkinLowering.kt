package org.umamo.interop.skinning

import org.umamo.interop.DrawableField
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.GlueField
import org.umamo.interop.drawableFields
import org.umamo.interop.firstFreeGlueId
import org.umamo.interop.glueFields
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode
import org.umamo.runtime.model.deriveRenderRoot
import org.umamo.runtime.model.looseEdgesOf

/*
 * The lowering: a skinned drawable written back as what the Skinning command leaves in a file (CMO3 §3 Skinning
 * Chains), the reverse of the lift.  It gives a puppet with no skins, so an export that knows only meshes, glue,
 * and parts writes it as it writes any other.
 *
 * Each deformer a skin is weighted to gets a segment mesh of the vertices it holds, each pair of segments that share
 * vertices a glue whose weights are the two deformers' shares of each, and the drawable itself stays as the hidden
 * mesh the segments were cut from.  The segments stand in their part in the order the one mesh drew their triangles,
 * so what lapped over what still does.
 *
 * A file's own chain is written back onto what the file holds.  The cut is made twice by one rule, from the
 * session's drawable and from the drawable as the lift made it, and only what differs between the two is put onto
 * the file's objects.  So a chain the session did not touch comes out as the file has it, values the lift does not
 * keep included, and a changed one changes only where the session changed it.
 */

/** CMO3 §3 Skinning Chains, "The part": what follows the cut mesh's id in the id of the part holding its segments. */
internal const val SKINNING_PART_ID_SUFFIX = "_Skinning"

/** CMO3 §3 Skinning Chains, "The part": what follows the cut mesh's name in that part's name, from an English editor. */
private const val SKINNING_PART_NAME_SUFFIX = "(Skinning)"

/**
 * The file a puppet's skins were lifted from, for the lowering to write them back onto.
 *
 * It is worked out from the file whenever it is wanted and saved nowhere.
 *
 * @property PuppetModel       stored The file's puppet as it stores it, with its segments and glue.
 * @property PuppetModel       lifted The same puppet with its chains lifted, as an import handed it to a session.
 * @property List<LiftedChain> chains The record of each lifted chain.
 */
class StoredChains(val stored: PuppetModel, val lifted: PuppetModel, val chains: List<LiftedChain>) {
	/**
	 * These chains with each segment's vertices on the canvas where the merged mesh has them.
	 *
	 * A bake rounds each copy of a shared vertex in its own deformer's space, so two copies rest a fraction of a
	 * pixel apart on the canvas (MOC3 §5.6), where a CMO3's chain is found by copies that rest at one place (CMO3 §3
	 * Skinning Chains).  A bake's chains written to a CMO3 therefore take the one place the merge gave each vertex.
	 * Only a segment's canvas mesh moves.  Its base is in its deformer's space and stays, and a segment under no
	 * deformer is the one the merge took each of its vertices' places from.
	 *
	 * @return StoredChains The chains, the file's segments resting on the merged mesh.
	 */
	fun withSegmentsOnTheMergedMesh(): StoredChains {
		val liftedById = lifted.drawables.associateBy { drawable -> drawable.id }
		val canvasBySegment = HashMap<DrawableId, FloatArray>()

		for (chain in chains) {
			val merged = liftedById[chain.drawableId]?.mesh?.positions ?: continue

			chain.segmentIds.forEachIndexed { segmentIndex, segmentId ->
				val vertices = chain.segmentVertices[segmentIndex]

				canvasBySegment[segmentId] = FloatArray(vertices.size * 2) { componentIndex -> merged[vertices[componentIndex / 2] * 2 + componentIndex % 2] }
			}
		}

		val moved =
			stored.drawables.map { drawable ->
				val mesh = drawable.mesh
				val canvas = canvasBySegment[drawable.id]

				if (mesh == null || canvas == null || canvas.size != mesh.positions.size || canvas.contentEquals(mesh.positions)) {
					return@map drawable
				}

				drawable.copy(mesh = mesh.withPositions(canvas, mesh.localPositions, mesh.defaultPositions))
			}

		return StoredChains(stored.copy(drawables = moved), lifted, chains)
	}
}

/**
 * The record of one lowered skin: what the skinned drawable was written as.
 *
 * @property DrawableId       drawableId      The skinned drawable, as the puppet given to the lowering names it.
 * @property DrawableId?      originalId      The hidden mesh the segments were cut from, or null when the chain has none.
 * @property List<DrawableId> segmentIds      The segments, root first: the parent's and then one per deformer in the
 *                                            skin's order, any whose bone is above another's before it.
 * @property List<IntArray>   segmentVertices Per segment: the skinned mesh's vertex that each of its vertices is.
 * @property PartId?          partId          The part the segments stand in, or null when they stand at the root.
 * @property Int              vertexCount     The skinned mesh's vertex count.
 * @property Boolean          isInPieces      Whether some of the segments are joined to the others by no glue, as the islands of
 *                                            a mesh can be.
 */
class LoweredChain(
	val drawableId: DrawableId,
	val originalId: DrawableId?,
	val segmentIds: List<DrawableId>,
	val segmentVertices: List<IntArray>,
	val partId: PartId?,
	val vertexCount: Int,
	val isInPieces: Boolean,
) {
	/**
	 * Whether the segments' part is named after the hidden mesh they were cut from, by which a CMO3 is read back with
	 * its pieces together (CMO3 §3 Skinning Chains, "Pieces no glue joins").
	 */
	val isNamedByPart: Boolean get() = originalId != null && partId?.raw == originalId.raw + SKINNING_PART_ID_SUFFIX
}

/**
 * What lowering a puppet's skins gave.
 *
 * @property PuppetModel                 puppet                  The puppet with no skins; the puppet as given when it had none.
 * @property List<LoweredChain>          chains                  The record of each lowered skin.
 * @property List<DrawableId>            limitedDrawableIds      The skinned drawables whose weights had no exact form in a Cubism
 *                                                               file and were written as near as they could be, for an export to report.
 * @property List<DrawableId>            weakenedGlueDrawableIds The skinned drawables a glue welds to another mesh at a vertex
 *                                                               two deformers carry between them.  A file holds that vertex twice and the glue was written onto one copy, so
 *                                                               it pulls the vertex less than the puppet's own does, for an export to report.
 * @property List<DrawableId>            cutEdgeDrawableIds      Skinned drawables with a loose edge dropped because no segment holds both endpoints and there is no hidden mesh.
 * @property StoredChains?               stored                  The file the skins were written back onto, or null when there was none.  It is the
 *                                                               file as given but for the ids in the two maps: an object of a chain whose id the puppet holds for something
 *                                                               else was given another before anything was written onto it.
 * @property Map<DrawableId, DrawableId> renamedDrawableIds      Each of the file's segments so renamed: its id in the
 *                                                               file, and the one it is written under.
 * @property Map<PartId, PartId>         renamedPartIds          Each of the file's parts so renamed, likewise.
 */
class LoweredSkins(
	val puppet: PuppetModel,
	val chains: List<LoweredChain>,
	val limitedDrawableIds: List<DrawableId>,
	val stored: StoredChains? = null,
	val renamedDrawableIds: Map<DrawableId, DrawableId> = emptyMap(),
	val renamedPartIds: Map<PartId, PartId> = emptyMap(),
	val weakenedGlueDrawableIds: List<DrawableId> = emptyList(),
	val cutEdgeDrawableIds: List<DrawableId> = emptyList(),
) {
	/**
	 * Builds export notices for skins that the target format cannot represent exactly.
	 *
	 * @param PuppetModel session         The puppet the skins were lowered from, for drawable names.
	 * @param Boolean     partJoinsPieces Whether the format groups unglued pieces under a part named after their hidden mesh (true for CMO3).
	 * @param Boolean     holdsLooseEdges Whether the format supports loose edges (true for CMO3).
	 * @return List<ExportNotice> The findings; empty when every skin was written exactly.
	 */
	fun notices(session: PuppetModel, partJoinsPieces: Boolean, holdsLooseEdges: Boolean): List<ExportNotice> {
		val nameById = session.drawables.associate { drawable -> drawable.id to drawable.name }

		/**
		 * One finding over some of the drawables.
		 *
		 * @param List<DrawableId> ids      The drawables.
		 * @param Function         reasonOf The reason, given their names.
		 * @return ExportNotice? The finding, or null when there is no drawable to name.
		 */
		fun finding(ids: List<DrawableId>, reasonOf: (List<String>) -> ExportNoticeReason): ExportNotice? =
			ids.takeIf { named -> named.isNotEmpty() }?.let { named -> ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, reasonOf(named.map { id -> nameById[id] ?: id.raw })) }

		val inPieces = chains.filter { chain -> chain.isInPieces && !(partJoinsPieces && chain.isNamedByPart) }.map { chain -> chain.drawableId }

		return listOfNotNull(
			finding(limitedDrawableIds, ExportNoticeReason::SkinWeightsReduced),
			finding(weakenedGlueDrawableIds, ExportNoticeReason::SkinGlueWeakened),
			finding(inPieces, ExportNoticeReason::SkinReopensInPieces),
			finding(if (holdsLooseEdges) cutEdgeDrawableIds else emptyList(), ExportNoticeReason::SkinEdgesDropped),
		)
	}
}

/**
 * One chain as its file holds it.
 *
 * @property LiftedChain    record   The lift's record.
 * @property Drawable       lifted   The drawable the lift made of the chain.
 * @property List<Drawable> segments The file's segments, root first.
 * @property Drawable?      original The hidden original the lifted drawable is, or null when it is its root segment.
 * @property Part?          part     The part the lift took out, as the file has it.
 * @property List<Glue>     glues    The file's glue between the segments.
 */
private class StoredChain(
	val record: LiftedChain,
	val lifted: Drawable,
	val segments: List<Drawable>,
	val original: Drawable?,
	val part: Part?,
	val glues: List<Glue>,
)

/**
 * A cut written out by the lowering's rule alone, before anything of a file is put back.
 *
 * @property Drawable?      original        The hidden mesh, or null when the chain has none.
 * @property List<Drawable> segments        One segment per share.
 * @property List<IntArray> segmentVertices Per segment: the skinned mesh's vertex of each of its vertices.
 * @property List<Glue>     glues           One glue per pair of segments that share vertices.
 * @property List<Int>      frontToBack     Each segment's place in [segments], in the order they stand in their part: the one
 *                                          drawn over the others first.
 */
private class GeneratedChain(val original: Drawable?, val segments: List<Drawable>, val segmentVertices: List<IntArray>, val glues: List<Glue>, val frontToBack: List<Int>) {
	/** The segments in the order they draw, each over the ones before it. */
	val segmentsBackToFront: List<Drawable> get() = frontToBack.asReversed().map { segmentIndex -> segments[segmentIndex] }
}

/**
 * One skinned drawable's lowered objects, before they are put into the puppet's lists.
 *
 * @property Drawable        drawable      The skinned drawable.
 * @property StoredChain?    storedChain   The chain as its file holds it, or null for a skin no file holds.
 * @property GeneratedChain  objects       The lowered objects.
 * @property Part?           part          The part made or put back to hold the segments, its child list still to be set, or null when
 *                                         the segments stand in a part the puppet already has.
 * @property Set<DrawableId> sessionMasked The lowered drawables whose mask list still names skinned drawables.
 * @property Boolean         drawsAsStored Whether the segments draw over each other in the order they did as lifted, so
 *                                         the file's own order of them stands; false for a skin no file holds.
 */
private class PlannedChain(
	val drawable: Drawable,
	val storedChain: StoredChain?,
	val objects: GeneratedChain,
	val part: Part?,
	val sessionMasked: Set<DrawableId>,
	val drawsAsStored: Boolean = false,
) {
	/** Whether the chain has the segments its file holds, in the file's order, so what names them there still does. */
	val isAsStored: Boolean get() = storedChain != null && objects.segments.map { segment -> segment.id } == storedChain.record.segmentIds

	/** Whether each segment also holds its file's vertices in the file's order, so what names a vertex there still does. */
	val holdsStoredVertices: Boolean
		get() = isAsStored && objects.segmentVertices.indices.all { segmentIndex -> objects.segmentVertices[segmentIndex].contentEquals(checkNotNull(storedChain).record.segmentVertices[segmentIndex]) }
}

/**
 * The child list something stands in.
 *
 * @property PartId? partId The list's part, or null for the root's list.
 */
private data class ListOwner(val partId: PartId?)

/**
 * Lowers every skinned drawable of a puppet to segments and glue.
 *
 * A skin no file holds is written as the Skinning command writes one: the drawable hidden, a part named after it
 * directly behind, and in the part one segment per deformer the skin is weighted to.  A skin lifted from [stored] is
 * written back onto its file's own objects, which first give up any id the puppet has since given to something
 * else.  A drawable whose skin holds no vertex is left as a plain mesh.
 *
 * @param PuppetModel   puppet The puppet.
 * @param StoredChains? stored The file the puppet's skins were lifted from, or null when no file holds them.
 * @param PuppetModel?  target The puppet of the file the lowered one is written over, when that is not [stored]'s:
 *                             a new object takes no id that file holds.
 * @return LoweredSkins The puppet with no skins, and the record of each lowered one.
 */
fun lowerSkins(puppet: PuppetModel, stored: StoredChains? = null, target: PuppetModel? = null): LoweredSkins = lowerSkinsOnto(puppet, stored?.let { given -> withTakenIdsRenamed(puppet, given) }, target)

/**
 * Lowers a puppet's skins onto a file's chains whose ids the puppet holds for nothing else.
 *
 * @param PuppetModel          puppet  The puppet.
 * @param RenamedStoredChains? renamed The file the puppet's skins were lifted from, its taken ids renamed, or null.
 * @param PuppetModel?         target  The puppet of the file the lowered one is written over, when that is another.
 * @return LoweredSkins The puppet with no skins, and the record of each lowered one.
 */
private fun lowerSkinsOnto(puppet: PuppetModel, renamed: RenamedStoredChains?, target: PuppetModel?): LoweredSkins {
	val stored = renamed?.chains

	if (puppet.drawables.none { drawable -> drawable.skin != null }) {
		return LoweredSkins(puppet, emptyList(), emptyList(), stored, renamed?.drawableIds.orEmpty(), renamed?.partIds.orEmpty())
	}

	val ids = FreeIds(puppet, stored, target)
	val planned = ArrayList<PlannedChain>()
	val limited = ArrayList<DrawableId>()
	val cutEdges = ArrayList<DrawableId>()

	for (drawable in puppet.drawables) {
		val cut = skinCutOf(puppet, drawable) ?: continue
		val storedChain = stored?.let { held -> storedChainOf(held, drawable.id) }
		val names = ChainNames(drawable, storedChain, ids)
		val generated = generatedChain(drawable, cut, names)
		val expected = storedChain?.let { chain -> skinCutOf(stored.lifted, chain.lifted)?.let { liftedCut -> generatedChain(chain.lifted, liftedCut, names) } }

		if (cut.isLimited) {
			limited.add(drawable.id)
		}

		if (!names.makesOriginal && NO_EDGE_OWNER in cut.edgeOwner) {
			cutEdges.add(drawable.id)
		}

		planned.add(
			if (storedChain == null || expected == null) {
				PlannedChain(drawable, null, generated, names.madePart(), (listOfNotNull(generated.original) + generated.segments).mapTo(HashSet()) { lowered -> lowered.id })
			} else {
				plannedOntoStored(drawable, storedChain, expected, generated, names.madePart())
			},
		)
	}

	val weakenedGlue = LinkedHashSet<DrawableId>()
	val loweredPuppet = puppetWith(puppet, stored, planned, weakenedGlue)
	val partOfDrawable = HashMap<DrawableId, PartId>()

	for ((id, _, children) in loweredPuppet.parts) {
		for (child in children) {
			if (child is OrgChild.Drawable) {
				partOfDrawable[child.id] = id
			}
		}
	}

	return LoweredSkins(
		puppet = loweredPuppet,
		chains =
			planned.map { chain ->
				LoweredChain(
					drawableId = chain.drawable.id,
					originalId = chain.objects.original?.id,
					segmentIds = chain.objects.segments.map { segment -> segment.id },
					segmentVertices = chain.objects.segmentVertices,
					partId = chain.objects.segments.firstOrNull()?.let { segment -> partOfDrawable[segment.id] },
					vertexCount = checkNotNull(chain.drawable.mesh).vertexCount,
					// The cut leaves a segment unjoined only where its every vertex is in another too, so each piece has glue.
					isInPieces = gluedGroups(chain.objects.glues) { glue -> glue.meshA to glue.meshB }.size > 1,
				)
			},
		limitedDrawableIds = limited,
		stored = stored,
		renamedDrawableIds = renamed?.drawableIds.orEmpty(),
		renamedPartIds = renamed?.partIds.orEmpty(),
		weakenedGlueDrawableIds = weakenedGlue.toList(),
		cutEdgeDrawableIds = cutEdges,
	)
}

/**
 * The ids a lowering can still give out: none the puppet holds, and none a file at hand holds.  A file's chain is
 * written back onto its own objects, and an export finds the object to write by its id, so a new object under the
 * id of something the session deleted would be written onto what the file still holds of it.  Nor any id a
 * drawable samples its art through: a merged chain named after its part is keyed by a segment only its file holds,
 * and a new segment under that id would be taken for the drawable the art belongs to.
 *
 * @param PuppetModel   puppet The puppet being lowered.
 * @param StoredChains? stored The file its skins were lifted from, if any.
 * @param PuppetModel?  target The puppet of the file the lowered one is written over, when that is another.
 */
private class FreeIds(puppet: PuppetModel, stored: StoredChains?, target: PuppetModel?) {
	private val heldDrawableIds = puppet.drawables.mapTo(HashSet()) { drawable -> drawable.id }
	private val heldPartIds = puppet.parts.mapTo(HashSet()) { part -> part.id }
	private val heldGlueIds = puppet.glues.mapNotNullTo(HashSet()) { glue -> glue.id }

	init {
		puppet.drawables.mapNotNullTo(heldDrawableIds) { drawable -> drawable.textureSourceId }

		for ((_, parts, _, drawables) in listOfNotNull(stored?.stored, target)) {
			drawables.mapTo(heldDrawableIds) { drawable -> drawable.id }
			parts.mapTo(heldPartIds) { part -> part.id }
		}

		stored?.stored?.glues?.mapNotNullTo(heldGlueIds) { glue -> glue.id }
	}

	/**
	 * A drawable id nothing holds, made as the editor makes a segment's: the given id with its trailing number counted
	 * up to the next free one (CMO3 §3 Skinning Chains, "The segments").
	 *
	 * @param DrawableId base The skinned drawable's id.
	 * @return DrawableId The id, now held.
	 */
	fun drawableIdAfter(base: DrawableId): DrawableId = DrawableId(nextNumberedId(base.raw) { candidate -> DrawableId(candidate) in heldDrawableIds }).also(heldDrawableIds::add)

	/**
	 * A part id nothing holds: the wanted one, or it with a number from 2 after it.
	 *
	 * @param String wanted The id wanted.
	 * @return PartId The id, now held.
	 */
	fun partId(wanted: String): PartId {
		val free = if (PartId(wanted) in heldPartIds) nextNumberedId(wanted) { candidate -> PartId(candidate) in heldPartIds } else wanted

		return PartId(free).also(heldPartIds::add)
	}

	/**
	 * A glue id nothing holds: the wanted one, or it with the editor's counter after it.
	 *
	 * @param String wanted The id wanted.
	 * @return String The id, now held.
	 */
	fun glueId(wanted: String): String = firstFreeGlueId(wanted) { candidate -> candidate in heldGlueIds }.also(heldGlueIds::add)
}

/**
 * An id with its trailing number counted up to the next one nothing holds, the number's width kept: `ArtMesh111`
 * gives `ArtMesh112`, and `D_HAIR_BACK_00` gives `D_HAIR_BACK_01`.  An id with no number counts from 2.
 *
 * @param String   base    The id to count up from.
 * @param Function isTaken Whether something already holds an id.
 * @return String The free id.
 */
internal fun nextNumberedId(base: String, isTaken: (String) -> Boolean): String {
	val digits = base.takeLastWhile { character -> character.isDigit() }
	val startNumber = digits.toLongOrNull()
	val stem = if (startNumber == null) base else base.dropLast(digits.length)
	val width = if (startNumber == null) 0 else digits.length
	var number = (startNumber ?: 1L) + 1

	while (true) {
		val candidate = stem + number.toString().padStart(width, '0')

		if (!isTaken(candidate)) {
			return candidate
		}

		number++
	}
}

/**
 * The chain a skinned drawable was lifted from, as its file holds it.
 *
 * @param StoredChains stored     The file.
 * @param DrawableId   drawableId The skinned drawable.
 * @return StoredChain? The chain, or null when the file holds none for the drawable, or no longer all of it.
 */
private fun storedChainOf(stored: StoredChains, drawableId: DrawableId): StoredChain? {
	val record = stored.chains.firstOrNull { chain -> chain.drawableId == drawableId } ?: return null
	val lifted = stored.lifted.drawables.firstOrNull { drawable -> drawable.id == drawableId } ?: return null
	val storedById = stored.stored.drawables.associateBy { drawable -> drawable.id }
	val segments = record.segmentIds.map { segmentId -> storedById[segmentId] ?: return null }
	val segmentIds = record.segmentIds.toSet()

	return StoredChain(
		record = record,
		lifted = lifted,
		segments = segments,
		original = record.originalId?.let { originalId -> storedById[originalId] ?: return null },
		part = record.removedPartId?.let { partId -> stored.stored.partById[partId] },
		glues = stored.stored.glues.filter { glue -> glue.meshA in segmentIds && glue.meshB in segmentIds },
	)
}

/**
 * What a chain's objects are called and how their vertices are ordered: the file's own where the file holds the
 * object, and the editor's rule otherwise.  One instance names the cut of the session's drawable and the cut of the
 * drawable as lifted, so the two can be set side by side.
 *
 * @property Drawable     drawable    The skinned drawable.
 * @property StoredChain? storedChain The chain as its file holds it, or null.
 * @property FreeIds      ids         The ids still free.
 */
private class ChainNames(private val drawable: Drawable, private val storedChain: StoredChain?, private val ids: FreeIds) {
	private val storedIndexByDeformer: Map<DeformerId?, Int> =
		storedChain?.segments.orEmpty().withIndex().associate { (segmentIndex, segment) -> segment.parentDeformerId to segmentIndex }
	private val segmentIdByDeformer = HashMap<DeformerId?, DrawableId>()

	/** The file's segment a chain with no hidden mesh is named after, or null for a chain that has one or that no file holds. */
	private val namingSegmentId: DrawableId? = storedChain?.takeIf { chain -> chain.original == null }?.segments?.firstOrNull { segment -> segment.parentDeformerId != null }?.id
	private val glueIdBySegments = HashMap<Pair<DrawableId, DrawableId>, String?>()
	private var part: Part? = null
	private var isPartSettled = false

	/** Whether the chain is written with the hidden mesh its segments were cut from: always, but for a file's chain that has none. */
	val makesOriginal: Boolean get() = storedChain == null || storedChain.original != null

	/**
	 * The file's segment under a share's deformer.
	 *
	 * @param CutShare share The share.
	 * @return IndexedValue<Drawable>? The segment and its place in the chain, or null when the file holds none.
	 */
	private fun storedSegmentOf(share: CutShare): IndexedValue<Drawable>? = storedIndexByDeformer[share.deformerId]?.let { segmentIndex -> IndexedValue(segmentIndex, checkNotNull(storedChain).segments[segmentIndex]) }

	/**
	 * A share's segment's id.
	 *
	 * @param CutShare share The share.
	 * @return DrawableId The file's segment's id, or a new one counted up from the skinned drawable's.
	 */
	fun segmentIdOf(share: CutShare): DrawableId = segmentIdByDeformer.getOrPut(share.deformerId) { storedSegmentOf(share)?.value?.id ?: ids.drawableIdAfter(drawable.id) }

	/**
	 * A share's segment's name.
	 *
	 * @param Drawable written    The skinned drawable the cut is of: the session's, or the one the lift made.
	 * @param CutShare share      The share.
	 * @param Int      shareIndex The share's place in its cut.
	 * @return String The file's segment's name, or the written drawable's name with the place in brackets.
	 */
	fun segmentNameOf(written: Drawable, share: CutShare, shareIndex: Int): String {
		val storedSegment = storedSegmentOf(share)?.value ?: return "${written.name}[$shareIndex]"

		// A chain with no hidden mesh is shown under the name of its first segment a deformer holds, so that segment
		// carries the drawable's name, in the form the lift reads back: as it is where the drawable kept the
		// segment's id, and with the segment's mark where it took its part's.
		if (storedSegment.id == namingSegmentId) {
			return if (checkNotNull(storedChain).record.drawableId == storedSegment.id) written.name else written.name + FIRST_SEGMENT_MARK
		}

		return storedSegment.name
	}

	/**
	 * The order a share's segment holds its vertices in: the file's segment's order while it holds the same vertices,
	 * and ascending otherwise.
	 *
	 * @param CutShare share The share.
	 * @return IntArray The skinned mesh's vertex of each of the segment's vertices.
	 */
	fun vertexOrderOf(share: CutShare): IntArray {
		val storedOrder = storedSegmentOf(share)?.let { (segmentIndex, _) -> checkNotNull(storedChain).record.segmentVertices[segmentIndex] }

		return if (storedOrder != null && storedOrder.size == share.vertices.size && storedOrder.sorted() == share.vertices.asList()) storedOrder else share.vertices
	}

	/**
	 * The id of the glue between two segments.
	 *
	 * @param DrawableId meshA  The glue's mesh A.
	 * @param DrawableId meshB  Its mesh B.
	 * @param Int        indexA Mesh A's share's place in its cut.
	 * @param Int        indexB Mesh B's.
	 * @return String? The file's glue's id, or `Glue_<A's place>_<B's place>_` with the editor's counter (CMO3 §3
	 *                 Skinning Chains, "The glue").
	 */
	fun glueIdOf(meshA: DrawableId, meshB: DrawableId, indexA: Int, indexB: Int): String? =
		glueIdBySegments.getOrPut(meshA to meshB) {
			val storedGlue = storedGlueOf(meshA, meshB)

			if (storedGlue != null) storedGlue.id else ids.glueId("Glue_${indexA}_${indexB}_")
		}

	/**
	 * The file's glue between two segments.
	 *
	 * @param DrawableId meshA The glue's mesh A.
	 * @param DrawableId meshB Its mesh B.
	 * @return Glue? The glue, or null when the file holds none that way round.
	 */
	fun storedGlueOf(meshA: DrawableId, meshB: DrawableId): Glue? = storedChain?.glues?.firstOrNull { glue -> glue.meshA == meshA && glue.meshB == meshB }

	/**
	 * The order a glue lists its pairs in: the file's glue's order while it joins the same vertices, and ascending
	 * otherwise.
	 *
	 * @param DrawableId meshA  The glue's mesh A.
	 * @param DrawableId meshB  Its mesh B.
	 * @param IntArray   orderA The skinned mesh's vertex of each of mesh A's vertices.
	 * @param List<Int>  shared The skinned mesh's vertices the two segments share, ascending.
	 * @return List<Int> The shared vertices in pair order.
	 */
	fun pairOrderOf(meshA: DrawableId, meshB: DrawableId, orderA: IntArray, shared: List<Int>): List<Int> {
		val storedGlue = storedGlueOf(meshA, meshB) ?: return shared
		val storedOrder = storedGlue.pairs.map { pair -> orderA.getOrElse(pair.indexA) { -1 } }

		return if (storedOrder.size == shared.size && storedOrder.sorted() == shared) storedOrder else shared
	}

	/**
	 * The part to hold the segments: the one the lift took out, put back as the file has it; a new one for a skin no
	 * file holds, named after the drawable as the editor names one; or none, where a file's segments stand in a part
	 * the puppet still has.
	 *
	 * @return Part? The part, its child list still to be set, or null.
	 */
	fun madePart(): Part? {
		if (isPartSettled) {
			return part
		}

		isPartSettled = true
		val storedPart = storedChain?.part

		part =
			when {
				storedChain == null -> Part(ids.partId(drawable.id.raw + SKINNING_PART_ID_SUFFIX), drawable.name + SKINNING_PART_NAME_SUFFIX, emptyList())
				storedPart != null -> storedPart
				storedChain.record.removedPartId != null -> Part(ids.partId(drawable.id.raw + SKINNING_PART_ID_SUFFIX), drawable.name + SKINNING_PART_NAME_SUFFIX, emptyList())
				else -> null
			}

		return part
	}
}

/**
 * Writes a cut out as meshes and glue by the lowering's rule alone.
 *
 * @param Drawable   drawable The skinned drawable.
 * @param SkinCut    cut      Its cut.
 * @param ChainNames names    What the chain's objects are called.
 * @return GeneratedChain The hidden mesh, the segments, and the glue.
 */
private fun generatedChain(drawable: Drawable, cut: SkinCut, names: ChainNames): GeneratedChain {
	val mesh = checkNotNull(drawable.mesh)
	val vertexCount = mesh.vertexCount
	val orders = cut.shares.map(names::vertexOrderOf)
	val segmentIds = cut.shares.map(names::segmentIdOf)
	// Per share: where each mesh vertex stands in the share's segment, and in the share's own ascending list.
	val placeInSegment = orders.map { order -> IntArray(vertexCount) { -1 }.also { places -> order.forEachIndexed { place, vertexIndex -> places[vertexIndex] = place } } }
	val placeInShare = cut.shares.map { share -> IntArray(vertexCount) { -1 }.also { places -> share.vertices.forEachIndexed { place, vertexIndex -> places[vertexIndex] = place } } }
	val segments =
		cut.shares.mapIndexed { shareIndex, share ->
			val order = orders[shareIndex]
			val held = IntArray(order.size) { place -> placeInShare[shareIndex][order[place]] }
			val indices = ArrayList<Int>()

			for (triangleIndex in cut.triangleOwner.indices) {
				if (cut.triangleOwner[triangleIndex] != shareIndex) {
					continue
				}

				for (corner in 0 until 3) {
					indices.add(placeInSegment[shareIndex][mesh.indices[triangleIndex * 3 + corner]])
				}
			}

			val edges =
				cut.edgeOwner.indices.filter { edgeIndex -> cut.edgeOwner[edgeIndex] == shareIndex }.flatMap { edgeIndex ->
					listOf(placeInSegment[shareIndex][mesh.looseEdges[edgeIndex * 2]], placeInSegment[shareIndex][mesh.looseEdges[edgeIndex * 2 + 1]])
				}

			val canvas = pairsAt(mesh.positions, order)
			val base = pairsAt(share.restPositions, held)

			// With no hidden mesh and no deformer, a copy the parent holds at no weight has no base a file keeps: the
			// drawable's own there is a stand-in a loader moves to where the skin draws it (SkinRest).  It is written
			// where the mesh has the vertex on the canvas, so that move is no change to write.
			if (share.isParent && share.deformerId == null && !names.makesOriginal) {
				for (place in order.indices) {
					if (share.weights[held[place]] == 0f) {
						canvas.copyInto(base, place * 2, place * 2, place * 2 + 2)
					}
				}
			}

			// Everything seen is the drawable's own, on every segment; what places a vertex is the share's.
			drawable.copy(
				id = segmentIds[shareIndex],
				name = names.segmentNameOf(drawable, share, shareIndex),
				parentDeformerId = share.deformerId,
				// A segment samples the art the drawable does, which a file binds to the drawable's own id.
				textureSourceId = drawable.textureSourceId ?: drawable.id,
				mesh = DrawableMesh(canvas, base, pairsAt(mesh.uvs, order), indices.toIntArray(), looseEdgesOf(edges.toIntArray(), indices.toIntArray(), order.size)),
				geometryGrid = share.offsetGrid?.pickedAt(held),
				blendShapes = share.blendShapes.pickedAt(held),
				skin = null,
			)
		}

	val sharedByPair = LinkedHashMap<Pair<Int, Int>, MutableList<Int>>()

	for (vertexIndex in 0 until vertexCount) {
		val holders = cut.shares.indices.filter { shareIndex -> placeInShare[shareIndex][vertexIndex] >= 0 }

		// The cut holds a vertex to two shares at most; a third would need a weld no glue makes.
		if (holders.size == 2) {
			sharedByPair.getOrPut(holders[0] to holders[1]) { ArrayList() }.add(vertexIndex)
		}
	}

	val glues =
		sharedByPair.entries.sortedWith(compareBy({ entry -> entry.key.first }, { entry -> entry.key.second })).map { (pair, shared) ->
			// CMO3 §3 Skinning Chains, "The glue": mesh A is the segment nearer the root, which the cut lists first.
			val (rootward, other) = pair
			val meshA = segmentIds[rootward]
			val meshB = segmentIds[other]

			Glue(
				meshA = meshA,
				meshB = meshB,
				// Both copies land on `wB · A + wA · B`, so a pair's A weight is what mesh B's deformer carries of the
				// vertex, and its B weight what mesh A's carries.
				pairs =
					names.pairOrderOf(meshA, meshB, orders[rootward], shared).map { vertexIndex ->
						GluePair(
							indexA = placeInSegment[rootward][vertexIndex],
							indexB = placeInSegment[other][vertexIndex],
							weightA = cut.shares[other].weights[placeInShare[other][vertexIndex]],
							weightB = cut.shares[rootward].weights[placeInShare[rootward][vertexIndex]],
						)
					},
				channelGrids = ChannelGrids.Empty,
				intensity = 1f,
				id = names.glueIdOf(meshA, meshB, rootward, other),
			)
		}

	// One mesh draws its triangles in order and a part its meshes from the last up, so a segment stands before every
	// segment whose triangles the mesh draws earlier.  One with no triangle draws nothing, and stays behind the
	// segment the cut lists before it.
	val lastTriangle = IntArray(cut.shares.size) { -1 }
	cut.triangleOwner.forEachIndexed { triangleIndex, shareIndex -> lastTriangle[shareIndex] = triangleIndex }

	for (shareIndex in cut.shares.indices) {
		if (lastTriangle[shareIndex] < 0) {
			lastTriangle[shareIndex] = if (shareIndex == 0) Int.MAX_VALUE else lastTriangle[shareIndex - 1]
		}
	}

	return GeneratedChain(
		original = if (names.makesOriginal) drawable.copy(isVisible = false, skin = null) else null,
		segments = segments,
		segmentVertices = orders,
		glues = glues,
		frontToBack = cut.shares.indices.sortedByDescending { shareIndex -> lastTriangle[shareIndex] },
	)
}

/**
 * A chain's lowered objects put onto the objects its file holds: each file object takes only the fields in which
 * the cut of the session's drawable differs from the cut of the drawable as lifted.
 *
 * @param Drawable       drawable    The skinned drawable.
 * @param StoredChain    storedChain The chain as its file holds it.
 * @param GeneratedChain expected    The cut of the drawable as lifted, written by the rule.
 * @param GeneratedChain actual      The cut of the session's drawable, written by the rule.
 * @param Part?          part        The part made or put back to hold the segments.
 * @return PlannedChain The chain, its file objects changed only where the session changed them.
 */
private fun plannedOntoStored(drawable: Drawable, storedChain: StoredChain, expected: GeneratedChain, actual: GeneratedChain, part: Part?): PlannedChain {
	val storedById = (storedChain.segments + listOfNotNull(storedChain.original)).associateBy { stored -> stored.id }
	val expectedById = (expected.segments + listOfNotNull(expected.original)).associateBy { lowered -> lowered.id }
	val sessionMasked = HashSet<DrawableId>()

	/**
	 * A lowered drawable put onto its file object.
	 *
	 * @param Drawable lowered The drawable as the rule wrote it for the session.
	 * @return Drawable The file's drawable with what the session changed, or the lowered one where the file has none.
	 */
	fun onto(lowered: Drawable): Drawable {
		val stored = storedById[lowered.id]
		val before = expectedById[lowered.id]

		if (stored == null || before == null) {
			sessionMasked.add(lowered.id)

			return lowered
		}

		if (before.maskedBy != lowered.maskedBy) {
			sessionMasked.add(lowered.id)
		}

		return stored.withChangesBetween(before, lowered)
	}

	val glues =
		actual.glues.map { glue ->
			val stored = storedChain.glues.firstOrNull { held -> held.meshA == glue.meshA && held.meshB == glue.meshB }
			val before = expected.glues.firstOrNull { held -> held.meshA == glue.meshA && held.meshB == glue.meshB }

			if (stored == null || before == null) glue else stored.taking(glueFields(before, glue), glue)
		}

	return PlannedChain(
		drawable = drawable,
		storedChain = storedChain,
		objects = GeneratedChain(actual.original?.let(::onto), actual.segments.map(::onto), actual.segmentVertices, glues, actual.frontToBack),
		part = part,
		sessionMasked = sessionMasked,
		drawsAsStored = expected.frontToBack.map { segmentIndex -> expected.segments[segmentIndex].id } == actual.frontToBack.map { segmentIndex -> actual.segments[segmentIndex].id },
	)
}

/**
 * This drawable with whatever differs between two others taken from the second: a file's drawable with what a
 * session changed, [before] being the drawable as the lowering writes it for the file as lifted and [from] as it
 * writes it for the session.
 *
 * What differs is judged as a model diff judges it, field by field, and the values a diff reports together as a
 * drawable's statics are judged one by one, so a changed opacity does not bring a draw order with it.  A mesh with
 * another vertex count is taken whole, with the keyforms and blend shapes that are per vertex.  The art a drawable
 * samples is always the second's, since a reload names the same art by another tile.
 *
 * @param Drawable before The drawable before the session's changes.
 * @param Drawable from   The drawable with them.
 * @return Drawable This drawable with the changes; this very drawable when there are none.
 */
private fun Drawable.withChangesBetween(before: Drawable, from: Drawable): Drawable {
	val fields = drawableFields(before, from)
	val ownMesh = mesh
	val fromMesh = from.mesh
	val takesTopology = DrawableField.MESH_TOPOLOGY in fields
	val takesWholeMesh = takesTopology && (ownMesh == null || fromMesh == null || ownMesh.vertexCount != fromMesh.vertexCount)
	val takesGeometry = takesWholeMesh || DrawableField.GEOMETRY in fields

	if (fields.isEmpty() && (from.atlasTileId == null || from.atlasTileId == atlasTileId) && from.texturePage == texturePage) {
		return this
	}

	return copy(
		name = if (DrawableField.NAME in fields) from.name else name,
		parentDeformerId = if (DrawableField.PARENT_DEFORMER in fields) from.parentDeformerId else parentDeformerId,
		blendMode = if (DrawableField.BLEND_MODE in fields) from.blendMode else blendMode,
		alphaBlendMode = if (DrawableField.ALPHA_BLEND_MODE in fields) from.alphaBlendMode else alphaBlendMode,
		maskedBy = if (DrawableField.MASKED_BY in fields) from.maskedBy else maskedBy,
		invertMask = if (DrawableField.INVERT_MASK in fields) from.invertMask else invertMask,
		culling = if (DrawableField.CULLING in fields) from.culling else culling,
		isVisible = if (DrawableField.VISIBLE in fields) from.isVisible else isVisible,
		isSelectable = if (DrawableField.SELECTABLE in fields) from.isSelectable else isSelectable,
		textureSourceId = if (DrawableField.TEXTURE_SOURCE in fields) from.textureSourceId else textureSourceId,
		atlasTileId = from.atlasTileId ?: atlasTileId,
		texturePage = from.texturePage,
		mesh =
			if (takesWholeMesh || ownMesh == null || fromMesh == null) {
				fromMesh
			} else {
				DrawableMesh(
					positions = if (takesTopology || DrawableField.MESH_POSITIONS in fields) fromMesh.positions else ownMesh.positions,
					localPositions = if (takesGeometry) fromMesh.localPositions else ownMesh.localPositions,
					uvs = if (takesTopology || DrawableField.MESH_UVS in fields) fromMesh.uvs else ownMesh.uvs,
					indices = if (takesTopology) fromMesh.indices else ownMesh.indices,
					looseEdges = if (takesTopology) fromMesh.looseEdges else ownMesh.looseEdges,
				)
			},
		geometryGrid = if (takesGeometry) from.geometryGrid else geometryGrid,
		channelGrids = if (DrawableField.CHANNELS in fields) from.channelGrids else channelGrids,
		drawOrder = if (before.drawOrder.toRawBits() != from.drawOrder.toRawBits()) from.drawOrder else drawOrder,
		opacity = if (before.opacity.toRawBits() != from.opacity.toRawBits()) from.opacity else opacity,
		multiplyColor = if (before.multiplyColor != from.multiplyColor) from.multiplyColor else multiplyColor,
		screenColor = if (before.screenColor != from.screenColor) from.screenColor else screenColor,
		blendShapes = if (takesWholeMesh || DrawableField.BLEND_SHAPES in fields) from.blendShapes else blendShapes,
		skin = if (DrawableField.SKIN in fields) from.skin else skin,
	)
}

/**
 * This glue with the given fields taken from another: a file's glue with what a session changed.
 *
 * @param Set<GlueField> fields The fields to take.
 * @param Glue           from   The glue to take them from.
 * @return Glue The glue.
 */
private fun Glue.taking(fields: Set<GlueField>, from: Glue): Glue =
	if (fields.isEmpty()) {
		this
	} else {
		copy(
			pairs = if (GlueField.PAIRS in fields) from.pairs else pairs,
			channelGrids = if (GlueField.CHANNELS in fields) from.channelGrids else channelGrids,
			intensity = if (GlueField.INTENSITY in fields) from.intensity else intensity,
			id = if (GlueField.ID in fields) from.id else id,
		)
	}

/**
 * The puppet with every planned chain in place of its skinned drawable: in the drawable list, in the part tree, in
 * the glue list, in every mask list that named the drawable, and in the render tree.
 *
 * @param PuppetModel            puppet       The puppet being lowered.
 * @param StoredChains?          stored       The file its skins were lifted from, if any.
 * @param List<PlannedChain>     planned      The chains.
 * @param MutableSet<DrawableId> weakenedGlue Takes each skinned drawable a glue was written onto less strongly than
 *                                            the puppet welds it.
 * @return PuppetModel The puppet with no skins.
 */
private fun puppetWith(puppet: PuppetModel, stored: StoredChains?, planned: List<PlannedChain>, weakenedGlue: MutableSet<DrawableId>): PuppetModel {
	val chainByDrawable = planned.associateBy { chain -> chain.drawable.id }
	val segmentIdsOf = planned.associate { chain -> chain.drawable.id to chain.objects.segments.map { segment -> segment.id } }
	// A file's own list of what masks something is put back only while every chain it names is as the file has it.
	val changedChains = planned.filterNot { chain -> chain.isAsStored }.mapTo(HashSet()) { chain -> chain.drawable.id }
	val chainDrawableIds = HashSet<DrawableId>()
	val chainPartIds = HashSet<PartId>()
	// The segments of a file's chain that draw in another order than the file has them in.
	val redrawnSegmentIds = HashSet<DrawableId>()

	for (chain in planned) {
		chain.objects.original?.let { original -> chainDrawableIds.add(original.id) }
		chain.objects.segments.mapTo(chainDrawableIds) { segment -> segment.id }
		chain.storedChain?.let { storedChain ->
			chainDrawableIds.addAll(storedChain.record.segmentIds)
			storedChain.record.originalId?.let(chainDrawableIds::add)
			storedChain.record.removedPartId?.let(chainPartIds::add)

			if (!chain.drawsAsStored) {
				redrawnSegmentIds.addAll(storedChain.record.segmentIds)
				chain.objects.segments.mapTo(redrawnSegmentIds) { segment -> segment.id }
			}
		}
		chain.part?.let { part -> chainPartIds.add(part.id) }
	}

	/**
	 * A mask list in the lowered puppet's terms: a skinned drawable's entry becomes one per segment.
	 *
	 * @param List<DrawableId> masks The list, naming skinned drawables.
	 * @return List<DrawableId> The list, the same instance when it names none.
	 */
	fun expanded(masks: List<DrawableId>): List<DrawableId> = if (masks.none { maskId -> maskId in segmentIdsOf }) masks else masks.flatMap { maskId -> segmentIdsOf[maskId] ?: listOf(maskId) }.distinct()

	/**
	 * A mask list of something outside the chains, lowered: the file's own list where the session left the list as the
	 * lift gave it and the chains it names are as the file has them, and the expanded list otherwise.
	 *
	 * @param List<DrawableId>  masks    The session's list.
	 * @param List<DrawableId>? asLifted The list as the lift gave it, or null when the file does not hold the owner.
	 * @param List<DrawableId>? asStored The file's list, or null likewise.
	 * @return List<DrawableId> The lowered list.
	 */
	fun loweredMasks(masks: List<DrawableId>, asLifted: List<DrawableId>?, asStored: List<DrawableId>?): List<DrawableId> =
		when {
			masks.none { maskId -> maskId in segmentIdsOf } -> masks
			asLifted != null && asStored != null && masks == asLifted && masks.none { maskId -> maskId in changedChains } -> asStored
			else -> expanded(masks)
		}

	val liftedDrawableById = stored?.lifted?.drawables?.associateBy { drawable -> drawable.id }.orEmpty()
	val storedDrawableById = stored?.stored?.drawables?.associateBy { drawable -> drawable.id }.orEmpty()
	val drawables = ArrayList<Drawable>(puppet.drawables.size)

	for (drawable in puppet.drawables) {
		val chain = chainByDrawable[drawable.id]

		if (chain != null) {
			// Every mesh of a chain is masked as its drawable is.  The file's own list stands on a mesh only while
			// the session left the drawable's list alone and every chain it names is as the file has it.
			val namesChangedChain = chain.drawable.maskedBy.any { maskId -> maskId in changedChains }

			// Back to front, as an import lists what it reads: the segments from the last in their part up, and the
			// hidden mesh, which stands before the part, last.
			for (piece in chain.objects.segmentsBackToFront + listOfNotNull(chain.objects.original)) {
				drawables.add(if (namesChangedChain || piece.id in chain.sessionMasked) piece.copy(maskedBy = expanded(chain.drawable.maskedBy)) else piece)
			}

			continue
		}

		val masks = loweredMasks(drawable.maskedBy, liftedDrawableById[drawable.id]?.maskedBy, storedDrawableById[drawable.id]?.maskedBy)
		val plain = if (drawable.skin == null) drawable else drawable.copy(skin = null)
		drawables.add(if (masks === plain.maskedBy) plain else plain.copy(maskedBy = masks))
	}

	val lists = LinkedHashMap<PartId?, List<OrgChild>>()
	lists[null] = puppet.rootChildren
	puppet.parts.forEach { part -> lists[part.id] = part.children }
	val madeParts = LinkedHashMap<PartId, Part>()

	for (chain in planned) {
		placeInLists(chain, stored, lists, madeParts)
	}

	val parts =
		(puppet.parts + madeParts.values).map { part ->
			val children = lists[part.id] ?: part.children
			val masks = loweredMasks(part.composite.maskedBy, stored?.lifted?.partById?.get(part.id)?.composite?.maskedBy, stored?.stored?.partById?.get(part.id)?.composite?.maskedBy)

			if (children === part.children && masks === part.composite.maskedBy) part else part.copy(children = children, composite = part.composite.copy(maskedBy = masks))
		}
	val storedByLifted = stored?.let(::storedGlueByLiftedGlue).orEmpty()
	val glues =
		keyedGlues(puppet.glues).flatMap { (key, glue) ->
			val named = planned.filter { chain -> chain.drawable.id == glue.meshA || chain.drawable.id == glue.meshB }
			val asLifted = storedByLifted[key]

			// A glue the session left as the lift gave it, on chains that are as their file has them, is the file's own.
			if (named.isNotEmpty() && asLifted != null && glueFields(asLifted.first, glue).isEmpty() && named.all { chain -> chain.holdsStoredVertices }) {
				listOf(asLifted.second)
			} else {
				loweredGlue(glue, planned, weakenedGlue)
			}
		} + planned.flatMap { chain -> chain.objects.glues }
	val refiled = refiledDeformers(puppet, stored, planned, parts)
	val model =
		puppet.copy(
			// Segments that draw in another order stand where the lowering listed them, back to front.
			drawables =
				if (stored == null) {
					drawables
				} else {
					restoredOrder(drawables, stored.stored.drawables.filterNot { drawable -> drawable.id in redrawnSegmentIds }, { drawable -> drawable.id }) { id -> ChainObject.Carried.takeIf { id in chainDrawableIds } }
				},
			parts = if (stored == null) parts else restoredOrder(parts, stored.stored.parts, { part -> part.id }) { id -> ChainObject.Carried.takeIf { id in chainPartIds } },
			deformers = if (refiled.isEmpty()) puppet.deformers else puppet.deformers.map { deformer -> refiled[deformer.id] ?: deformer },
			rootChildren = checkNotNull(lists[null]),
			glues = if (stored == null) glues else gluesInStoredOrder(glues, stored.stored.glues, chainDrawableIds),
		)

	return model.copy(renderRoot = loweredRenderRoot(puppet, stored, planned, model, ::expanded))
}

/**
 * Puts one chain's objects into the child lists in place of its skinned drawable.
 *
 * A chain whose drawable stands where the lift put it goes back where its file has it: the segments in their part,
 * the hidden mesh in the list that held it, each list in the file's order.  A chain no file holds, or one whose
 * drawable was moved, is placed as the Skinning command places one: the hidden mesh where the drawable stands and
 * the part of segments directly after it.
 *
 * @param PlannedChain                        chain     The chain.
 * @param StoredChains?                       stored    The file the puppet's skins were lifted from, if any.
 * @param MutableMap<PartId?, List<OrgChild>> lists     Every child list by its part, the root's under null; rewritten.
 * @param MutableMap<PartId, Part>            madeParts Takes the part made or put back for the chain.
 */
private fun placeInLists(chain: PlannedChain, stored: StoredChains?, lists: MutableMap<PartId?, List<OrgChild>>, madeParts: MutableMap<PartId, Part>) {
	val entry = OrgChild.Drawable(chain.drawable.id)
	val owner = ownerIn(lists, entry) ?: return
	val originalEntry = chain.objects.original?.let { original -> OrgChild.Drawable(original.id) }
	val segmentEntries = chain.objects.segmentsBackToFront.asReversed().map { segment -> OrgChild.Drawable(segment.id) }
	val part = chain.part
	val storedChain = chain.storedChain
	val storedLists = stored?.stored?.let(::listsOf)
	val liftedOwner = stored?.lifted?.let { lifted -> ownerIn(listsOf(lifted), entry) }

	if (part != null) {
		madeParts[part.id] = part
	}

	if (storedChain == null || storedLists == null || liftedOwner != owner) {
		lists[owner.partId] = lists.getValue(owner.partId).flatMap { child -> if (child == entry) listOfNotNull(originalEntry) + (if (part == null) segmentEntries else listOf(OrgChild.Part(part.id))) else listOf(child) }

		if (part != null) {
			lists[part.id] = segmentEntries
		}

		return
	}

	val chainEntries = HashSet<OrgChild>(segmentEntries)
	originalEntry?.let(chainEntries::add)
	storedChain.record.segmentIds.mapTo(chainEntries) { segmentId -> OrgChild.Drawable(segmentId) }
	storedChain.record.originalId?.let { originalId -> chainEntries.add(OrgChild.Drawable(originalId)) }
	part?.let { made -> chainEntries.add(OrgChild.Part(made.id)) }
	// The hidden mesh is carried along with its chain, which stands where its segments do.
	val carried = HashSet<OrgChild>()
	originalEntry?.let(carried::add)
	storedChain.record.originalId?.let { originalId -> carried.add(OrgChild.Drawable(originalId)) }
	// Segments that draw in another order than the file has them in keep the order the lowering stood them in.
	val redrawn = if (chain.drawsAsStored) emptySet() else storedChain.record.segmentIds.mapTo(HashSet<OrgChild>(segmentEntries)) { segmentId -> OrgChild.Drawable(segmentId) }
	val storedOriginalOwner = storedChain.record.originalId?.let { originalId -> ownerIn(storedLists, OrgChild.Drawable(originalId)) }

	/**
	 * A list put in its file's order.
	 *
	 * @param PartId?        partId   The list's part.
	 * @param List<OrgChild> children The list as the session orders it, the chain's entries in.
	 * @return List<OrgChild> The list in the file's order.
	 */
	fun inStoredOrder(partId: PartId?, children: List<OrgChild>): List<OrgChild> =
		restoredOrder(children, storedLists[partId].orEmpty().filterNot { child -> child in redrawn }, { child -> child }) { child ->
			when (child) {
				in carried -> ChainObject.Carried
				in chainEntries -> ChainObject.Placed
				else -> null
			}
		}

	// The hidden mesh goes back into the list its file has it in, which is the drawable's own list in every file seen.
	val originalWithSegments = originalEntry != null && storedOriginalOwner == ListOwner(part?.id ?: owner.partId)
	val originalWithPart = originalEntry != null && part != null && storedOriginalOwner == owner
	val inSegmentList = (if (originalWithSegments) listOfNotNull(originalEntry) else emptyList()) + segmentEntries

	if (part != null) {
		lists[part.id] = inStoredOrder(part.id, inSegmentList)
		lists[owner.partId] =
			inStoredOrder(owner.partId, lists.getValue(owner.partId).flatMap { child -> if (child == entry) (if (originalWithPart) listOfNotNull(originalEntry) else emptyList()) + OrgChild.Part(part.id) else listOf(child) })
	} else {
		lists[owner.partId] = inStoredOrder(owner.partId, lists.getValue(owner.partId).flatMap { child -> if (child == entry) inSegmentList else listOf(child) })
	}

	if (originalEntry == null || originalWithSegments || originalWithPart) {
		return
	}

	// A hidden mesh the file lists somewhere else goes back there, or before its chain when that list is gone.
	if (storedOriginalOwner != null && lists.containsKey(storedOriginalOwner.partId)) {
		val elsewhere = storedOriginalOwner.partId
		lists[elsewhere] = inStoredOrder(elsewhere, lists.getValue(elsewhere) + originalEntry)

		return
	}

	val besideChain = lists.getValue(owner.partId)
	val chainStart = besideChain.indexOfFirst { child -> child in chainEntries }.coerceAtLeast(0)
	lists[owner.partId] =
		buildList {
			addAll(besideChain.take(chainStart))
			add(originalEntry)
			addAll(besideChain.drop(chainStart))
		}
}

/**
 * Every child list of a puppet by its part, the root's under null.
 *
 * @param PuppetModel puppet The puppet.
 * @return Map<PartId?, List<OrgChild>> The lists.
 */
private fun listsOf(puppet: PuppetModel): Map<PartId?, List<OrgChild>> =
	buildMap {
		put(null, puppet.rootChildren)
		puppet.parts.forEach { part -> put(part.id, part.children) }
	}

/**
 * The child list an entry stands in.
 *
 * @param Map<PartId?, List<OrgChild>> lists Every child list by its part.
 * @param OrgChild                     entry The entry.
 * @return ListOwner? The list's owner, or null when no list holds the entry.
 */
private fun ownerIn(lists: Map<PartId?, List<OrgChild>>, entry: OrgChild): ListOwner? = lists.entries.firstOrNull { (_, children) -> entry in children }?.let { (partId, _) -> ListOwner(partId) }

/**
 * How an object of a chain stands in a list that is put in its file's order.
 */
private enum class ChainObject {
	/** The session's list places the chain where this object stands: a segment, or the segments' part, in a child list. */
	Placed,

	/** The session's list says nothing of where this object goes: the file's order alone does. */
	Carried,
}

/**
 * A session's list put in its file's order: what the file lists stands as the file orders it, and what it does not
 * list goes after whatever it follows in the session's order.  Something that follows a chain's objects there goes
 * after the last of them, wherever the file has them.
 *
 * The file's order is taken only while the session has what it places in that same order: everything that is of
 * no chain, and the chain itself, as one thing, where its objects are placed.  Where the session moved any of
 * those, the file's order no longer says where a chain's objects go, and the session's order stands.
 *
 * @param List<TItem> session       The list as the session orders it.
 * @param List<TItem> stored        The list as the file orders it.
 * @param Function    keyOf         An item's key, the same for a session item and its file item.
 * @param Function    chainObjectOf How a key stands as an object of the chain, or null for a key of no chain.
 * @return List<TItem> The session's items in the restored order.
 */
private fun <TItem, TKey> restoredOrder(session: List<TItem>, stored: List<TItem>, keyOf: (TItem) -> TKey, chainObjectOf: (TKey) -> ChainObject?): List<TItem> {
	val sessionByKey = LinkedHashMap<TKey, TItem>()
	session.forEach { item -> sessionByKey[keyOf(item)] = item }
	val storedKeys = stored.map(keyOf)
	val storedKeySet = storedKeys.toHashSet()
	val keptInStoredOrder = storedKeys.filter { key -> key in sessionByKey }

	/**
	 * What a run of keys places, in order: each key of no chain, and the chain once, where the first of its placed
	 * objects stands.
	 *
	 * @param Iterable<TKey> keys The keys.
	 * @return List<Any?> The keys of no chain and the chain, in order.
	 */
	fun placedBy(keys: Iterable<TKey>): List<Any?> =
		keys.mapNotNull<TKey, Any> { key ->
			when (chainObjectOf(key)) {
				null -> key
				ChainObject.Placed -> ChainObject.Placed
				ChainObject.Carried -> null
			}
		}.distinct()

	if (placedBy(sessionByKey.keys.filter { key -> key in storedKeySet }) != placedBy(keptInStoredOrder)) {
		return session
	}

	val ordered = ArrayList(keptInStoredOrder)
	// What the key in hand follows in the session's order: the key before it, with the chain's objects that key
	// closes a run of.
	val followed = ArrayList<TKey>()

	for (key in sessionByKey.keys) {
		if (key !in storedKeySet) {
			ordered.add(followed.maxOfOrNull { before -> ordered.indexOf(before) + 1 } ?: 0, key)
		}

		if (chainObjectOf(key) == null) {
			followed.clear()
		}

		followed.add(key)
	}

	return ordered.map { key -> sessionByKey.getValue(key) }
}

/**
 * A glue list put in its file's order, a glue being told apart by its two meshes and its place among the glues
 * between them.
 *
 * @param List<Glue>      session          The glues as the lowering lists them.
 * @param List<Glue>      stored           The file's glues.
 * @param Set<DrawableId> chainDrawableIds Every drawable of a chain, a glue between two of which is a chain's own.
 * @return List<Glue> The glues in the restored order.
 */
private fun gluesInStoredOrder(session: List<Glue>, stored: List<Glue>, chainDrawableIds: Set<DrawableId>): List<Glue> =
	restoredOrder(keyedGlues(session), keyedGlues(stored), { (key, _) -> key }) { (meshA, meshB, _) -> ChainObject.Carried.takeIf { meshA in chainDrawableIds && meshB in chainDrawableIds } }.map { (_, glue) -> glue }

/**
 * Each glue with what tells it apart: its two meshes, and its place among the glues between them.
 *
 * @param List<Glue> glues The glues.
 * @return List<Pair<Triple<DrawableId, DrawableId, Int>, Glue>> Each glue under its meshes and its place among theirs.
 */
private fun keyedGlues(glues: List<Glue>): List<Pair<Triple<DrawableId, DrawableId, Int>, Glue>> {
	val seen = HashMap<Pair<DrawableId, DrawableId>, Int>()

	return glues.map { glue ->
		val ordinal = seen[glue.meshA to glue.meshB] ?: 0
		seen[glue.meshA to glue.meshB] = ordinal + 1

		Triple(glue.meshA, glue.meshB, ordinal) to glue
	}
}

/**
 * The file's own glue behind each glue of the lifted puppet.  The lift takes a chain's glue out and keeps every other
 * in its place, moving the ones that welded a segment onto the lifted mesh, so what is left pairs off in order.
 *
 * @param StoredChains stored The file.
 * @return Map<Triple<DrawableId, DrawableId, Int>, Pair<Glue, Glue>> Under what tells a lifted glue apart: that glue,
 *                                                                    and the file's.  Empty when the two lists do not pair off.
 */
private fun storedGlueByLiftedGlue(stored: StoredChains): Map<Triple<DrawableId, DrawableId, Int>, Pair<Glue, Glue>> {
	val segmentSets = stored.chains.map { chain -> chain.segmentIds.toSet() }
	val outsideChains = stored.stored.glues.filterNot { glue -> segmentSets.any { segmentIds -> glue.meshA in segmentIds && glue.meshB in segmentIds } }
	val lifted = keyedGlues(stored.lifted.glues)

	if (outsideChains.size != lifted.size) {
		return emptyMap()
	}

	return lifted.indices.associate { glueIndex -> lifted[glueIndex].first to (lifted[glueIndex].second to outsideChains[glueIndex]) }
}

/**
 * A glue outside the chains, lowered by rule: one that welds a skinned drawable is given to the segments instead,
 * each pair to the segment that carries most of its vertex, the first on a tie.
 *
 * A vertex two segments carry between them is in the file twice, and the pair welds the one copy.  The chain's own
 * glue then brings the two copies together again, part of the way back toward the copy the pair did not reach, so
 * the vertex is pulled less than the puppet pulls it.  A file has no exact form for that weld.
 *
 * @param Glue                   glue         The glue.
 * @param List<PlannedChain>     planned      The chains.
 * @param MutableSet<DrawableId> weakenedGlue Takes each skinned drawable a pair welds at such a vertex.
 * @return List<Glue> The glue as it is when it names no skinned drawable, else one glue per pair of meshes its
 *                    pairs go to.
 */
private fun loweredGlue(glue: Glue, planned: List<PlannedChain>, weakenedGlue: MutableSet<DrawableId>): List<Glue> {
	val chainA = planned.firstOrNull { chain -> chain.drawable.id == glue.meshA }
	val chainB = planned.firstOrNull { chain -> chain.drawable.id == glue.meshB }

	if (chainA == null && chainB == null) {
		return listOf(glue)
	}

	/**
	 * Where one side of a pair goes.
	 *
	 * @param PlannedChain? chain       The chain the side's mesh is, or null when the mesh is not skinned.
	 * @param DrawableId    meshId      The side's mesh.
	 * @param Int           vertexIndex The side's vertex.
	 * @return Pair<DrawableId, Int>? The mesh and vertex in the lowered puppet, or null when no segment holds the vertex.
	 */
	fun sideOf(chain: PlannedChain?, meshId: DrawableId, vertexIndex: Int): Pair<DrawableId, Int>? {
		if (chain == null) {
			return meshId to vertexIndex
		}

		val holders = chain.objects.segments.indices.filter { segmentIndex -> vertexIndex in chain.objects.segmentVertices[segmentIndex] }
		val holder = holders.maxByOrNull { segmentIndex -> weightIn(chain, segmentIndex, vertexIndex) } ?: return null

		// A copy at no weight is welded onto the other whole, so the pair on that other copy moves both exactly.
		if (holders.count { segmentIndex -> weightIn(chain, segmentIndex, vertexIndex) > 0f } > 1) {
			weakenedGlue.add(chain.drawable.id)
		}

		return chain.objects.segments[holder].id to chain.objects.segmentVertices[holder].indexOf(vertexIndex)
	}

	val pairsByMeshes = LinkedHashMap<Pair<DrawableId, DrawableId>, MutableList<GluePair>>()

	for (pair in glue.pairs) {
		val sideA = sideOf(chainA, glue.meshA, pair.indexA) ?: continue
		val sideB = sideOf(chainB, glue.meshB, pair.indexB) ?: continue
		pairsByMeshes.getOrPut(sideA.first to sideB.first) { ArrayList() }.add(GluePair(sideA.second, sideB.second, pair.weightA, pair.weightB))
	}

	// The first of the lowered glues keeps the glue's own name, and the others are named when they are written.
	return pairsByMeshes.entries.mapIndexed { glueIndex, (meshes, pairs) -> Glue(meshes.first, meshes.second, pairs, glue.channelGrids, glue.intensity, if (glueIndex == 0) glue.id else null) }
}

/**
 * How much of a skinned mesh's vertex one of its lowered segments carries, read from the glue between the segments.
 *
 * @param PlannedChain chain        The chain.
 * @param Int          segmentIndex The segment.
 * @param Int          vertexIndex  The skinned mesh's vertex.
 * @return Float The weight; 1 for a vertex no glue welds.
 */
private fun weightIn(chain: PlannedChain, segmentIndex: Int, vertexIndex: Int): Float {
	val segmentId = chain.objects.segments[segmentIndex].id
	val place = chain.objects.segmentVertices[segmentIndex].indexOf(vertexIndex)

	for (glue in chain.objects.glues) {
		// A pair's B weight is what mesh A's deformer carries of the vertex, and its A weight what mesh B's carries.
		if (glue.meshA == segmentId) {
			glue.pairs.firstOrNull { pair -> pair.indexA == place }?.let { pair -> return pair.weightB }
		}

		if (glue.meshB == segmentId) {
			glue.pairs.firstOrNull { pair -> pair.indexB == place }?.let { pair -> return pair.weightA }
		}
	}

	return 1f
}

/**
 * The deformers to put back under a part the lift took out: each one the file keeps there that the session left
 * under the part the lift moved it to, when that part is in the lowered puppet again.
 *
 * @param PuppetModel        puppet  The puppet being lowered.
 * @param StoredChains?      stored  The file its skins were lifted from, if any.
 * @param List<PlannedChain> planned The chains.
 * @param List<Part>         parts   The lowered puppet's parts.
 * @return Map<DeformerId, Deformer> Each deformer to change, under the part its file has it in.
 */
private fun refiledDeformers(puppet: PuppetModel, stored: StoredChains?, planned: List<PlannedChain>, parts: List<Part>): Map<DeformerId, Deformer> {
	if (stored == null) {
		return emptyMap()
	}

	val partIds = parts.mapTo(HashSet()) { part -> part.id }
	val refiled = HashMap<DeformerId, Deformer>()

	for (chain in planned) {
		for (deformerId in chain.storedChain?.record?.refiledDeformerIds.orEmpty()) {
			val session = puppet.deformerById[deformerId] ?: continue
			val asLifted = stored.lifted.deformerById[deformerId] ?: continue
			val asStored = stored.stored.deformerById[deformerId] ?: continue
			val storedPartId = asStored.partId

			if (session.partId == asLifted.partId && storedPartId != null && storedPartId in partIds) {
				refiled[deformerId] = session.filedUnder(storedPartId)
			}
		}
	}

	return refiled
}

/**
 * The lowered puppet's render tree.
 *
 * A tree that is what the part tree gives is given by the lowered part tree.  A tree a file stored is the file's
 * own again while the session left it as lifted and every chain has the file's segments, drawing over each other as
 * the file has them, and otherwise the session's tree with each skinned drawable's node replaced by its segments'
 * and its hidden mesh's.
 *
 * @param PuppetModel        puppet   The puppet being lowered.
 * @param StoredChains?      stored   The file its skins were lifted from, if any.
 * @param List<PlannedChain> planned  The chains.
 * @param PuppetModel        lowered  The lowered puppet, its render tree still the session's.
 * @param Function           expanded A mask list in the lowered puppet's terms.
 * @return RenderGroup The render tree.
 */
private fun loweredRenderRoot(puppet: PuppetModel, stored: StoredChains?, planned: List<PlannedChain>, lowered: PuppetModel, expanded: (List<DrawableId>) -> List<DrawableId>): RenderGroup {
	if (puppet.renderRoot == puppet.deriveRenderRoot()) {
		return lowered.deriveRenderRoot()
	}

	if (stored != null && puppet.renderRoot == stored.lifted.renderRoot && planned.all { chain -> chain.isAsStored && chain.drawsAsStored } && planned.size == stored.chains.size) {
		return stored.stored.renderRoot
	}

	val chainByDrawable = planned.associateBy { chain -> chain.drawable.id }

	/**
	 * A group with each skinned drawable's node replaced.
	 *
	 * @param RenderGroup group The group, with the groups under it.
	 * @return RenderGroup The group.
	 */
	fun replaced(group: RenderGroup): RenderGroup {
		val children = ArrayList<RenderNode>(group.children.size)

		for (child in group.children) {
			when (child) {
				is RenderGroup -> {
					children.add(replaced(child))
				}

				is RenderDrawable -> {
					val chain = chainByDrawable[child.id]

					if (chain == null) {
						children.add(child)
					} else {
						// Back to front, as a tree given by the part tree has them: the segments from the last in their
						// part up, and the hidden mesh, which stands before the part, last.
						chain.objects.segmentsBackToFront.mapTo(children) { segment -> RenderDrawable(segment.id) }
						chain.objects.original?.let { original -> children.add(RenderDrawable(original.id)) }
					}
				}
			}
		}

		return group.copy(children = children, composite = group.composite?.let { composite -> composite.copy(maskedBy = expanded(composite.maskedBy)) })
	}

	return replaced(puppet.renderRoot)
}