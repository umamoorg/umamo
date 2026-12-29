package org.umamo.edit.mesh

import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.change.MeshChange
import org.umamo.geometry.mesh.PlanarTriangleMesh
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.invertAffine
import org.umamo.runtime.model.storedToArtAffineForTile

/*
 * Replaces a drawable's mesh with one generated from its artwork while transferring the existing rig.
 *
 * Both the generated mesh and the old mesh are mapped into the tile's art-pixel frame so rest-space
 * moves do not interfere.  Vertex transfer rules:
 *   - Pinned vertices (glued and referenced by a triangle) copy geometry, deltas, UV, and glue pairs.
 *   - Carried vertices (glued but unreferenced) are appended after generated vertices with their glue pairs.
 *   - Exact matches on old vertices copy values without claiming glue.
 *   - Interior vertices barycentrically blend their enclosing triangle's corners.
 *   - Exterior vertices clamp deltas to the nearest boundary point and extrapolate geometry via MeshSurface.
 *
 * New UVs are lowered back to the stored frame, and triangles preserve the old mesh's winding in art space.
 */

/** Why a drawable's mesh cannot be generated from its art. */
enum class RegenerationRefusal {
	/** The drawable is missing or has no mesh. */
	NoMesh,

	/** The drawable samples no atlas tile, so there is no art to mesh. */
	NoTile,

	/** Tile has zero size or an uninvertible stored-to-art mapping. */
	NoArtFrame,

	/** Old mesh arrays are malformed, have zero art-frame area, or are too small to extrapolate. */
	DegenerateOldMesh,

	/** Generated mesh does not match the prepared input (model changed or pins moved). */
	PinMismatch,

	/** More than half of the surface vertices are glued, so regenerating would sever weld continuity. */
	GluedThroughout,

	/** Drawable is skinned; regenerating would blend vertices weighted to different bones. */
	Skinned,
}

/** Prepared input for meshing one drawable, or the reason it cannot be regenerated. */
sealed interface RegenerationInput {
	/**
	 * Meshing input and art-space guide data for a drawable.  Plain class because it holds arrays.
	 *
	 * @property DrawableId  drawableId            The drawable id.
	 * @property AtlasTileId tileId                The tile whose artwork to mesh.
	 * @property Int         tileWidth             Tile width in art pixels.
	 * @property Int         tileHeight            Tile height in art pixels.
	 * @property DoubleArray pinPoints             Pinned vertex coordinates (x0, y0, ...) in art pixels.
	 * @property IntArray    pinnedOldVertices     Ascending old vertex indices corresponding to [pinPoints].
	 * @property IntArray    carriedOldVertices    Ascending glued old vertices unused by any triangle, appended after generated vertices.
	 * @property DoubleArray pinSurroundings       Old triangles referencing a pin (six coordinates each) in art pixels.
	 * @property FloatArray  oldVertexPoints       All old vertices (x0, y0, ...) in art pixels.
	 * @property IntArray    referencedOldVertices Ascending old vertices referenced by at least one triangle.
	 */
	class Ready(
		val drawableId: DrawableId,
		val tileId: AtlasTileId,
		val tileWidth: Int,
		val tileHeight: Int,
		val pinPoints: DoubleArray,
		val pinnedOldVertices: IntArray,
		val carriedOldVertices: IntArray,
		val pinSurroundings: DoubleArray,
		val oldVertexPoints: FloatArray,
		val referencedOldVertices: IntArray,
	) : RegenerationInput

	/**
	 * The drawable cannot be regenerated.
	 *
	 * @property RegenerationRefusal refusal Why.
	 */
	data class Refused(val refusal: RegenerationRefusal) : RegenerationInput
}

/** Outcome of transferring a drawable's rig onto a generated mesh. */
sealed interface MeshRegeneration {
	/**
	 * Replacement topology edit ready to commit.  Plain class because it holds an array.
	 *
	 * @property MeshTopologyEdit edit                 The edit.
	 * @property IntArray         extrapolatedVertices Ascending indices of generated vertices placed outside the old mesh.
	 */
	class Built(val edit: MeshTopologyEdit, val extrapolatedVertices: IntArray) : MeshRegeneration

