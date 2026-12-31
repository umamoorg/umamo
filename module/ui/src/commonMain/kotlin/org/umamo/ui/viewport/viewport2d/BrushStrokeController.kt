package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshTopology
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.grabParameters
import org.umamo.edit.brush.grabRows
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.render.ViewportCamera
import org.umamo.ui.transform.MeshDriveJob
import org.umamo.ui.transform.MeshDriveRequest
import org.umamo.ui.transform.MeshDriveResult
import org.umamo.ui.transform.OwnerWorldGeometry
import org.umamo.ui.transform.commitDrive
import org.umamo.ui.transform.computeMeshDrive
import org.umamo.ui.transform.grabDriveJobs
import org.umamo.ui.transform.registerGrabStrokeAdjustment
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.ModalDriveWorker
import org.umamo.ui.viewport.gizmo.ModalGestureState
import org.umamo.ui.viewport.gizmo.holdsPrimary
import org.umamo.ui.viewport.gizmo.screenToWorld
import org.umamo.ui.viewport.wheelSteps

/**
 * A stroke from its press to its end.
 *
 * @property BrushKind           brush    The brush that paints it.
 * @property EditGeometryCapture captured The session's geometry at the press.
 * @property List<BrushMesh>     meshes   That geometry as the brush math reads it, parallel to the captured owners.
 * @property BrushStroke         stroke   The pointer's path so far, with the settings the brush had at the press.
 * @property ViewportCamera      camera   The camera the last pointer event saw, which a size changed without one goes by.
 */
internal class BrushGesture(
	val brush: BrushKind,
	val captured: EditGeometryCapture,
	val meshes: List<BrushMesh>,
	var stroke: BrushStroke,
	var camera: ViewportCamera,
) {
	/** The world geometry of each of [meshes]. */
	val geometries: List<OwnerWorldGeometry> = captured.geometries.map { owner -> owner.worldGeometry }

	/** The owners in reach and how strongly the brush carries each of their points, measured with the size it has now. */
	var jobs: List<MeshDriveJob> = grabDriveJobs(stroke, meshes, geometries)
		private set

	/** Whether the pointer is somewhere else than it was pressed. */
	val hasMoved: Boolean
		get() = stroke.samples.first().let { press -> stroke.samples.last().let { now -> now.x != press.x || now.y != press.y } }

	/**
	 * Goes on to another place or size.
	 *
	 * @param BrushSample next Where the pointer is now and how large the brush is.
	 */
	fun follow(next: BrushSample) {
		val isResized = next.radius != stroke.samples.last().radius
		stroke = stroke.copy(samples = stroke.samples + next)

		// What the brush carries was under it at the press, so only a new size changes it.
		if (isResized) {
			jobs = grabDriveJobs(stroke, meshes, geometries)
		}
	}
}

/**
 * The strokes of the brush armed in one viewport, over the meshes or lattices being edited: it follows the pointer from
 * the press, previews what the brush has done so far through [drive], and lands it at the release as one undo step the
 * operation strip can adjust.
 *
 * One instance per area, created with `remember(areaId)`, since the pointer loop keeps the one it started with.
 *
 * @param String             areaId         The viewport area the overlay covers.
 * @param EditorSession      session        The session owning the model, the selection, and the armed brush.
 * @param BrushSettingsStore brushSettings  The application's brush settings.
 * @param MeshDrivePreview   preview        Where the stroke shows before it lands.
 * @param Function           geometry       The session's geometry as the overlay last composed it.
 * @param Function           backFacingPick How the area picks what faces away, read at each press.
 * @param Function           resync         Puts the renderer back on what is committed, once a stroke has ended.
 */
