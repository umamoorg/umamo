package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelection
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.transform.IndividualOriginScope
import org.umamo.edit.transform.ModalCaptureSource
import org.umamo.edit.transform.ModalTransformCapture
import org.umamo.edit.transform.ProportionalRows
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.buildModalTransformCapture
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel

/*
 * Executes typed or scrubbed Vertex/Median panel edits as Edit- or Pose-mode Grab drives, registered
 * on the operation settings strip identically to viewport Grabs.
 */

/** A coordinate of the covered median the panel types on: a world axis, or the depth a lattice's points carry. */
internal enum class MedianCoordinate {
	/** World x, across. */
	X,

	/** World z, up. */
	Z,

	/** Depth along world Y, positive into the screen; only a lattice's points carry it. */
	Depth,
}

/** The median coordinate this world axis names. */
internal val WorldAxis.medianCoordinate: MedianCoordinate
	get() =
		when (this) {
			WorldAxis.X -> MedianCoordinate.X
			WorldAxis.Z -> MedianCoordinate.Z
		}

/**
 * Captured vertices and Grab state for moving the covered median.  Built for one write; capture afresh after commit.
 *
 * @property ModalTransformCapture                 transform       The Grab capture.
 * @property Map<ElementOwner, OwnerWorldGeometry> geometryByOwner Each captured owner's geometry, including bystanders.
 * @property WorldMedian                           median          The covered median as captured.
 * @property ElementEditStage                      stage           The capture stage controlling how lattice edits land.
 */
internal class CoveredMedianMove(
	val transform: ModalTransformCapture,
	val geometryByOwner: Map<ElementOwner, OwnerWorldGeometry>,
	val median: WorldMedian,
	val stage: ElementEditStage,
) {
	/**
	 * Returns Grab parameters placing the median's [coordinate] at [worldValue].
	 *
	 * @param MedianCoordinate coordinate The coordinate to move.
	 * @param Float            worldValue The target world coordinate (or depth in world px).
	 * @return TransformGestureParameters? The Grab, or null if already there or depth is unavailable.
	 */
	fun parametersFor(coordinate: MedianCoordinate, worldValue: Float): TransformGestureParameters? {
		val delta =
			when (coordinate) {
				MedianCoordinate.X -> worldValue - median.worldX
				MedianCoordinate.Z -> worldValue - median.worldZ
				MedianCoordinate.Depth -> worldValue - (median.depth ?: return null)
			}

		if (delta == 0f) {
			return null
		}

		return when (coordinate) {
			MedianCoordinate.X -> TransformGestureParameters(delta, 0f, 1f, 1f, 0f)
			MedianCoordinate.Z -> TransformGestureParameters(0f, delta, 1f, 1f, 0f)
			MedianCoordinate.Depth -> TransformGestureParameters(0f, 0f, 1f, 1f, 0f, deltaDepth = delta)
		}
	}

	/**
	 * Runs the Grab through the viewport drive's own compute, folded onto [baseModel].
	 *
	 * @param TransformGestureParameters parameters The Grab.
	 * @param PuppetModel                baseModel  The model the moved rest shapes fold onto.
	 * @return MeshDriveResult Each moved mesh's new rest shape and each moved lattice's points (with their pending forms
	 *                         at the pose), with the folded model.
	 */
	fun drive(parameters: TransformGestureParameters, baseModel: PuppetModel): MeshDriveResult =
		computeMeshDrive(
			MeshDriveRequest(
				MeshOperatorKind.Grab,
				parameters,
				meshDriveJobs(transform, geometryByOwner, wholeMeshes = false),
				null,
				baseModel,
				stage,
			),
		)
}

/**
 * Captures the vertices [selection] covers across [geometries] for a median move.
 *
 * @param MeshSelection                      selection       The mesh selection.
 * @param List<OwnerWorldGeometry>           geometries      Every owner in the edit from the committed model.
 * @param Map<ElementOwner, ElementTopology> topologyByOwner Each owner's topology; owners without one are skipped.
 * @param ElementEditStage                   stage           The capture stage.
 * @return CoveredMedianMove? The move, or null when nothing is covered.
 */