	/**
	 * The rig could not be carried over.
	 *
	 * @property RegenerationRefusal refusal Why.
	 */
	data class Refused(val refusal: RegenerationRefusal) : MeshRegeneration
}

/**
 * Prepares meshing input for [drawableId], or returns a refusal before meshing runs.
 *
 * @param DrawableId drawableId The drawable id.
 * @return RegenerationInput The prepared input or refusal.
 */
fun PuppetModel.regenerationInputFor(drawableId: DrawableId): RegenerationInput =
	when (val source = prepareSource(drawableId)) {
		is SourcePreparation.Unusable -> RegenerationInput.Refused(source.refusal)
		is SourcePreparation.Prepared -> source.input
	}

/**
 * Transfers [input.drawableId]'s rig onto [generated] after re-validating that the model and pins still match.
 *
 * @param RegenerationInput.Ready input     The input used to generate [generated].
 * @param PlanarTriangleMesh      generated The generated mesh in tile art pixels.
 * @return MeshRegeneration The topology edit or refusal.
 */
fun PuppetModel.meshRegeneration(input: RegenerationInput.Ready, generated: PlanarTriangleMesh): MeshRegeneration {
	val source =
		when (val preparation = prepareSource(input.drawableId)) {
			is SourcePreparation.Unusable -> return MeshRegeneration.Refused(preparation.refusal)
			is SourcePreparation.Prepared -> preparation
		}

	if (!source.input.matches(input) || !keepsPins(generated, input)) {
		return MeshRegeneration.Refused(RegenerationRefusal.PinMismatch)
	}

	return transfer(source, generated) ?: MeshRegeneration.Refused(RegenerationRefusal.DegenerateOldMesh)
}

/**
 * Commits generated mesh topology edits as one undo step and clears element selections on replaced meshes.
 *
 * @param Map<DrawableId, MeshTopologyEdit> edits Edits keyed by drawable id.
 * @return Boolean True if a step was recorded.
 */
fun EditorSession.commitMeshRegenerate(edits: Map<DrawableId, MeshTopologyEdit>): Boolean {
	if (edits.isEmpty()) {
		return false
	}

	val base = model.value
	val newModel = base.withMeshTopologyEdits(edits) ?: return false

	return commitGeneratedMeshes(base, newModel, edits.keys.toList())
}

/**
 * Commits a precomputed model containing generated meshes as one undo step if [base] is still current,
 * clearing element selections and remembered elements for [drawableIds].
 *
 * @param PuppetModel        base        Model generation started from.
 * @param PuppetModel        generated   Resulting model with generated meshes.
 * @param List<DrawableId>   drawableIds Target drawables.
 * @param MeshGenerationKind kind        Generation kind selecting the history label.
 * @return Boolean True if a step was recorded.
 */
fun EditorSession.commitGeneratedMeshes(base: PuppetModel, generated: PuppetModel, drawableIds: List<DrawableId>, kind: MeshGenerationKind = MeshGenerationKind.FromArt): Boolean {
	if (model.value !== base || generated === base) {
		return false
	}

	val targets = drawableIds.mapTo(HashSet()) { drawableId -> ElementOwner.Drawable(drawableId) }
	commitStep(
		generationChangeOf(kind, drawableIds),
		model = generated,
		meshSelection = MeshSelectionOps.clearElementsOf(meshSelection.value, targets),
	)
	elementMemory.forget(targets)

	return true
}

/**
 * Records a no-op mesh generation step if [base] is still current so the adjustment strip can open
 * and rerun over it via [amendLastCommit].
 *
 * @param PuppetModel        base        Model generation started from.
 * @param List<DrawableId>   drawableIds Target drawables.
 * @param MeshGenerationKind kind        Generation kind selecting the history label.
 * @return Boolean True if the step was recorded.
 */
fun EditorSession.commitUnchangedGeneration(base: PuppetModel, drawableIds: List<DrawableId>, kind: MeshGenerationKind = MeshGenerationKind.FromArt): Boolean {
	if (model.value !== base) {
		return false
	}

	commitStep(generationChangeOf(kind, drawableIds), model = base)

	return true
}

