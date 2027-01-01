package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.adjusted
import org.umamo.edit.floatValue
import org.umamo.edit.transform.IndividualOriginScope
import org.umamo.edit.transform.ModalTransformCapture
import org.umamo.edit.transform.ProportionalRows
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.TransformRowSpace
import org.umamo.edit.transform.buildModalTransformCapture
import org.umamo.edit.transform.meshBounds
import org.umamo.edit.transform.rederiveProportionalHalos
import org.umamo.edit.transform.slideParameters
import org.umamo.edit.transform.transformGestureParametersOf
import org.umamo.edit.transform.transformParameters
import org.umamo.render.eval.BonePose
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner

/*
 * Operation-strip registrations for 2D modal transforms (Edit/Pose element transforms, vertex slide,
 * and Object transforms) and brush strokes.  Lives in :ui because reruns replay frozen OwnerWorldGeometry, which
 * requires :render's evaluator; row definitions stay in :edit (TransformAdjust.kt and BrushAdjust.kt).
 */

/**
 * Registers a committed Edit- or Pose-mode element transform on the operation strip.  Call immediately after
 * commit and before the operator clears its capture.
 *
 * @param EditorSession              session         The editor session.
 * @param String                     areaId          The area hosting the strip.
 * @param ModalTransformCapture      transform       The frozen capture.
 * @param Map                        geometryByOwner Each captured owner's world geometry, including bystanders.
 * @param ElementEditStage           stage           The capture stage.
 * @param TransformGestureParameters parameters      The committed gesture parameters.
 * @param ProportionalRows?          proportional    The proportional rows, or null when unused.
 * @param Boolean                    rotatesInDepth  True when the gesture can rotate in depth (Pose-mode Rotate).
 * @param Function                   onProportional  Receives the adjusted record and proportional state after each landed adjustment.
 * @return AdjustableOperation? The record, or null when refused or when the operator has no rows.
 */
internal fun registerMeshTransformAdjustment(
	session: EditorSession,
	areaId: String,
	transform: ModalTransformCapture,
	geometryByOwner: Map<ElementOwner, OwnerWorldGeometry>,
	stage: ElementEditStage,
	parameters: TransformGestureParameters,
	proportional: ProportionalRows?,
	rotatesInDepth: Boolean = false,
	onProportional: (AdjustableOperation, ProportionalEditState?) -> Unit,
): AdjustableOperation? {
	val kind = transform.operatorKind
	val movesInDepth = kind == MeshOperatorKind.Grab && transform.entries.any { entry -> geometryByOwner[entry.owner] is LatticeWorldGeometry }
	val rows = transformParameters(kind, parameters, TransformRowSpace.World, proportional, rotatesInDepth, movesInDepth)

	if (rows.isEmpty()) {
		return null
	}

	return session.registerAdjustableOperation(AdjustableOperationKind.TransformElements, session.model.value, areaId, rows) { record ->
		val adjusted = transformGestureParametersOf(kind, TransformRowSpace.World, record.parameters)
		val proportionalRows = rederiveProportionalHalos(transform, record.parameters)
		// The drive's own compute and landing, so a replay and the gesture it replays cannot drift apart.
		val jobs = meshDriveJobs(transform, geometryByOwner, wholeMeshes = false)

		if (!session.amendDrive(record, computeMeshDrive(MeshDriveRequest(kind, adjusted, jobs, null, record.baseSnapshot.model, stage)), stage)) {
			return@registerAdjustableOperation
		}

		if (proportionalRows != null) {
			onProportional(record, proportionalRows.asState())
		}

		if (rotatesInDepth && record.adjustedKey in TransformParameterKeys.DEPTH_ROWS) {
			session.setPivotDepth(adjusted.pivotDepth)
			session.setDepthSurface(adjusted.depthSurface)
		}
	}
}

