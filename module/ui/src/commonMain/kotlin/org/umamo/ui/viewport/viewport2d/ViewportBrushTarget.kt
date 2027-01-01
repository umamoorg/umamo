package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshTopology
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.MovedMesh
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerId
import org.umamo.runtime.model.drawableId
import org.umamo.ui.transform.MeshDriveResult
import org.umamo.ui.transform.MeshJobOutcome
import org.umamo.ui.transform.amendDrive
import org.umamo.ui.transform.commitDrive
import org.umamo.ui.transform.foldDrive
import org.umamo.ui.transform.outcomeOf
import org.umamo.ui.transform.relaxFollowedShape
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.gizmo.BrushCapture
import org.umamo.ui.viewport.gizmo.BrushTarget

/**
 * What brushes edit in a 2D viewport: the points of the meshes or lattices in the edit, in world space.  They land as the
 * Grab operator's do, at rest in Edit mode and as pending forms in Pose mode.
 *
 * @param EditorSession    session        The session owning the model and the selection.
 * @param MeshDrivePreview preview        Shows uncommitted strokes.
 * @param Function         geometry       Returns the session geometry as last composed by the overlay.
 * @param Function         textures       Returns the document's decoded atlas pages, or null when there are none.
 * @param Function         backFacingPick Returns the area's back-facing pick policy, read at each press.
 * @param Function         resync         Restores the renderer to the committed model after a stroke ends.
 */
internal class ViewportBrushTarget(
	private val session: EditorSession,
	private val preview: MeshDrivePreview,
	private val geometry: () -> EditGeometryCapture,
	private val textures: () -> PuppetTextures?,
	private val backFacingPick: () -> BackFacingPick,
	private val resync: () -> Unit,
) : BrushTarget<MeshJobOutcome, MeshDriveResult> {
	override fun capture(settings: BrushSettings): ViewportBrushCapture {
		// A press can arrive before recomposition reflects the previous stroke; using stale geometry would revert it.
		val captured = geometry().takeIf { composed -> composed.isCurrentFor(session) } ?: captureEditGeometry(session)

		return ViewportBrushCapture(captured, textures()) { owner -> movablePoints(owner, settings, session.meshSelection.value) }
	}

	override fun show(baseModel: PuppetModel, result: MeshDriveResult) = preview.show(baseModel, result)

	override fun clear() {
		preview.clear()
		resync()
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
}

/**
 * The meshes or lattices under edit as a stroke in a 2D viewport was pressed over them.
 *
 * @param EditGeometryCapture captured  The session geometry at pointer press.
 * @param PuppetTextures?     textures  The document's decoded atlas pages, or null when there are none.
 * @param Function            movableOf Returns the points of an owner that the brush may move, or null for all of them.
 */
internal class ViewportBrushCapture(
	captured: EditGeometryCapture,
	textures: PuppetTextures?,
	movableOf: (EditOwnerGeometry) -> BooleanArray?,
) : BrushCapture<MeshJobOutcome, MeshDriveResult> {
	private val stage = captured.stage

	/** World geometry for each owner in [meshes]. */
	private val geometries = captured.geometries.map { owner -> owner.worldGeometry }

	override val meshes: List<BrushMesh> =
		captured.geometries.map { owner ->
			BrushMesh(owner.worldPosed, owner.topology, movableOf(owner)) { relaxFollowedShape(captured.model, owner.worldGeometry, stage, textures) }
		}

	/** The drawable or deformer this mesh belongs to. */
	private val MovedMesh.owner: ElementOwner get() = geometries[mesh.meshIndex].owner

	override fun shareOf(moved: MovedMesh): MeshJobOutcome = geometries[moved.mesh.meshIndex].outcomeOf(moved.positions, moved.moved)

	override fun fold(baseModel: PuppetModel, moved: List<MovedMesh>, shares: List<MeshJobOutcome>): MeshDriveResult {
		val latticeMoved = moved.mapNotNull { mesh -> mesh.owner.deformerId?.let { deformerId -> deformerId to mesh.moved } }.toMap()

		return foldDrive(baseModel, shares, latticeMoved, stage)
	}

	override fun commit(session: EditorSession, result: MeshDriveResult, moved: List<MovedMesh>, kind: ElementEditKind): Boolean {
		val movedIndicesByDrawable = moved.mapNotNull { mesh -> mesh.owner.drawableId?.let { drawableId -> drawableId to mesh.moved.toList() } }.toMap()

		return session.commitDrive(result.foldedOnto(session.model.value), stage, kind, movedIndicesByDrawable)
	}

	override fun amend(session: EditorSession, record: AdjustableOperation, result: MeshDriveResult) {
		session.amendDrive(record, result, stage)
	}
}