/** What a mesh generation makes, which names its undo step. */
enum class MeshGenerationKind {
	/** Meshes generated from the art's shape (Generate Mesh from Art). */
	FromArt,

	/** Quads over the art's bounds (Generate Quad Mesh). */
	Quad,
}

/**
 * The change a mesh generation records.
 *
 * @param MeshGenerationKind kind        What the meshes were generated as.
 * @param List<DrawableId>   drawableIds Every drawable the operation targets.
 * @return MeshChange The change.
 */
private fun generationChangeOf(kind: MeshGenerationKind, drawableIds: List<DrawableId>): MeshChange =
	when (kind) {
		MeshGenerationKind.FromArt -> MeshChange.GenerateFromArt(drawableIds)
		MeshGenerationKind.Quad -> MeshChange.GenerateQuad(drawableIds)
	}

/** A drawable's old mesh made ready for a transfer, or why it cannot be. */
private sealed interface SourcePreparation {
	/**
	 * The old mesh and its art frame; its vertices in art pixels, and those some triangle uses, are the
	 * input's ([RegenerationInput.Ready.oldVertexPoints], [RegenerationInput.Ready.referencedOldVertices]).
	 *
	 * @property DrawableMesh            mesh        The old mesh.
	 * @property FloatArray              artToStored Maps art-frame UVs to the stored frame.
	 * @property RegenerationInput.Ready input       The input this preparation answers with.
	 */
	class Prepared(
		val mesh: DrawableMesh,
		val artToStored: FloatArray,
		val input: RegenerationInput.Ready,
	) : SourcePreparation

	/**
	 * The drawable cannot be regenerated.
	 *
	 * @property RegenerationRefusal refusal Why.
	 */
	class Unusable(val refusal: RegenerationRefusal) : SourcePreparation
}

/**
 * Checks a drawable's mesh and tile and lays the mesh out in art pixels.
 *
 * @param DrawableId drawableId The drawable.
 * @return SourcePreparation The prepared source, or why it is unusable.
 */
private fun PuppetModel.prepareSource(drawableId: DrawableId): SourcePreparation {
	val drawable = drawables.firstOrNull { candidate -> candidate.id == drawableId } ?: return SourcePreparation.Unusable(RegenerationRefusal.NoMesh)
	val mesh = drawable.mesh ?: return SourcePreparation.Unusable(RegenerationRefusal.NoMesh)

	if (drawable.skin != null) {
		return SourcePreparation.Unusable(RegenerationRefusal.Skinned)
	}

	val tileId = drawable.atlasTileId ?: return SourcePreparation.Unusable(RegenerationRefusal.NoTile)
	val tile = atlas.tileById[tileId] ?: return SourcePreparation.Unusable(RegenerationRefusal.NoTile)

	// Unplaced tiles yield an identity stored-to-art map regardless of size, so validate dimensions explicitly.
	if (tile.width <= 0 || tile.height <= 0) {
		return SourcePreparation.Unusable(RegenerationRefusal.NoArtFrame)
	}

	val storedToArt = atlas.storedToArtAffineForTile(tileId) ?: return SourcePreparation.Unusable(RegenerationRefusal.NoArtFrame)
	val artToStored = invertAffine(storedToArt) ?: return SourcePreparation.Unusable(RegenerationRefusal.NoArtFrame)

	if (!isWellFormed(mesh)) {
		return SourcePreparation.Unusable(RegenerationRefusal.DegenerateOldMesh)
	}

	val rasterPoints = rasterPointsOf(mesh, storedToArt, tile.width, tile.height)

	if (!hasAreaInArtFrame(rasterPoints, mesh.indices)) {
		return SourcePreparation.Unusable(RegenerationRefusal.DegenerateOldMesh)
	}

	val vertexCount = mesh.vertexCount
	val pinned = BooleanArray(vertexCount)
	val glued = gluedVerticesOf(drawableId, vertexCount)
	glued.forEach { vertex -> pinned[vertex] = true }
	val referenced = verticesUsedBy(mesh.indices, vertexCount)
	val (pinnedUsed, pinnedUnused) = glued.partition(referenced.toHashSet()::contains)
	val pinnedOldVertices = pinnedUsed.toIntArray()
	val carriedOldVertices = pinnedUnused.toIntArray()
	val pinPoints = DoubleArray(2 * pinnedOldVertices.size)

	for ((pin, vertex) in pinnedOldVertices.withIndex()) {
		pinPoints[2 * pin] = rasterPoints[2 * vertex].toDouble()
		pinPoints[2 * pin + 1] = rasterPoints[2 * vertex + 1].toDouble()
	}

	if (2 * pinnedOldVertices.size > referenced.size) {
		return SourcePreparation.Unusable(RegenerationRefusal.GluedThroughout)
	}

	val pinSurroundings = surroundingsOf(rasterPoints, mesh.indices, pinned)
	val input = RegenerationInput.Ready(drawableId, tileId, tile.width, tile.height, pinPoints, pinnedOldVertices, carriedOldVertices, pinSurroundings, rasterPoints, referenced)

	return SourcePreparation.Prepared(mesh, artToStored, input)
}

