package org.umamo.edit.transform

import org.umamo.edit.ElementTopology
import org.umamo.edit.ProportionalFalloff
import kotlin.math.floor
import kotlin.math.sqrt

/*
 * Pure math for proportional editing falloff weight curves and straight-line / geodesic influence maps.
 * Coordinates are in the caller's space (world x/z in the 2D viewport, display texels in the UV editor).
 */

/** The span the Random falloff's 24 hash bits divide by: 2^24, so the value stays below 1. */
private const val RANDOM_FALLOFF_SAMPLE_SPAN = 16_777_216f

/**
 * Returns the falloff weight at [normalizedDistance] (1 at 0, 0 at >= 1) over `fade = 1 - distance`.
 * Random hashes [vertexIndex] deterministically so mid-gesture re-derivations do not reshuffle weights.
 *
 * @param ProportionalFalloff falloff            The falloff curve.
 * @param Float               normalizedDistance The vertex's distance to the nearest selected vertex, divided by the
 *                                               influence radius (values below 0 clamp to full weight).
 * @param Int                 vertexIndex        The vertex the weight is for; only Random reads it.
 * @return Float The weight in [0, 1].
 */
fun proportionalWeight(falloff: ProportionalFalloff, normalizedDistance: Float, vertexIndex: Int): Float {
	if (normalizedDistance >= 1f) {
		return 0f
	}

	if (normalizedDistance <= 0f) {
		return 1f
	}

	val fade = 1f - normalizedDistance

	return when (falloff) {
		ProportionalFalloff.Smooth -> fade * fade * (3f - 2f * fade)
		ProportionalFalloff.Sphere -> sqrt(1f - normalizedDistance * normalizedDistance)
		ProportionalFalloff.Root -> sqrt(fade)
		ProportionalFalloff.InverseSquare -> fade * (2f - fade)
		ProportionalFalloff.Sharp -> fade * fade
		ProportionalFalloff.Linear -> fade
		ProportionalFalloff.Constant -> 1f
		ProportionalFalloff.Random -> fade * randomFalloffSample(vertexIndex)
	}
}

/**
 * The Random falloff's per-vertex value: a 32-bit integer hash of the vertex index (an xorshift-multiply
 * avalanche), so neighboring indices land far apart, mapped to [0, 1) from its top 24 bits.  Stateless, so
 * the same vertex always gets the same value and the influence builders can run on any thread.
 *
 * @param Int vertexIndex The vertex.
 * @return Float The vertex's value in [0, 1).
 */
internal fun randomFalloffSample(vertexIndex: Int): Float {
	var hash = vertexIndex
	hash = hash xor (hash ushr 16)
	hash *= 0x7feb352d
	hash = hash xor (hash ushr 15)
	hash *= 0x846ca68b.toInt()
	hash = hash xor (hash ushr 16)

	return (hash ushr 8) / RANDOM_FALLOFF_SAMPLE_SPAN
}

/**
 * One influenced vertex's proportional-editing sample: its falloff weight and the pivot of the group
 * owning the nearest covered vertex.
 *
 * @property Float weight The falloff weight in (0, 1].
 * @property Float pivotX The pivot's x, in the positions' coordinate space.
 * @property Float pivotY The pivot's y, in the positions' coordinate space.
 */
data class ProportionalInfluence(
	val weight: Float,
	val pivotX: Float,
	val pivotY: Float,
)

/**
 * One mesh a proportional halo is measured over: its positions, in the space every mesh measured with it
 * shares, and the pivot groups its covered vertices turn about.  The groups are the halo's sources and the
 * vertices it leaves out; a mesh with nothing selected has none, so only another mesh's halo reaches it.
 *
 * @property FloatArray                positions The interleaved (x, y) vertex positions, in the shared space.
 * @property List<TransformPivotGroup> groups    The pivot groups covering the mesh's selected vertices, pivots in that space.
 */
class ProportionalMesh(
	val positions: FloatArray,
	val groups: List<TransformPivotGroup>,
)

/**
 * Computes straight-line proportional influence maps index-parallel to [meshes].  Every uncovered vertex
 * within [radius] of any covered vertex across [meshes] receives its falloff weight and that covered
 * vertex's group pivot (ties break to the lowest covered slot).
 *
 * @param List<ProportionalMesh> meshes  The meshes, their positions in one shared space.
 * @param Float                  radius  The influence radius, in the positions' units (world px in the 2D viewport, texels in the UV editor).
 * @param ProportionalFalloff    falloff The falloff curve shaping the weights.
 * @return List<Map<Int, ProportionalInfluence>> Per mesh, vertex index to influence for every influenced
 *                                               vertex, parallel to [meshes].
 */
