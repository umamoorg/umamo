package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.commitMeshPositions
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.property.setBoneEnvelopes
import org.umamo.edit.property.withBoneEnvelopes
import org.umamo.edit.transform.ModalTransformCapture
import org.umamo.edit.transform.PointsInDepth
import org.umamo.edit.transform.ProportionalInfluence
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.TransformPivotGroup
import org.umamo.edit.transform.applyOperator
import org.umamo.edit.transform.applyOperatorInDepth
import org.umamo.edit.transform.scaledEnvelope
import org.umamo.edit.transform.slideDepthByFactor
import org.umamo.edit.transform.slideVertexByFactor
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.boneId
import org.umamo.runtime.model.deformerId
import org.umamo.runtime.model.drawableId
import org.umamo.runtime.model.latticeDepthOf
import org.umamo.runtime.model.valuesFor

/*
 * The 2D modal drive's compute, shared by the Edit, Pose, and Object transforms and the operation settings strip's
 * replays: each moving mesh's frozen world shape through the operator (or the Vertex Slide), back through its
 * deformer chain onto its rest arrays, then one batch fold into the model.  A moving lattice's points come out in
 * world space as they are, and so do a moving bone's head and tail.  At rest a lattice or a bone drag moves the cage
 * and never the art, so nothing more happens per frame and only the landing lowers the points onto the model
 * (latticeReshapeOf, boneRestOf); at the pose the art follows a lattice, so each frame lowers its points to the
 * pending forms the renderer previews (posedLatticeForms).  The scale of an envelope moves no point: it comes out as
 * the bone's new sizes.  Pure over its request, so the drive worker can run it off the UI thread, and the per-owner
 * step in parallel.
 */

/**
 * One moving owner's share of a drive, everything the compute reads, taken on the UI thread: the frozen
 * world shape and pivot groups, the proportional halo and moved set AS THEY WERE when the request was
 * made (the UI thread reassigns the capture's own on a radius or falloff change), and the frozen geometry
 * a mesh's inverse runs through.
 *
 * @property ElementOwner                    owner            The drawable or the warp.
 * @property FloatArray                      positions        The frozen world positions the operator transforms (never mutated).
 * @property List<TransformPivotGroup>       groups           The pivot groups its covered vertices turn about.
 * @property Map<Int, ProportionalInfluence> influence        The proportional halo; empty when off.
 * @property Set<Int>                        movedIndices     Every vertex the drive moves.
 * @property OwnerWorldGeometry              geometry         The frozen geometry: a mesh's, which the world shape inverts through, or a
 *                                                            lattice's.
 * @property Boolean                         isWhole          True for a drawable moved as an object, whose default form goes with it.
 * @property Boolean                         movesNewVertices True when the moved vertices were just made and the drive puts them in
 *                                                            place, so their default form goes with them.
 */
internal class MeshDriveJob(
	val owner: ElementOwner,
	val positions: FloatArray,
	val groups: List<TransformPivotGroup>,
	val influence: Map<Int, ProportionalInfluence>,
	val movedIndices: Set<Int>,
	val geometry: OwnerWorldGeometry,
	val isWhole: Boolean = false,
	val movesNewVertices: Boolean = false,
) {
	/** The drawable a mesh job moves, or null for a lattice. */
	val drawableId: DrawableId? get() = owner.drawableId
}

/**
 * The Vertex Slide's share of a drive: which vertex slides, and toward which edge, as the request's pointer
 * landed it.
 *
 * @property ElementOwner owner        The mesh or lattice the vertex lives in.
 * @property Int          activeVertex The sliding vertex.
 * @property SlideLanding landing      The edge and factor.
 */
internal class SlideMove(
	val owner: ElementOwner,
	val activeVertex: Int,
	val landing: SlideLanding,
)

/**
 * Where the Vertex Slide's most recent drive landed: the edge it picked and how far along it the vertex
 * sits - what the confirm registers on the operation settings strip, whose Factor row re-slides the
 * same frozen edge.
 *
 * @property Int   neighborIndex The edge's far endpoint the drive picked.
 * @property Float factor        The landed factor in [0, 1].
 */
internal class SlideLanding(
	val neighborIndex: Int,
	val factor: Float,
)