/**
 * Registers a committed brush stroke on the operation strip.  Each adjustment runs the whole stroke again from the press.
 *
 * @param EditorSession            session       The editor session.
 * @param String                   areaId        The area hosting the strip.
 * @param List<OperatorParameter>  rows          The operation-strip parameter rows.
 * @param BrushKind                brush         The brush the stroke was painted with.
 * @param BrushStroke              stroke        The committed stroke.
 * @param Float                    pixelsPerUnit Screen pixels per world unit when the Size row's size was in use.
 * @param List<BrushMesh>          meshes        Candidate meshes captured at pointer press.
 * @param List<OwnerWorldGeometry> geometries    World geometry corresponding to [meshes] by index.
 * @param ElementEditStage         stage         The capture stage.
 * @return AdjustableOperation? The registered operation record, or null when registration was refused.
 */
internal fun registerBrushStrokeAdjustment(
	session: EditorSession,
	areaId: String,
	rows: List<OperatorParameter>,
	brush: BrushKind,
	stroke: BrushStroke,
	pixelsPerUnit: Float,
	meshes: List<BrushMesh>,
	geometries: List<OwnerWorldGeometry>,
	stage: ElementEditStage,
): AdjustableOperation? =
	session.registerAdjustableOperation(AdjustableOperationKind.BrushStroke, session.model.value, areaId, rows) { record ->
		val request = wholeStrokeRequest(brush, stroke.adjusted(brush, record.parameters, pixelsPerUnit), meshes, geometries, record.baseSnapshot.model, stage)
		session.amendDrive(record, computeBrushDrive(request).drive, stage)
	}

/**
 * Registers a committed Vertex Slide on the operation strip with its Factor row.
 *
 * @param EditorSession         session         The editor session.
 * @param String                areaId          The area hosting the strip.
 * @param ModalTransformCapture transform       The frozen capture.
 * @param Map                   geometryByOwner Each captured owner's world geometry, including bystanders.
 * @param ElementEditStage      stage           The capture stage.
 * @param ElementOwner          owner           The mesh or lattice containing the sliding vertex.
 * @param Int                   vertexIndex     The sliding vertex index.
 * @param Int                   neighborIndex   The edge endpoint slid toward.
 * @param Float                 factor          The committed slide factor.
 * @return AdjustableOperation? The record, or null when registration was refused.
 */
internal fun registerSlideAdjustment(
	session: EditorSession,
	areaId: String,
	transform: ModalTransformCapture,
	geometryByOwner: Map<ElementOwner, OwnerWorldGeometry>,
	stage: ElementEditStage,
	owner: ElementOwner,
	vertexIndex: Int,
	neighborIndex: Int,
	factor: Float,
): AdjustableOperation? =
	session.registerAdjustableOperation(AdjustableOperationKind.SlideVertex, session.model.value, areaId, slideParameters(factor)) { record ->
		val adjustedFactor = record.parameters.floatValue(TransformParameterKeys.SLIDE_FACTOR, factor)
		val jobs = meshDriveJobs(transform, geometryByOwner, wholeMeshes = false).filter { job -> job.owner == owner }
		val slide = SlideMove(owner, vertexIndex, SlideLanding(neighborIndex, adjustedFactor))
		val request = MeshDriveRequest(MeshOperatorKind.VertexSlide, TransformGestureParameters.IDENTITY, jobs, slide, record.baseSnapshot.model, stage)
		session.amendDrive(record, computeMeshDrive(request), stage)
	}

/**
 * Registers a committed Object-mode transform on the operation strip.
 *
 * @param EditorSession              session         The editor session.
 * @param String?                    areaId          The area hosting the strip, or null to hide it.
 * @param ModalTransformCapture      transform       The frozen capture.
 * @param Map                        geometryByOwner Each moving drawable's frozen world geometry.
 * @param TransformGestureParameters parameters      The committed gesture parameters.
 * @param Map<DeformerId, BonePose>  bonePoses       Initial default poses for any moving bones.
 * @return AdjustableOperation? The record, or null when refused or when the operator has no rows.
 */
