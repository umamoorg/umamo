package org.umamo.edit.clipboard

import org.umamo.edit.MeshElement
import org.umamo.edit.mesh.MeshSurface
import org.umamo.edit.mesh.MeshTopologyEdit
import org.umamo.edit.mesh.MeshTopologyOps
import org.umamo.edit.mesh.TopologyOpResult
import org.umamo.edit.mesh.VertexSource
import org.umamo.edit.mesh.editedMesh
import org.umamo.edit.mesh.gluedVerticesOf
import org.umamo.edit.mesh.isWellFormed
import org.umamo.edit.mesh.remapPerVertex
import org.umamo.edit.mesh.skinFollowsTopologyEdit
import org.umamo.edit.mesh.trianglesFacingAs
import org.umamo.edit.mesh.verticesUsedBy
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.storedToArtAffineForTile
import kotlin.math.hypot

/*
 * Pastes copied vertices into a drawable mesh.  In the source mesh, vertices duplicate their originals.  In another mesh,
 * vertices blend attributes from the landing surface (and can optionally replace existing topology while transferring
 * glued vertices).
 */

/** Tolerance past an artwork edge, in art pixels, before a vertex counts as outside. */
private const val ART_EDGE_TOLERANCE = 0.1f

/** Maximum distance, in pixels, for a replacement vertex to take over an existing glued vertex. */
private const val GLUE_TAKEOVER_DISTANCE = 0.05

/**
 * How pasted vertices interact with an existing target mesh.
 *
 * @property String choiceKey Key stored for the settings strip's Existing Mesh row.
 */
enum class ExistingMesh(val choiceKey: String) {
	/** Appends pasted vertices to the target mesh. */
	Keep("keep"),

	/** Replaces the target mesh topology with the pasted geometry. */
	Replace("replace"),
}

/**
 * Prepared vertex paste ready to apply to a mesh.
 *
 * @property DrawableId       drawableId      Target drawable id.
 * @property TopologyOpResult result          Topology edit appending the pasted vertices at the end of the mesh.
 * @property FloatArray       places          Desired default-pose world positions (x right, z up).
 * @property Int              outsideArtCount Count of pasted vertices outside the drawable's artwork bounds.
 * @property Boolean          canReplaceMesh  Whether the copy contains faces and targets a different mesh.
 * @property Set<Int>         gluedOffFaces   Original glued vertex indices left unattached to faces after replacement.
 */
class VertexPaste(
	val drawableId: DrawableId,
	val result: TopologyOpResult,
	val places: FloatArray,
	val outsideArtCount: Int = 0,
	val canReplaceMesh: Boolean = false,
	val gluedOffFaces: Set<Int> = emptySet(),
) {
	/** Index of the first pasted vertex in the edited mesh. */
	val firstPasted: Int get() = result.edit.newMesh.vertexCount - places.size / 2
}

/**
 * Prepares a paste of [copy] into [drawableId]'s mesh at its original default-pose world positions (shifted by origin
 * delta for cross-document copies).
 *
 * @param DrawableId   drawableId          Target drawable id.
 * @param VertexCopy   copy                Copied vertices and topology.
 * @param Boolean      fromAnotherDocument Whether [copy] originated in another document.
 * @param FloatArray   world               Default-pose world positions (x right, z up) of the target mesh.
 * @param Function     joinRestsOf         Rest-position provider for uninfluenced deformers, or null.
 * @param ExistingMesh existingMesh        Whether to keep or replace a different target mesh when faces are present.
 * @return VertexPaste? Prepared paste, or null if the target mesh cannot accept the paste.
 */