fun proportionalInfluences(
	meshes: List<ProportionalMesh>,
	radius: Float,
	falloff: ProportionalFalloff,
): List<Map<Int, ProportionalInfluence>> {
	val coveredCount = meshes.sumOf { mesh -> mesh.groups.sumOf { group -> group.vertexIndices.size } }

	if (coveredCount == 0 || radius <= 0f) {
		return meshes.map { emptyMap() }
	}

	// Every covered vertex of every mesh, flattened with the pivot it turns about, and the bounds a vertex
	// must fall inside to be within the radius of any of them.
	val coveredX = FloatArray(coveredCount)
	val coveredY = FloatArray(coveredCount)
	val coveredPivotX = FloatArray(coveredCount)
	val coveredPivotY = FloatArray(coveredCount)
	var reachMinX = Float.MAX_VALUE
	var reachMinY = Float.MAX_VALUE
	var reachMaxX = -Float.MAX_VALUE
	var reachMaxY = -Float.MAX_VALUE
	var coveredSlot = 0

	for (mesh in meshes) {
		for (group in mesh.groups) {
			for (vertexIndex in group.vertexIndices) {
				val x = mesh.positions[vertexIndex * 2]
				val y = mesh.positions[vertexIndex * 2 + 1]
				coveredX[coveredSlot] = x
				coveredY[coveredSlot] = y
				coveredPivotX[coveredSlot] = group.pivotX
				coveredPivotY[coveredSlot] = group.pivotY
				reachMinX = minOf(reachMinX, x - radius)
				reachMinY = minOf(reachMinY, y - radius)
				reachMaxX = maxOf(reachMaxX, x + radius)
				reachMaxY = maxOf(reachMaxY, y + radius)
				coveredSlot++
			}
		}
	}

	val radiusSquared = radius * radius
	val grid = CoveredVertexGrid(coveredX, coveredY, radius)

	return meshes.map { mesh ->
		val vertexCount = mesh.positions.size / 2
		val coveredHere = BooleanArray(vertexCount)

		for (group in mesh.groups) {
			for (vertexIndex in group.vertexIndices) {
				coveredHere[vertexIndex] = true
			}
		}

		val influences = LinkedHashMap<Int, ProportionalInfluence>()

		for (vertexIndex in 0 until vertexCount) {
			val vertexX = mesh.positions[vertexIndex * 2]
			val vertexY = mesh.positions[vertexIndex * 2 + 1]

			if (coveredHere[vertexIndex] || vertexX < reachMinX || vertexX > reachMaxX || vertexY < reachMinY || vertexY > reachMaxY) {
				continue
			}

			val nearestSlot = grid.nearestSlot(vertexX, vertexY)
			val nearestSquared = grid.foundDistanceSquared

			if (nearestSlot >= 0 && nearestSquared < radiusSquared) {
				val weight = proportionalWeight(falloff, sqrt(nearestSquared) / radius, vertexIndex)

				if (weight > 0f) {
					influences[vertexIndex] = ProportionalInfluence(weight, coveredPivotX[nearestSlot], coveredPivotY[nearestSlot])
				}
			}
		}

		influences
	}
}

/**
 * Uniform spatial grid over covered vertices so nearest-neighbor queries within [radius] match a linear
 * scan in slot order without checking every covered vertex.  Cell width is at least `radius * REACH_MARGIN`
 * and bounded to at most [MAX_AXIS_CELLS] cells per axis.
 *
 * @param FloatArray coveredX The covered vertices' x, by slot, in the positions' space.
 * @param FloatArray coveredY The covered vertices' y, by slot, in the positions' space.
 * @param Float      radius   The halo's radius, greater than zero.
 */
