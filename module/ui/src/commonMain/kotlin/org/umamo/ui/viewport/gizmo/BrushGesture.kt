package org.umamo.ui.viewport.gizmo

import org.umamo.edit.BrushKind
import org.umamo.edit.brush.BrushPass
import org.umamo.edit.brush.BrushProgress
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.PuppetModel

/**
 * An in-flight brush stroke from pointer press to release or cancel.  Each request carries the whole stroke and the last
 * published progress, so a request the drive worker skips loses nothing.
 *
 * @property BrushKind    brush    The active brush.
 * @property BrushCapture captured What the stroke can reach, as it was at pointer press.
 * @param BrushStroke    stroke The stroke at the press, with its settings.
 * @param Float          size   The brush radius in screen pixels at the press.
 * @param ViewportCamera camera The camera at the press.
 */
internal class BrushGesture<TShare : Any, TResult : Any>(
	val brush: BrushKind,
	val captured: BrushCapture<TShare, TResult>,
	stroke: BrushStroke,
	size: Float,
	camera: ViewportCamera,
) {
	/** Pointer path accumulated so far, with settings captured at press. */
	var stroke: BrushStroke = stroke
		private set

	/** The camera of the latest pointer event. */
	var camera: ViewportCamera = camera
		private set

	/** The brush radius in screen pixels that the operation strip's Size row starts from. */
	var shownSize: Float = size
		private set

	/** The camera zoom at the moment [shownSize] was in use. */
	var shownZoom: Float = camera.zoom
		private set

	private var progress: BrushProgress = BrushProgress.atPress(stroke, captured.meshes)

	/**
	 * Takes the camera of a pointer event, whether or not the event adds to the stroke.
	 *
	 * @param ViewportCamera next The camera.
	 */
	fun lookThrough(next: ViewportCamera) {
		camera = next

		// Grab measures its reach once, with the size the brush has now.  Every other brush goes by the size at the press.
		if (brush == BrushKind.Grab) {
			shownZoom = next.zoom
		}
	}

	/**
	 * Appends a sample to the stroke.
	 *
	 * @param BrushSample next The updated pointer position and brush radius.
	 * @param Float       size The brush radius in screen pixels.
	 */
	fun follow(next: BrushSample, size: Float) {
		stroke = stroke.copy(samples = stroke.samples + next)

		if (brush == BrushKind.Grab) {
			shownSize = size
		}
	}

	/**
	 * Builds the request that computes the stroke so far.
	 *
	 * @param PuppetModel baseModel The model the result folds onto.
	 * @return BrushStrokeRequest The request.
	 */
	fun request(baseModel: PuppetModel): BrushStrokeRequest<TShare, TResult> = BrushStrokeRequest(BrushPass(brush, stroke, progress), captured, baseModel)

	/**
	 * Takes in a published result, so later requests can go on from it.
	 *
	 * @param BrushStrokeResult result The published result.
	 */
	fun advanceTo(result: BrushStrokeResult<TResult>) {
		progress = result.progress
	}
}