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
 * Target interface and shared computation for brush strokes.  The stroke engine only moves points
 * (org.umamo.edit.brush); each target defines which points are editable and how results are previewed and stored.
 */

/**
 * Editable brush target for a single area.  Called on the UI thread.
 *
 * @param TShare  Per-mesh model payload produced by a stroke.
 * @param TResult Combined model payload for a complete stroke.
 */
internal interface BrushTarget<TShare : Any, TResult : Any> {
	/**
	 * Captures the editable meshes for a new stroke.
	 *
	 * @param BrushSettings settings The brush's settings.
	 * @return BrushCapture The capture.
	 */
	fun capture(settings: BrushSettings): BrushCapture<TShare, TResult>

	/**
	 * Previews an uncommitted stroke result.
	 *
	 * @param PuppetModel baseModel The model the result was folded onto, which a commit may have replaced since.
	 * @param TResult     result    The result.
	 */
	fun show(baseModel: PuppetModel, result: TResult)

	/** Clears the preview shown by [show] and restores the committed model. */
	fun clear()
}

/**
 * Immutable snapshot of the meshes targeted by a stroke and how moved vertices map back to the model.  Retained by
 * the operation strip for re-execution.
 *
 * @param TShare  Per-mesh model payload produced by a stroke.
 * @param TResult Combined model payload for a complete stroke.
 */
internal interface BrushCapture<TShare : Any, TResult : Any> {
	/** The meshes captured at pointer press. */
	val meshes: List<BrushMesh>

	/**
	 * Converts one modified mesh into its model payload.  Pure and safe to call concurrently across threads.
	 *
	 * @param MovedMesh moved The modified mesh (at least one vertex moved).
	 * @return TShare The per-mesh payload.
	 */
	fun shareOf(moved: MovedMesh): TShare

	/**
	 * Combines per-mesh payloads and folds them onto [baseModel].  Pure and safe to call from any thread.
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
	 * Replaces the stroke's committed undo step with a recomputed result.
	 *
	 * @param EditorSession       session The editor session.
	 * @param AdjustableOperation record  The record the rerun was given.
	 * @param TResult             result  The rerun's result.
	 */
	fun amend(session: EditorSession, record: AdjustableOperation, result: TResult)
}

/**
 * A single stroke computation request issued by the UI thread.
 *
 * @property BrushPass    pass      The pass parameters and prior progress.
 * @property BrushCapture capture   The captured target meshes.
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
 * @property TResult         landed   The combined model payload.
 * @property List<MovedMesh> moved    Meshes with vertices displaced from their press positions; empty when nothing
 *                                    changed and no undo step is recorded.
 * @property BrushProgress   progress The progress snapshot for subsequent requests.
 */
internal class BrushStrokeResult<TResult : Any>(
	val landed: TResult,
	val moved: List<MovedMesh>,
	val progress: BrushProgress,
)

/**
 * Result of computing a single mesh in a request.
 *
 * @property MovedMesh mesh  The mesh after the pass.
 * @property TShare?   share The per-mesh model payload, or null if no vertex moved.
 */
private class ComputedMesh<TShare : Any>(
	val mesh: MovedMesh,
	val share: TShare?,
)

/**
 * Computes one mesh of the request.  Safe to run concurrently across meshes.
 *
 * @param BrushedMesh mesh The mesh state from the previous progress snapshot.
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
 * Computes a stroke sequentially across meshes.
 *
 * @param BrushStrokeRequest request The request.
 * @return BrushStrokeResult The result.
 */
internal fun <TShare : Any, TResult : Any> computeBrushStroke(request: BrushStrokeRequest<TShare, TResult>): BrushStrokeResult<TResult> =
	request.resultOf(request.pass.progress.meshes.map { mesh -> request.computed(mesh) })

/**
 * Computes a stroke in parallel chunks weighted by vertex count on the caller's dispatcher.  Produces the same
 * element-by-element result as [computeBrushStroke].
 *
 * @param BrushStrokeRequest request        The request.
 * @param Int                minChunkWeight Minimum total weight per chunk (lowered in tests to force chunking).
 * @return BrushStrokeResult The result.
 */
internal suspend fun <TShare : Any, TResult : Any> computeBrushStrokeParallel(request: BrushStrokeRequest<TShare, TResult>, minChunkWeight: Int = DRIVE_MIN_CHUNK_WEIGHT): BrushStrokeResult<TResult> =
	request.resultOf(mapInBalancedChunks(request.pass.progress.meshes, { mesh -> mesh.pointCount + 1 }, minChunkWeight) { mesh -> request.computed(mesh) })