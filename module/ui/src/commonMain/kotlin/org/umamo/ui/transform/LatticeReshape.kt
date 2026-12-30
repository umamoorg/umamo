package org.umamo.ui.transform

import org.umamo.edit.transform.allPointIndices
import org.umamo.render.eval.WarpLattice
import org.umamo.render.eval.WarpLatticeResolver
import org.umamo.render.warpChildrenKeptInPlace
import org.umamo.runtime.keyform.withLatticeShifted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.depthAt
import org.umamo.runtime.model.isFinite
import org.umamo.runtime.model.isFlat
import org.umamo.runtime.model.latticeDepthOf

/*
 * Lowers Edit-mode warp lattice reshapes onto the model by shifting every form in parent space and re-expressing
 * children so they stay in place.  Lives in :ui because the inverse and keep-in-place require :render's evaluator.
 */

/**
 * A reshape lowered onto the model, with the children it could not keep in place.
 *
 * @property PuppetModel      model                The model with every lattice reshaped and every child it could keep in place kept.
 * @property List<DrawableId> unconvertedDrawables The drawables left as they were, direct children and those with
 *                                                 vertices weighted to a reshaped warp; their art moves.
 * @property List<DeformerId> unconvertedDeformers The direct child deformers left as they were.
 */
internal class LatticeReshape(
	val model: PuppetModel,
	val unconvertedDrawables: List<DrawableId>,
	val unconvertedDeformers: List<DeformerId>,
) {
	/** How many children the reshape could not keep in place. */
	val unconvertedCount: Int get() = unconvertedDrawables.size + unconvertedDeformers.size
}

/**
 * Lowers dragged world lattice points onto [model], visiting parents first so nested warps invert through
 * their updated ancestors.
 *
 * @param PuppetModel                   model           The model the lattices are dragged over.
 * @param Map<DeformerId, FloatArray>   targetWorldById Each reshaped warp's new rest lattice in world space (interleaved x, z).
 * @param Map<DeformerId, LatticeDepth> targetDepthById Optional new rest depth per warp.
 * @return LatticeReshape The reshaped model and the children it could not keep in place.
 */
internal fun latticeReshapeOf(
	model: PuppetModel,
	targetWorldById: Map<DeformerId, FloatArray>,
	targetDepthById: Map<DeformerId, LatticeDepth> = emptyMap(),
): LatticeReshape {
	val unconvertedDrawables = ArrayList<DrawableId>()
	val unconvertedDeformers = ArrayList<DeformerId>()
	var current = model

	forEachWarpParentsFirst(model, targetWorldById.keys, { level -> WarpLatticeResolver(current, emptyMap(), warpIds = level) }) { deformerId, lattice ->
		val target = targetWorldById.getValue(deformerId)
		val warp = current.deformerById[deformerId] as? Deformer.Warp ?: return@forEachWarpParentsFirst

		if (target.size != lattice.world.size) {
			return@forEachWarpParentsFirst
		}

		val targetLocal = lattice.parentMapping.worldToLocalLinearized(target, lattice.local, allPointIndices(target))
		val delta = FloatArray(target.size) { componentIndex -> targetLocal[componentIndex] - lattice.local[componentIndex] }
		// The depth shifts every form alike too, so each keyed motion in depth also stays what it was.
		val depthDelta =
			targetDepthById[deformerId]?.let { targetDepth ->
				latticeDepthOf(FloatArray(target.size / 2) { pointIndex -> targetDepth.depthAt(pointIndex) - lattice.gridDepth.depthAt(pointIndex) })
			} ?: LatticeDepth.Flat

		if ((delta.all { component -> component == 0f } && depthDelta.isFlat) || delta.any { component -> !component.isFinite() } || !depthDelta.isFinite) {
			return@forEachWarpParentsFirst
		}

		val shifted = warp.withLatticeShifted(delta, depthDelta)
		val reshaped = current.copy(deformers = current.deformers.map { deformer -> if (deformer.id == deformerId) shifted else deformer })
		val kept = warpChildrenKeptInPlace(current, reshaped, deformerId)
		unconvertedDrawables.addAll(kept.unconvertedDrawables)
		unconvertedDeformers.addAll(kept.unconvertedDeformers)
		current = kept.model
	}

	return LatticeReshape(current, unconvertedDrawables, unconvertedDeformers)
}

/**
 * Visits each warp in [deformerIds] parents first, one hierarchy depth level at a time, rebuilding the resolver
 * after each level so children see updated ancestors.
 *
 * @param PuppetModel            model       The model whose hierarchy orders the warps.
 * @param Collection<DeformerId> deformerIds The warps, in the order a level visits them.
 * @param Function               resolverFor Makes the resolver for one level's warps.
 * @param Function               visit       Called with each drawn warp and its lattice.
 */
internal fun forEachWarpParentsFirst(
	model: PuppetModel,
	deformerIds: Collection<DeformerId>,
	resolverFor: (List<DeformerId>) -> WarpLatticeResolver,
	visit: (DeformerId, WarpLattice) -> Unit,
) {
	val levels = deformerIds.groupBy { deformerId -> model.deformerChain(deformerId).size }

	for (depth in levels.keys.sorted()) {
		val level = levels.getValue(depth)
		val resolver = resolverFor(level)

		for (deformerId in level) {
			resolver.lattice(deformerId)?.let { lattice -> visit(deformerId, lattice) }
		}
	}
}