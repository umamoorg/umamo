package org.umamo.edit.mesh

import org.umamo.geometry.locate.TriangleLocator
import org.umamo.geometry.predicate.orient2d

/**
 * Planar mesh lookup for transferring per-vertex attributes to new vertices.
 *
 * Points inside the mesh interpolate the containing triangle's corners.  Points outside clamp their base value to the
 * nearest boundary point and extrapolate the offset using [BoundaryExtrapolator].
 *
 * @param FloatArray       points       Vertex coordinates, interleaved (x, y).
 * @param IntArray         triangles    Triangle indices, three per triangle.
 * @param IntArray         usedVertices Vertices referenced by triangles, sorted ascending.
 * @param List<FloatArray> values       Attribute arrays to transfer, each interleaved (x, y) per vertex.
 */
internal class MeshSurface(private val points: FloatArray, private val triangles: IntArray, usedVertices: IntArray, private val values: List<FloatArray>) {
	private val locator = TriangleLocator(points, triangles)
	private val extrapolator = BoundaryExtrapolator(points, values, usedVertices)
	private val vertexAt = HashMap<Long, Int>()

	init {
		for (vertex in usedVertices) {
			vertexAt.getOrPut(pointKey(points[2 * vertex], points[2 * vertex + 1])) { vertex }
		}
	}

	/**
	 * Location of a query point on the mesh.
	 *
	 * @property VertexSource.Weighted source    Blending weights for the containing triangle or nearest boundary point.
	 * @property Int?                  vertex    Matching vertex index on an exact hit, or null.
	 * @property Boolean               isOutside True if the point lies outside the mesh.
	 * @property Double                offsetX   Signed x offset from the nearest point on the mesh (0 when inside).
	 * @property Double                offsetY   Signed y offset from the nearest point on the mesh (0 when inside).
	 */
	class Place(val source: VertexSource.Weighted, val vertex: Int?, val isOutside: Boolean, val offsetX: Double, val offsetY: Double)

	/**
	 * Finds a point on the mesh.
	 *
	 * @param Float pointX The point's x.
	 * @param Float pointY The point's y.
	 * @return Place? Where it is, or null when no triangle of the mesh has any area.
	 */
	fun placeOf(pointX: Float, pointY: Float): Place? {
		vertexAt[pointKey(pointX, pointY)]?.let { vertex -> return Place(VertexSource.Weighted(intArrayOf(vertex), floatArrayOf(1f)), vertex, isOutside = false, 0.0, 0.0) }

		val location = locator.locate(pointX.toDouble(), pointY.toDouble()) ?: return null
		val triangle = IntArray(3) { corner -> triangles[3 * location.triangleIndex + corner] }
		val source = weightedSource(triangle, doubleArrayOf(location.weightA.coerceIn(0.0, 1.0), location.weightB.coerceIn(0.0, 1.0), location.weightC.coerceIn(0.0, 1.0)))

		if (location.isInside) {
			return Place(source, vertex = null, isOutside = false, 0.0, 0.0)
		}

		var nearestX = 0.0
		var nearestY = 0.0

		for (term in source.oldIndices.indices) {
			nearestX += source.weights[term] * points[2 * source.oldIndices[term]].toDouble()
			nearestY += source.weights[term] * points[2 * source.oldIndices[term] + 1].toDouble()
		}

		return Place(source, vertex = null, isOutside = true, pointX - nearestX, pointY - nearestY)
	}

	/**
	 * Writes transferred attribute values for [vertex] at [place], blending inside the mesh and extrapolating outside.
	 *
	 * @param List<FloatArray> targets Destination arrays, ordered to match [values].
	 * @param Int              vertex  Target vertex index.
	 * @param Place            place   Query result from [placeOf].
	 * @return Boolean False if [place] is outside the mesh and the boundary is too degenerate to extrapolate.
	 */
	fun carryInto(targets: List<FloatArray>, vertex: Int, place: Place): Boolean {
		val fit = if (place.isOutside) extrapolator.fitFor(place.source.oldIndices.first(), place.source.oldIndices.last()) ?: return false else null

		for ((index, target) in targets.withIndex()) {
			val (blendX, blendY) = blendOf(values[index], place.source)
			val jacobian = fit?.jacobians?.get(index)
			target[2 * vertex] = (if (jacobian == null) blendX else blendX + jacobian[0] * place.offsetX + jacobian[1] * place.offsetY).toFloat()
			target[2 * vertex + 1] = (if (jacobian == null) blendY else blendY + jacobian[2] * place.offsetX + jacobian[3] * place.offsetY).toFloat()
		}

		return true
	}
}

/**
 * The weighted source for the corners a location names: weights clamped to [0, 1] and normalized,
 * rounded to Float once, and zero terms dropped.
 *
 * @param IntArray    corners The triangle's three old vertices.
 * @param DoubleArray weights Their clamped weights.
 * @return VertexSource.Weighted The source.
 */
