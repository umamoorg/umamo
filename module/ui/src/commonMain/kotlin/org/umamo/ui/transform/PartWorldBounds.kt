package org.umamo.ui.transform

import org.umamo.edit.transform.MeshBounds
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.drawablesByPartSubtree

/**
 * The world bounds of everything [partId] holds where the viewport shows it, nested parts included: the box around
 * its drawables as the viewport draws them.  A part has no geometry of its own, so this is its placement, the way
 * a drawable's world bounds are its.  The drawables are captured through one resolver, so the deformer
 * chains over them bake once for the part rather than once per drawable.  A drawable a running Object-mode gesture
 * moves is taken where the gesture has it ([ShownPlacement.drawableWorld]).
 *
 * @param PuppetModel    model  The document model.
 * @param ShownPlacement shown  Where the rig is shown.
 * @param PartId         partId The part to measure.
 * @return MeshBounds? The bounds (x across, y up, the panel's Z), or null when nothing the part holds is
 *   on screen: it is empty, or every drawable in it is mesh-less or under a hidden ancestor.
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