/**
 * One drive's request, resolved on the UI thread: the operator and the parameters its pointer
 * frame resolved to (resolving them advances the rotation tracker, which must see every event), the moving
 * meshes and lattices, the slide when one lands, the model the result folds onto, and the stage the lattices land
 * at.
 *
 * @property MeshOperatorKind           operator   The operator.
 * @property TransformGestureParameters parameters The parameters every mesh applies.
 * @property List<MeshDriveJob>         jobs       The moving meshes and lattices, in capture order.
 * @property SlideMove?                 slide      The Vertex Slide's landing, or null (for a slide, the pointer landed on no edge).
 * @property PuppetModel                baseModel  The model the new rest shapes fold onto.
 * @property ElementEditStage           stage      Where the moving lattices were captured, and so how they land.
 */
internal class MeshDriveRequest(
	val operator: MeshOperatorKind,
	val parameters: TransformGestureParameters,
	val jobs: List<MeshDriveJob>,
	val slide: SlideMove?,
	val baseModel: PuppetModel,
	val stage: ElementEditStage = ElementEditStage.Rest,
)

/**
 * One drive's result.
 *
 * @property Map<DrawableId, MeshRestPositions> preview       Each moving mesh's new rest shape, in capture order.
 * @property Map<DeformerId, FloatArray>        latticeWorld  Each moving lattice's new points in world space, interleaved
 *                                                            x, z, in capture order.
 * @property PuppetModel                        folded        The request's base model with the meshes and the envelopes folded
 *                                                            in; the lattices and the bones are not - they land through [latticeLanding] and [boneRestEdit].
 * @property Map<DeformerId, Set<Int>>          latticeMoved  Each moving lattice's moved points.
 * @property Map<DeformerId, WarpLatticeForm>   latticeForms  At the pose, each moving lattice lowered to the pending form
 *                                                            the renderer previews; empty at rest.
 * @property Map<DeformerId, LatticeDepth>      latticeDepth  Each moving lattice's new depth, beside [latticeWorld].
 * @property Map<DeformerId, FloatArray>        boneWorld     Each moving bone's new head, then tail, in world space, interleaved
 *                                                            x, z, in capture order; they land through [boneRestEdit].
 * @property Map<DrawableId, FloatArray>        meshWorld     Each moving mesh's points in world space as the drive has them,
 *                                                            interleaved x, z: the shapes [preview] holds brought back to rest, for display code that measures them.
 * @property Map<DeformerId, BoneEnvelope>      boneEnvelopes The new sizes per bone whose envelope the drive scales, in capture order.
 */
internal class MeshDriveResult(
	val preview: Map<DrawableId, MeshRestPositions>,
	val latticeWorld: Map<DeformerId, FloatArray>,
	val folded: PuppetModel,
	val latticeMoved: Map<DeformerId, Set<Int>> = emptyMap(),
	val latticeForms: Map<DeformerId, WarpLatticeForm> = emptyMap(),
	val latticeDepth: Map<DeformerId, LatticeDepth> = emptyMap(),
	val boneWorld: Map<DeformerId, FloatArray> = emptyMap(),
	val meshWorld: Map<DrawableId, FloatArray> = emptyMap(),
	val boneEnvelopes: Map<DeformerId, BoneEnvelope> = emptyMap(),
) {
	/**
	 * This result with its meshes and its envelopes folded onto [model] instead of the request's base: what a confirm
	 * lands over the model as it is when the gesture ends.
	 *
	 * @param PuppetModel model The model to fold onto.
	 * @return MeshDriveResult The refolded result.
	 */
	fun foldedOnto(model: PuppetModel): MeshDriveResult = MeshDriveResult(preview, latticeWorld, model.withMeshPositions(preview).withBoneEnvelopes(boneEnvelopes), latticeMoved, latticeForms, latticeDepth, boneWorld, meshWorld, boneEnvelopes)
}

/**
 * Commits a drive as one undo step.  The commit twin of [amendDrive], so a confirm, a typed median, a snap, and a To
 * Shape land a drive alike.
 *
 * @param MeshDriveResult            result                 The drive.
 * @param ElementEditStage           stage                  Where the moved geometry was captured.
 * @param ElementEditKind            kind                   What the drive did to the points, which names the step; the scale of an
 *                                                          envelope is named for the envelope instead.
 * @param Map<DrawableId, List<Int>> movedIndicesByDrawable Each moving mesh's moved vertices - the moved set, not just
 *                                                          the covered one, since proportional editing moves weighted unselected vertices too.
 * @return Boolean True when a step was recorded; a drive that lands where it started records none, and so has no step
 *                 for the operation strip to amend.
 */