internal fun coveredMedianMove(
	selection: MeshSelection,
	geometries: List<OwnerWorldGeometry>,
	topologyByOwner: Map<ElementOwner, ElementTopology>,
	stage: ElementEditStage = ElementEditStage.Rest,
): CoveredMedianMove? {
	val covered = coveredVerticesOf(selection, geometries, topologyByOwner)
	val median = coveredMedian(covered) ?: return null
	val coveredByOwner = covered.associate { owner -> owner.geometry.owner to owner.indices }
	val sources =
		geometries.mapNotNull { geometry ->
			topologyByOwner[geometry.owner]?.let { topology -> ModalCaptureSource(geometry.owner, geometry.world, topology, coveredByOwner[geometry.owner].orEmpty()) }
		}
	val transform =
		buildModalTransformCapture(
			sources = sources,
			pivotMode = TransformPivotMode.MedianPoint,
			individualOriginScope = IndividualOriginScope.ConnectivityIsland,
			operatorKind = MeshOperatorKind.Grab,
			activeAnchor = null,
			cursorAnchor = null,
		) ?: return null

	return CoveredMedianMove(transform, geometries.associateBy { geometry -> geometry.owner }, median, stage)
}

/**
 * Computes an unrecorded scrub preview moving the median's [coordinate] to [worldValue].
 *
 * @param CoveredMedianMove move       The captured move.
 * @param MedianCoordinate  coordinate The scrubbed coordinate.
 * @param Float             worldValue The target world coordinate (or depth).
 * @return MeshDriveResult? The previewed drive, or null when unchanged or a modal transform is active.
 */
internal fun EditorSession.previewCoveredMedianMove(move: CoveredMedianMove, coordinate: MedianCoordinate, worldValue: Float): MeshDriveResult? {
	if (activeMeshOperator.value != null) {
		return null
	}

	val parameters = move.parametersFor(coordinate, worldValue) ?: return null

	return move.drive(parameters, model.value)
}

/**
 * Moves the covered median's [coordinate] to [worldValue] as one undo step and registers it on the operation
 * strip in [areaId].
 *
 * @param CoveredMedianMove move       The captured move.
 * @param MedianCoordinate  coordinate The edited coordinate.
 * @param Float             worldValue The target world coordinate (or depth).
 * @param String            areaId     The area hosting the strip.
 */
internal fun EditorSession.moveCoveredMedianAdjustable(move: CoveredMedianMove, coordinate: MedianCoordinate, worldValue: Float, areaId: String) {
	if (activeMeshOperator.value != null) {
		return
	}

	// The drive always returns fresh arrays, so a median already in place stops here rather than recording an empty step.
	val parameters = move.parametersFor(coordinate, worldValue) ?: return
	val result = move.drive(parameters, model.value)
	val movedIndicesByDrawable =
		move.transform.entries.mapNotNull { entry -> entry.drawableId?.takeIf { drawableId -> drawableId in result.preview }?.let { drawableId -> drawableId to entry.movedIndices.toList() } }.toMap()
	val recorded = commitDrive(result, move.stage, ElementEditKind.Grab, movedIndicesByDrawable)

	// A commit that recorded nothing has no step of its own for the strip to amend.
	if (!recorded) {
		return
	}

	val settings = proportionalSettings.value
	// The panel's move takes no falloff, so the rows start off while carrying the session's remembered curve.
	val proportional = ProportionalRows(false, settings.falloff, settings.radiusWorld, settings.connectedOnly)
	registerMeshTransformAdjustment(this, areaId, move.transform, move.geometryByOwner, move.stage, parameters, proportional) { record, state ->
		if (record.adjustedKey in TransformParameterKeys.PROPORTIONAL_ROWS) {
			setProportionalEdit(state)
		}
	}
}