package org.umamo.ui.transform

import org.umamo.edit.BrushKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.brush.BrushDab
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushPiece
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.grabParameters
import org.umamo.edit.brush.meshAfter
import org.umamo.edit.brush.nearestPiece
import org.umamo.edit.brush.unfinishedStep
import org.umamo.edit.worksInPlace
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerId

/*
 * Brush-stroke drive compute, for the live preview, the commit, and operation-strip replays.  Grab goes through the
 * drive the Grab operator uses (MeshDrive.kt).  Every other brush builds up dab by dab over the meshes as they were at
 * the press, and lands through the same outcomes.  Pure over its request so the drive worker can run it off the UI thread.
 */

/** One brush stroke's drive request, resolved on the UI thread. */
internal sealed interface BrushDriveRequest {
	/** The model the new rest shapes fold onto. */
	val baseModel: PuppetModel

	/**
	 * A Grab stroke, whose result depends only on where it began and where it is now.
	 *
	 * @property MeshDriveRequest drive The Grab operator's request that carries the points under the brush.
	 */
	class Grab(val drive: MeshDriveRequest) : BrushDriveRequest {
		override val baseModel: PuppetModel get() = drive.baseModel
	}

	/**
	 * A stroke that builds up dab by dab.
	 *
	 * @property BrushKind        brush    The brush.
	 * @property BrushStroke      stroke   The whole stroke so far.
	 * @property DabProgress      progress How far an earlier result already took the stroke.
	 * @property ElementEditStage stage    The capture stage controlling how lattice edits land.
	 */
	class Dabs(
		val brush: BrushKind,
		val stroke: BrushStroke,
		val progress: DabProgress,
		override val baseModel: PuppetModel,
		val stage: ElementEditStage,
	) : BrushDriveRequest
}

/**
 * One brush stroke's drive result.
 *
 * @property MeshDriveResult             drive        The moved meshes and lattices, as every drive lands them.
 * @property Map<ElementOwner, Set<Int>> movedByOwner Points that are somewhere else than at the press.  Empty when the
 *                                                    stroke changed nothing and records no step.
 * @property DabProgress?                progress     Where the next request can go on from, or null for Grab.
 */
internal class BrushDriveResult(
	val drive: MeshDriveResult,
	val movedByOwner: Map<ElementOwner, Set<Int>>,
	val progress: DabProgress? = null,
)

/**
 * One mesh or lattice a stroke builds up over.
 *
 * @property OwnerWorldGeometry geometry The owner's world geometry at the press.
 * @property BrushMesh          pressed  Its points at the press.
 * @property BrushMesh          finished Its points after the finished dabs, which is [pressed] itself while none has reached it.
 */
internal class DabbedOwner(
	val geometry: OwnerWorldGeometry,
	val pressed: BrushMesh,
	val finished: BrushMesh = pressed,
)

/**
 * How far a stroke has been built up.  Never changes, so a later request can start from it while an older one is still
 * being computed.
 *
 * @property List<DabbedOwner> owners   The meshes and lattices the stroke can reach.
 * @property BrushPiece?       piece    With Connected Only, the piece the press chose, which belongs to the only owner.
 * @property Int               dabCount How many of the stroke's dabs the owners hold.
 */
internal class DabProgress(
	val owners: List<DabbedOwner>,
	val piece: BrushPiece?,
	val dabCount: Int = 0,
) {
	companion object {
		/**
		 * Returns the state at the press, before any dab.
		 *
		 * @param BrushStroke              stroke     The stroke.
		 * @param List<BrushMesh>          meshes     Candidate meshes captured at pointer press.
		 * @param List<OwnerWorldGeometry> geometries World geometry corresponding to [meshes] by index.
		 * @return DabProgress The state to build the stroke up from.
		 */
		fun atPress(stroke: BrushStroke, meshes: List<BrushMesh>, geometries: List<OwnerWorldGeometry>): DabProgress {
			val owners = meshes.mapIndexed { ownerIndex, mesh -> DabbedOwner(geometries[ownerIndex], mesh) }
			// A null piece means no point may move, so nothing is reached regardless.
			val piece = if (stroke.connectedOnly) stroke.samples.first().let { press -> nearestPiece(meshes, press.x, press.y) } else null

			return DabProgress(if (piece == null) owners else listOf(owners[piece.meshIndex]), piece)
		}
	}
}

