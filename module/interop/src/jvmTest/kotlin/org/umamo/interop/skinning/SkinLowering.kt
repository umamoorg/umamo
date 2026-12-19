package org.umamo.interop.skinning

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.PuppetModel

/*
 * Lowers a skin back to the Skinning command's shape: one segment per influence, a carrier copy of every
 * vertex an influence moves but does not draw, and one glue per pair of segments that share vertices.
 * Here it only has to show that a lifted chain comes back as it was.
 */

/**
 * How the lowering decides which segment draws each triangle.
 */
enum class TriangleAssignment {
	/** The partition the lift recorded: every triangle goes back to the segment it came from. */
	STORED,

	/** By weight: an influence all three vertices hold a slot for, the largest weight sum winning, ties to the root. */
	BY_WEIGHT,
}

/**
 * One lowered segment, its vertices in UID order.
 *
 * @property IntArray uids Vertex i's UID.
 * @property FloatArray canvasPositions The canvas positions.
 * @property FloatArray uvs The stored texture coordinates.
 * @property FloatArray localPositions The rest positions in the influence's space.
 * @property IntArray indices The triangles over this segment's vertices.
 * @property KeyformGrid<MeshDeltaForm>? geometryGrid The keyed offsets over this segment's vertices.
 */
class LoweredSegment(
	val uids: IntArray,
	val canvasPositions: FloatArray,
	val uvs: FloatArray,
	val localPositions: FloatArray,
	val indices: IntArray,
	val geometryGrid: KeyformGrid<MeshDeltaForm>?,
)

/**
 * One lowered glue: segment A is the one nearer the root.
 *
 * @property Int segmentA The A segment.
 * @property Int segmentB The B segment.
 * @property IntArray uids Pair p's UID, the same on both meshes.
 * @property FloatArray weightsA Pair p's A weight: the B influence's slot weight.
 * @property FloatArray weightsB Pair p's B weight: the A influence's slot weight.
 */
class LoweredGlue(
	val segmentA: Int,
	val segmentB: Int,
	val uids: IntArray,
	val weightsA: FloatArray,
	val weightsB: FloatArray,
)

/**
 * A lowered skin.
 *
 * @property List<LoweredSegment> segments One segment per influence, root first.
 * @property List<LoweredGlue> glues One glue per pair of segments that share vertices, root first.
 * @property IntArray triangleOwner The segment each of the skin's triangles went to.
 * @property Int tiedTriangles Triangles whose best influences tied (by weight only).
 * @property Int unassignableTriangles Triangles no influence could take, left with their first vertex's first influence.
 */
class LoweredChain(
	val segments: List<LoweredSegment>,
	val glues: List<LoweredGlue>,
	val triangleOwner: IntArray,
	val tiedTriangles: Int,
	val unassignableTriangles: Int,
)

/**
 * Lowers a skin to segments and glue.
 *
 * @param LiftedSkin skin The skin.
 * @param TriangleAssignment assignment How triangles are given to segments.
 * @return LoweredChain The segments and glues.
 */
