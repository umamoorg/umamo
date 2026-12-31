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
 * An in-flight brush stroke from pointer press to release or cancel.
 *
 * @property BrushKind           brush    The active brush.
 * @property EditGeometryCapture captured The session geometry captured at pointer press.
 * @property List<BrushMesh>     meshes   Brush-ready meshes derived from [captured], parallel to its owners.
 * @property BrushStroke         stroke   Pointer path accumulated so far, with settings captured at press.
 * @property ViewportCamera      camera   Camera from the most recent pointer event, used for non-pointer resize updates.
 */
internal class BrushGesture(
	val brush: BrushKind,
	val captured: EditGeometryCapture,
	val meshes: List<BrushMesh>,
	var stroke: BrushStroke,
	var camera: ViewportCamera,
) {
	/** World geometry for each owner in [meshes]. */
	val geometries: List<OwnerWorldGeometry> = captured.geometries.map { owner -> owner.worldGeometry }

	/** Owners within reach and per-point brush weights, computed with the current radius. */
	var jobs: List<MeshDriveJob> = grabDriveJobs(stroke, meshes, geometries)
		private set

	/** Whether the latest sample differs from the press position. */
	val hasMoved: Boolean
		get() = stroke.samples.first().let { press -> stroke.samples.last().let { now -> now.x != press.x || now.y != press.y } }

	/**
	 * Appends a sample to the stroke.
	 *
	 * @param BrushSample next The updated pointer position and brush radius.
	 */
	fun follow(next: BrushSample) {
		val isResized = next.radius != stroke.samples.last().radius
		stroke = stroke.copy(samples = stroke.samples + next)

		// Affected points are anchored at the press position, so only a radius change recomputes weights.
		if (isResized) {
			jobs = grabDriveJobs(stroke, meshes, geometries)
		}
	}
}

