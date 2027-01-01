package org.umamo.ui.viewport.gizmo

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushPass
import org.umamo.edit.brush.BrushProgress
import org.umamo.edit.brush.BrushedMesh
import org.umamo.edit.brush.MovedMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.viewport.BrushSettings

/*
 * What a brush stroke edits, and the computation every target shares.  The stroke itself only moves points
 * (org.umamo.edit.brush); a target says which points an area offers and how moved ones are shown and stored.
 */

/**
 * What the brushes of one area edit.  Called on the UI thread.
 *
 * @param TShare  What one moved mesh comes to in the model.
 * @param TResult What a whole stroke comes to in the model.
 */
internal interface BrushTarget<TShare : Any, TResult : Any> {
	/**
	 * Captures what a stroke pressed now can reach.
	 *
	 * @param BrushSettings settings The brush's settings.
	 * @return BrushCapture The capture.
	 */
	fun capture(settings: BrushSettings): BrushCapture<TShare, TResult>

	/**
	 * Shows an uncommitted result in place of the one before it.
	 *
	 * @param PuppetModel baseModel The model the result was folded onto, which a commit may have replaced since.
	 * @param TResult     result    The result.
	 */
	fun show(baseModel: PuppetModel, result: TResult)

	/** Takes down what [show] put up and goes back to showing the committed model. */
	fun clear()
}

/**
 * The meshes a stroke was pressed over, and how their moved points land in the model.  It never changes, and the
 * operation strip keeps it to run the stroke again.
 *
 * @param TShare  What one moved mesh comes to in the model.
 * @param TResult What a whole stroke comes to in the model.
 */
internal interface BrushCapture<TShare : Any, TResult : Any> {
	/** The meshes as they were at the press. */
	val meshes: List<BrushMesh>

	/**
	 * Converts one moved mesh to what the model stores.  Pure, and called from any thread for several meshes at once.
	 *
	 * @param MovedMesh moved The mesh, with at least one moved point.
	 * @return TShare Its share of the result.
	 */
	fun shareOf(moved: MovedMesh): TShare

	/**
	 * Gathers the shares and folds them onto [baseModel].  Pure, and called from any thread.
	 *
	 * @param PuppetModel     baseModel The model.
	 * @param List<MovedMesh> moved     The moved meshes, in the order of [meshes].
	 * @param List<TShare>    shares    The share of each moved mesh.
	 * @return TResult The result.
	 */
	fun fold(baseModel: PuppetModel, moved: List<MovedMesh>, shares: List<TShare>): TResult

	/**
	 * Commits a result as one undo step.
	 *
	 * @param EditorSession   session The editor session.
	 * @param TResult         result  The result.
	 * @param List<MovedMesh> moved   The moved meshes.
	 * @param ElementEditKind kind    The edit kind labeling the step.
	 * @return Boolean True when an undo step was recorded.
	 */
	fun commit(session: EditorSession, result: TResult, moved: List<MovedMesh>, kind: ElementEditKind): Boolean

	/**
	 * Puts the result of running the stroke again in place of the one its step holds.
	 *
	 * @param EditorSession       session The editor session.
	 * @param AdjustableOperation record  The record the rerun was given.
	 * @param TResult             result  The rerun's result.
	 */
	fun amend(session: EditorSession, record: AdjustableOperation, result: TResult)
}

/**
 * One computation of a stroke, as the UI thread asks for it.
 *
 * @property BrushPass    pass      What to compute, and where an earlier result left off.
 * @property BrushCapture capture   The meshes the stroke was pressed over.
 * @property PuppetModel  baseModel The model the result folds onto.
 */
internal class BrushStrokeRequest<TShare : Any, TResult : Any>(
	val pass: BrushPass,
	val capture: BrushCapture<TShare, TResult>,
	val baseModel: PuppetModel,
)

/**
 * One computed stroke.
 *
 * @property TResult         landed   What it comes to in the model.
 * @property List<MovedMesh> moved    The meshes with points somewhere else than at the press.  Empty when the stroke
 *                                    changed nothing and records no step.
 * @property BrushProgress   progress Where the next request can go on from.
 */
internal class BrushStrokeResult<TResult : Any>(
	val landed: TResult,
	val moved: List<MovedMesh>,
	val progress: BrushProgress,
)

/**
 * One mesh as a request computed it.
 *
 * @property MovedMesh mesh  The mesh after the pass.
 * @property TShare?   share What it comes to in the model, or null when nothing of it moved.
 */
private class ComputedMesh<TShare : Any>(
	val mesh: MovedMesh,
	val share: TShare?,
)

/**
 * Computes one mesh of the request.  Safe to run for several meshes at once.
 *
 * @param BrushedMesh mesh The mesh as the earlier result left it.
 * @return ComputedMesh The mesh after the pass.
 */
private fun <TShare : Any> BrushStrokeRequest<TShare, *>.computed(mesh: BrushedMesh): ComputedMesh<TShare> {
	val moved = pass.computed(mesh)

	return ComputedMesh(moved, if (moved.moved.isEmpty()) null else capture.shareOf(moved))
}

/**
 * Folds every computed mesh onto the request's model.
 *
 * @param List<ComputedMesh> computed The request's meshes, in order.
 * @return BrushStrokeResult The result.
 */
private fun <TShare : Any, TResult : Any> BrushStrokeRequest<TShare, TResult>.resultOf(computed: List<ComputedMesh<TShare>>): BrushStrokeResult<TResult> {
	val moved = computed.filter { mesh -> mesh.share != null }.map { mesh -> mesh.mesh }

	return BrushStrokeResult(
		landed = capture.fold(baseModel, moved, computed.mapNotNull { mesh -> mesh.share }),
		moved = moved,
		progress = pass.progressAfter(computed.map { mesh -> mesh.mesh }),
	)
}

/**
 * Computes a stroke one mesh after another.
 *
 * @param BrushStrokeRequest request The request.
 * @return BrushStrokeResult The result.
 */
internal fun <TShare : Any, TResult : Any> computeBrushStroke(request: BrushStrokeRequest<TShare, TResult>): BrushStrokeResult<TResult> =
	request.resultOf(request.pass.progress.meshes.map { mesh -> request.computed(mesh) })

/**
 * Computes a stroke with its meshes in parallel chunks on the caller's dispatcher, weighted by how many points each has.
 * The result is the same as [computeBrushStroke]'s, element for element.
 *
 * @param BrushStrokeRequest request        The request.
 * @param Int                minChunkWeight The least weight a chunk carries (tests lower it to force chunking).
 * @return BrushStrokeResult The result.
 */
internal suspend fun <TShare : Any, TResult : Any> computeBrushStrokeParallel(request: BrushStrokeRequest<TShare, TResult>, minChunkWeight: Int = DRIVE_MIN_CHUNK_WEIGHT): BrushStrokeResult<TResult> =
	request.resultOf(mapInBalancedChunks(request.pass.progress.meshes, { mesh -> mesh.pointCount + 1 }, minChunkWeight) { mesh -> request.computed(mesh) })