/**
 * The old triangles that use at least one pinned vertex, each once, in art pixels.
 *
 * @param FloatArray   rasterPoints The old vertices in art pixels.
 * @param IntArray     triangles    The old triangles.
 * @param BooleanArray pinned       Which old vertices a glue pair names.
 * @return DoubleArray The triangles, six coordinates each.
 */
private fun surroundingsOf(rasterPoints: FloatArray, triangles: IntArray, pinned: BooleanArray): DoubleArray {
	val surroundings = ArrayList<Double>()

	for (triangle in 0 until triangles.size / 3) {
		val corners = intArrayOf(triangles[3 * triangle], triangles[3 * triangle + 1], triangles[3 * triangle + 2])

		if (corners.none { corner -> pinned[corner] }) {
			continue
		}

		for (corner in corners) {
			surroundings.add(rasterPoints[2 * corner].toDouble())
			surroundings.add(rasterPoints[2 * corner + 1].toDouble())
		}
	}

	return surroundings.toDoubleArray()
}

/**
 * Whether a mesh's arrays agree with each other: whole pairs, a UV per vertex, whole triangles, every
 * corner a vertex.
 *
 * @param DrawableMesh mesh The mesh.
 * @return Boolean True when the arrays are consistent.
 */
internal fun isWellFormed(mesh: DrawableMesh): Boolean {
	if (mesh.positions.size % 2 != 0 || mesh.uvs.size != mesh.positions.size || mesh.indices.size % 3 != 0 || mesh.indices.isEmpty()) {
		return false
	}

	return mesh.indices.all { corner -> corner in 0 until mesh.vertexCount }
}

/**
 * Maps a mesh's stored UVs into tile art pixels.  Shared by pin extraction and transfer so both match bit-for-bit.
 *
 * @param DrawableMesh mesh        The mesh.
 * @param FloatArray   storedToArt Stored-to-art UV affine transform.
 * @param Int          tileWidth   Tile width in pixels.
 * @param Int          tileHeight  Tile height in pixels.
 * @return FloatArray Interleaved (x, y) pixel coordinates.
 */
private fun rasterPointsOf(mesh: DrawableMesh, storedToArt: FloatArray, tileWidth: Int, tileHeight: Int): FloatArray {
	val artUvs = applyAffine(mesh.uvs, storedToArt)

	return FloatArray(artUvs.size) { component ->
		val size = if (component % 2 == 0) tileWidth else tileHeight

		(artUvs[component].toDouble() * size).toFloat()
	}
}

/**
 * Whether any triangle has area, decided exactly.
 *
 * @param FloatArray points    The vertices.
 * @param IntArray   triangles The triangles.
 * @return Boolean True when at least one triangle is not degenerate.
 */
private fun hasAreaInArtFrame(points: FloatArray, triangles: IntArray): Boolean {
	for (triangle in 0 until triangles.size / 3) {
		if (signedDoubleArea(points, triangles, triangle) != 0.0) {
			return true
		}
	}

	return false
}

/**
 * Whether a fresh input still describes the same drawable, tile, and pins as the one a mesh was made for.
 *
 * @param RegenerationInput.Ready other The input the mesh was made for.
 * @return Boolean True when they agree.
 */
