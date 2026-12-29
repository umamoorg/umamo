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
 * Copied vertices put into a mesh.
 *
 * In the mesh they were copied from they are copies of the original vertices, with what those hold now.  In any other
 * they are new vertices of that mesh, which move with it: each blends the keys, blend shapes, and weights of the mesh
 * where it lands, and gets the texture coordinates of the art there.
 *
 * They can also take the place of that other mesh.  They move the same way then, and its glue goes to the ones that are
 * where its glued vertices were.  A glued vertex with none there stays in the mesh without a face, since the glue would
 * be lost with it, and the drawable it is glued to still follows it.
 */

/** How far past its art, in the art's own pixels, a vertex is before it counts as outside.  A mesh cut to the art's edge rounds by less. */
private const val ART_EDGE_TOLERANCE = 0.1f

/** How close to a glued vertex of the mesh it replaces, in pixels, a pasted one is to take over its glue. */
private const val GLUE_TAKEOVER_DISTANCE = 0.05

/**
 * What a paste of vertices does with a mesh they were not copied from.
 *
 * @property String choiceKey The key the strip's Existing Mesh row stores for it.
 */
enum class ExistingMesh(val choiceKey: String) {
	/** The pasted vertices are added to it. */
	Keep("keep"),

	/** The pasted vertices take its place. */
	Replace("replace"),
}

/**
 * Copied vertices ready to go into a mesh.
 *
 * @property DrawableId       drawableId      The drawable whose mesh it is.
 * @property TopologyOpResult result          The edit that puts them in, the last vertices of the mesh.  It has them on the
 *   mesh, and not yet at [places].
 * @property FloatArray       places          Where each is to be drawn at the default pose, x right and z up.
 * @property Int              outsideArtCount How many of them are past the edge of the drawable's art.  None for a mesh they
 *   were copied from, or a drawable whose art is not known.
 * @property Boolean          canReplaceMesh  Whether they can take the place of the mesh: they have a face, and it is not the
 *   one they were copied from.
 * @property Set<Int>         gluedOffFaces   The glued vertices that this paste leaves without a face, as the mesh numbered
 *   them before.
 */
class VertexPaste(
	val drawableId: DrawableId,
	val result: TopologyOpResult,
	val places: FloatArray,
	val outsideArtCount: Int = 0,
	val canReplaceMesh: Boolean = false,
	val gluedOffFaces: Set<Int> = emptySet(),
) {
	/** The index of the first pasted vertex in the edited mesh. */
	val firstPasted: Int get() = result.edit.newMesh.vertexCount - places.size / 2
}

/**
 * Works out a paste of copied vertices, with their faces and edges, into a drawable's mesh.
 *
 * They go where they were drawn at the copy.  From another document that is as far from the world origin as there.
 *
 * @param DrawableId   drawableId          The drawable.
 * @param VertexCopy   copy                The vertices.
 * @param Boolean      fromAnotherDocument Whether they were copied in another document, whose ids mean nothing here.
 * @param FloatArray   world               Where each vertex of the drawable's mesh is drawn at the default pose, x right and z
 *   up.
 * @param Function     joinRestsOf         Where each vertex of that mesh would rest under a deformer it is not weighted to
 *   (x, y pairs; NaN if unreachable), or null if unavailable.
 * @param ExistingMesh existingMesh        What becomes of the mesh.  It is always kept when it is the one they were copied
 *   from, or when they have no face.
 * @return VertexPaste? The paste, or null when the mesh has no face large enough to put anything on.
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

	return pasteOnto(drawable, mesh, copy, FloatArray(copy.world.size) { component -> copy.world[component] + if (component % 2 == 0) right else up }, world, joinRestsOf, existingMesh)
}

/**
 * The paste into a mesh the vertices are not from.
 *
 * Where a deformer has no place for a vertex that is to be blended with its members, every pasted vertex takes all it
 * holds from the one vertex it is nearest to by weight instead, which needs no such place.
 *
 * @param Drawable     drawable     The drawable.
 * @param DrawableMesh mesh         Its mesh.
 * @param VertexCopy   copy         The vertices.
 * @param FloatArray   places       Where they go.
 * @param FloatArray   world        Where the mesh's vertices are drawn.
 * @param Function     joinRestsOf  Rests for vertices of the mesh as in [vertexPasteInto].
 * @param ExistingMesh existingMesh What becomes of the mesh, as in [vertexPasteInto].
 * @return VertexPaste? The paste, or null when the mesh has no face large enough to put anything on.
 */
private fun PuppetModel.pasteOnto(
	drawable: Drawable,
	mesh: DrawableMesh,
	copy: VertexCopy,
	places: FloatArray,
	world: FloatArray,
	joinRestsOf: (DeformerId) -> FloatArray?,
	existingMesh: ExistingMesh,
): VertexPaste? {
	if (!isWellFormed(mesh)) {
		return null
	}

	val onFaces = verticesUsedBy(mesh.indices, mesh.vertexCount)
	val canReplaceMesh = copy.triangles.isNotEmpty()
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
	 * The edit that gives the pasted vertices what [sources] name, but for those that take over a glued vertex and with it
	 * all that one holds.
	 *
	 * @param List<VertexSource> sources One per pasted vertex.
	 * @return MeshTopologyEdit? The edit, or null when it can't be made.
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
 * Which pasted vertices take over the glue of a vertex they land on.  Each takes over one at most, and the closest pairs
 * go first.
 *
 * @param List<Int>  glued  The glued vertices.
 * @param FloatArray world  Where the mesh's vertices are drawn.
 * @param IntArray   takers The pasted vertices that can take over glue, as places in the copy.
 * @param FloatArray places Where the pasted vertices go.
 * @return Map<Int, Int> The glued vertex each one takes over, by its place in the copy.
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
 * This blend with all of its weight on the vertex that has the most.
 *
 * @return VertexSource.Weighted The blend of one vertex.
 */
private fun VertexSource.Weighted.heaviestAlone(): VertexSource.Weighted = VertexSource.Weighted(intArrayOf(oldIndices[weights.indices.maxBy { term -> weights[term] }]), floatArrayOf(1f))

/**
 * These vertex indices, counted from another first vertex.
 *
 * @param Int first The index the vertex at 0 has.
 * @return IntArray The indices.
 */
private fun IntArray.shiftedBy(first: Int): IntArray = IntArray(size) { index -> this[index] + first }

/**
 * How many texture coordinates are past the edge of a drawable's art.
 *
 * @param Drawable   drawable The drawable.
 * @param FloatArray uvs      The texture coordinates, as its mesh stores them.
 * @return Int How many, 0 when the drawable has no tile to go by.
 */
private fun PuppetModel.outsideArtCountOf(drawable: Drawable, uvs: FloatArray): Int {
	val tile = drawable.atlasTileId?.let(atlas.tileById::get) ?: return 0
	val inArt = applyAffine(uvs, atlas.storedToArtAffineForTile(tile.id) ?: return 0)

	return (0 until inArt.size / 2).count { index ->
		listOf(inArt[index * 2] * tile.width to tile.width, inArt[index * 2 + 1] * tile.height to tile.height).any { (place, size) -> place < -ART_EDGE_TOLERANCE || place > size + ART_EDGE_TOLERANCE }
	}
}