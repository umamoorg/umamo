package org.umamo.ui.transform

import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshTopology
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.transform.MeshTransforms
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.depthAt

/*
 * Resolves the vertices covered by an Edit-mode selection and their world-space median.
 */

/**
 * One owner's covered vertices: the vertices its selected elements span, with the world geometry they were
 * captured in.
 *
 * @property OwnerWorldGeometry geometry The owner's captured geometry: a mesh's or a lattice's.
 * @property ElementTopology    topology The owner's topology (connectivity for a capture built over it).
 * @property Set<Int>           indices  The covered vertices, every one inside [geometry].
 */
internal class CoveredVertices(
	val geometry: OwnerWorldGeometry,
	val topology: ElementTopology,
	val indices: Set<Int>,
)

/**
 * The mean world position of a set of covered vertices, and their mean depth when every one carries depth.
 *
 * @property Float  worldX      The median's world x.
 * @property Float  worldZ      The median's world z (up).
 * @property Int    vertexCount How many vertices it is the mean of.
 * @property Float? depth       The mean depth along world Y in world px, positive into the screen, or null when a mesh's
 *                              vertices are among them: only a lattice's points carry depth.
 */
internal class WorldMedian(val worldX: Float, val worldZ: Float, val vertexCount: Int, val depth: Float? = null)

/**
 * The covered vertices of every owner in [geometries], dropping one that has none and any index past the
 * owner's captured vertex count ([MeshTopology.coveredVertexIndicesWithin]).
 *
 * @param MeshSelection                      selection       The mesh selection.
 * @param List<OwnerWorldGeometry>           geometries      The owners' captured geometry.
 * @param Map<ElementOwner, ElementTopology> topologyByOwner Each owner's topology, as captured with its geometry.
 * @return List<CoveredVertices> The owners with covered vertices, in [geometries] order.
 */
internal fun coveredVerticesOf(
	selection: MeshSelection,
	geometries: List<OwnerWorldGeometry>,
	topologyByOwner: Map<ElementOwner, ElementTopology>,
): List<CoveredVertices> =
	geometries.mapNotNull { geometry ->
		val elements = selection.elementsOf(geometry.owner)
		val topology = topologyByOwner[geometry.owner]

		if (elements.isEmpty() || topology == null) {
			return@mapNotNull null
		}

		val inside = MeshTopology.coveredVertexIndicesWithin(elements, topology, geometry.world.size / 2)

		if (inside.isEmpty()) null else CoveredVertices(geometry, topology, inside)
	}

/**
 * The median of the vertices one element covers.
 *
 * @param MeshElement     element   The element.
 * @param ElementTopology topology  Its owner's topology.
 * @param FloatArray      positions Its owner's points, interleaved, in the space the median is wanted in.
 * @return Pair<Float, Float>? The median, or null when the element covers no vertex.
 */
internal fun elementMedian(element: MeshElement, topology: ElementTopology, positions: FloatArray): Pair<Float, Float>? =
	MeshTopology.coveredVertexIndices(setOf(element), topology).takeIf { indices -> indices.isNotEmpty() }?.let { indices -> MeshTransforms.medianPivot(positions, indices) }

/**
 * The median of the covered vertices as a gesture's preview has moved them; an owner the preview does not
 * move counts at its captured world position and depth.
 *
 * @param List<CoveredVertices>              covered                The covered vertices, as captured from the committed model.
 * @param Map<DrawableId, MeshRestPositions> restByDrawable         The preview's new rest shape per moved mesh.
 * @param Map<DeformerId, FloatArray>        latticeWorldByDeformer The preview's world points per moved lattice.
 * @param Map<DeformerId, LatticeDepth>      latticeDepthByDeformer The preview's depth per moved lattice.
 * @param Map<DeformerId, FloatArray>        boneWorldByDeformer    The preview's head and tail per moved bone.
 * @return WorldMedian? The median, or null when nothing is covered.
 */
