package org.umamo.interop.skinning

import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CAffecterSourceSet
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CGlueForm
import org.umamo.format.cmo3.model.gen.CGlueSource
import org.umamo.format.cmo3.model.gen.CTextureInputExtension
import org.umamo.format.cmo3.model.gen.CTextureInput_ModelImage
import org.umamo.interop.cmo3.editableMeshOf
import org.umamo.interop.cmo3.elementsOf
import org.umamo.interop.cmo3.idStrOf
import org.umamo.interop.cmo3.import.Cmo3ImportContext
import org.umamo.interop.cmo3.uuidOf
import org.umamo.runtime.model.DrawableId

/*
 * Finds the chains the Cubism Editor's Skinning command leaves in a CMO3: one segment mesh per bone, each
 * vertex two bones share duplicated into both segments, and each duplicate pair welded by a glue.  The
 * file marks none of this, so the detector keys on the one signature the corpus never breaks: a skinning
 * glue welds a vertex UID to the same UID between two meshes that share `nextPointUid`.  The shape is written up
 * in docs/format/CMO3.md §3 Skinning Chains.  Every group of meshes such glue joins is a chain, whether or not the
 * command could have made it: an export writes a skin weighted to a branch of bones the same way.  Groups that are
 * the pieces of one hidden mesh are one chain too.
 */

/**
 * One art mesh as the CMO3 graph stores it, with the per-vertex UIDs the imported puppet drops.
 *
 * @property DrawableId drawableId     The mesh's id, equal to the imported drawable's.
 * @property String     uuid           The mesh's guid.
 * @property IntArray   uids           Vertex i's UID.
 * @property Int        nextPointUid   The editable mesh's UID counter.
 * @property FloatArray positions      The canvas positions as stored, interleaved x, y.
 * @property FloatArray uvs            The texture coordinates as stored, interleaved u, v.
 * @property IntArray   indices        The triangles, three vertex indices each.
 * @property Boolean    isVisible      The mesh's own visibility flag.
 * @property String?    partUuid       The owning part's guid.
 * @property String?    modelImageUuid The guid of the model image the mesh samples.
 */
class GraphMesh(
	val drawableId: DrawableId,
	val uuid: String,
	val uids: IntArray,
	val nextPointUid: Int,
	val positions: FloatArray,
	val uvs: FloatArray,
	val indices: IntArray,
	val isVisible: Boolean,
	val partUuid: String?,
	val modelImageUuid: String?,
) {
	/** UID to vertex index. */
	val indexOfUid: Map<Int, Int> by lazy { uids.withIndex().associate { (vertexIndex, uid) -> uid to vertexIndex } }

	/** The UIDs any triangle draws. */
	val drawnUids: Set<Int> by lazy { indices.mapTo(HashSet()) { vertexIndex -> uids[vertexIndex] } }
}

/**
 * How strongly a glue welds, read from its keyforms.
 */
sealed interface GlueIntensity {
	/** Every keyform welds fully, or the glue has none (the reader's fallback is 1). */
	data object StaticOne : GlueIntensity

	/**
	 * Every keyform holds the same intensity, and it is not 1.
	 *
	 * @property Float value The intensity.
	 */
	data class StaticOther(val value: Float) : GlueIntensity

	/**
	 * The keyforms hold more than one intensity.
	 *
	 * @property List<Float> values The distinct intensities.
	 */
	data class Keyed(val values: List<Float>) : GlueIntensity
}

/**
 * One glue as the CMO3 graph stores it, its pairs still keyed by vertex UID.
 *
 * @property DrawableId    meshA     The A mesh.
 * @property DrawableId    meshB     The B mesh.
 * @property IntArray      uidsA     Pair p's UID on the A mesh.
 * @property IntArray      uidsB     Pair p's UID on the B mesh.
 * @property FloatArray    weightsA  Pair p's A weight.
 * @property FloatArray    weightsB  Pair p's B weight.
 * @property GlueIntensity intensity The weld strength across the glue's keyforms.
 */
class GraphGlue(
	val meshA: DrawableId,
	val meshB: DrawableId,
	val uidsA: IntArray,
	val uidsB: IntArray,
	val weightsA: FloatArray,
	val weightsB: FloatArray,
	val intensity: GlueIntensity,
) {
	/** The number of pairs. */
	val pairCount: Int get() = uidsA.size
}