fun PuppetModel.vertexPasteInto(
	drawableId: DrawableId,
	copy: VertexCopy,
	fromAnotherDocument: Boolean,
	world: FloatArray,
	joinRestsOf: (DeformerId) -> FloatArray? = { null },
	existingMesh: ExistingMesh = ExistingMesh.Keep,
): VertexPaste? {
	val drawable = drawables.firstOrNull { candidate -> candidate.id == drawableId } ?: return null
	val mesh = drawable.mesh ?: return null

	if (!fromAnotherDocument && drawableId == copy.drawableId && copy.hasIndicesOf(mesh)) {
		val triangles = IntArray(copy.triangles.size) { corner -> copy.vertices[copy.triangles[corner]] }
		val edges = IntArray(copy.looseEdges.size) { end -> copy.vertices[copy.looseEdges[end]] }

		return MeshTopologyOps.duplicateElements(mesh, copy.vertices.toSet(), triangles, edges)?.let { result -> VertexPaste(drawableId, result, copy.world) }
	}

	val (right, up) = if (fromAnotherDocument) stepFromOrigin(copy.worldOriginX, copy.worldOriginZ) else 0 to 0

	// The mesh a copy was taken from is never replaced by it, even once an edit has renumbered its vertices.
	val canReplaceMesh = copy.triangles.isNotEmpty() && (fromAnotherDocument || drawableId != copy.drawableId)

	return pasteOnto(drawable, mesh, copy, FloatArray(copy.world.size) { component -> copy.world[component] + if (component % 2 == 0) right else up }, world, joinRestsOf, canReplaceMesh, existingMesh)
}

/**
 * Prepares a paste onto a mesh that lacks the copied vertices, falling back to single heaviest-vertex sources if blended
 * skin binding fails.
 *
 * @param Drawable     drawable       Target drawable.
 * @param DrawableMesh mesh           Target mesh.
 * @param VertexCopy   copy           Copied vertices and topology.
 * @param FloatArray   places         Destination default-pose world positions.
 * @param FloatArray   world          Target mesh world positions.
 * @param Function     joinRestsOf    Rest-position provider for uninfluenced deformers.
 * @param Boolean      canReplaceMesh Whether the copy may replace the target mesh at all.
 * @param ExistingMesh existingMesh   Whether to keep or replace the target mesh, where it may be replaced.
 * @return VertexPaste? Prepared paste, or null if the target mesh cannot accept the paste.
 */
private fun PuppetModel.pasteOnto(
	drawable: Drawable,
	mesh: DrawableMesh,
	copy: VertexCopy,
	places: FloatArray,
	world: FloatArray,
	joinRestsOf: (DeformerId) -> FloatArray?,
	canReplaceMesh: Boolean,
	existingMesh: ExistingMesh,
): VertexPaste? {
	if (!isWellFormed(mesh)) {
		return null
	}

	val onFaces = verticesUsedBy(mesh.indices, mesh.vertexCount)
	val replaces = canReplaceMesh && existingMesh == ExistingMesh.Replace
	val glued = if (replaces) gluedVerticesOf(drawable.id, mesh.vertexCount) else emptyList()
	val gluedOnFaces = glued.filter(onFaces.toHashSet()::contains)
	val takenOver = glueTakenOver(gluedOnFaces, world, verticesUsedBy(copy.triangles, places.size / 2), places)
	val kept = if (replaces) glued - takenOver.values.toSet() else (0 until mesh.vertexCount).toList()
	val firstPasted = kept.size
	val pasted = 0 until places.size / 2
	val keptSources = kept.map { vertexIndex -> VertexSource.FromOld(vertexIndex) }
	val uvs = remapPerVertex(mesh.uvs, keptSources, mesh.vertexCount).copyOf((kept.size + pasted.count()) * 2)
	val surface = MeshSurface(world, mesh.indices, onFaces, listOf(mesh.uvs))
	val blends =
		pasted.map { index ->
			val place = surface.placeOf(places[index * 2], places[index * 2 + 1]) ?: return null

			if (!surface.carryInto(listOf(uvs), firstPasted + index, place)) {
				return null
			}

			place.source
		}
	val pastedTriangles = trianglesFacingAs(copy.triangles, places, mesh.indices, world).shiftedBy(firstPasted)
	val pastedEdges = copy.looseEdges.shiftedBy(firstPasted)
	val triangles = if (replaces) pastedTriangles else mesh.indices + pastedTriangles
	val edges = if (replaces) pastedEdges else mesh.looseEdges + pastedEdges

	/**
	 * Builds the topology edit from [sources], preserving original vertices for any that take over glue.
	 *
	 * @param List<VertexSource> sources Vertex sources for the pasted vertices.
	 * @return MeshTopologyEdit? Built edit, or null if construction fails.
	 */
	fun editWith(sources: List<VertexSource>): MeshTopologyEdit? {
		val everySource = keptSources + sources.mapIndexed { index, source -> takenOver[index]?.let { vertexIndex -> VertexSource.FromOld(vertexIndex) } ?: source }

		return editedMesh(mesh, remapPerVertex(mesh.positions, everySource, mesh.vertexCount), uvs, triangles, edges, everySource)?.let { newMesh -> MeshTopologyEdit(newMesh, everySource) }
	}

	val blended = editWith(blends) ?: return null
	val edit = if (skinFollowsTopologyEdit(drawable.id, blended, joinRestsOf)) blended else editWith(blends.map { blend -> blend.heaviestAlone() }) ?: return null
	val elements = pasted.mapTo(LinkedHashSet<MeshElement>()) { index -> MeshElement.Vertex(firstPasted + index) }

	return VertexPaste(
		drawable.id,
		TopologyOpResult(edit, elements),
		places,
		outsideArtCountOf(drawable, uvs.copyOfRange(firstPasted * 2, uvs.size)),
		canReplaceMesh,
		gluedOffFaces = gluedOnFaces.toSet() - takenOver.values.toSet(),
	)
}