internal fun coveredMedian(
	covered: List<CoveredVertices>,
	restByDrawable: Map<DrawableId, MeshRestPositions> = emptyMap(),
	latticeWorldByDeformer: Map<DeformerId, FloatArray> = emptyMap(),
	latticeDepthByDeformer: Map<DeformerId, LatticeDepth> = emptyMap(),
	boneWorldByDeformer: Map<DeformerId, FloatArray> = emptyMap(),
): WorldMedian? {
	var sumX = 0f
	var sumZ = 0f
	var sumDepth = 0f
	var everyOwnerHasDepth = true
	var count = 0

	for (owner in covered) {
		val packed =
			when (val geometry = owner.geometry) {
				is DrawableWorldGeometry -> {
					// The captured deformer mapping still holds, since Edit mode's pinned pose keeps the chain still.
					restByDrawable[geometry.drawableId]?.localPositions
						?.takeIf { base -> base.size == geometry.local.size }
						?.let { previewBase -> previewedWorld(geometry, previewBase, owner.indices) }
				}

				is LatticeWorldGeometry -> {
					latticeWorldByDeformer[geometry.deformerId]
						?.takeIf { previewWorld -> previewWorld.size == geometry.world.size }
						?.let { previewWorld -> packedWorld(previewWorld, owner.indices) }
				}

				is BoneWorldGeometry -> {
					boneWorldByDeformer[geometry.boneId]
						?.takeIf { previewWorld -> previewWorld.size == geometry.world.size }
						?.let { previewWorld -> packedWorld(previewWorld, owner.indices) }
				}
			}

		when (val geometry = owner.geometry) {
			is DrawableWorldGeometry, is BoneWorldGeometry -> {
				everyOwnerHasDepth = false
			}

			is LatticeWorldGeometry -> {
				val depth = latticeDepthByDeformer[geometry.deformerId] ?: geometry.depth

				for (pointIndex in owner.indices) {
					sumDepth += depth.depthAt(pointIndex)
				}
			}
		}

		val points = packed ?: packedWorld(owner.geometry.world, owner.indices)
		var slotIndex = 0

		while (slotIndex + 1 < points.size) {
			sumX += points[slotIndex]
			sumZ += points[slotIndex + 1]
			slotIndex += 2
		}

		count += owner.indices.size
	}

	if (count == 0) {
		return null
	}

	return WorldMedian(sumX / count, sumZ / count, count, if (everyOwnerHasDepth) sumDepth / count else null)
}

/**
 * Returns the world positions of [indices] with the base moved to [previewBase], packed in [indices] order.
 *
 * @param DrawableWorldGeometry geometry    The mesh's captured geometry.
 * @param FloatArray            previewBase The previewed base, the same size as the captured one.
 * @param Set<Int>              indices     The vertices to map.
 * @return FloatArray Their world positions, two floats per index in iteration order.
 */
private fun previewedWorld(geometry: DrawableWorldGeometry, previewBase: FloatArray, indices: Set<Int>): FloatArray {
	val displayed = FloatArray(indices.size * 2)
	val gridless = geometry.displayed === geometry.local
	var slotIndex = 0

	for (vertexIndex in indices) {
		val xIndex = vertexIndex * 2

		if (gridless) {
			displayed[slotIndex] = previewBase[xIndex]
			displayed[slotIndex + 1] = previewBase[xIndex + 1]
		} else {
			displayed[slotIndex] = geometry.displayed[xIndex] + (previewBase[xIndex] - geometry.local[xIndex])
			displayed[slotIndex + 1] = geometry.displayed[xIndex + 1] + (previewBase[xIndex + 1] - geometry.local[xIndex + 1])
		}

		slotIndex += 2
	}

	val parentWorld = geometry.mapping.localToWorld(displayed)
	val skinned = geometry.skin ?: return parentWorld
	var packedIndex = 0

	// Under a skin a vertex is drawn at a blend, which a move carries as far as it carries the parent's share.
	for (vertexIndex in indices) {
		val xIndex = vertexIndex * 2
		parentWorld[packedIndex] = geometry.world[xIndex] + (parentWorld[packedIndex] - skinned.parentWorld[xIndex])
		parentWorld[packedIndex + 1] = geometry.world[xIndex + 1] + (parentWorld[packedIndex + 1] - skinned.parentWorld[xIndex + 1])
		packedIndex += 2
	}

	return parentWorld
}

/**
 * The world positions of [indices] in [world], packed in [indices] order.
 *
 * @param FloatArray world   The world positions, interleaved x, z.
 * @param Set<Int>   indices The vertices to read.
 * @return FloatArray Their positions, two floats per index in iteration order.
 */
private fun packedWorld(world: FloatArray, indices: Set<Int>): FloatArray {
	val packed = FloatArray(indices.size * 2)
	var slotIndex = 0

	for (vertexIndex in indices) {
		packed[slotIndex] = world[vertexIndex * 2]
		packed[slotIndex + 1] = world[vertexIndex * 2 + 1]
		slotIndex += 2
	}

	return packed
}