private fun RegenerationInput.Ready.matches(other: RegenerationInput.Ready): Boolean =
	drawableId == other.drawableId &&
		tileId == other.tileId &&
		tileWidth == other.tileWidth &&
		tileHeight == other.tileHeight &&
		pinnedOldVertices.contentEquals(other.pinnedOldVertices) &&
		pinPoints.contentEquals(other.pinPoints) &&
		carriedOldVertices.contentEquals(other.carriedOldVertices) &&
		pinSurroundings.contentEquals(other.pinSurroundings)

/**
 * Whether a generated mesh kept every pin as a vertex at exactly the point it was given.
 *
 * @param PlanarTriangleMesh      generated The generated mesh.
 * @param RegenerationInput.Ready input     The input it was made for.
 * @return Boolean True when every pin is where it was given.
 */
private fun keepsPins(generated: PlanarTriangleMesh, input: RegenerationInput.Ready): Boolean {
	if (generated.pinVertices.size != input.pinnedOldVertices.size) {
		return false
	}

	for (pin in generated.pinVertices.indices) {
		val vertex = generated.pinVertices[pin]

		if (generated.positions[2 * vertex] != input.pinPoints[2 * pin].toFloat() || generated.positions[2 * vertex + 1] != input.pinPoints[2 * pin + 1].toFloat()) {
			return false
		}
	}

	return true
}

/**
 * Builds the replacement mesh and the vertex sources.
 *
 * @param SourcePreparation.Prepared source    The prepared old mesh.
 * @param PlanarTriangleMesh         generated The generated mesh, pins already checked.
 * @return MeshRegeneration.Built? The edit, or null when a vertex outside the old mesh has no neighbourhood to extrapolate from.
 */
private fun transfer(source: SourcePreparation.Prepared, generated: PlanarTriangleMesh): MeshRegeneration.Built? {
	val oldMesh = source.mesh
	val rasterPoints = source.input.oldVertexPoints
	val sharedBase = oldMesh.localPositions === oldMesh.positions
	val generatedCount = generated.vertexCount
	val carried = source.input.carriedOldVertices
	val newCount = generatedCount + carried.size
	val sources = arrayOfNulls<VertexSource>(newCount)
	val newPositions = FloatArray(2 * newCount)
	val newLocal = if (sharedBase) newPositions else FloatArray(2 * newCount)
	// The stored UV each new vertex copies from an old one, or -1 for a UV lowered from its art point.
	val copiedUvFrom = IntArray(newCount) { -1 }
	val extrapolated = ArrayList<Int>()

	// Process pins first so pinned vertices keep their old identities and glue pairs.
	val pinnedOldByNew = arrayOfNulls<MutableList<Int>>(generatedCount)

	for (pin in generated.pinVertices.indices) {
		val newVertex = generated.pinVertices[pin]
		val oldVertices = pinnedOldByNew[newVertex] ?: mutableListOf<Int>().also { created -> pinnedOldByNew[newVertex] = created }
		oldVertices.add(source.input.pinnedOldVertices[pin])
	}

	for (vertex in 0 until generatedCount) {
		val oldVertices = pinnedOldByNew[vertex] ?: continue
		sources[vertex] = if (oldVertices.size == 1) VertexSource.FromOld(oldVertices[0]) else VertexSource.AverageOf(oldVertices.toList())
		averageInto(newPositions, vertex, oldMesh.positions, oldVertices)

		if (!sharedBase) {
			averageInto(newLocal, vertex, oldMesh.localPositions, oldVertices)
		}

		copiedUvFrom[vertex] = oldVertices[0]
	}

	val surface =
		MeshSurface(rasterPoints, oldMesh.indices, source.input.referencedOldVertices, if (sharedBase) listOf(oldMesh.positions) else listOf(oldMesh.positions, oldMesh.localPositions))
	val newArrays = if (sharedBase) listOf(newPositions) else listOf(newPositions, newLocal)

	for (vertex in 0 until generatedCount) {
		if (sources[vertex] != null) {
			continue
		}

		val place = surface.placeOf(generated.positions[2 * vertex], generated.positions[2 * vertex + 1]) ?: return null

		if (!surface.carryInto(newArrays, vertex, place)) {
			return null
		}

		sources[vertex] = place.source
		copiedUvFrom[vertex] = place.vertex ?: -1

		if (place.isOutside) {
			extrapolated.add(vertex)
		}
	}

	// Append carried (glued, unreferenced) vertices after generated vertices.
	for ((offset, oldVertex) in carried.withIndex()) {
		val vertex = generatedCount + offset
		sources[vertex] = VertexSource.FromOld(oldVertex)
		copyInto(newPositions, vertex, oldMesh.positions, oldVertex)

		if (!sharedBase) {
			copyInto(newLocal, vertex, oldMesh.localPositions, oldVertex)
		}

		copiedUvFrom[vertex] = oldVertex
	}

	val newUvs = newUvsOf(generated, source, copiedUvFrom)
	val newIndices = trianglesFacingAs(generated.triangles, generated.positions, oldMesh.indices, rasterPoints)
	val newMesh =
		if (sharedBase) {
			DrawableMesh.withLocalEqualToCanvas(newPositions, newUvs, newIndices)
		} else {
			DrawableMesh(newPositions, newLocal, newUvs, newIndices)
		}
	val vertexSources = sources.map { vertexSource -> vertexSource ?: return null }

	return MeshRegeneration.Built(MeshTopologyEdit(newMesh, vertexSources), extrapolated.toIntArray())
}