internal fun EditorSession.commitDrive(
	result: MeshDriveResult,
	stage: ElementEditStage,
	kind: ElementEditKind,
	movedIndicesByDrawable: Map<DrawableId, List<Int>>,
): Boolean {
	// A session edits one kind of owner, so a drive lands only one of these.
	result.latticeLanding(stage)?.let { landing -> return commitLatticeLanding(landing, kind) }
	result.boneRestEdit()?.let { edit -> return commitBoneRestEdit(edit, kind) }

	val modelBefore = model.value

	if (result.boneEnvelopes.isNotEmpty()) {
		setBoneEnvelopes(result.boneEnvelopes)
	}

	if (result.preview.isNotEmpty()) {
		commitMeshPositions(MeshChange.TransformVertices(movedIndicesByDrawable, kind), result.preview)
	}

	return model.value !== modelBefore
}

/**
 * Lands an operation strip rerun's drive over the adjusted operation's own step.  The amend twin of [commitDrive].
 *
 * @param AdjustableOperation record The record the rerun was given.
 * @param MeshDriveResult     result The rerun's drive.
 * @param ElementEditStage    stage  Where the moved geometry was captured.
 * @return Boolean True when the step was replaced.
 */
internal fun EditorSession.amendDrive(
	record: AdjustableOperation,
	result: MeshDriveResult,
	stage: ElementEditStage,
): Boolean =
	result.latticeLanding(stage)?.let { landing -> amendLatticeLanding(record, landing) }
		?: result.boneRestEdit()?.let { edit -> amendBoneRestEdit(record, edit) }
		?: amendLastCommit(record, result.folded)

/**
 * One job's share of a drive's result: a mesh's new rest shape, a lattice's moved world points, a bone's moved head
 * and tail, or the new sizes of its envelope.
 */
internal sealed interface MeshJobOutcome {
	/**
	 * A mesh's new rest shape.
	 *
	 * @property DrawableId        drawableId The drawable.
	 * @property MeshRestPositions rest       Its new canvas mesh and base.
	 * @property FloatArray        world      Its points in world space as the drive moved them, interleaved x, z.
	 */
	class Rest(val drawableId: DrawableId, val rest: MeshRestPositions, val world: FloatArray) : MeshJobOutcome

	/**
	 * A lattice's moved points.
	 *
	 * @property DeformerId   deformerId The warp.
	 * @property FloatArray   world      Its points in world space, interleaved x, z.
	 * @property LatticeDepth depth      How deep each point sits after the move.
	 */
	class Lattice(val deformerId: DeformerId, val world: FloatArray, val depth: LatticeDepth) : MeshJobOutcome

	/**
	 * A bone's moved points.
	 *
	 * @property DeformerId boneId The bone.
	 * @property FloatArray world  Its head, then its tail, in world space, interleaved x, z.
	 */
	class Bone(val boneId: DeformerId, val world: FloatArray) : MeshJobOutcome

	/**
	 * A bone's envelope.
	 *
	 * @property DeformerId   boneId The bone.
	 * @property BoneEnvelope sizes  Its new sizes, in the bone's own space.
	 */
	class Envelope(val boneId: DeformerId, val sizes: BoneEnvelope) : MeshJobOutcome
}

/**
 * The drive's jobs over a capture: one per entry with captured geometry that moves, its halo and moved set read now.
 * An entry with nothing to move - a bystander the halo does not reach - gets no job, so nothing of it is folded or
 * committed.
 *
 * @param ModalTransformCapture                 transform       The capture.
 * @param Map<ElementOwner, OwnerWorldGeometry> geometryByOwner Each captured owner's world geometry.
 * @param Boolean                               wholeMeshes     True for an Object-mode capture: whole drawables, no halo, every covered vertex.
 * @return List<MeshDriveJob> The jobs, in capture order.
 */
internal fun meshDriveJobs(
	transform: ModalTransformCapture,
	geometryByOwner: Map<ElementOwner, OwnerWorldGeometry>,
	wholeMeshes: Boolean,
): List<MeshDriveJob> =
	transform.entries.mapNotNull { entry ->
		val geometry = geometryByOwner[entry.owner] ?: return@mapNotNull null
		val influence = if (wholeMeshes) emptyMap() else entry.influence
		val moved = if (wholeMeshes) entry.coveredIndices else entry.movedIndices

		if (moved.isEmpty()) null else MeshDriveJob(entry.owner, entry.positions, entry.groups, influence, moved, geometry, wholeMeshes, transform.placesNewVertices)
	}