fun lowerSkin(skin: LiftedSkin, assignment: TriangleAssignment): LoweredChain {
	val influenceCount = skin.influences.size
	val triangleCount = skin.triangles.size / 3
	var tiedTriangles = 0
	var unassignableTriangles = 0
	val triangleOwner =
		when (assignment) {
			TriangleAssignment.STORED -> {
				skin.triangleOwner.copyOf()
			}

			TriangleAssignment.BY_WEIGHT -> {
				IntArray(triangleCount) { triangleIndex ->
					val corners = IntArray(3) { corner -> skin.triangles[triangleIndex * 3 + corner] }
					val scores =
						(0 until influenceCount).mapNotNull { influence ->
							val slots = corners.map { vertexIndex -> skin.slotOf(vertexIndex, influence) }

							if (slots.any { slot -> slot < 0 }) {
								null
							} else {
								influence to corners.indices.sumOf { corner -> skin.slotWeight[corners[corner] * 2 + slots[corner]].toDouble() }
							}
						}

					if (scores.isEmpty()) {
						unassignableTriangles++

						return@IntArray skin.slotInfluence[corners[0] * 2]
					}

					val best = scores.maxOf { (_, score) -> score }
					val winners = scores.filter { (_, score) -> score == best }

					if (winners.size > 1) {
						tiedTriangles++
					}

					winners.first().first
				}
			}
		}

	val segments =
		(0 until influenceCount).map { influence ->
			val vertices = (0 until skin.vertexCount).filter { vertexIndex -> skin.slotOf(vertexIndex, influence) >= 0 }
			val localIndexOf = vertices.withIndex().associate { (localIndex, vertexIndex) -> vertexIndex to localIndex }
			val indices = ArrayList<Int>()

			for (triangleIndex in 0 until triangleCount) {
				if (triangleOwner[triangleIndex] != influence) {
					continue
				}

				for (corner in 0 until 3) {
					indices.add(localIndexOf.getValue(skin.triangles[triangleIndex * 3 + corner]))
				}
			}

			LoweredSegment(
				uids = IntArray(vertices.size) { localIndex -> skin.uids[vertices[localIndex]] },
				canvasPositions = gather(skin.canvasPositions, vertices),
				uvs = gather(skin.uvs, vertices),
				localPositions = gather(skin.restByInfluence[influence], vertices),
				indices = indices.toIntArray(),
				geometryGrid =
					skin.offsetsByInfluence[influence]?.let { grid ->
						KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(gather(cell.form.positionDeltas, vertices))) })
					},
			)
		}

	val pairsBySegments = HashMap<Int, MutableList<Int>>()

	for (vertexIndex in 0 until skin.vertexCount) {
		val first = skin.slotInfluence[vertexIndex * 2]
		val second = skin.slotInfluence[vertexIndex * 2 + 1]

		if (second >= 0) {
			pairsBySegments.getOrPut(minOf(first, second) * influenceCount + maxOf(first, second)) { ArrayList() }.add(vertexIndex)
		}
	}

	val glues =
		pairsBySegments.entries.sortedBy { (key, _) -> key }.map { (key, vertices) ->
			val segmentA = key / influenceCount
			val segmentB = key % influenceCount
			LoweredGlue(
				segmentA = segmentA,
				segmentB = segmentB,
				uids = IntArray(vertices.size) { pairIndex -> skin.uids[vertices[pairIndex]] },
				weightsA = FloatArray(vertices.size) { pairIndex -> skin.slotWeight[vertices[pairIndex] * 2 + skin.slotOf(vertices[pairIndex], segmentB)] },
				weightsB = FloatArray(vertices.size) { pairIndex -> skin.slotWeight[vertices[pairIndex] * 2 + skin.slotOf(vertices[pairIndex], segmentA)] },
			)
		}

	return LoweredChain(segments, glues, triangleOwner, tiedTriangles, unassignableTriangles)
}

/**
 * Every way a lowered chain differs from the chain it was lifted from, compared as sets keyed by UID and
 * bit for bit.
 *
 * @param LoweredChain lowered The lowered chain.
 * @param SkinningChain chain The chain as the graph holds it.
 * @param PuppetModel puppet The file's imported puppet.
 * @return List<String> The differences; empty when the lowering reproduces the chain.
 */
