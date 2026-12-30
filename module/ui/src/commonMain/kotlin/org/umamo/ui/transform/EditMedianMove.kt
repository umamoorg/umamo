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
 * A typed or scrubbed Vertex / Median value as an Edit- or Pose-mode move: a Grab of every covered vertex or lattice
 * point, captured, driven, committed, and registered on the operation settings strip exactly as a viewport Grab is,
 * so the step, its label, and every later strip adjustment are the viewport's own.  A typed depth is the same Grab
 * moving the lattice points in depth.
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
 * The covered vertices captured for a move of their median: a Grab capture over every covered vertex with no
 * proportional weights and every other owner in the edit as a bystander, each owner's captured geometry (a mesh's,
 * which it inverts through, or a lattice's), and the median the move measures from.
 *
 * Built for one write and reused only until something commits: the operation strip keeps the capture of the step
 * it registers and re-derives its halos on adjustment, so a later write must capture afresh.
 *
 * @property ModalTransformCapture                 transform       The Grab capture.
 * @property Map<ElementOwner, OwnerWorldGeometry> geometryByOwner Each captured owner's geometry, a bystander's
 *                                                                 included.
 * @property WorldMedian                           median          The covered median as captured.
 * @property ElementEditStage                      stage           Where the geometry was captured, and so how a moved lattice lands.
 */
internal class CoveredMedianMove(
	val transform: ModalTransformCapture,
	val geometryByOwner: Map<ElementOwner, OwnerWorldGeometry>,
	val median: WorldMedian,
	val stage: ElementEditStage,
) {
	/**
	 * The Grab that puts the median's [coordinate] on [worldValue]: the difference on that coordinate, and exactly
	 * none on the others, so a value typed on one never nudges another by a rounding step.
	 *
	 * @param MedianCoordinate coordinate The coordinate typed on.
	 * @param Float            worldValue The world coordinate (or depth, in world px) the median should land on.
	 * @return TransformGestureParameters? The Grab, or null when the median is already there or a depth is typed over
	 *                                     vertices that carry none.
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
 * Captures the vertices [selection] covers across [geometries] for a move of their median.  The pivot is the median
 * point with no anchors: a Grab ignores the pivot, and Individual Origins would only build connectivity islands for
 * nothing.  Every owner in the edit is offered, each with its topology, the way the viewport's Grab offers them, so
 * turning proportional editing on from the strip afterward reaches the same meshes and lattices that Grab's would.
 *
 * @param MeshSelection                      selection       The mesh selection.
 * @param List<OwnerWorldGeometry>           geometries      Every owner in the edit, as captured from the committed model.
 * @param Map<ElementOwner, ElementTopology> topologyByOwner Each owner's topology, as captured with its geometry; an
 *                                                           owner without one is not offered.
 * @param ElementEditStage                   stage           Where they were captured.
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
 * What a scrub of the median shows for one frame, without committing anything: the meshes folded into the model,
 * and the lattices' moved points - which the 2D viewport's cage draws while the art stays put at rest - with their
 * pending forms at the pose, which the art follows.
 *
 * @param CoveredMedianMove move       The captured move.
 * @param MedianCoordinate  coordinate The coordinate scrubbed.
 * @param Float             worldValue The world coordinate (or depth) the median would land on.
 * @return MeshDriveResult? The previewed drive, or null when it would change nothing or a modal transform owns the
 *                          meshes.
 */
internal fun EditorSession.previewCoveredMedianMove(move: CoveredMedianMove, coordinate: MedianCoordinate, worldValue: Float): MeshDriveResult? {
	if (activeMeshOperator.value != null) {
		return null
	}

	val parameters = move.parametersFor(coordinate, worldValue) ?: return null

	return move.drive(parameters, model.value)
}

/**
 * Moves the covered vertices so their median's [coordinate] lands on [worldValue], as one undo step
 * registered on the operation strip in [areaId] as a Grab whose proportional rows start off and stay adjustable.
 *
 * @param CoveredMedianMove move       The captured move.
 * @param MedianCoordinate  coordinate The coordinate typed on.
 * @param Float             worldValue The world coordinate (or depth) the median should land on.
 * @param String            areaId     The area the strip shows in.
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