/**
 * A skinning chain: the segments one mesh was cut into, and the glue that welds them.
 *
 * @property List<GraphMesh> segments             The segments, each glue's mesh A before its mesh B where the glues allow it:
 *   root first along a chain the Skinning command made.
 * @property List<GraphGlue> glues                The glues, each between two of the segments.
 * @property GraphMesh?      original             The hidden original mesh the command left behind, when one is found.
 * @property Boolean         originalNamedByPart  Whether the segments' part is named after the original (`<id>_Skinning`).
 * @property Boolean         originalMatchedByUid Whether the original is the one hidden mesh sharing the chain's UID numbering.
 * @property String?         skinningPartIdStr    The id of the part holding the segments, when they share one.
 */
class SkinningChain(
	val segments: List<GraphMesh>,
	val glues: List<GraphGlue>,
	val original: GraphMesh?,
	val originalNamedByPart: Boolean,
	val originalMatchedByUid: Boolean,
	val skinningPartIdStr: String?,
) {
	/** The segments' drawable ids, in the segments' order. */
	val segmentIds: List<DrawableId> get() = segments.map { segment -> segment.drawableId }
}

/**
 * Everything the detector found in one file.
 *
 * @property Map<DrawableId, GraphMesh> meshes          Every art mesh with an editable mesh, by id.
 * @property List<GraphGlue>            glues           Every glue whose meshes and bind data resolve.
 * @property List<SkinningChain>        chains          The skinning chains: each group of meshes that skinning glue joins,
 *   groups cut from one mesh taken together.
 * @property List<GraphGlue>            handPlacedGlues The glues outside every chain.
 */
class SkinningSurvey(
	val meshes: Map<DrawableId, GraphMesh>,
	val glues: List<GraphGlue>,
	val chains: List<SkinningChain>,
	val handPlacedGlues: List<GraphGlue>,
)

/**
 * Reads every art mesh and glue in a CMO3 graph and sorts the glues into skinning chains and hand-placed glue.
 *
 * @param CModelSource modelSource The parsed model root.
 * @return SkinningSurvey What the file holds.
 */
fun surveySkinning(modelSource: CModelSource): SkinningSurvey = surveySkinning(Cmo3ImportContext(modelSource))

/**
 * Reads every art mesh and glue through an import's own reads of the graph, and sorts the glues into skinning
 * chains and hand-placed glue.
 *
 * @param Cmo3ImportContext context The import's shared reads.
 * @return SkinningSurvey What the file holds.
 */
internal fun surveySkinning(context: Cmo3ImportContext): SkinningSurvey {
	val modelSource = context.modelSource
	val meshes = context.drawableSources.mapNotNull(::graphMeshOf).associateBy { mesh -> mesh.drawableId }
	val meshByUuid = meshes.values.associateBy { mesh -> mesh.uuid }
	val partIdStrByUuid = context.partSources.mapNotNull { part -> uuidOf(part.guid)?.let { uuid -> uuid to idStrOf(part.id) } }.toMap()
	// CMO3: CModelSource field affecterSourceSet -> CAffecterSourceSet field _sources holds the CGlueSources.
	val glues =
		elementsOf((modelSource.affecterSourceSet as? CAffecterSourceSet)?._sources)
			.filterIsInstance<CGlueSource>()
			.mapNotNull { glue -> graphGlueOf(glue, meshByUuid) }
	val (skinningShaped, handPlaced) = glues.partition { glue -> isSkinningShaped(glue, meshes) }
	val chains =
		gluedGroups(skinningShaped) { glue -> glue.meshA to glue.meshB }.map { group ->
			chainOf(meshesInGlueOrder(group.map { glue -> glue.meshA to glue.meshB }).map(meshes::getValue), group, meshes, partIdStrByUuid)
		}

	return SkinningSurvey(
		meshes = meshes,
		glues = glues,
		chains = withPiecesOfOneMeshTogether(chains),
		handPlacedGlues = handPlaced,
	)
}

