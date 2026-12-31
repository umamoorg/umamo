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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshTopology
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.strokeRows
import org.umamo.edit.editKind
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.worksInPlace
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.drawableId
import org.umamo.ui.transform.BrushDriveRequest
import org.umamo.ui.transform.BrushDriveResult
import org.umamo.ui.transform.commitDrive
import org.umamo.ui.transform.computeBrushDrive
import org.umamo.ui.transform.registerBrushStrokeAdjustment
import org.umamo.ui.transform.relaxFollowedShape
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.ModalDriveWorker
import org.umamo.ui.viewport.gizmo.ModalGestureState
import org.umamo.ui.viewport.gizmo.holdsPrimary
import org.umamo.ui.viewport.gizmo.screenToWorld
import org.umamo.ui.viewport.wheelSteps
import kotlin.time.Duration.Companion.milliseconds

/** How often a stroke held still lays down another dab, in milliseconds. */
private const val HELD_DAB_INTERVAL_MILLIS = 50L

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
 * @param Function           textures       Returns the document's decoded atlas pages, or null when there are none.
 * @param Function           backFacingPick Returns the area's back-facing pick policy, read at each press.
 * @param Function           resync         Restores the renderer to the committed model after a stroke ends.
 */
internal class BrushStrokeController(
	private val areaId: String,
	private val session: EditorSession,
	private val brushSettings: BrushSettingsStore,
	private val preview: MeshDrivePreview,
	private val geometry: () -> EditGeometryCapture,
	private val textures: () -> PuppetTextures?,
	private val backFacingPick: () -> BackFacingPick,
	private val resync: () -> Unit,
) {
	private val gesture = ModalGestureState<BrushGesture, MeshRestPositions>()

	// Last published drive result, committed on release.
	private var published: BrushDriveResult? = null

	/** Background worker that computes stroke deformations off the UI thread, driven by `ModalDriveEffect`. */
	val drive =
		ModalDriveWorker<BrushDriveRequest, BrushDriveResult>(
			gesture = gesture,
			computeSequential = ::computeBrushDrive,
			computeOffThread = { request -> computeBrushDriveParallel(request) },
			publish = { request, result ->
				published = result
				gesture.capture?.advanceTo(result)
				preview.show(request.baseModel, result.drive)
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

					begin(brush, change.position, camera, size, isInverted = event.keyboardModifiers.holdsPrimary())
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
		follow(stroke, stroke.stroke.samples.last().copy(radius = brushSettings[stroke.brush].size / stroke.camera.zoom, isHeld = false), stroke.camera)
	}

	/** Observes non-pointer brush radius changes (such as keyboard shortcuts) while the overlay is mounted. */
	suspend fun followSizeChanges() {
		snapshotFlow { gesture.capture?.let { stroke -> brushSettings[stroke.brush].size } }.collect { followSize() }
	}

	/**
	 * Keeps a brush that works in place going while the pointer is held still during a stroke.  Runs while the overlay is
	 * mounted.
	 */
	suspend fun repeatWhileHeld() {
		snapshotFlow { gesture.capture }.collectLatest { stroke ->
			if (stroke == null || !stroke.brush.worksInPlace) {
				return@collectLatest
			}

			var lastCount = 0

			while (true) {
				delay(HELD_DAB_INTERVAL_MILLIS.milliseconds)

				// A stroke can end before this flow hears of it.
				if (gesture.capture !== stroke) {
					return@collectLatest
				}

				val dabCount = stroke.stroke.dabs().size

				// Travel lays down dabs of its own, so a held one is only due when there was none since the last check.
				if (dabCount == lastCount) {
					follow(stroke, stroke.stroke.samples.last().copy(isHeld = true), stroke.camera)
					lastCount = dabCount + 1
				} else {
					lastCount = dabCount
				}
			}
		}
	}

	/** Cancels the active stroke and clears its preview; no-op when no stroke is active. */
	fun cancel() {
		if (!gesture.end()) {
			return
		}

		published = null
		preview.clear()
		session.setBrushStrokeRunning(false)
		resync()
	}

	/**
	 * Starts a stroke over the currently editable owners.
	 *
	 * @param BrushKind      brush      The brush.
	 * @param Offset         position   The press in area-local pixels.
	 * @param ViewportCamera camera     The area camera.
	 * @param IntSize        size       The area size in pixels.
	 * @param Boolean        isInverted Whether the stroke is inverted, which holds until its release.
	 */
	private fun begin(brush: BrushKind, position: Offset, camera: ViewportCamera, size: IntSize, isInverted: Boolean) {
		// A press can arrive before recomposition reflects the previous stroke; using stale geometry would revert it.
		val captured = geometry().takeIf { composed -> composed.isCurrentFor(session) } ?: captureEditGeometry(session)
		val settings = brushSettings[brush]
		val textures = textures()
		val meshes =
			captured.geometries.map { owner ->
				BrushMesh(owner.worldPosed, owner.topology, movablePoints(owner, settings, session.meshSelection.value)) { relaxFollowedShape(captured.model, owner.worldGeometry, captured.stage, textures) }
			}
		val stroke = BrushStroke(listOf(sampleAt(brush, position, camera, size)), settings.strength, settings.falloff, settings.connectedOnly, settings.lockBorders, isInverted, settings.relaxMethod)
		val begun = if (brush == BrushKind.Grab) GrabGesture(captured, meshes, stroke, settings.size, camera) else DabGesture(brush, captured, meshes, stroke, settings.size, camera)
		gesture.begin(begun, position)
		session.setBrushStrokeRunning(true)

		// The press is a dab of its own, which a brush that works in place already shows.
		if (brush.worksInPlace) {
			drive.submit(begun.request(session.model.value))
		}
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

		// A held sample always counts, since it lays down a dab where the pointer already is.
		if (!next.isHeld && next == stroke.stroke.samples.last().copy(isHeld = false)) {
			return
		}

		stroke.follow(next, brushSettings[stroke.brush].size)
		drive.submit(stroke.request(session.model.value))
	}

	/**
	 * Finishes [stroke] and commits its result as one undo step if it left any point somewhere else.
	 *
	 * @param BrushGesture stroke The active stroke.
	 */
	private fun finish(stroke: BrushGesture) {
		drive.settle()

		val result = published

		if (result != null && result.movedByOwner.isNotEmpty()) {
			val movedIndicesByDrawable = result.movedByOwner.entries.mapNotNull { (owner, moved) -> owner.drawableId?.let { drawableId -> drawableId to moved.toList() } }.toMap()
			val stage = stroke.captured.stage

			if (session.commitDrive(result.drive.foldedOnto(session.model.value), stage, stroke.brush.editKind, movedIndicesByDrawable)) {
				val rows = stroke.stroke.strokeRows(stroke.brush, stroke.shownSize, ViewportSettings.BRUSH_SIZE_RANGE)
				registerBrushStrokeAdjustment(session, areaId, rows, stroke.brush, stroke.stroke, stroke.shownZoom, stroke.meshes, stroke.geometries, stage)
			}
		}

		// Once committed, tear down the preview and resync the renderer to the committed model.
		cancel()
	}
}