private class CoveredVertexGrid(
	private val coveredX: FloatArray,
	private val coveredY: FloatArray,
	radius: Float,
) {
	private val reach = radius * REACH_MARGIN
	private val originX: Float
	private val originY: Float
	private val cellWidth: Float
	private val cellHeight: Float
	private val columns: Int
	private val rows: Int

	// Each cell's slots, ascending, as one list: cell `cellIndex` holds cellSlots[cellStart[cellIndex] until
	// cellStart[cellIndex + 1]].
	private val cellStart: IntArray
	private val cellSlots: IntArray

	/** The squared distance of the last [nearestSlot] answer, Float.MAX_VALUE when it found none. */
	var foundDistanceSquared = Float.MAX_VALUE
		private set

	init {
		var minX = Float.MAX_VALUE
		var minY = Float.MAX_VALUE
		var maxX = -Float.MAX_VALUE
		var maxY = -Float.MAX_VALUE

		for (slot in coveredX.indices) {
			val x = coveredX[slot]
			val y = coveredY[slot]

			if (x < minX) {
				minX = x
			}

			if (x > maxX) {
				maxX = x
			}

			if (y < minY) {
				minY = y
			}

			if (y > maxY) {
				maxY = y
			}
		}

		// A covered set with no finite coordinate leaves the bounds inverted: one cell holds every slot, and a query
		// scans them all.
		originX = if (minX <= maxX) minX else 0f
		originY = if (minY <= maxY) minY else 0f
		val extentX = if (minX <= maxX) maxX - minX else 0f
		val extentY = if (minY <= maxY) maxY - minY else 0f
		cellWidth = maxOf(reach, extentX / MAX_AXIS_CELLS)
		cellHeight = maxOf(reach, extentY / MAX_AXIS_CELLS)
		columns = ((extentX / cellWidth).toInt() + 1).coerceIn(1, MAX_AXIS_CELLS + 1)
		rows = ((extentY / cellHeight).toInt() + 1).coerceIn(1, MAX_AXIS_CELLS + 1)

		val cellOfSlot = IntArray(coveredX.size) { slot -> rowOf(coveredY[slot]) * columns + columnOf(coveredX[slot]) }
		cellStart = IntArray(columns * rows + 1)

		for (cellIndex in cellOfSlot) {
			cellStart[cellIndex + 1]++
		}

		for (cellIndex in 0 until columns * rows) {
			cellStart[cellIndex + 1] += cellStart[cellIndex]
		}

		// Filled in slot order, so each cell lists its slots ascending.
		val fill = cellStart.copyOf()
		cellSlots = IntArray(coveredX.size)

		for (slot in coveredX.indices) {
			val cellIndex = cellOfSlot[slot]
			cellSlots[fill[cellIndex]] = slot
			fill[cellIndex]++
		}
	}

	/**
	 * The covered slot nearest ([x], [y]), measured among the cells within the reach of it; its squared distance is
	 * left in [foundDistanceSquared].
	 *
	 * @param Float x The vertex's x, in the positions' space.
	 * @param Float y The vertex's y, in the positions' space.
	 * @return Int The nearest slot, or -1 when the scanned cells hold none at a finite distance.
	 */
	fun nearestSlot(x: Float, y: Float): Int {
		val firstColumn = columnOf(x - reach)
		val lastColumn = columnOf(x + reach)
		val firstRow = rowOf(y - reach)
		val lastRow = rowOf(y + reach)
		var nearestSquared = Float.MAX_VALUE
		var nearest = -1

		for (rowIndex in firstRow..lastRow) {
			for (columnIndex in firstColumn..lastColumn) {
				val cellIndex = rowIndex * columns + columnIndex

				for (listIndex in cellStart[cellIndex] until cellStart[cellIndex + 1]) {
					val slot = cellSlots[listIndex]
					val deltaX = coveredX[slot] - x
					val deltaY = coveredY[slot] - y
					val distanceSquared = deltaX * deltaX + deltaY * deltaY

					// Cells are visited out of slot order, so an equal distance goes to the lower slot, as a scan in
					// slot order keeps the first it meets.
					if (distanceSquared < nearestSquared || (distanceSquared == nearestSquared && slot < nearest)) {
						nearestSquared = distanceSquared
						nearest = slot
					}
				}
			}
		}

		foundDistanceSquared = nearestSquared

		return nearest
	}

	/**
	 * The grid column holding [x], clamped onto the grid.  Monotone in [x], which is what lets a query's range of
	 * columns cover every covered vertex between its ends.
	 *
	 * @param Float x The x, in the positions' space.
	 * @return Int The column.
	 */
	private fun columnOf(x: Float): Int = floor((x - originX) / cellWidth).toInt().coerceIn(0, columns - 1)

	/**
	 * The grid row holding [y], clamped onto the grid; monotone in [y] like [columnOf].
	 *
	 * @param Float y The y, in the positions' space.
	 * @return Int The row.
	 */
	private fun rowOf(y: Float): Int = floor((y - originY) / cellHeight).toInt().coerceIn(0, rows - 1)

	private companion object {
		/** How far past the radius a query scans, since a squared-distance test rounds by far less than one percent. */
		const val REACH_MARGIN = 1.01f

		/** The most cells the grid takes along either axis. */
		const val MAX_AXIS_CELLS = 128
	}
}