/**
 * The chains with those that are pieces of one cut mesh taken together.
 *
 * No glue runs between two pieces of a mesh whose every vertex is in two segments, as an export writes a mesh of
 * separate islands.  Their part names the hidden mesh, and they are together exactly that mesh.
 *
 * @param List<SkinningChain> chains Each group of meshes that skinning glue joins.
 * @return List<SkinningChain> The chains, in the order of their first pieces.
 */
private fun withPiecesOfOneMeshTogether(chains: List<SkinningChain>): List<SkinningChain> =
	chains.groupBy { chain -> chain.original?.drawableId?.takeIf { chain.originalNamedByPart } ?: chain }.values.flatMap { pieces ->
		val first = pieces.first()
		val original = first.original

		if (pieces.size == 1 || original == null) {
			return@flatMap pieces
		}

		val together =
			SkinningChain(
				segments = pieces.flatMap { piece -> piece.segments },
				glues = pieces.flatMap { piece -> piece.glues },
				original = original,
				originalNamedByPart = true,
				originalMatchedByUid = pieces.all { piece -> piece.originalMatchedByUid },
				skinningPartIdStr = first.skinningPartIdStr,
			)
		// Pieces that shared a vertex would need glue to weld its copies.
		val shareNoVertex = pieces.sumOf { piece -> membershipOf(piece).size } == original.uids.size

		if (shareNoVertex && compareWithOriginal(together, original).isExact) listOf(together) else pieces
	}

/**
 * Reads one art mesh's stored geometry and UIDs.
 *
 * @param CArtMeshSource source The art mesh source.
 * @return GraphMesh? The mesh, or null when it has no id, guid, editable mesh, or positions.
 */
private fun graphMeshOf(source: CArtMeshSource): GraphMesh? {
	val idStr = idStrOf(source.id) ?: return null
	val uuid = uuidOf(source.guid) ?: return null
	// CMO3: CArtMeshSource _extensions -> CEditableMeshExtension field editableMesh -> GEditableMesh2 fields
	// pointUid and nextPointUid (docs/format/CMO3.md §6, GEditableMesh2 Encodings).
	val editableMesh = editableMeshOf(source) ?: return null
	val uids = editableMesh.pointUid as? IntArray ?: return null
	// CMO3: CArtMeshSource fields positions, uvs (float-array, interleaved) and indices (int-array).
	val positions = source.positions as? FloatArray ?: return null
	// CMO3: CArtMeshSource _extensions -> CTextureInputExtension field _textureInputs -> CTextureInput_ModelImage
	// field _modelImageGuid.
	val textureInputs = elementsOf(elementsOf(source._extensions).filterIsInstance<CTextureInputExtension>().firstOrNull()?._textureInputs)
	val modelImageUuid = textureInputs.filterIsInstance<CTextureInput_ModelImage>().firstOrNull()?.let { input -> uuidOf(input._modelImageGuid) }

	return GraphMesh(
		drawableId = DrawableId(idStr),
		uuid = uuid,
		uids = uids,
		nextPointUid = editableMesh.nextPointUid,
		positions = positions,
		uvs = source.uvs as? FloatArray ?: FloatArray(0),
		indices = source.indices as? IntArray ?: IntArray(0),
		// CMO3: ACParameterControllableSource fields isVisible and parentGuid.
		isVisible = source.isVisible,
		partUuid = uuidOf(source.parentGuid),
		modelImageUuid = modelImageUuid,
	)
}

/**
 * Reads one glue's meshes, pairs, and intensity.
 *
 * @param CGlueSource glue       The glue source.
 * @param Map         meshByUuid The art meshes by guid.
 * @return GraphGlue? The glue, or null when a mesh or the bind data does not resolve.
 */