/**
 * Writes one new vertex's pair as the mean of several old vertices' pairs.
 *
 * @param FloatArray target     The new array.
 * @param Int        vertex     The new vertex.
 * @param FloatArray old        The old array.
 * @param List<Int>  oldIndices The old vertices.
 */
private fun averageInto(target: FloatArray, vertex: Int, old: FloatArray, oldIndices: List<Int>) {
	if (oldIndices.size == 1) {
		copyInto(target, vertex, old, oldIndices[0])

		return
	}

	var sumX = 0.0
	var sumY = 0.0

	for (oldIndex in oldIndices) {
		sumX += old[2 * oldIndex]
		sumY += old[2 * oldIndex + 1]
	}

	target[2 * vertex] = (sumX / oldIndices.size).toFloat()
	target[2 * vertex + 1] = (sumY / oldIndices.size).toFloat()
}

/**
 * Copies one old vertex's pair into a new vertex.
 *
 * @param FloatArray target   The new array.
 * @param Int        vertex   The new vertex.
 * @param FloatArray old      The old array.
 * @param Int        oldIndex The old vertex.
 */
private fun copyInto(target: FloatArray, vertex: Int, old: FloatArray, oldIndex: Int) {
	target[2 * vertex] = old[2 * oldIndex]
	target[2 * vertex + 1] = old[2 * oldIndex + 1]
}

/**
 * Builds stored UVs for the new mesh by copying UVs for matched old vertices and lowering generated
 * art-space coordinates back through [source.artToStored].
 *
 * @param PlanarTriangleMesh         generated    The generated mesh.
 * @param SourcePreparation.Prepared source       The prepared old mesh.
 * @param IntArray                   copiedUvFrom Old vertex index to copy UV from, or -1 to lower from art space.
 * @return FloatArray Interleaved (u, v) coordinates.
 */
private fun newUvsOf(generated: PlanarTriangleMesh, source: SourcePreparation.Prepared, copiedUvFrom: IntArray): FloatArray {
	val width = source.input.tileWidth.toDouble()
	val height = source.input.tileHeight.toDouble()
	val generatedComponents = generated.positions.size
	val artUvs =
		FloatArray(2 * copiedUvFrom.size) { component ->
			if (component < generatedComponents) {
				(generated.positions[component] / if (component % 2 == 0) width else height).toFloat()
			} else {
				0f
			}
		}
	val storedUvs = applyAffine(artUvs, source.artToStored)

	for (vertex in copiedUvFrom.indices) {
		if (copiedUvFrom[vertex] >= 0) {
			copyInto(storedUvs, vertex, source.mesh.uvs, copiedUvFrom[vertex])
		}
	}

	return storedUvs
}