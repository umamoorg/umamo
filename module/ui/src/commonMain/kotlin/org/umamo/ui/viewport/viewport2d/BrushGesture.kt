package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.BrushKind
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.transform.BrushDriveRequest
import org.umamo.ui.transform.BrushDriveResult
import org.umamo.ui.transform.DabProgress
import org.umamo.ui.transform.MeshDriveJob
import org.umamo.ui.transform.OwnerWorldGeometry
import org.umamo.ui.transform.grabDriveJobs
import org.umamo.ui.transform.grabRequest

/**
 * An in-flight brush stroke from pointer press to release or cancel.
 *
 * @property BrushKind           brush    The active brush.
 * @property EditGeometryCapture captured The session geometry captured at pointer press.
 * @property List<BrushMesh>     meshes   Brush-ready meshes derived from [captured], parallel to its owners.
 * @param BrushStroke    stroke The stroke at the press, with its settings.
 * @param Float          size   The brush radius in screen pixels at the press.
 * @param ViewportCamera camera The camera at the press.
 */
internal sealed class BrushGesture(
	val brush: BrushKind,
	val captured: EditGeometryCapture,
	val meshes: List<BrushMesh>,
	stroke: BrushStroke,
	size: Float,
	var camera: ViewportCamera,
) {
	/** World geometry for each owner in [meshes]. */
	val geometries: List<OwnerWorldGeometry> = captured.geometries.map { owner -> owner.worldGeometry }

	/** Pointer path accumulated so far, with settings captured at press. */
	var stroke: BrushStroke = stroke
		private set

	/** The brush radius in screen pixels of the latest sample. */
	var size: Float = size
		private set

	/** The brush radius in screen pixels that the operation strip's Size row starts from. */
	abstract val shownSize: Float

	/** The camera zoom at the moment [shownSize] was in use. */
	abstract val shownZoom: Float

	/**
	 * Appends a sample to the stroke.
	 *
	 * @param BrushSample next The updated pointer position and brush radius.
	 * @param Float       size The brush radius in screen pixels.
	 */
	open fun follow(next: BrushSample, size: Float) {
		stroke = stroke.copy(samples = stroke.samples + next)
		this.size = size
	}

	/**
	 * Builds the drive request for the stroke so far.
	 *
	 * @param PuppetModel baseModel The model the result folds onto.
	 * @return BrushDriveRequest The request.
	 */
	abstract fun request(baseModel: PuppetModel): BrushDriveRequest

	/**
	 * Takes in a published result, so later requests can go on from it.
	 *
	 * @param BrushDriveResult result The published result.
	 */
	open fun advanceTo(result: BrushDriveResult) {}
}

/**
 * A Grab stroke, which carries the points that were under the brush at the press.
 *
 * @param EditGeometryCapture captured The session geometry captured at pointer press.
 * @param List<BrushMesh>     meshes   Brush-ready meshes derived from [captured].
 * @param BrushStroke         stroke   The stroke at the press.
 * @param Float               size     The brush radius in screen pixels at the press.
 * @param ViewportCamera      camera   The camera at the press.
 */
internal class GrabGesture(
	captured: EditGeometryCapture,
	meshes: List<BrushMesh>,
	stroke: BrushStroke,
	size: Float,
	camera: ViewportCamera,
) : BrushGesture(BrushKind.Grab, captured, meshes, stroke, size, camera) {
	/** Owners within reach and per-point brush weights, computed with the current radius. */
	var jobs: List<MeshDriveJob> = grabDriveJobs(stroke, meshes, geometries)
		private set

	// The reach is measured once, with the size the brush has now.
	override val shownSize: Float get() = size
	override val shownZoom: Float get() = camera.zoom

	override fun follow(next: BrushSample, size: Float) {
		val isResized = next.radius != stroke.samples.last().radius
		super.follow(next, size)

		// Affected points are anchored at the press position, so only a radius change recomputes weights.
		if (isResized) {
			jobs = grabDriveJobs(stroke, meshes, geometries)
		}
	}

	override fun request(baseModel: PuppetModel): BrushDriveRequest = grabRequest(stroke, jobs, baseModel, captured.stage)
}

/**
 * A stroke that builds up dab by dab along its path.  Each request carries the whole stroke and the last published
 * result, so a request the drive worker skips loses nothing.
 *
 * @param BrushKind           brush    The active brush.
 * @param EditGeometryCapture captured The session geometry captured at pointer press.
 * @param List<BrushMesh>     meshes   Brush-ready meshes derived from [captured].
 * @param BrushStroke         stroke   The stroke at the press.
 * @param Float               size     The brush radius in screen pixels at the press.
 * @param ViewportCamera      camera   The camera at the press.
 */
internal class DabGesture(
	brush: BrushKind,
	captured: EditGeometryCapture,
	meshes: List<BrushMesh>,
	stroke: BrushStroke,
	size: Float,
	camera: ViewportCamera,
) : BrushGesture(brush, captured, meshes, stroke, size, camera) {
	private var progress: DabProgress = DabProgress.atPress(stroke, meshes, geometries)

	override val shownSize: Float = size
	override val shownZoom: Float = camera.zoom

	override fun request(baseModel: PuppetModel): BrushDriveRequest = BrushDriveRequest.Dabs(brush, stroke, progress, baseModel, captured.stage)

	override fun advanceTo(result: BrushDriveResult) {
		progress = result.progress ?: progress
	}
}