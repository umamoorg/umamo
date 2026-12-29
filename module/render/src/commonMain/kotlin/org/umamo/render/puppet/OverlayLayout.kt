package org.umamo.render.puppet

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner

/**
 * One overlay mesh's slot in the overlay position store.
 *
 * @property MeshOverlayMesh mesh       Overlay mesh entry.
 * @property DrawableId      drawableId Paired resident drawable id.
 * @property Int             baseOffset First vertex index in the store.
 * @property Boolean         held       True when retaining the last-drawn mesh while a matching value is pending.
 */
internal class OverlayPlacement(
	val mesh: MeshOverlayMesh,
	val drawableId: DrawableId,
	val baseOffset: Int,
	val held: Boolean = false,
)

/**
 * Addressing plan for an overlay position store.
 *
 * @property List<OverlayPlacement> placed           Placed meshes in overlay order.
 * @property Int                    totalVertexCount Required vertex capacity.
 */
internal class OverlayLayout(
	val placed: List<OverlayPlacement>,
	val totalVertexCount: Int,
)

/**
 * Plans [overlay]'s store layout against resident vertex and triangle counts.
 * Meshes whose counts disagree are held at their previous placement if present in [drawnByOwner] at the
 * same offset; otherwise they are skipped.
 *
 * @param MeshOverlay                         overlay                   Overlay to lay out.
 * @param Map<DrawableId, Int>                residentVertexCountById   Uploaded vertex count per resident.
 * @param Map<DrawableId, Int>                residentTriangleCountById Uploaded triangle count per resident.
 * @param Map<ElementOwner, OverlayPlacement> drawnByOwner              Last-drawn placements eligible to be held.
 * @return OverlayLayout Store layout plan.
 */
internal fun planOverlayLayout(
	overlay: MeshOverlay,
	residentVertexCountById: Map<DrawableId, Int>,
	residentTriangleCountById: Map<DrawableId, Int>,
	drawnByOwner: Map<ElementOwner, OverlayPlacement> = emptyMap(),
): OverlayLayout {
	val placed = ArrayList<OverlayPlacement>(overlay.meshes.size)
	var totalVertexCount = 0

	for (mesh in overlay.meshes) {
		// Skip entries without a paired drawable (e.g., lattices).
		val drawableId = mesh.pairedDrawableId ?: continue
		val residentVertexCount = residentVertexCountById[drawableId] ?: continue
		// Only Edit overlays draw faces, so only their face-flag counts must match.
		val drawsFaces = overlay.kind == MeshOverlayKind.Edit && mesh.faceFlags.isNotEmpty()
		val fits = residentVertexCount == mesh.vertexCount && (!drawsFaces || residentTriangleCountById[drawableId] == mesh.faceFlags.size)
		val placement =
			if (fits) {
				OverlayPlacement(mesh, drawableId, totalVertexCount)
			} else {
				drawnByOwner[mesh.owner]
					?.takeIf { drawn -> drawn.baseOffset == totalVertexCount }
					?.let { drawn -> OverlayPlacement(drawn.mesh, drawableId, totalVertexCount, held = true) }
					?: continue
			}

		placed.add(placement)
		totalVertexCount += placement.mesh.vertexCount
	}

	return OverlayLayout(placed, totalVertexCount)
}

/**
 * One direct overlay mesh's place in a UV scene's position store, with the arrays it uploads and draws.
 *
 * @property MeshOverlayMesh mesh            The mesh.
 * @property FloatArray      positions       Its display positions.
 * @property IntArray        triangleIndices Its triangle indices.
 * @property Int             baseOffset      Its first vertex's index in the store.
 */
internal class DirectOverlayPlacement(
	val mesh: MeshOverlayMesh,
	val positions: FloatArray,
	val triangleIndices: IntArray,
	val baseOffset: Int,
)

/**
 * The addressing plan for a direct overlay's position store.
 *
 * @property List<DirectOverlayPlacement> placed           The placed meshes, in overlay order.
 * @property Int                          totalVertexCount The store's total vertex count.
 */
internal class DirectOverlayLayout(
	val placed: List<DirectOverlayPlacement>,
	val totalVertexCount: Int,
)

/**
 * Plans a direct overlay's store layout, validating each mesh against its own position and index arrays.
 *
 * @param DirectMeshOverlay direct Direct overlay to lay out.
 * @return DirectOverlayLayout Store layout plan.
 */
internal fun planDirectOverlayLayout(direct: DirectMeshOverlay): DirectOverlayLayout {
	val placed = ArrayList<DirectOverlayPlacement>(direct.overlay.meshes.size)
	var totalVertexCount = 0

	for (mesh in direct.overlay.meshes) {
		val positions = direct.positionsByOwner[mesh.owner] ?: continue
		val triangleIndices = direct.triangleIndicesByOwner[mesh.owner] ?: continue

		if (positions.size != mesh.vertexCount * 2 || triangleIndices.size % 3 != 0) {
			continue
		}

		if (triangleIndices.any { index -> index !in 0 until mesh.vertexCount }) {
			continue
		}

		if (direct.overlay.kind == MeshOverlayKind.Edit && mesh.faceFlags.isNotEmpty() && mesh.faceFlags.size != triangleIndices.size / 3) {
			continue
		}

		if (mesh.faceDotCorners != null && mesh.faceDotCorners.size != triangleIndices.size) {
			continue
		}

		placed.add(DirectOverlayPlacement(mesh, positions, triangleIndices, totalVertexCount))
		totalVertexCount += mesh.vertexCount
	}

	return DirectOverlayLayout(placed, totalVertexCount)
}