/**
 * Greedily pairs each glued vertex with the closest eligible pasted vertex within [GLUE_TAKEOVER_DISTANCE].
 *
 * @param List<Int>  glued  Glued vertex indices on the target mesh.
 * @param FloatArray world  Target mesh world positions.
 * @param IntArray   takers Pasted vertex positions eligible to take over glue.
 * @param FloatArray places Pasted vertex world positions.
 * @return Map<Int, Int> Map from pasted position index to taken-over glued vertex index.
 */
private fun glueTakenOver(glued: List<Int>, world: FloatArray, takers: IntArray, places: FloatArray): Map<Int, Int> {
	val within =
		glued.flatMap { vertexIndex ->
			takers
				.map { index -> Triple(hypot((places[index * 2] - world[vertexIndex * 2]).toDouble(), (places[index * 2 + 1] - world[vertexIndex * 2 + 1]).toDouble()), index, vertexIndex) }
				.filter { (distance) -> distance <= GLUE_TAKEOVER_DISTANCE }
		}
	val takenOver = LinkedHashMap<Int, Int>()
	val taken = HashSet<Int>()

	for ((_, index, vertexIndex) in within.sortedBy { (distance) -> distance }) {
		if (index !in takenOver && taken.add(vertexIndex)) {
			takenOver[index] = vertexIndex
		}
	}

	return takenOver
}

/**
 * Collapses this blend to weight 1 on its heaviest contributing vertex.
 *
 * @return VertexSource.Weighted Single-vertex source.
 */
private fun VertexSource.Weighted.heaviestAlone(): VertexSource.Weighted = VertexSource.Weighted(intArrayOf(oldIndices[weights.indices.maxBy { term -> weights[term] }]), floatArrayOf(1f))

/**
 * Offsets every index in this array by [first].
 *
 * @param Int first Index offset.
 * @return IntArray Shifted indices.
 */
private fun IntArray.shiftedBy(first: Int): IntArray = IntArray(size) { index -> this[index] + first }

/**
 * Counts how many stored UVs fall outside [drawable]'s artwork bounds by more than [ART_EDGE_TOLERANCE].
 *
 * @param Drawable   drawable Target drawable.
 * @param FloatArray uvs      Stored mesh UVs.
 * @return Int Out-of-bounds count, or 0 if no tile is bound.
 */
private fun PuppetModel.outsideArtCountOf(drawable: Drawable, uvs: FloatArray): Int {
	val tile = drawable.atlasTileId?.let(atlas.tileById::get) ?: return 0
	val inArt = applyAffine(uvs, atlas.storedToArtAffineForTile(tile.id) ?: return 0)

	return (0 until inArt.size / 2).count { index ->
		listOf(inArt[index * 2] * tile.width to tile.width, inArt[index * 2 + 1] * tile.height to tile.height).any { (place, size) -> place < -ART_EDGE_TOLERANCE || place > size + ART_EDGE_TOLERANCE }
	}
}