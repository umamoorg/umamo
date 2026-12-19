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
 * in docs/format/CMO3.md §3 Skinning Chains.
 */

/** CMO3 §3 Skinning Chains: the id suffix of the part the Skinning command makes for the segments, `<original id>_Skinning`. */
private const val SKINNING_PART_SUFFIX = "_Skinning"

/**
 * One art mesh as the CMO3 graph stores it, with the per-vertex UIDs the imported puppet drops.
 *
 * @property DrawableId drawableId The mesh's id, equal to the imported drawable's.
 * @property String uuid The mesh's guid.
 * @property IntArray uids Vertex i's UID.
 * @property Int nextPointUid The editable mesh's UID counter.
 * @property FloatArray positions The canvas positions as stored, interleaved x, y.
 * @property FloatArray uvs The texture coordinates as stored, interleaved u, v.
 * @property IntArray indices The triangles, three vertex indices each.
 * @property Boolean isVisible The mesh's own visibility flag.
 * @property String? partUuid The owning part's guid.
 * @property String? modelImageUuid The guid of the model image the mesh samples.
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
 * @property DrawableId meshA The A mesh.
 * @property DrawableId meshB The B mesh.
 * @property IntArray uidsA Pair p's UID on the A mesh.
 * @property IntArray uidsB Pair p's UID on the B mesh.
 * @property FloatArray weightsA Pair p's A weight.
 * @property FloatArray weightsB Pair p's B weight.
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
 * A skinning chain: its segments root to tip, and the glues between neighbors.
 *
 * @property List<GraphMesh> segments The segments, root first.
 * @property List<GraphGlue> glues Glue k welds segment k (A) to segment k + 1 (B).
 * @property GraphMesh? original The hidden original mesh the command left behind, when one is found.
 * @property Boolean originalNamedByPart Whether the segments' part is named after the original (`<id>_Skinning`).
 * @property Boolean originalMatchedByUid Whether the original is the one hidden mesh sharing the chain's UID numbering.
 * @property String? skinningPartIdStr The id of the part holding the segments, when they share one.
 */
class SkinningChain(
	val segments: List<GraphMesh>,
	val glues: List<GraphGlue>,
	val original: GraphMesh?,
	val originalNamedByPart: Boolean,
	val originalMatchedByUid: Boolean,
	val skinningPartIdStr: String?,
) {
	/** The segments' drawable ids, root first. */
	val segmentIds: List<DrawableId> get() = segments.map { segment -> segment.drawableId }
}

/**
 * A group of skinning-shaped glues that does not form a chain.
 *
 * @property List<DrawableId> meshes The meshes the glues connect.
 * @property String reason Why the group is not a chain.
 */
class RejectedComponent(val meshes: List<DrawableId>, val reason: String)

/**
 * Everything the detector found in one file.
 *
 * @property Map<DrawableId, GraphMesh> meshes Every art mesh with an editable mesh, by id.
 * @property List<GraphGlue> glues Every glue whose meshes and bind data resolve.
 * @property List<SkinningChain> chains The skinning chains.
 * @property List<GraphGlue> handPlacedGlues The glues outside every chain.
 * @property List<RejectedComponent> rejected The skinning-shaped groups that are not chains.
 */
class SkinningSurvey(
	val meshes: Map<DrawableId, GraphMesh>,
	val glues: List<GraphGlue>,
	val chains: List<SkinningChain>,
	val handPlacedGlues: List<GraphGlue>,
	val rejected: List<RejectedComponent>,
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
	val chains = ArrayList<SkinningChain>()
	val rejected = ArrayList<RejectedComponent>()

	for (component in connectedComponents(skinningShaped)) {
		val ordered = orderedPath(component)

		if (ordered == null) {
			rejected.add(RejectedComponent(component.flatMap { glue -> listOf(glue.meshA, glue.meshB) }.distinct(), "the glues do not run one way along one path"))

			continue
		}

		val (segmentIds, chainGlues) = ordered
		chains.add(chainOf(segmentIds.map(meshes::getValue), chainGlues, meshes, partIdStrByUuid))
	}

	return SkinningSurvey(
		meshes = meshes,
		glues = glues,
		chains = chains,
		handPlacedGlues = handPlaced,
		rejected = rejected,
	)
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
 * @param CGlueSource glue The glue source.
 * @param Map meshByUuid The art meshes by guid.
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
 * @param GraphGlue glue The glue.
 * @param Map meshes The art meshes by id.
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
 * Groups glues into the connected components of the graph whose nodes are meshes and whose edges are glues.
 *
 * @param List<GraphGlue> glues The glues.
 * @return List<List<GraphGlue>> Each component's glues, in input order.
 */
private fun connectedComponents(glues: List<GraphGlue>): List<List<GraphGlue>> {
	val representative = HashMap<DrawableId, DrawableId>()

	/**
	 * The representative of a mesh's component.
	 *
	 * @param DrawableId mesh The mesh.
	 * @return DrawableId The representative.
	 */
	fun find(mesh: DrawableId): DrawableId {
		var current = mesh

		while (representative.getOrPut(current) { current } != current) {
			current = representative.getValue(current)
		}

		representative[mesh] = current

		return current
	}

	for (glue in glues) {
		representative[find(glue.meshA)] = find(glue.meshB)
	}

	return glues.groupBy { glue -> find(glue.meshA) }.values.toList()
}

/**
 * Orders one component as a chain: each glue's B is the next glue's A, and every mesh is visited once.
 *
 * @param List<GraphGlue> component The component's glues.
 * @return Pair? The meshes root first and the glues in chain order, or null when the component is not a directed path.
 */
private fun orderedPath(component: List<GraphGlue>): Pair<List<DrawableId>, List<GraphGlue>>? {
	val outgoing = component.groupBy { glue -> glue.meshA }
	val incoming = component.groupBy { glue -> glue.meshB }
	val nodes = component.flatMap { glue -> listOf(glue.meshA, glue.meshB) }.distinct()

	if (outgoing.values.any { glues -> glues.size > 1 } || incoming.values.any { glues -> glues.size > 1 } || component.size != nodes.size - 1) {
		return null
	}

	val root = nodes.singleOrNull { node -> node !in incoming } ?: return null
	val orderedMeshes = arrayListOf(root)
	val orderedGlues = ArrayList<GraphGlue>()

	while (true) {
		val next = outgoing[orderedMeshes.last()]?.single() ?: break
		orderedGlues.add(next)
		orderedMeshes.add(next.meshB)
	}

	return if (orderedMeshes.size == nodes.size) orderedMeshes to orderedGlues else null
}

/**
 * Builds a chain and finds its hidden original by the two signals the command leaves.
 *
 * @param List<GraphMesh> segments The segments, root first.
 * @param List<GraphGlue> glues The glues in chain order.
 * @param Map meshes Every art mesh by id.
 * @param Map partIdStrByUuid Each part's id by guid.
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
	val byPart = skinningPartIdStr?.removeSuffix(SKINNING_PART_SUFFIX)?.takeIf { it != skinningPartIdStr }?.let { idStr -> meshes[DrawableId(idStr)] }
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