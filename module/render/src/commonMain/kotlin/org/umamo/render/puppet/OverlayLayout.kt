package org.umamo.render.puppet

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner

/**
 * One overlay mesh's place in the overlay position store.
 *
 * @property MeshOverlayMesh mesh       The mesh.
 * @property DrawableId      drawableId The resident drawable it pairs with.
 * @property Int             baseOffset Its first vertex's index in the store.
 * @property Boolean         held       Whether this is the mesh as it was last drawn, kept until a value arrives that fits
 *   its resident.
 */
internal class OverlayPlacement(
	val mesh: MeshOverlayMesh,
	val drawableId: DrawableId,
	val baseOffset: Int,
	val held: Boolean = false,
)

/**
 * The addressing plan for an overlay's position store: which of its meshes are placed, where each one's
 * vertices sit, and the store capacity they need.
 *
 * @property List<OverlayPlacement> placed           The placed meshes, in overlay order.
 * @property Int                    totalVertexCount The store's total vertex count.
 */
internal class OverlayLayout(
	val placed: List<OverlayPlacement>,
	val totalVertexCount: Int,
)

/**
 * Plans [overlay]'s store layout against the residents: the meshes are walked in overlay order, each
 * placed one gets the next region, so the order DEFINES the addressing, as the glue layout's walk does.
 *
 * This is where the pairing rule lives: a mesh whose resident disagrees with the counts its data was built
 * against is never drawn over that resident.  An edit's model and the overlay built for it arrive separately, so
 * until they agree the mesh stays as it was last drawn, at the place in the store that still holds those positions.
 * One that was not drawn, or whose place has moved, is left out until the next publish, and one whose drawable is
 * gone is left out at once.  Pure, so the rule is testable without a device.
 *
 * @param MeshOverlay                         overlay                   The overlay to place.
 * @param Map<DrawableId, Int>                residentVertexCountById   Each resident drawable's uploaded vertex count.
 * @param Map<DrawableId, Int>                residentTriangleCountById Each resident drawable's uploaded triangle count.
 * @param Map<ElementOwner, OverlayPlacement> drawnByOwner              Each mesh the store holds the drawn positions of, as it
 *   was placed.
 * @return OverlayLayout The plan; empty when nothing pairs.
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
		// A 2D overlay pairs each mesh with a resident drawable, so a lattice (which has none) is never placed here.
		val drawableId = mesh.pairedDrawableId ?: continue
		val residentVertexCount = residentVertexCountById[drawableId] ?: continue
		// Only the Edit overlay draws faces, so only its face flags have to match.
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
 * Plans a direct overlay's store layout: the meshes are walked in overlay order and each placed one gets the
 * next region, as [planOverlayLayout] does, but each mesh pairs against its OWN positions and triangle
 * indices rather than a resident drawable; a mesh whose arrays disagree with its counts is left out rather
 * than guessed at.  Pure, so the rule is testable without a device.
 *
 * @param DirectMeshOverlay direct The overlay to place.
 * @return DirectOverlayLayout The plan; empty when nothing pairs.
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