/**
 * One owner's outcome under a request: its frozen world shape through the operator, brought to the form its kind lands
 * in ([outcomeOf]), or the new sizes of a bone's envelope.  Pure; the parallel compute runs it per owner on any thread.
 *
 * @param MeshDriveJob     job     The owner.
 * @param MeshDriveRequest request The request.
 * @return MeshJobOutcome The mesh's new rest shape, the lattice's moved points, the bone's, or its envelope.
 */
internal fun meshJobOutcome(job: MeshDriveJob, request: MeshDriveRequest): MeshJobOutcome {
	if (request.operator.scalesEnvelope) {
		// An owner that is no bone of the model has no envelope, and stays where it is.
		val bone = job.owner.boneId?.let { boneId -> request.baseModel.deformerById[boneId] } as? Deformer.Rotation ?: return job.geometry.outcomeOf(job.positions, emptySet())

		return MeshJobOutcome.Envelope(bone.id, bone.scaledEnvelope(request.operator, job.movedIndices, request.parameters.uniformFactor))
	}

	if (request.operator != MeshOperatorKind.VertexSlide) {
		val transform = { positions: FloatArray -> applyOperator(request.operator, positions, job.groups, request.parameters, job.influence) }

		if (job.isWhole && job.geometry is DrawableWorldGeometry) {
			val moved = transform(job.positions)

			return MeshJobOutcome.Rest(job.geometry.drawableId, job.geometry.movedObjectToRest(moved, transform), moved)
		}

		val lattice = job.geometry as? LatticeWorldGeometry ?: return job.geometry.outcomeOf(transform(job.positions), job.movedIndices, movedAreNew = job.movesNewVertices)
		val original = PointsInDepth(job.positions, lattice.depth.valuesFor(job.positions.size / 2))
		val moved = applyOperatorInDepth(request.operator, original, job.groups, request.parameters, job.influence)

		return lattice.outcomeOf(moved.positions, job.movedIndices, latticeDepthOf(moved.depths))
	}

	// A slide moves one vertex of its own owner, and none when the pointer landed on no edge.
	val slide = request.slide?.takeIf { slide -> slide.owner == job.owner } ?: return job.geometry.outcomeOf(job.positions, job.movedIndices)
	val slidWorld = slideVertexByFactor(job.positions, slide.activeVertex, slide.landing.neighborIndex, slide.landing.factor)
	val slidDepth = (job.geometry as? LatticeWorldGeometry)?.let { lattice -> slideDepthByFactor(lattice.depth, slide.activeVertex, slide.landing.neighborIndex, slide.landing.factor) }

	return job.geometry.outcomeOf(slidWorld, job.movedIndices, slidDepth, job.movesNewVertices)
}

/**
 * What a moved world shape of this owner comes to: a mesh's shape inverted back onto its rest arrays over its moved
 * vertices, a lattice's points left in world space for its landing, with their depth, or a bone's head and tail left
 * in world space for theirs.  The one switch over the owner kinds a drive and a snap read.
 *
 * @param FloatArray    transformedWorld The moved world shape.
 * @param Set<Int>      moved            The vertices that moved.
 * @param LatticeDepth? transformedDepth A lattice's moved depth, or null when the edit leaves the captured depth as it
 *                                       was; a mesh has none.
 * @param Boolean       movedAreNew      True when the moved vertices of a mesh were just made, so their default form goes
 *                                       with them.
 * @return MeshJobOutcome The outcome.
 */
internal fun OwnerWorldGeometry.outcomeOf(
	transformedWorld: FloatArray,
	moved: Set<Int>,
	transformedDepth: LatticeDepth? = null,
	movedAreNew: Boolean = false,
): MeshJobOutcome =
	when (this) {
		is DrawableWorldGeometry -> {
			val rest = if (movedAreNew) newVerticesToRest(transformedWorld, moved) else worldToRest(transformedWorld, moved)

			MeshJobOutcome.Rest(drawableId, rest, transformedWorld)
		}

		is LatticeWorldGeometry -> {
			MeshJobOutcome.Lattice(deformerId, transformedWorld, transformedDepth ?: depth)
		}

		is BoneWorldGeometry -> {
			MeshJobOutcome.Bone(boneId, transformedWorld)
		}
	}

/**
 * The drive, one mesh after another: what a confirm settles with, and what a transform with no worker runs.
 *
 * @param MeshDriveRequest request The request.
 * @return MeshDriveResult The result.
 */
internal fun computeMeshDrive(request: MeshDriveRequest): MeshDriveResult = foldMeshDrive(request, request.jobs.map { job -> meshJobOutcome(job, request) })