fun differencesFrom(lowered: LoweredChain, chain: SkinningChain, puppet: PuppetModel): List<String> {
	val differences = ArrayList<String>()
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }

	if (lowered.segments.size != chain.segments.size) {
		return listOf("${lowered.segments.size} segments against ${chain.segments.size}")
	}

	for ((segmentIndex, original) in chain.segments.withIndex()) {
		val segment = lowered.segments[segmentIndex]
		val drawable = drawableById.getValue(original.drawableId)
		val mesh = drawable.mesh ?: return listOf("${original.drawableId} has no mesh")
		val label = "segment $segmentIndex (${original.drawableId.raw})"

		if (segment.uids.toSet() != original.uids.toSet()) {
			differences.add("$label: vertex set")

			continue
		}

		val loweredIndexOf = segment.uids.withIndex().associate { (localIndex, uid) -> uid to localIndex }
		val loweredTriangles = (0 until segment.indices.size / 3).mapTo(HashSet()) { triangleIndex -> canonicalTriangle(List(3) { corner -> segment.uids[segment.indices[triangleIndex * 3 + corner]] }) }
		val originalTriangles = triangleUidsOf(original).mapTo(HashSet(), ::canonicalTriangle)

		if (loweredTriangles != originalTriangles) {
			differences.add("$label: triangles (${(loweredTriangles - originalTriangles).size} added, ${(originalTriangles - loweredTriangles).size} removed)")
		}

		val loweredCarriers = segment.uids.toSet() - segment.indices.mapTo(HashSet()) { localIndex -> segment.uids[localIndex] }
		val originalCarriers = original.uids.toSet() - original.drawnUids

		if (loweredCarriers != originalCarriers) {
			differences.add("$label: carriers")
		}

		for ((vertexIndex, uid) in original.uids.withIndex()) {
			val localIndex = loweredIndexOf.getValue(uid)
			val fields =
				listOfNotNull(
					"canvas position".takeIf { !sameVertex(segment.canvasPositions, localIndex, original.positions, vertexIndex) },
					"stored UV".takeIf { !sameVertex(segment.uvs, localIndex, original.uvs, vertexIndex) },
					"rest position in its own space".takeIf { !sameVertex(segment.localPositions, localIndex, mesh.localPositions, vertexIndex) },
				)

			for (field in fields) {
				differences.add("$label, UID $uid: $field")
			}
		}

		differences.addAll(gridDifferences(label, segment, loweredIndexOf, original, drawable))
	}

	val originalGlues = chain.glues.withIndex().associate { (glueIndex, glue) -> (glueIndex to glueIndex + 1) to glue }
	val loweredGlues = lowered.glues.associateBy { glue -> glue.segmentA to glue.segmentB }

	if (originalGlues.keys != loweredGlues.keys) {
		differences.add("glue segment pairs ${loweredGlues.keys} against ${originalGlues.keys}")
	}

	for ((segments, original) in originalGlues) {
		val glue = loweredGlues[segments] ?: continue
		val loweredWeights = glue.uids.withIndex().associate { (pairIndex, uid) -> uid to (glue.weightsA[pairIndex].toRawBits() to glue.weightsB[pairIndex].toRawBits()) }
		val originalWeights = (0 until original.pairCount).associate { pairIndex -> original.uidsA[pairIndex] to (original.weightsA[pairIndex].toRawBits() to original.weightsB[pairIndex].toRawBits()) }

		if (loweredWeights != originalWeights) {
			differences.add("glue ${segments.first}-${segments.second}: pairs or weights")
		}
	}

	return differences
}

/**
 * How a lowered segment's keyed offsets differ from the segment's own keyforms.
 *
 * @param String label The segment's label.
 * @param LoweredSegment segment The lowered segment.
 * @param Map loweredIndexOf UID to lowered vertex.
 * @param GraphMesh original The segment as the graph holds it.
 * @param Drawable drawable The segment as imported.
 * @return List<String> The differences.
 */
private fun gridDifferences(label: String, segment: LoweredSegment, loweredIndexOf: Map<Int, Int>, original: GraphMesh, drawable: Drawable): List<String> {
	val loweredGrid = segment.geometryGrid
	val originalGrid = drawable.geometryGrid

	if (loweredGrid == null || originalGrid == null) {
		return if (loweredGrid == null && originalGrid == null) emptyList() else listOf("$label: keyed against unkeyed")
	}

	val axesEqual =
		loweredGrid.axes.size == originalGrid.axes.size &&
			loweredGrid.axes.zip(originalGrid.axes).all { (loweredAxis, originalAxis) -> loweredAxis.parameterId == originalAxis.parameterId && loweredAxis.keys.contentEquals(originalAxis.keys) }

	if (!axesEqual || loweredGrid.cellsByLinearIndex.keys != originalGrid.cellsByLinearIndex.keys) {
		return listOf("$label: keyform axes or cells")
	}

	val differing =
		originalGrid.cellsByLinearIndex.count { (linearIndex, originalCell) ->
			val loweredDeltas = loweredGrid.cellsByLinearIndex.getValue(linearIndex).form.positionDeltas
			original.uids.withIndex().any { (vertexIndex, uid) -> !sameVertex(loweredDeltas, loweredIndexOf.getValue(uid), originalCell.form.positionDeltas, vertexIndex) }
		}

	return if (differing == 0) emptyList() else listOf("$label: keyed offsets differ in $differing cells")
}