private fun graphGlueOf(glue: CGlueSource, meshByUuid: Map<String, GraphMesh>): GraphGlue? {
	// CMO3: CGlueSource fields targetArtMeshA_guid and targetArtMeshB_guid.
	val meshA = meshByUuid[uuidOf(glue.targetArtMeshA_guid)] ?: return null
	val meshB = meshByUuid[uuidOf(glue.targetArtMeshB_guid)] ?: return null
	// CMO3: CGlueSource fields weights (float-array) and bindVertexUids (long-array), [A, B] per pair.
	val weights = glue.weights as? FloatArray ?: return null
	val uids = glue.bindVertexUids as? LongArray ?: return null
	val pairCount = minOf(weights.size, uids.size) / 2
	// CMO3: CGlueSource field keyforms holds one CGlueForm per grid cell; CGlueForm field intensity.
	val intensities = elementsOf(glue.keyforms).filterIsInstance<CGlueForm>().map { form -> form.intensity }.distinct()
	val intensity =
		when {
			intensities.isEmpty() || intensities == listOf(1f) -> GlueIntensity.StaticOne
			intensities.size == 1 -> GlueIntensity.StaticOther(intensities.single())
			else -> GlueIntensity.Keyed(intensities)
		}

	return GraphGlue(
		meshA = meshA.drawableId,
		meshB = meshB.drawableId,
		uidsA = IntArray(pairCount) { pairIndex -> uids[pairIndex * 2].toInt() },
		uidsB = IntArray(pairCount) { pairIndex -> uids[pairIndex * 2 + 1].toInt() },
		weightsA = FloatArray(pairCount) { pairIndex -> weights[pairIndex * 2] },
		weightsB = FloatArray(pairCount) { pairIndex -> weights[pairIndex * 2 + 1] },
		intensity = intensity,
	)
}

/**
 * The skinning signature: every pair welds a UID to the same UID, between two meshes sharing `nextPointUid`.
 *
 * @param GraphGlue glue   The glue.
 * @param Map       meshes The art meshes by id.
 * @return Boolean True when the glue has the signature.
 */
private fun isSkinningShaped(glue: GraphGlue, meshes: Map<DrawableId, GraphMesh>): Boolean {
	val meshA = meshes[glue.meshA] ?: return false
	val meshB = meshes[glue.meshB] ?: return false

	// CMO3 §3 Skinning Chains: a segment keeps the cut mesh's vertex UIDs and its UID counter (GEditableMesh2 fields
	// pointUid and nextPointUid), and its glue's bindVertexUids pair each shared UID with itself.
	return glue.pairCount > 0 &&
		meshA.drawableId != meshB.drawableId &&
		meshA.nextPointUid == meshB.nextPointUid &&
		glue.uidsA.contentEquals(glue.uidsB)
}

/**
 * Builds a chain and finds its hidden original by the two signals the command leaves.
 *
 * @param List<GraphMesh> segments        The segments.
 * @param List<GraphGlue> glues           The glues between them.
 * @param Map             meshes          Every art mesh by id.
 * @param Map             partIdStrByUuid Each part's id by guid.
 * @return SkinningChain The chain.
 */
private fun chainOf(
	segments: List<GraphMesh>,
	glues: List<GraphGlue>,
	meshes: Map<DrawableId, GraphMesh>,
	partIdStrByUuid: Map<String, String?>,
): SkinningChain {
	val segmentIds = segments.map { segment -> segment.drawableId }.toSet()
	val skinningPartIdStr = segments.mapTo(HashSet()) { segment -> segment.partUuid }.singleOrNull()?.let(partIdStrByUuid::get)
	// CMO3 §3 Skinning Chains: the segments' part has the id `<original id>_Skinning`, and the original is the
	// hidden mesh (ACParameterControllableSource field isVisible) that still carries the chain's UIDs and counter.
	val byPart = skinningPartIdStr?.removeSuffix(SKINNING_PART_ID_SUFFIX)?.takeIf { it != skinningPartIdStr }?.let { idStr -> meshes[DrawableId(idStr)] }
	val chainUids = segments.flatMapTo(HashSet()) { segment -> segment.uids.asList() }
	val byUid =
		meshes.values.filter { mesh ->
			mesh.drawableId !in segmentIds && !mesh.isVisible && mesh.nextPointUid == segments.first().nextPointUid && mesh.uids.any { uid -> uid in chainUids }
		}
	val original = byPart ?: byUid.singleOrNull()

	return SkinningChain(
		segments = segments,
		glues = glues,
		original = original,
		originalNamedByPart = byPart != null,
		originalMatchedByUid = original != null && byUid.singleOrNull()?.drawableId == original.drawableId,
		skinningPartIdStr = skinningPartIdStr,
	)
}