package org.umamo.ui.transform

import org.umamo.edit.transform.MeshBounds
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.drawablesByPartSubtree

/**
 * Computes the world bounds of every drawable under [partId] (including nested parts) in one resolver bake.
 * Drawables moved by an active Object-mode gesture use [ShownPlacement.drawableWorld].
 *
 * @param PuppetModel    model  The document model.
 * @param ShownPlacement shown  Where the rig is shown.
 * @param PartId         partId The part to measure.
 * @return MeshBounds? The bounds (x across, y up, the panel's Z), or null when nothing is visible.
 */
internal fun partWorldBounds(model: PuppetModel, shown: ShownPlacement, partId: PartId): MeshBounds? {
	val drawableIds = model.drawablesByPartSubtree()[partId].orEmpty()

	if (drawableIds.isEmpty()) {
		return null
	}

	val measured = captureDrawableWorlds(model, shown.pose, drawableIds.filter { drawableId -> drawableId !in shown.drawableWorld }, shown.forms).map { geometry -> geometry.world }
	val moved = drawableIds.mapNotNull { drawableId -> shown.drawableWorld[drawableId] }

	return worldExtentOfPoints(measured + moved)?.toMeshBounds()
}