private fun weightedSource(corners: IntArray, weights: DoubleArray): VertexSource.Weighted {
	val total = weights[0] + weights[1] + weights[2]
	val keptCorners = ArrayList<Int>(3)
	val keptWeights = ArrayList<Float>(3)

	for (corner in 0 until 3) {
		val weight = (weights[corner] / total).toFloat()

		if (weight != 0f) {
			keptCorners.add(corners[corner])
			keptWeights.add(weight)
		}
	}

	return VertexSource.Weighted(keptCorners.toIntArray(), keptWeights.toFloatArray())
}

/**
 * Computes a weighted blend of old (x, y) pairs relative to the first term to preserve precision at large coordinates.
 *
 * @param FloatArray            old      Source attribute array.
 * @param VertexSource.Weighted weighted Blend indices and weights.
 * @return Pair<Double, Double> The blended (x, y) value.
 */
private fun blendOf(old: FloatArray, weighted: VertexSource.Weighted): Pair<Double, Double> {
	val firstX = old[2 * weighted.oldIndices[0]].toDouble()
	val firstY = old[2 * weighted.oldIndices[0] + 1].toDouble()
	var blendX = firstX
	var blendY = firstY

	for (term in 1 until weighted.oldIndices.size) {
		blendX += weighted.weights[term] * (old[2 * weighted.oldIndices[term]] - firstX)
		blendY += weighted.weights[term] * (old[2 * weighted.oldIndices[term] + 1] - firstY)
	}

	return blendX to blendY
}

/**
 * The vertices of a mesh that some triangle uses.
 *
 * @param IntArray triangles   The triangles.
 * @param Int      vertexCount How many vertices the mesh has.
 * @return IntArray The vertices, ascending.
 */
internal fun verticesUsedBy(triangles: IntArray, vertexCount: Int): IntArray {
	val used = BooleanArray(vertexCount)

	for (corner in triangles) {
		used[corner] = true
	}

	return (0 until vertexCount).filter { vertex -> used[vertex] }.toIntArray()
}

/**
 * Twice a triangle's signed area with an exact sign (orient2d), positive for the generated meshes' winding.
 *
 * @param FloatArray points    The vertices.
 * @param IntArray   triangles The triangles.
 * @param Int        triangle  The triangle.
 * @return Double The signed area, doubled.
 */
internal fun signedDoubleArea(points: FloatArray, triangles: IntArray, triangle: Int): Double {
	val first = triangles[3 * triangle]
	val second = triangles[3 * triangle + 1]
	val third = triangles[3 * triangle + 2]

	return orient2d(
		points[2 * first].toDouble(),
		points[2 * first + 1].toDouble(),
		points[2 * second].toDouble(),
		points[2 * second + 1].toDouble(),
		points[2 * third].toDouble(),
		points[2 * third + 1].toDouble(),
	)
}

/**
 * Returns a copy of [triangles] flipped if their dominant winding disagrees with [meshTriangles].
 *
 * @param IntArray   triangles     Triangles to orient.
 * @param FloatArray points        Vertices for [triangles].
 * @param IntArray   meshTriangles Reference triangles.
 * @param FloatArray meshPoints    Vertices for [meshTriangles], in the same plane.
 * @return IntArray Re-oriented copy of [triangles].
 */
internal fun trianglesFacingAs(triangles: IntArray, points: FloatArray, meshTriangles: IntArray, meshPoints: FloatArray): IntArray {
	val facing = triangles.copyOf()

	if (windingSign(meshPoints, meshTriangles) * windingSign(points, triangles) < 0) {
		for (triangle in 0 until triangles.size / 3) {
			facing[3 * triangle + 1] = triangles[3 * triangle + 2]
			facing[3 * triangle + 2] = triangles[3 * triangle + 1]
		}
	}

	return facing
}

/**
 * Returns the sign of a mesh's total signed area, indicating which way its triangles mostly wind.
 *
 * @param FloatArray points    The vertices.
 * @param IntArray   triangles The triangles.
 * @return Int 1, -1, or 0 for a mesh whose areas cancel.
 */
private fun windingSign(points: FloatArray, triangles: IntArray): Int {
	var total = 0.0

	for (triangle in 0 until triangles.size / 3) {
		total += signedDoubleArea(points, triangles, triangle)
	}

	return when {
		total > 0.0 -> 1
		total < 0.0 -> -1
		else -> 0
	}
}

/**
 * Computes a point's lookup key from its two Float coordinates' bits, with negative zero folded into zero.
 *
 * @param Float x The point's x.
 * @param Float y The point's y.
 * @return Long The key.
 */
private fun pointKey(x: Float, y: Float): Long = ((x + 0f).toRawBits().toLong() shl 32) or ((y + 0f).toRawBits().toLong() and 0xFFFFFFFFL)