/**
 * Manages armed brush strokes for one viewport area over editable meshes and lattices, previewing
 * deformations through [drive] and committing each stroke as a single adjustable undo step on release.
 *
 * One instance per area, created with `remember(areaId)`, because the pointer loop captures it for its lifetime.
 *
 * @param String             areaId         The viewport area the overlay covers.
 * @param EditorSession      session        The session owning the model, selection, and armed brush.
 * @param BrushSettingsStore brushSettings  The application's brush settings.
 * @param MeshDrivePreview   preview        Target for uncommitted stroke previews.
 * @param Function           geometry       Returns the session geometry as last composed by the overlay.
 * @param Function           backFacingPick Returns the area's back-facing pick policy, read at each press.
 * @param Function           resync         Restores the renderer to the committed model after a stroke ends.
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

	// Last published drive result, committed on release.
	private var publishedRequest: MeshDriveRequest? = null
	private var publishedResult: MeshDriveResult? = null

	/** Background worker that computes stroke deformations off the UI thread, driven by `ModalDriveEffect`. */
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

	/** Whether a brush stroke is currently active. */
	val isRunning: Boolean get() = gesture.capture != null

	/**
	 * Handles a pointer event while [brush] is armed in this viewport.
	 *
	 * @param BrushKind          brush  The armed brush.
	 * @param PointerEvent       event  The full pointer event (buttons and modifiers).
	 * @param PointerInputChange change The event's first change (position and consumption).
	 * @param ViewportCamera     camera The area camera.
	 * @param IntSize            size   The area size in pixels.
	 * @return Boolean True if the brush consumed the event; false for middle-drag, Shift+Wheel, and right-click when idle.
	 */
	fun handleEvent(brush: BrushKind, event: PointerEvent, change: PointerInputChange, camera: ViewportCamera, size: IntSize): Boolean {
		val stroke = gesture.capture

		when (event.type) {
			PointerEventType.Press -> {
				if (stroke == null) {
					// Defer right- or middle-button presses so navigation and context actions work while idle.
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

				// A consumed release indicates a synthetic teardown event from Compose, so cancel the stroke.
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

				// Strength is fixed for the duration of a stroke, so scrolling mid-stroke always resizes.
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

	/** Updates the active stroke with the brush's current radius if it has changed. */
	private fun followSize() {
		val stroke = gesture.capture ?: return
		follow(stroke, stroke.stroke.samples.last().copy(radius = brushSettings[stroke.brush].size / stroke.camera.zoom), stroke.camera)
	}

	/** Observes non-pointer brush radius changes (such as keyboard shortcuts) while the overlay is mounted. */
	suspend fun followSizeChanges() {
		snapshotFlow { gesture.capture?.let { stroke -> brushSettings[stroke.brush].size } }.collect { followSize() }
	}

	/** Cancels the active stroke and clears its preview; no-op when no stroke is active. */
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
	 * Starts a stroke over the currently editable owners.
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

		// A press can arrive before recomposition reflects the previous stroke; using stale geometry would revert it.
		val captured = geometry().takeIf { composed -> composed.isCurrentFor(session) } ?: captureEditGeometry(session)
		val settings = brushSettings[brush]
		val meshes = captured.geometries.map { owner -> BrushMesh(owner.worldPosed, owner.topology, movablePoints(owner, settings, session.meshSelection.value)) }
		val stroke = BrushStroke(listOf(sampleAt(brush, position, camera, size)), settings.strength, settings.falloff, settings.connectedOnly)
		gesture.begin(BrushGesture(brush, captured, meshes, stroke, camera), position)
		session.setBrushStrokeRunning(true)
	}

	/**
	 * Computes which points of [owner] the brush may move, respecting selection-only and back-facing masks.
	 *
	 * @param EditOwnerGeometry owner     The owner being captured.
	 * @param BrushSettings     settings  The active brush settings.
	 * @param MeshSelection     selection The current mesh selection.
	 * @return BooleanArray? Per-point mask, or null if all points may move.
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
	 * Converts pointer position and brush radius into world space using [camera].
	 *
	 * @param BrushKind      brush    The brush.
	 * @param Offset         position The pointer position in area-local pixels.
	 * @param ViewportCamera camera   The area camera.
	 * @param IntSize        size     The area size in pixels.
	 * @return BrushSample The world-space brush sample.
	 */
	private fun sampleAt(brush: BrushKind, position: Offset, camera: ViewportCamera, size: IntSize): BrushSample {
		val (worldX, worldZ) = screenToWorld(position.x, position.y, camera, size)

		return BrushSample(worldX, worldZ, brushSettings[brush].size / camera.zoom)
	}

	/**
	 * Advances [stroke] to [next] and submits a preview drive if the sample changed.
	 *
	 * @param BrushGesture   stroke The active stroke.
	 * @param BrushSample    next   The updated pointer position and brush radius.
	 * @param ViewportCamera camera The camera used to compute [next].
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
	 * Finishes [stroke] and commits its result as one undo step if it affected any points and moved.
	 *
	 * @param BrushGesture stroke The active stroke.
	 */
	private fun finish(stroke: BrushGesture) {
		drive.settle()

		val request = publishedRequest
		val result = publishedResult

		if (request != null && result != null && request.jobs.isNotEmpty() && stroke.hasMoved) {
			val movedIndicesByDrawable = request.jobs.mapNotNull { job -> job.drawableId?.let { drawableId -> drawableId to job.movedIndices.toList() } }.toMap()
			val stage = stroke.captured.stage

			if (session.commitDrive(result.foldedOnto(session.model.value), stage, ElementEditKind.GrabBrush, movedIndicesByDrawable)) {
				// Capture the current brush size and zoom for the post-stroke adjustment strip.
				val rows = stroke.stroke.grabRows(brushSettings[stroke.brush].size, ViewportSettings.BRUSH_SIZE_RANGE)
				registerGrabStrokeAdjustment(session, areaId, rows, stroke.stroke, stroke.camera.zoom, stroke.meshes, stroke.geometries, stage)
			}
		}

		// Once committed, tear down the preview and resync the renderer to the committed model.
		cancel()
	}
}