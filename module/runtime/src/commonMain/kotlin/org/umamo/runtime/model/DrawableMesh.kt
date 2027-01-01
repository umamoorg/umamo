package org.umamo.runtime.model

/** The two triangles a birth quad is always wound with: corners in the order left-top, right-top, right-bottom, left-bottom. */
private val BIRTH_QUAD_INDICES = intArrayOf(0, 1, 2, 0, 2, 3)

/**
 * An art mesh's static geometry: interleaved positions, [uvs], triangle [indices], and [looseEdges].
 *
 * [positions] is the canvas-space editable mesh (`CArtMeshSource.positions` / `GEditableMesh2.point`),
 * used by canvas-facing code (thumbnails, birth-quad check, atlas fit) and never read by evaluation.
 * [localPositions] is the mesh in its keyform space (the parent deformer's space, or canvas space when
 * unparented) and serves as the base for `p = localPositions + Σ wᵢ·Δᵢ`, keeping float32 deltas at the
 * keyforms' own magnitude.  For unparented drawables the two typically share one array
 * ([withLocalEqualToCanvas]).
 *
 * [defaultPositions] is the reset target in the same space as [localPositions].  Reshaping leaves it
 * unchanged; whole-object moves, vertex renumbering, and reparenting carry it along.  Editing data only.
 *
 * A plain `class` rather than a `data class` because array fields have identity-based `equals`.
 *
 * @property FloatArray positions        The canvas-space editable mesh.
 * @property FloatArray localPositions   The keyform-space base the deltas are measured from, [positions]' length.
 * @property FloatArray uvs              The texture coordinates.
 * @property IntArray   indices          The triangle indices.
 * @property IntArray   looseEdges       Vertex index pairs for edges belonging to no triangle, ordered low index first with no duplicates.
 * @property FloatArray defaultPositions The keyform-space base the mesh goes back to, [localPositions]' length; the base itself for a new mesh.
 */
class DrawableMesh(
	val positions: FloatArray,
	val localPositions: FloatArray,
	val uvs: FloatArray,
	val indices: IntArray,
	val looseEdges: IntArray = NO_LOOSE_EDGES,
	val defaultPositions: FloatArray = localPositions,
) {
	init {
		require(localPositions.size == positions.size) { "localPositions holds ${localPositions.size} components against ${positions.size} positions" }
		require(defaultPositions.size == localPositions.size) { "defaultPositions holds ${defaultPositions.size} components against ${localPositions.size} local positions" }
		require(looseEdges.size % 2 == 0) { "${looseEdges.size} loose edge vertices do not make whole edges" }
	}

	/** Vertex count - two floats (x, y) per vertex. */
	val vertexCount: Int get() = positions.size / 2

	/** Triangle (polygon) count - three indices per triangle. */
	val triangleCount: Int get() = indices.size / 3

	/** Whether the mesh already has its default form: [defaultPositions] holds what [localPositions] does. */
	val isAtDefaultForm: Boolean get() = defaultPositions === localPositions || defaultPositions.contentEquals(localPositions)

	/**
	 * Returns whether two meshes share the same vertex count, triangles, and loose edges, ignoring vertex positions.
	 *
	 * @param DrawableMesh other The mesh to compare against.
	 * @return Boolean True when topology matches.
	 */
	fun isConnectedLike(other: DrawableMesh): Boolean =
		vertexCount == other.vertexCount && indices.contentEquals(other.indices) && looseEdges.contentEquals(other.looseEdges)

	/**
	 * This mesh with [newUvs] in place of its texture coordinates, every position array shared.
	 *
	 * @param FloatArray newUvs The new texture coordinates.
	 * @return DrawableMesh The mesh.
	 */
	fun withUvs(newUvs: FloatArray): DrawableMesh = DrawableMesh(positions, localPositions, newUvs, indices, looseEdges, defaultPositions)

	/**
	 * Returns this mesh with updated vertex positions, sharing UVs, indices, and loose edges.  The default form has no
	 * default value here, so each caller says whether its edit keeps it, moves it ([defaultMovedWith]), or replaces it.
	 *
	 * @param FloatArray newPositions        The new canvas positions.
	 * @param FloatArray newLocalPositions   The new keyform-space base.
	 * @param FloatArray newDefaultPositions The new default form.
	 * @return DrawableMesh The updated mesh.
	 */
	fun withPositions(newPositions: FloatArray, newLocalPositions: FloatArray, newDefaultPositions: FloatArray): DrawableMesh =
		DrawableMesh(newPositions, newLocalPositions, uvs, indices, looseEdges, newDefaultPositions)

	/**
	 * The default form after an edit that carries it along with the base: [newLocalPositions] itself for a mesh at its
	 * default form, so the two keep sharing one array, and otherwise the default form through [map].
	 *
	 * @param FloatArray newLocalPositions The base after the edit.
	 * @param Function   map               Puts the default form through the same edit, as a fresh array.
	 * @return FloatArray The new default form.
	 */
	inline fun defaultMovedWith(newLocalPositions: FloatArray, map: (FloatArray) -> FloatArray): FloatArray =
		if (isAtDefaultForm) newLocalPositions else map(defaultPositions)

	companion object {
		/**
		 * A mesh whose keyform-space base is its canvas mesh, one shared array: a drawable with no deformer, whose
		 * keyforms live on the canvas.
		 *
		 * @param FloatArray positions  The canvas positions, also the base.
		 * @param FloatArray uvs        The texture coordinates.
		 * @param IntArray   indices    The triangle indices.
		 * @param IntArray   looseEdges Vertex index pairs for edges belonging to no triangle.
		 * @return DrawableMesh The mesh.
		 */
		fun withLocalEqualToCanvas(positions: FloatArray, uvs: FloatArray, indices: IntArray, looseEdges: IntArray = NO_LOOSE_EDGES): DrawableMesh =
			DrawableMesh(positions, positions, uvs, indices, looseEdges)
	}
}