/**
 * The dabs a request adds to what its progress already holds.
 *
 * @param BrushDriveRequest.Dabs request The request.
 */
internal class PendingDabs(request: BrushDriveRequest.Dabs) {
	private val all: List<BrushDab> = request.stroke.dabs()

	/** How many dabs the whole stroke has so far. */
	val totalCount: Int = all.size

	/** The finished dabs not yet applied. */
	val added: List<BrushDab> = all.subList(request.progress.dabCount, all.size)

	/**
	 * The rest of the way to the pointer, shown and landed but never carried over to the next request.  Null for a brush
	 * that works in place, whose dabs say all there is to do.
	 */
	val unfinished: BrushDab? = if (request.brush.worksInPlace) null else request.stroke.unfinishedStep(all)
}

/**
 * One owner's share of a dab stroke's result.
 *
 * @property DabbedOwner     owner   The owner with the added dabs applied.
 * @property Set<Int>        moved   Points that are somewhere else than at the press.
 * @property MeshJobOutcome? outcome The moved shape, or null when nothing of it moved.
 */
internal class DabbedOwnerOutcome(
	val owner: DabbedOwner,
	val moved: Set<Int>,
	val outcome: MeshJobOutcome?,
)

/**
 * Builds the request that runs a whole stroke from its press.
 *
 * @param BrushKind                brush      The brush.
 * @param BrushStroke              stroke     The stroke.
 * @param List<BrushMesh>          meshes     Candidate meshes captured at pointer press.
 * @param List<OwnerWorldGeometry> geometries World geometry corresponding to [meshes] by index.
 * @param PuppetModel              baseModel  The model the result folds onto.
 * @param ElementEditStage         stage      The capture stage.
 * @return BrushDriveRequest The request.
 */
internal fun wholeStrokeRequest(
	brush: BrushKind,
	stroke: BrushStroke,
	meshes: List<BrushMesh>,
	geometries: List<OwnerWorldGeometry>,
	baseModel: PuppetModel,
	stage: ElementEditStage,
): BrushDriveRequest =
	when (brush) {
		BrushKind.Grab -> grabRequest(stroke, grabDriveJobs(stroke, meshes, geometries), baseModel, stage)
		BrushKind.Push, BrushKind.Smooth, BrushKind.Pinch -> BrushDriveRequest.Dabs(brush, stroke, DabProgress.atPress(stroke, meshes, geometries), baseModel, stage)
	}

/**
 * Builds a Grab stroke's request from jobs that are already measured.
 *
 * @param BrushStroke        stroke    The stroke.
 * @param List<MeshDriveJob> jobs      The points under the brush, from [grabDriveJobs].
 * @param PuppetModel        baseModel The model the result folds onto.
 * @param ElementEditStage   stage     The capture stage.
 * @return BrushDriveRequest The request.
 */
internal fun grabRequest(stroke: BrushStroke, jobs: List<MeshDriveJob>, baseModel: PuppetModel, stage: ElementEditStage): BrushDriveRequest =
	BrushDriveRequest.Grab(MeshDriveRequest(MeshOperatorKind.Grab, stroke.grabParameters(), jobs, slide = null, baseModel, stage))

/**
 * Computes a stroke's result, one owner after another.
 *
 * @param BrushDriveRequest request The request.
 * @return BrushDriveResult The result.
 */
internal fun computeBrushDrive(request: BrushDriveRequest): BrushDriveResult =
	when (request) {
		is BrushDriveRequest.Grab -> {
			grabResult(request, computeMeshDrive(request.drive))
		}

		is BrushDriveRequest.Dabs -> {
			val dabs = PendingDabs(request)

			foldDabs(request, dabs, request.progress.owners.map { owner -> dabbedOwnerOutcome(owner, request, dabs) })
		}
	}

