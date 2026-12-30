package org.umamo.edit.mesh

import org.umamo.edit.EditorSession
import org.umamo.edit.change.MeshChange
import org.umamo.runtime.keyform.WarpLatticeInterpolator
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.latticeLayout
import kotlin.math.abs

/*
 * Giving meshes and warps a new default form.  Reading the shape a pose shows needs the evaluator, which :edit cannot
 * see, so the caller reads it and this records it.
 */

/** The share of a shape's largest coordinate under which two shapes are one, since a blend of keys rounds. */
private const val SAME_SHAPE_TOLERANCE = 1e-5f

/**
 * Whether two shapes agree to within what evaluating one of them rounds by: how a default form is told from the
 * shape an object already has.
 *
 * @param FloatArray stored    One shape's components.
 * @param FloatArray shown     The other's.
 * @param Float      tolerance How far a component may be off; by default a share of [stored]'s largest one.
 * @return Boolean True when both hold as many components and every one agrees.
 */
fun isSameShape(
	stored: FloatArray,
	shown: FloatArray,
	tolerance: Float = (stored.maxOfOrNull { value -> abs(value) } ?: 0f) * SAME_SHAPE_TOLERANCE,
): Boolean =
	stored.size == shown.size && stored.indices.all { componentIndex -> abs(stored[componentIndex] - shown[componentIndex]) <= tolerance }

/**
 * Replaces the default forms of the named meshes and warps, moving nothing that is drawn.  A form of the wrong size, or
 * one the object already goes back to, is left out.
 *
 * @param Map<DrawableId, FloatArray>      positionsByDrawable Each mesh's new default form, a base in its keyforms' space.
 * @param Map<DeformerId, WarpLatticeForm> latticeByDeformer   Each warp's new default form, in its parent's space.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDefaultForms(positionsByDrawable: Map<DrawableId, FloatArray>, latticeByDeformer: Map<DeformerId, WarpLatticeForm>): PuppetModel {
	val withMeshes =
		withMeshEntries(positionsByDrawable) { drawable, mesh, positions ->
			if (positions.size != mesh.defaultPositions.size || positions.contentEquals(mesh.defaultPositions)) {
				drawable
			} else {
				drawable.copy(mesh = mesh.withPositions(mesh.positions, mesh.localPositions, positions))
			}
		}
	var changed = false
	val updatedDeformers =
		withMeshes.deformers.map { deformer ->
			val lattice = latticeByDeformer[deformer.id]

			if (deformer is Deformer.Warp && lattice != null && deformer.takesDefaultLattice(lattice)) {
				changed = true
				deformer.copy(defaultLattice = lattice)
			} else {
				deformer
			}
		}

	return if (changed) withMeshes.copy(deformers = updatedDeformers) else withMeshes
}

/**
 * Whether [lattice] is a default form this warp could have and does not.
 *
 * @param WarpLatticeForm lattice The lattice.
 * @return Boolean True when it fits the warp's grid and is not its default form already.
 */
private fun Deformer.Warp.takesDefaultLattice(lattice: WarpLatticeForm): Boolean {
	val held = defaultLattice

	return lattice.controlPoints.size == latticeLayout.pointCount * 2 && (held == null || !WarpLatticeInterpolator.isExactlyEqual(lattice, held))
}

/**
 * Commits new default forms for meshes and warps as one undo step ([withDefaultForms]).
 *
 * @param Map<DrawableId, FloatArray>      positionsByDrawable Each mesh's new default form.
 * @param Map<DeformerId, WarpLatticeForm> latticeByDeformer   Each warp's new default form.
 * @return Boolean True when a step was recorded; forms that are all the default already record none.
 */
fun EditorSession.commitDefaultForms(positionsByDrawable: Map<DrawableId, FloatArray>, latticeByDeformer: Map<DeformerId, WarpLatticeForm>): Boolean {
	val before = model.value
	mutate(MeshChange.SetDefaultForm(positionsByDrawable.keys.toList(), latticeByDeformer.keys.toList())) { current -> current.withDefaultForms(positionsByDrawable, latticeByDeformer) }

	return model.value !== before
}