internal fun registerObjectTransformAdjustment(
	session: EditorSession,
	areaId: String?,
	transform: ModalTransformCapture,
	geometryByOwner: Map<ElementOwner, DrawableWorldGeometry>,
	parameters: TransformGestureParameters,
	bonePoses: Map<DeformerId, BonePose> = emptyMap(),
): AdjustableOperation? {
	val kind = transform.operatorKind
	// A gesture that moved a bone scaled by one number, whatever else moved beside it, and its rerun does too.
	val rows = transformParameters(kind, parameters, TransformRowSpace.World, proportional = null, scalesUniformly = bonePoses.isNotEmpty())

	if (rows.isEmpty()) {
		return null
	}

	return session.registerAdjustableOperation(AdjustableOperationKind.TransformObjects, session.model.value, areaId, rows) { record ->
		val adjusted = transformGestureParametersOf(kind, TransformRowSpace.World, record.parameters)
		val jobs = meshDriveJobs(transform, geometryByOwner, wholeMeshes = true)
		val request =
			ObjectDriveRequest(
				MeshDriveRequest(kind, adjusted, jobs, null, record.baseSnapshot.model),
				warpAffinesOf(transform, kind, adjusted),
				boneMovesOf(transform, kind, adjusted, bonePoses),
				BoneLanding.Object,
			)
		session.amendLastCommit(record, computeObjectDrive(request).landed)
	}
}

/**
 * Registers a committed Pose-mode bone transform on the operation strip.
 *
 * @param EditorSession              session    The editor session.
 * @param String?                    areaId     The area hosting the strip, or null to hide it.
 * @param ModalTransformCapture      transform  The frozen capture.
 * @param Map<DeformerId, BonePose>  poseById   Initial poses for each posed bone.
 * @param TransformGestureParameters parameters The committed gesture parameters.
 * @return AdjustableOperation? The record, or null when refused or when the operator has no rows.
 */
internal fun registerBonePoseAdjustment(
	session: EditorSession,
	areaId: String?,
	transform: ModalTransformCapture,
	poseById: Map<DeformerId, BonePose>,
	parameters: TransformGestureParameters,
): AdjustableOperation? {
	val kind = transform.operatorKind
	val rows = transformParameters(kind, parameters, TransformRowSpace.World, proportional = null, scalesUniformly = true)

	if (rows.isEmpty()) {
		return null
	}

	return session.registerAdjustableOperation(AdjustableOperationKind.PoseBones, session.model.value, areaId, rows) { record ->
		val adjusted = transformGestureParametersOf(kind, TransformRowSpace.World, record.parameters)
		val request = ObjectDriveRequest(MeshDriveRequest(kind, adjusted, emptyList(), null, record.baseSnapshot.model), emptyMap(), boneMovesOf(transform, kind, adjusted, poseById), BoneLanding.Pose)
		session.amendLastPendingDeformerForms(record, DeformerFormOverrides(pivots = computeObjectDrive(request).bonePivots))
	}
}

/**
 * Registers a panel-committed world transform of one drawable or warp on the operation strip, pivoted at its
 * bounds center.
 *
 * @param EditorSession              session    The editor session.
 * @param String?                    areaId     The area hosting the strip, or null to hide it.
 * @param OwnerWorldGeometry         geometry   The frozen geometry the commit was planned against.
 * @param MeshOperatorKind           kind       Grab for a move, Scale for a resize.
 * @param TransformGestureParameters parameters The committed world-space parameters.
 * @return AdjustableOperation? The record, or null when registration was refused.
 */
internal fun registerWorldAdjustment(
	session: EditorSession,
	areaId: String?,
	geometry: OwnerWorldGeometry,
	kind: MeshOperatorKind,
	parameters: TransformGestureParameters,
): AdjustableOperation? {
	val bounds = meshBounds(geometry.world)
	val transform =
		buildModalTransformCapture(
			sources = listOf(geometry.wholeObjectSource()),
			pivotMode = TransformPivotMode.Cursor,
			individualOriginScope = IndividualOriginScope.WholeMesh,
			operatorKind = kind,
			activeAnchor = null,
			cursorAnchor = bounds.centerX to bounds.centerY,
		) ?: return null
	// The rerun inverts a drawable through its frozen geometry, as the viewport's own capture does; a warp moves by
	// the rerun's affine alone.
	val rerunGeometry = if (geometry is DrawableWorldGeometry) mapOf(geometry.owner to geometry) else emptyMap()

	return registerObjectTransformAdjustment(session, areaId, transform, rerunGeometry, parameters)
}