package org.umamo.interop

import org.umamo.runtime.eval.isSameShape
import org.umamo.runtime.eval.latticeAtDefaultPose
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.isFlat
import org.umamo.runtime.model.valuesFor

/**
 * Returns a document-level notice for the warps and drawables whose default form (UMA-only) is lost, or null if none
 * is.  One that is the object's own shape at the default pose is not lost: an import makes it again.
 *
 * @param Iterable<Deformer> deformers The exported deformers, in document order.
 * @param Iterable<Drawable> drawables The exported drawables, in document order.
 * @param Function           defaultOf The default value per parameter id.
 * @return ExportNotice? The notice naming the affected objects, or null.
 */
internal fun defaultFormsDroppedNotice(deformers: Iterable<Deformer>, drawables: Iterable<Drawable>, defaultOf: (ParameterId) -> Float): ExportNotice? {
	val names =
		buildList {
			deformers.filterIsInstance<Deformer.Warp>().filter { warp -> warp.losesDefaultLattice(defaultOf) }.mapTo(this) { warp -> warp.name }
			drawables.filter { drawable -> drawable.losesDefaultPositions }.mapTo(this) { drawable -> drawable.name }
		}

	if (names.isEmpty()) {
		return null
	}

	return ExportNotice.UnsupportedChange(ExportEntityCategory.Document, null, ExportNoticeReason.DefaultFormsDropped(names))
}

/** Whether this drawable's mesh goes back to a shape other than its base. */
private val Drawable.losesDefaultPositions: Boolean
	get() = mesh?.let { mesh -> !mesh.isAtDefaultForm && !isSameShape(mesh.defaultPositions, mesh.localPositions) } ?: false

/**
 * Whether this warp goes back to a lattice other than the one its keys give at the default pose.
 *
 * @param Function defaultOf The default value per parameter id.
 * @return Boolean True when an import would not make its default lattice again.
 */
private fun Deformer.Warp.losesDefaultLattice(defaultOf: (ParameterId) -> Float): Boolean {
	val stored = defaultLattice ?: return false
	val atDefaultPose = latticeAtDefaultPose(defaultOf) ?: return true
	// The file holds the lattice flattened, so an import makes a flat default form again whatever the depth at the pose.
	val keepsDepth = stored.depth.isFlat || isSameShape(stored.depths(), atDefaultPose.depths())

	return !keepsDepth || !isSameShape(stored.controlPoints, atDefaultPose.controlPoints)
}

/**
 * This lattice's depths, one per control point.
 *
 * @return FloatArray The depths, all 0 for a flat lattice.
 */
private fun WarpLatticeForm.depths(): FloatArray = depth.valuesFor(controlPoints.size / 2)