internal class BrushStrokeController(
	private val areaId: String,
	private val session: EditorSession,
	private val brushSettings: BrushSettingsStore,
	private val preview: MeshDrivePreview,
	private val geometry: () -> EditGeometryCapture,
	private val backFacingPick: () -> BackFacingPick,
	private val resync: () -> Unit,
) {
	private val gesture = ModalGestureState<BrushGesture, MeshRestPositions>()

	// The drive shown last, which the release lands.
	private var publishedRequest: MeshDriveRequest? = null
	private var publishedResult: MeshDriveResult? = null

	/** Computes what the brush has done off the UI thread.  The overlay runs it (ModalDriveEffect). */
	val drive =
		ModalDriveWorker<MeshDriveRequest, MeshDriveResult>(
			gesture = gesture,
			computeSequential = ::computeMeshDrive,
			computeOffThread = { request -> computeMeshDriveParallel(request) },
			publish = { request, result ->
				publishedRequest = request
				publishedResult = result
				preview.show(request, result)
			},
		)

	/** Whether a stroke is held. */
	val isRunning: Boolean get() = gesture.capture != null

	/**
	 * Handles one pointer event while [brush] is armed in this viewport and nothing else has the pointer.
	 *
	 * @param BrushKind          brush  The armed brush.
	 * @param PointerEvent       event  The full pointer event (buttons and modifiers).
	 * @param PointerInputChange change The event's first change (position and consumption).
	 * @param ViewportCamera     camera The area camera.
	 * @param IntSize            size   The area size in pixels.
	 * @return Boolean True when the brush took the event.  A middle drag, a Shift+Wheel, and a right-click are left alone
	 *                 while no stroke is held.
	 */
	fun handleEvent(brush: BrushKind, event: PointerEvent, change: PointerInputChange, camera: ViewportCamera, size: IntSize): Boolean {
		val stroke = gesture.capture

		when (event.type) {
			PointerEventType.Press -> {
				if (stroke == null) {
					// A right or middle press beside a held primary button goes on to what it does without a brush.
					if (!event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed || event.buttons.isTertiaryPressed) {
						return false
					}

					begin(brush, change.position, camera, size)
				} else if (event.buttons.isSecondaryPressed) {
					cancel()
				}
			}

			PointerEventType.Move -> {
				if (stroke == null) {
					return false
				}

				follow(stroke, sampleAt(stroke.brush, change.position, camera, size), camera)
			}

			PointerEventType.Release -> {
				if (stroke == null) {
					return false
				}

				// A consumed release is Compose's synthetic one as the pointer input is torn down, so the stroke drops.
				if (change.isConsumed) {
					cancel()
				} else if (!event.buttons.isPrimaryPressed) {
					follow(stroke, sampleAt(stroke.brush, change.position, camera, size), camera)
					finish(stroke)
				}
			}

			PointerEventType.Scroll -> {
				val modifiers = event.keyboardModifiers

				if (stroke == null && modifiers.isShiftPressed) {
					return false
				}

				// Wheel up (negative) makes the brush stronger or larger.
				val steps = -event.wheelSteps(change)

				// A stroke keeps the strength it began with, so every turn during one resizes.
				if (stroke == null && modifiers.holdsPrimary()) {
					brushSettings.stepBrushStrength(brush, steps)
				} else {
					brushSettings.stepBrushSize(stroke?.brush ?: brush, steps)
					followSize()
				}
			}

			else -> {
				return stroke != null
			}
		}

		change.consume()

		return true
	}

	/** Goes on with the held stroke at the size its brush has now, or does nothing when that has not changed. */
	private fun followSize() {
		val stroke = gesture.capture ?: return
		follow(stroke, stroke.stroke.samples.last().copy(radius = brushSettings[stroke.brush].size / stroke.camera.zoom), stroke.camera)
	}

	/** Follows a size changed by anything but the pointer, such as a key, for as long as the overlay is shown. */
	suspend fun followSizeChanges() {
		snapshotFlow { gesture.capture?.let { stroke -> brushSettings[stroke.brush].size } }.collect { followSize() }
	}

	/** Drops the held stroke without a trace.  Does nothing when there is none. */
	fun cancel() {
		if (!gesture.end()) {
			return
		}

		publishedRequest = null
		publishedResult = null
		preview.clear()
		session.setBrushStrokeRunning(false)
		resync()
	}

	/**
	 * Starts a stroke over everything being edited.
	 *
	 * @param BrushKind      brush    The brush.
	 * @param Offset         position The press in area-local pixels.
	 * @param ViewportCamera camera   The area camera.
	 * @param IntSize        size     The area size in pixels.
	 */
	private fun begin(brush: BrushKind, position: Offset, camera: ViewportCamera, size: IntSize) {
		when (brush) {
			BrushKind.Grab -> {}

			// These have no command yet, so none of them can be armed.
			BrushKind.Push, BrushKind.Smooth, BrushKind.Pinch -> {
				return
			}
		}

		// A press can come before the overlay has recomposed after the stroke before it.  A stroke lands whole shapes, so one
		// over the older geometry would take that stroke back.
		val captured = geometry().takeIf { composed -> composed.isCurrentFor(session) } ?: captureEditGeometry(session)
		val settings = brushSettings[brush]
		val meshes = captured.geometries.map { owner -> BrushMesh(owner.worldPosed, owner.topology, movablePoints(owner, settings, session.meshSelection.value)) }
		val stroke = BrushStroke(listOf(sampleAt(brush, position, camera, size)), settings.strength, settings.falloff, settings.connectedOnly)
		gesture.begin(BrushGesture(brush, captured, meshes, stroke, camera), position)
		session.setBrushStrokeRunning(true)
	}

	/**
	 * Which of an owner's points the brush may move: the selected ones where the brush keeps to those, less what faces away
	 * wherever the area dims it, so a stroke over a wrapped lattice bends its near side alone.
	 *
	 * @param EditOwnerGeometry owner     The owner.
	 * @param BrushSettings     settings  The brush's settings.
	 * @param MeshSelection     selection What is selected.
	 * @return BooleanArray? Whether each point may move, or null when all may.
	 */
	private fun movablePoints(owner: EditOwnerGeometry, settings: BrushSettings, selection: MeshSelection): BooleanArray? {
		val facesAway = owner.gizmoFor(backFacingPick()).backFacing?.vertices

		if (!settings.selectedOnly && facesAway == null) {
			return null
		}

		val pointCount = owner.worldPosed.size / 2
		val selected = if (settings.selectedOnly) MeshTopology.coveredVertexIndicesWithin(selection.elementsOf(owner.owner), owner.topology, pointCount) else null

		return BooleanArray(pointCount) { pointIndex -> (selected == null || pointIndex in selected) && facesAway?.get(pointIndex) != true }
	}

	/**
	 * The pointer's place and the brush's size in world units, through the camera this event saw.
	 *
	 * @param BrushKind      brush    The brush.
	 * @param Offset         position The pointer in area-local pixels.
	 * @param ViewportCamera camera   The area camera.
	 * @param IntSize        size     The area size in pixels.
	 * @return BrushSample The sample.
	 */
	private fun sampleAt(brush: BrushKind, position: Offset, camera: ViewportCamera, size: IntSize): BrushSample {
		val (worldX, worldZ) = screenToWorld(position.x, position.y, camera, size)

		return BrushSample(worldX, worldZ, brushSettings[brush].size / camera.zoom)
	}

	/**
	 * Goes on with a stroke to [next] and drives it, unless that is where it already is.
	 *
	 * @param BrushGesture   stroke The stroke.
	 * @param BrushSample    next   Where the pointer is now and how large the brush is.
	 * @param ViewportCamera camera The camera the sample was taken with.
	 */
	private fun follow(stroke: BrushGesture, next: BrushSample, camera: ViewportCamera) {
		stroke.camera = camera

		if (next == stroke.stroke.samples.last()) {
			return
		}

		stroke.follow(next)
		drive.submit(MeshDriveRequest(MeshOperatorKind.Grab, stroke.stroke.grabParameters(), stroke.jobs, slide = null, session.model.value, stroke.captured.stage))
	}

	/**
	 * Ends a stroke at its last place, landing what it did as one undo step.  One that reached nothing, or that ends where it
	 * began, records none.
	 *
	 * @param BrushGesture stroke The stroke.
	 */
	private fun finish(stroke: BrushGesture) {
		drive.settle()

		val request = publishedRequest
		val result = publishedResult

		if (request != null && result != null && request.jobs.isNotEmpty() && stroke.hasMoved) {
			val movedIndicesByDrawable = request.jobs.mapNotNull { job -> job.drawableId?.let { drawableId -> drawableId to job.movedIndices.toList() } }.toMap()
			val stage = stroke.captured.stage

			if (session.commitDrive(result.foldedOnto(session.model.value), stage, ElementEditKind.GrabBrush, movedIndicesByDrawable)) {
				// The release took a sample of its own, so the stroke ended with the size and the zoom of now.
				val rows = stroke.stroke.grabRows(brushSettings[stroke.brush].size, ViewportSettings.BRUSH_SIZE_RANGE)
				registerGrabStrokeAdjustment(session, areaId, rows, stroke.stroke, stroke.camera.zoom, stroke.meshes, stroke.geometries, stage)
			}
		}

		// With the step landed, ending is the same as dropping: the renderer goes to what is committed.
		cancel()
	}
}