/**
 * The puppet with a chain's segments and glues replaced by a lowered chain, for evaluating the lowered form.
 * A hand-placed glue that welds a segment is remapped onto the lowered vertex order by UID.
 *
 * @param PuppetModel puppet The puppet.
 * @param SkinningChain chain The chain as the graph holds it.
 * @param LoweredChain lowered The lowered chain.
 * @return PuppetModel The puppet over the lowered form.
 */
fun withLoweredChain(puppet: PuppetModel, chain: SkinningChain, lowered: LoweredChain): PuppetModel {
	val segmentIndexById = chain.segmentIds.withIndex().associate { (segmentIndex, id) -> id to segmentIndex }
	val loweredIndexOf = lowered.segments.map { segment -> segment.uids.withIndex().associate { (localIndex, uid) -> uid to localIndex } }

	/**
	 * A vertex index on a drawable, moved onto the lowered vertex order when the drawable is a segment.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @param Int vertexIndex The index in its current order.
	 * @return Int The index in the lowered order.
	 */
	fun remap(drawableId: DrawableId, vertexIndex: Int): Int {
		val segmentIndex = segmentIndexById[drawableId] ?: return vertexIndex

		return loweredIndexOf[segmentIndex].getValue(chain.segments[segmentIndex].uids[vertexIndex])
	}

	val drawables =
		puppet.drawables.map { drawable ->
			val segmentIndex = segmentIndexById[drawable.id] ?: return@map drawable
			val segment = lowered.segments[segmentIndex]
			val mesh = drawable.mesh ?: return@map drawable
			val importedUvs = FloatArray(segment.uids.size * 2)

			for ((localIndex, uid) in segment.uids.withIndex()) {
				val vertexIndex = chain.segments[segmentIndex].indexOfUid.getValue(uid)
				mesh.uvs.copyInto(importedUvs, localIndex * 2, vertexIndex * 2, vertexIndex * 2 + 2)
			}

			drawable.copy(mesh = DrawableMesh(segment.canvasPositions, segment.localPositions, importedUvs, segment.indices), geometryGrid = segment.geometryGrid)
		}
	val chainGlues = lowered.glues.associateBy { glue -> chain.segmentIds[glue.segmentA] to chain.segmentIds[glue.segmentB] }
	val glues =
		puppet.glues.map { glue ->
			val loweredGlue = chainGlues[glue.meshA to glue.meshB]

			if (loweredGlue != null) {
				val indexA = loweredIndexOf[loweredGlue.segmentA]
				val indexB = loweredIndexOf[loweredGlue.segmentB]
				val pairs = loweredGlue.uids.withIndex().map { (pairIndex, uid) -> GluePair(indexA.getValue(uid), indexB.getValue(uid), loweredGlue.weightsA[pairIndex], loweredGlue.weightsB[pairIndex]) }

				Glue(glue.meshA, glue.meshB, pairs, glue.channelGrids, glue.intensity, glue.id)
			} else if (glue.meshA in segmentIndexById || glue.meshB in segmentIndexById) {
				val pairs = glue.pairs.map { pair -> GluePair(remap(glue.meshA, pair.indexA), remap(glue.meshB, pair.indexB), pair.weightA, pair.weightB) }

				Glue(glue.meshA, glue.meshB, pairs, glue.channelGrids, glue.intensity, glue.id)
			} else {
				glue
			}
		}

	return puppet.copy(drawables = drawables, glues = glues)
}

/**
 * Picks the given vertices out of an interleaved array.
 *
 * @param FloatArray values The interleaved values.
 * @param List<Int> vertices The vertices to keep, in order.
 * @return FloatArray The kept values, interleaved.
 */
private fun gather(values: FloatArray, vertices: List<Int>): FloatArray {
	val gathered = FloatArray(vertices.size * 2)

	for ((localIndex, vertexIndex) in vertices.withIndex()) {
		gathered[localIndex * 2] = values[vertexIndex * 2]
		gathered[localIndex * 2 + 1] = values[vertexIndex * 2 + 1]
	}

	return gathered
}