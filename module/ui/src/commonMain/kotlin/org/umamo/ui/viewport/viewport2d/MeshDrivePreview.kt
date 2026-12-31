package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.EditorSession
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.transform.MeshDriveRequest
import org.umamo.ui.transform.MeshDriveResult
import org.umamo.ui.viewport.LiveMeshPreview

/**
 * Displays uncommitted element-drive results: mesh updates through the renderer and cages/bones through [livePreview].
 * Shared by modal transforms and brush strokes.
 *
 * @param EditorSession   session         The session whose current model receives preview updates.
 * @param LiveMeshPreview livePreview     Live preview read by panels and cage overlays.
 * @param Function        pushPreview     Pushes a folded preview model to the renderer.
 * @param Function        pushPosePreview Pushes pending deformer form overrides to the renderer.
 */
internal class MeshDrivePreview(
	private val session: EditorSession,
	private val livePreview: LiveMeshPreview,
	private val pushPreview: (PuppetModel) -> Unit,
	private val pushPosePreview: (DeformerFormOverrides) -> Unit,
) {
	// Tracks whether the renderer currently displays preview meshes or posed forms, so an empty drive can clear them.
	private var showsMeshes = false
	private var showsForms = false

	/**
	 * Replaces the displayed preview with [result], re-folding onto the current model if a commit replaced [request]'s base model.
	 *
	 * @param MeshDriveRequest request The drive request.
	 * @param MeshDriveResult  result  The computed drive result.
	 */
	fun show(request: MeshDriveRequest, result: MeshDriveResult) {
		livePreview.restByDrawable = result.preview
		livePreview.showLattices(result.latticeWorld, result.latticeForms, result.latticeDepth)
		livePreview.showBones(result.boneWorld)
		livePreview.envelopeByBone = result.boneEnvelopes.takeIf { sizes -> sizes.isNotEmpty() }

		if (result.latticeForms.isNotEmpty() || showsForms) {
			pushPosePreview(DeformerFormOverrides(lattices = result.latticeForms))
			showsForms = result.latticeForms.isNotEmpty()
		}

		if (result.preview.isNotEmpty() || showsMeshes) {
			val current = session.model.value
			pushPreview(if (request.baseModel === current) result.folded else current.withMeshPositions(result.preview))
			showsMeshes = result.preview.isNotEmpty()
		}
	}

	/** Clears [livePreview] and resets renderer preview tracking; the ending gesture resync restores the committed model. */
	fun clear() {
		livePreview.restByDrawable = null
		livePreview.clearLattices()
		livePreview.clearBones()
		livePreview.envelopeByBone = null
		showsMeshes = false
		showsForms = false
	}
}