/**
 * Gathers each job's outcome and folds them onto the request's model ([foldDrive]).
 *
 * @param MeshDriveRequest     request  The request.
 * @param List<MeshJobOutcome> outcomes Each job's outcome, in job order.
 * @return MeshDriveResult The result.
 */
internal fun foldMeshDrive(request: MeshDriveRequest, outcomes: List<MeshJobOutcome>): MeshDriveResult =
	foldDrive(request.baseModel, outcomes, request.jobs.mapNotNull { job -> job.owner.deformerId?.let { deformerId -> deformerId to job.movedIndices } }.toMap(), request.stage)

/**
 * Folds a drive's outcomes onto [baseModel] in one pass: the meshes and the envelopes into the model itself, the
 * lattices and the bones kept in world space for their landings.  What a drive and a snap both land through.
 *
 * @param PuppetModel               baseModel    The model the new rest shapes fold onto.
 * @param List<MeshJobOutcome>      outcomes     Each moved owner's outcome, in order.
 * @param Map<DeformerId, Set<Int>> latticeMoved Each moved lattice's moved points.
 * @param ElementEditStage          stage        Where the moved geometry was captured.
 * @return MeshDriveResult The result.
 */
internal fun foldDrive(
	baseModel: PuppetModel,
	outcomes: List<MeshJobOutcome>,
	latticeMoved: Map<DeformerId, Set<Int>>,
	stage: ElementEditStage,
): MeshDriveResult {
	val preview = LinkedHashMap<DrawableId, MeshRestPositions>(outcomes.size)
	val latticeWorld = LinkedHashMap<DeformerId, FloatArray>()
	val latticeDepth = LinkedHashMap<DeformerId, LatticeDepth>()
	val boneWorld = LinkedHashMap<DeformerId, FloatArray>()
	val meshWorld = LinkedHashMap<DrawableId, FloatArray>(outcomes.size)
	val boneEnvelopes = LinkedHashMap<DeformerId, BoneEnvelope>()

	for (outcome in outcomes) {
		when (outcome) {
			is MeshJobOutcome.Rest -> {
				preview[outcome.drawableId] = outcome.rest
				meshWorld[outcome.drawableId] = outcome.world
			}

			is MeshJobOutcome.Lattice -> {
				latticeWorld[outcome.deformerId] = outcome.world
				latticeDepth[outcome.deformerId] = outcome.depth
			}

			is MeshJobOutcome.Bone -> {
				boneWorld[outcome.boneId] = outcome.world
			}

			is MeshJobOutcome.Envelope -> {
				boneEnvelopes[outcome.boneId] = outcome.sizes
			}
		}
	}

	val latticeForms =
		when (stage) {
			ElementEditStage.Rest -> emptyMap()
			is ElementEditStage.Posed -> posedLatticeForms(baseModel, stage, latticeWorld, latticeMoved, latticeDepth)
		}

	return MeshDriveResult(preview, latticeWorld, baseModel.withMeshPositions(preview).withBoneEnvelopes(boneEnvelopes), latticeMoved, latticeForms, latticeDepth, boneWorld, meshWorld, boneEnvelopes)
}

/**
 * Where a drive's lattices land at [stage], or null when it moved none: at rest, a reshape of every form of each warp
 * over the folded meshes with its children kept in place ([latticeReshapeOf]); at the pose, the pending forms the drive
 * lowered them to ([foldDrive]).  What a confirm commits and an operation strip rerun amends with, so the two cannot
 * drift apart.
 *
 * @param ElementEditStage stage Where the lattices were captured.
 * @return LatticeLanding? The landing, or null when no lattice moved.
 */
internal fun MeshDriveResult.latticeLanding(stage: ElementEditStage): LatticeLanding? {
	if (latticeWorld.isEmpty()) {
		return null
	}

	return when (stage) {
		ElementEditStage.Rest -> LatticeLanding.Reshape(latticeWorld.keys.toList(), latticeReshapeOf(folded, latticeWorld, latticeDepth))
		is ElementEditStage.Posed -> LatticeLanding.Posed(latticeForms)
	}
}

/**
 * Where a drive's bones land, or null when it moved none: an edit of each one's rest over the folded meshes, with its
 * children kept in place ([boneRestOf]).  Bones are edited at rest alone, so the landing asks no stage.  What a
 * confirm commits and an operation strip rerun amends with, so the two cannot drift apart.
 *
 * @return BoneRestEdit? The edit, or null when no bone moved.
 */
internal fun MeshDriveResult.boneRestEdit(): BoneRestEdit? = if (boneWorld.isEmpty()) null else boneRestOf(folded, boneWorld)