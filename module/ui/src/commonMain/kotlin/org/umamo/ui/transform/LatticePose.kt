package org.umamo.ui.transform

import org.umamo.edit.transform.allPointIndices
import org.umamo.render.eval.WarpLatticeResolver
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.isFinite

/*
 * Lowers Pose-mode warp lattice edits into pending keyable forms.  Lives in :ui because inverting world targets
 * requires :render's evaluator.
 */

/**
 * Lowers each warp in [targetWorldById] to a pending lattice form at [stage]'s pose, visiting parents first so
 * nested warps invert through updated ancestors.
 *
 * @param PuppetModel                   model           The model the lattices are shaped over.
 * @param ElementEditStage              stage           The pose and the pending forms in place there.
 * @param Map<DeformerId, FloatArray>   targetWorldById Each shaped warp's target points in world space (interleaved x, z).
 * @param Map<DeformerId, Set<Int>>     movedById       Each shaped warp's moved point indices.
 * @param Map<DeformerId, LatticeDepth> depthById       Optional new depth per warp.
 * @return Map<DeformerId, WarpLatticeForm> Each shaped warp's lattice in its parent's space, before blend shapes.
 */
internal fun posedLatticeForms(
	model: PuppetModel,
	stage: ElementEditStage,
	targetWorldById: Map<DeformerId, FloatArray>,
	movedById: Map<DeformerId, Set<Int>>,
	depthById: Map<DeformerId, LatticeDepth> = emptyMap(),
): Map<DeformerId, WarpLatticeForm> {
	val forms = LinkedHashMap<DeformerId, WarpLatticeForm>()
	var overrides = stage.formOverrides

	forEachWarpParentsFirst(model, targetWorldById.keys, { level -> WarpLatticeResolver(model, stage.pose, overrides, level) }) { deformerId, lattice ->
		val target = targetWorldById.getValue(deformerId)

		if (target.size != lattice.world.size) {
			return@forEachWarpParentsFirst
		}

		val moved = movedById[deformerId] ?: allPointIndices(target)
		val newLocal = lattice.parentMapping.worldToLocalLinearized(target, lattice.local, moved)
		val gridLocal = lattice.gridLocal
		// Apply the delta to the grid's share so blend shapes continue adding on top.  Blend shapes carry no depth.
		val depth = depthById[deformerId] ?: lattice.gridDepth
		val form = WarpLatticeForm(FloatArray(newLocal.size) { componentIndex -> gridLocal[componentIndex] + (newLocal[componentIndex] - lattice.local[componentIndex]) }, depth)

		if (form.controlPoints.any { component -> !component.isFinite() } || !depth.isFinite) {
			return@forEachWarpParentsFirst
		}

		forms[deformerId] = form
		overrides += DeformerFormOverrides(lattices = mapOf(deformerId to form))
	}

	return forms
}