/**
 * Wraps a finished Grab drive, which moves nothing while the pointer is where it was pressed.
 *
 * @param BrushDriveRequest.Grab request The request.
 * @param MeshDriveResult        drive   Its finished drive.
 * @return BrushDriveResult The result.
 */
internal fun grabResult(request: BrushDriveRequest.Grab, drive: MeshDriveResult): BrushDriveResult {
	val parameters = request.drive.parameters
	val hasMoved = parameters.deltaX != 0f || parameters.deltaY != 0f

	return BrushDriveResult(drive, if (hasMoved) request.drive.jobs.associate { job -> job.owner to job.movedIndices } else emptyMap())
}

/**
 * Applies [dabs] to one owner and compares it with the press.  Pure and safe to run in parallel.
 *
 * @param DabbedOwner            owner   The owner as the earlier result left it.
 * @param BrushDriveRequest.Dabs request The request.
 * @param PendingDabs            dabs    The request's added dabs.
 * @return DabbedOwnerOutcome The owner's share of the result.
 */
internal fun dabbedOwnerOutcome(owner: DabbedOwner, request: BrushDriveRequest.Dabs, dabs: PendingDabs): DabbedOwnerOutcome {
	val piece = request.progress.piece
	val finished = request.stroke.meshAfter(request.brush, owner.finished, dabs.added, piece)
	val shown = dabs.unfinished?.let { step -> request.stroke.meshAfter(request.brush, finished, listOf(step), piece) } ?: finished
	val moved = movedPoints(owner.pressed, shown)

	return DabbedOwnerOutcome(
		owner = DabbedOwner(owner.geometry, owner.pressed, finished),
		moved = moved,
		outcome = if (moved.isEmpty()) null else owner.geometry.outcomeOf(shown.positions, moved),
	)
}

/**
 * Finds the points whose position differs between two states of one mesh.
 *
 * @param BrushMesh before The earlier state.
 * @param BrushMesh after  The later state.
 * @return Set<Int> The moved point indices, in ascending order.
 */
private fun movedPoints(before: BrushMesh, after: BrushMesh): Set<Int> {
	if (after === before) {
		return emptySet()
	}

	/**
	 * Whether one coordinate differs.  No brush reaches a point without a place, and NaN is never equal to itself.
	 *
	 * @param Int slot The coordinate's index.
	 * @return Boolean True when it differs.
	 */
	fun differs(slot: Int): Boolean = after.positions[slot] != before.positions[slot] && !after.positions[slot].isNaN()

	return (0 until after.positions.size / 2).filterTo(LinkedHashSet()) { pointIndex -> differs(pointIndex * 2) || differs(pointIndex * 2 + 1) }
}

/**
 * Gathers each owner's share of a dab stroke and folds the moved ones onto the request's model.
 *
 * @param BrushDriveRequest.Dabs   request  The request.
 * @param PendingDabs              dabs     The request's added dabs.
 * @param List<DabbedOwnerOutcome> outcomes Each owner's share, in the order of the progress's owners.
 * @return BrushDriveResult The result.
 */
internal fun foldDabs(request: BrushDriveRequest.Dabs, dabs: PendingDabs, outcomes: List<DabbedOwnerOutcome>): BrushDriveResult {
	val movedByOwner = outcomes.filter { outcome -> outcome.moved.isNotEmpty() }.associate { outcome -> outcome.owner.geometry.owner to outcome.moved }
	val latticeMoved = movedByOwner.entries.mapNotNull { (owner, moved) -> owner.deformerId?.let { deformerId -> deformerId to moved } }.toMap()

	return BrushDriveResult(
		drive = foldDrive(request.baseModel, outcomes.mapNotNull { outcome -> outcome.outcome }, latticeMoved, request.stage),
		movedByOwner = movedByOwner,
		progress = DabProgress(outcomes.map { outcome -> outcome.owner }, request.progress.piece, dabs.totalCount),
	)
}