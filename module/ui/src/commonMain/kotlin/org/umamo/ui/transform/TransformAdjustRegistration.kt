package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.TransformPivotMode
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
 * The modal transforms' registrations on the operation settings strip - the half that needs geometry.
 * The rows and what they mean live in :edit (TransformAdjust.kt, next to the merge's); what stays in :ui
 * is the rerun each gesture needs, because a rerun replays the RETAINED capture through the viewport's
 * frozen world geometry (OwnerWorldGeometry, which needs :render's evaluator and so cannot sit in
 * :edit), applies the shared operator math (:edit's TransformOperators.kt), and lands a lattice's points at the
 * stage they were captured at, as the confirm did.  These are the 2D viewport's gestures: the Edit- and Pose-mode
 * element transform, the vertex slide, and the Object-mode transform.  The UV editor's texture-coordinate transform
 * has the same shape over its own frozen frame, which needs no evaluator, so its registration is in :edit
 * (UvTransformAdjust.kt).
 */

/**
 * Registers the Edit- or Pose-mode element transform that just committed as the session's adjustable operation,
 * whose rerun replays the RETAINED [transform] under the edited rows over the gesture's own step.  Call it right
 * after the commit and before the operator clears (its teardown drops the capture the caller still holds).
 * Synchronous: an evaluation is the per-pointer-frame cost.
 *
 * @param EditorSession              session         The session the gesture committed into.
 * @param String                     areaId          The viewport the gesture ran in (where the strip shows).
 * @param ModalTransformCapture      transform       The frozen capture.
 * @param Map                        geometryByOwner Each captured owner's world geometry, a bystander's
 *                                                   included.
 * @param ElementEditStage           stage           Where the geometry was captured.
 * @param TransformGestureParameters parameters      The numbers the gesture landed with.
 * @param ProportionalRows?          proportional    The proportional rows, or null when the gesture took no weights.
 * @param Boolean                    rotatesInDepth  True when the gesture could rotate in depth (a Pose-mode Rotate), which
 *                                                   adds the depth rows.
 * @param Function                   onProportional  Receives the adjusted record and its proportional state
 *                                                   (null for off) after each landed adjustment, so the next gesture can start from it and a caller can write
 *                                                   back only the rows the rigger set; unused when [proportional] is null.
 * @return AdjustableOperation? The record, or null when the session refused the registration or the
 *                              operator has no rows.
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
 * Registers the Vertex Slide that just committed as the session's adjustable operation, with its
 * one Factor row.  The rerun slides the same vertex along the same frozen edge by the row's factor
 * from the record's base, through the drive's own compute - a lattice's point along its grid line, landed at
 * [stage]; the capture's other owners stay where the base has them.
 *
 * @param EditorSession         session         The session the gesture committed into.
 * @param String                areaId          The viewport the gesture ran in.
 * @param ModalTransformCapture transform       The frozen capture.
 * @param Map                   geometryByOwner Each captured owner's world geometry, a bystander's included.
 * @param ElementEditStage      stage           Where the geometry was captured.
 * @param ElementOwner          owner           The mesh or lattice the sliding vertex lives in.
 * @param Int                   vertexIndex     The sliding vertex.
 * @param Int                   neighborIndex   The edge's far endpoint the slide landed toward.
 * @param Float                 factor          The landed factor.
 * @return AdjustableOperation? The record, or null when the session refused the registration.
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
 * Registers the Object-mode transform that just committed as the session's adjustable operation: the mesh
 * registration without proportional rows, each whole drawable inverted through its frozen geometry over every
 * vertex, and each warp and each bone in the capture moved as a whole by the adjusted numbers (the Object drive's own
 * landing).  A bone's scale is one number, and what is selected beside it scales as it does, so a Scale that moved one
 * shows its factors as one number ([transformParameters]).
 *
 * @param EditorSession              session         The session the gesture committed into.
 * @param String?                    areaId          The viewport the gesture ran in, or the area a panel-driven
 *                                                   transform's strip should show in (null shows it nowhere).
 * @param ModalTransformCapture      transform       The frozen capture.
 * @param Map                        geometryByOwner Each moving drawable's frozen world geometry.
 * @param TransformGestureParameters parameters      The numbers the gesture landed with.
 * @param Map<DeformerId, BonePose>  bonePoses       Each moving bone as the default pose drew it when the gesture began.
 * @return AdjustableOperation? The record, or null when the session refused the registration or the
 *                              operator has no rows.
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
 * Registers the Pose-mode transform of whole bones that just committed as the session's adjustable operation: each
 * bone posed again from where the gesture found it by the adjusted numbers (the drive's own landing), laid over the
 * pending forms the step started from.  A bone's scale is one number, so a Scale shows its factors as one number
 * ([transformParameters]).
 *
 * @param EditorSession              session    The session the gesture committed into.
 * @param String?                    areaId     The viewport the gesture ran in.
 * @param ModalTransformCapture      transform  The frozen capture.
 * @param Map<DeformerId, BonePose>  poseById   Each posed bone as the gesture found it.
 * @param TransformGestureParameters parameters The numbers the gesture landed with.
 * @return AdjustableOperation? The record, or null when the session refused the registration or the
 *                              operator has no rows.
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
 * Registers a world transform of ONE drawable or warp that committed outside any gesture - the Properties panel's
 * Position and Size rows - as the session's adjustable operation, with the rows the viewport's Object-mode G / S
 * register and the same rerun.  Pinned to the owner's bounds center (a cursor pivot there), so an adjusted Size row
 * scales about the point the panel scaled about rather than the vertex centroid.
 *
 * @param EditorSession              session    The session the transform committed into.
 * @param String?                    areaId     The area the strip should show in, or null for nowhere.
 * @param OwnerWorldGeometry         geometry   The frozen geometry the commit was planned against.
 * @param MeshOperatorKind           kind       Grab for a move, Scale for a resize.
 * @param TransformGestureParameters parameters The numbers the commit landed with, in world space.
 * @return AdjustableOperation? The record, or null when the session refused the registration.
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