/**
 * Reports whether this mesh is still the unmodified axis-aligned birth quad placed by artwork import.
 * Reload re-births untouched quads over updated art.
 *
 * @param FloatArray artUvs     The mesh's texture coordinates in the ART frame (0..1 across the tile).
 * @param Int        tileWidth  The tile's width in pixels.
 * @param Int        tileHeight The tile's height in pixels.
 * @param Float      layerLeft  The layer's canvas x at the last read - the art frame's origin.
 * @param Float      layerTop   The layer's canvas y at the last read.
 * @param Float      tolerance  How far, in pixels, a corner may sit from its texel before the quad
 *                              counts as edited; the default tenth of a pixel absorbs float round trips.
 * @return Boolean True for an untouched birth quad.
 */
fun DrawableMesh.isUntouchedBirthQuad(
	artUvs: FloatArray,
	tileWidth: Int,
	tileHeight: Int,
	layerLeft: Float,
	layerTop: Float,
	tolerance: Float = 0.1f,
): Boolean {
	if (vertexCount != 4 || artUvs.size != 8 || !indices.contentEquals(BIRTH_QUAD_INDICES) || looseEdges.isNotEmpty()) {
		return false
	}

	val left = positions[0]
	val top = positions[1]
	val right = positions[2]
	val bottom = positions[5]
	val axisAligned =
		near(positions[3], top, tolerance) &&
			near(positions[4], right, tolerance) &&
			near(positions[6], left, tolerance) &&
			near(positions[7], bottom, tolerance)

	if (!axisAligned || right <= left || bottom <= top) {
		return false
	}

	for (corner in 0 until 4) {
		val texelX = artUvs[corner * 2] * tileWidth + layerLeft
		val texelY = artUvs[corner * 2 + 1] * tileHeight + layerTop

		if (!near(texelX, positions[corner * 2], tolerance) || !near(texelY, positions[corner * 2 + 1], tolerance)) {
			return false
		}
	}

	return true
}

/**
 * Whether two coordinates agree within [tolerance].
 *
 * @param Float first     One coordinate.
 * @param Float second    The other.
 * @param Float tolerance The largest difference that still counts as agreement.
 * @return Boolean True when they agree.
 */
private fun near(first: Float, second: Float, tolerance: Float): Boolean = kotlin.math.abs(first - second) <= tolerance