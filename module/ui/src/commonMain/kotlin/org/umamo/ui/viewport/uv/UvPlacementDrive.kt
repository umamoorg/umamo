package org.umamo.ui.viewport.uv

import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.applyAffine

/*
 * Pure placement drive computation run off the UI thread: evaluates the frozen gesture into a placement
 * and display affine per tile, then transforms each moving island's frozen positions.
 */

/**
 * One placement drive's request, resolved on the UI thread so the rotation tracker sees every event.
 *
 * @property MeshOperatorKind           operator   The operator.
 * @property PlacementGestureParameters parameters The display-space parameters the pointer frame yielded.
 * @property PlacementGesture           gesture    The frozen capture.
 */
internal class PlacementDriveRequest(
	val operator: MeshOperatorKind,
	val parameters: PlacementGestureParameters,
	val gesture: PlacementGesture,
)

/**
 * One placement drive's result.
 *
 * @property PlacementDragResult         evaluation The placements, affines, readout, and collisions.
 * @property Map<DrawableId, FloatArray> preview    Each moving island's display positions.
 */
internal class PlacementDriveResult(
	val evaluation: PlacementDragResult,
	val preview: Map<DrawableId, FloatArray>,
)

/**
 * Evaluates [request] and transforms each moving island's frozen positions by its tile's display affine.
 *
 * @param PlacementDriveRequest request The request.
 * @return PlacementDriveResult The result.
 */
internal fun computePlacementDrive(request: PlacementDriveRequest): PlacementDriveResult {
	val gestureData = request.gesture
	val evaluation =
		evaluatePlacementDrag(
			operatorKind = request.operator,
			parameters = request.parameters,
			movers = gestureData.movers,
			bystanders = gestureData.bystanders,
			occupancy = gestureData.occupancy,
			pageWidth = gestureData.pageWidth,
			pageHeight = gestureData.pageHeight,
			extrude = gestureData.extrude,
		)

	val preview = LinkedHashMap<DrawableId, FloatArray>()

	for ((drawableId, frozen) in gestureData.frozenPositionsByDrawable) {
		val tileId = gestureData.tileByDrawable[drawableId] ?: continue
		val affine = evaluation.displayAffineByTile[tileId] ?: continue
		preview[drawableId] = applyAffine(frozen, affine)
	}

	return PlacementDriveResult(evaluation, preview)
}