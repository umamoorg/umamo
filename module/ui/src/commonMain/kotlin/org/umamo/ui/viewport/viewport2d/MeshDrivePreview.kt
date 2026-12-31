package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.EditorSession
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.transform.MeshDriveRequest
import org.umamo.ui.transform.MeshDriveResult
import org.umamo.ui.viewport.LiveMeshPreview

/**
 * Shows what a drive has made of the elements before it lands: the art through the renderer, and the rest through the
 * window's live mesh preview.  The modal transforms and the brushes share it.
 *
 * @param EditorSession   session         The session whose current model an update is shown over.
 * @param LiveMeshPreview livePreview     The preview the panels and the cages read.
 * @param Function        pushPreview     Pushes a folded preview model to the renderer.
 * @param Function        pushPosePreview Pushes a posed drag's pending forms to the renderer, which the art follows.
 */
internal class MeshDrivePreview(
	private val session: EditorSession,
	private val livePreview: LiveMeshPreview,
	private val pushPreview: (PuppetModel) -> Unit,
	private val pushPosePreview: (DeformerFormOverrides) -> Unit,
) {
	// Whether the renderer has been given a moved mesh or a posed form since the last clear.  A drive that moves
	// nothing any more, as a brush made smaller may, then has to take it back.
	private var showsMeshes = false
	private var showsForms = false

	/**
	 * Shows one drive's result in place of the one before it, folding the meshes again when a commit has replaced the
	 * model the drive started from.
	 *
	 * @param MeshDriveRequest request The request.
	 * @param MeshDriveResult  result  Its result.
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

	/** Clears the live mesh preview.  The renderer goes back to what is committed with the resync that ends a gesture. */
	fun clear() {
		livePreview.restByDrawable = null
		livePreview.clearLattices()
		livePreview.clearBones()
		livePreview.envelopeByBone = null
		showsMeshes = false
		showsForms = false
	}
}