package org.umamo.runtime.eval

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.latticeLayout

/**
 * The lattice this warp's keys give at the default pose, or its key nearest that pose when they do not reach it: the
 * default form of a warp whose file stores none.
 *
 * @param Function defaultOf The default value per parameter id.
 * @return WarpLatticeForm? The lattice, or null for a warp with no lattice of its own size.
 */
private fun Deformer.Warp.latticeAtDefaultPose(defaultOf: (ParameterId) -> Float): WarpLatticeForm? {
	val lattice = gridLatticeAt(defaultOf) ?: geometryGrid?.let { grid -> referenceCellOf(grid, defaultOf) }?.form ?: return null

	return if (lattice.controlPoints.size == latticeLayout.pointCount * 2) lattice else null
}

/**
 * This model with a default form on every warp that has none and has a lattice to take it from
 * ([latticeAtDefaultPose]).  For a reader of a file that stores no default forms, once its parameters are known.
 *
 * @return PuppetModel The model, or this when no warp was missing one.
 */
fun PuppetModel.withDefaultLattices(): PuppetModel {
	val defaultOf = defaultValueLookup()
	var filled = false
	val filledDeformers =
		deformers.map { deformer ->
			val lattice = if (deformer is Deformer.Warp && deformer.defaultLattice == null) deformer.latticeAtDefaultPose(defaultOf) else null

			if (deformer is Deformer.Warp && lattice != null) {
				filled = true
				deformer.copy(defaultLattice = lattice)
			} else {
				deformer
			}
		}

	return if (filled) copy(deformers = filledDeformers) else this
}