/**
 * Computes the geodesic proportional influence map for one mesh using shortest-path distances along
 * [topology] edges, so influence never jumps across disconnected geometry.
 *
 * @param FloatArray                positions The interleaved (x, y) vertex positions, in the caller's space (edge lengths measured here).
 * @param List<TransformPivotGroup> groups    The pivot groups covering the selected vertices (the geodesic
 *                                            sources); a covered vertex in two groups belongs to the first.
 * @param Float                     radius    The influence radius, along edges, in the positions' units (world px in the 2D viewport, texels in
 *                                            the UV editor).
 * @param ProportionalFalloff       falloff   The falloff curve shaping the weights.
 * @param ElementTopology           topology  The mesh's topology (the edge graph), sized to [positions].
 * @return Map<Int, ProportionalInfluence> Vertex index to influence, for every reachable vertex.
 */
fun proportionalInfluencesConnected(
	positions: FloatArray,
	groups: List<TransformPivotGroup>,
	radius: Float,
	falloff: ProportionalFalloff,
	topology: ElementTopology,
): Map<Int, ProportionalInfluence> {
	if (radius <= 0f || groups.all { group -> group.vertexIndices.isEmpty() }) {
		return emptyMap()
	}

	val vertexCount = positions.size / 2
	val adjacency = topology.adjacency
	val distance = FloatArray(vertexCount) { Float.MAX_VALUE }
	// The group each vertex's shortest path started from, -1 while unreached.
	val sourceGroup = IntArray(vertexCount) { -1 }
	val covered = BooleanArray(vertexCount)
	val settled = BooleanArray(vertexCount)

	for ((groupIndex, group) in groups.withIndex()) {
		for (coveredIndex in group.vertexIndices) {
			if (coveredIndex in 0 until vertexCount && !covered[coveredIndex]) {
				covered[coveredIndex] = true
				distance[coveredIndex] = 0f
				sourceGroup[coveredIndex] = groupIndex
			}
		}
	}

	while (true) {
		// The unsettled frontier vertex nearest the covered set, by a linear scan (common Kotlin has no priority
		// queue; fine at rigging mesh sizes); past the radius nothing can gain weight.
		var frontier = -1
		var frontierDistance = Float.MAX_VALUE

		for (vertexIndex in 0 until vertexCount) {
			if (!settled[vertexIndex] && distance[vertexIndex] < frontierDistance) {
				frontierDistance = distance[vertexIndex]
				frontier = vertexIndex
			}
		}

		if (frontier < 0 || frontierDistance >= radius) {
			break
		}

		settled[frontier] = true

		for (neighbor in adjacency.getOrElse(frontier) { IntArray(0) }) {
			if (settled[neighbor]) {
				continue
			}

			val deltaX = positions[neighbor * 2] - positions[frontier * 2]
			val deltaY = positions[neighbor * 2 + 1] - positions[frontier * 2 + 1]
			val candidate = frontierDistance + sqrt(deltaX * deltaX + deltaY * deltaY)

			if (candidate < distance[neighbor]) {
				distance[neighbor] = candidate
				sourceGroup[neighbor] = sourceGroup[frontier]
			}
		}
	}

	val influences = LinkedHashMap<Int, ProportionalInfluence>()

	for (vertexIndex in 0 until vertexCount) {
		if (covered[vertexIndex] || sourceGroup[vertexIndex] < 0 || distance[vertexIndex] >= radius) {
			continue
		}

		val weight = proportionalWeight(falloff, distance[vertexIndex] / radius, vertexIndex)

		if (weight > 0f) {
			val group = groups[sourceGroup[vertexIndex]]
			influences[vertexIndex] = ProportionalInfluence(weight, group.pivotX, group.pivotY)
		}
	}

	return influences
}