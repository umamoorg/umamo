package org.umamo.ui.transform

import org.umamo.edit.mesh.LATTICE_DIVISION_MAX
import org.umamo.render.eval.isExactRefinementTo
import org.umamo.render.eval.resampledTo
import org.umamo.render.warpChildrenKeptInPlace
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain

/*
 * Rest-state warp lattice rewrites (resolution changes, subdivisions, and Quad transform toggles) that keep
 * children in place.  Lives in :ui because resampling and keep-in-place require :render's evaluator.
 */

/**
 * A lattice resolution in cells.
 *
 * @property Int rows    The cell count along v.
 * @property Int columns The cell count along u.
 */
internal data class LatticeSize(
	val rows: Int,
	val columns: Int,
)

/**
 * A lattice rewrite lowered onto the model, with what it could not keep exact.
 *
 * @property PuppetModel      model                The model with every lattice rewritten and every child it could keep in place kept.
 * @property List<DrawableId> unconvertedDrawables The direct child drawables left as they were; their art moves.
 * @property List<DeformerId> unconvertedDeformers The direct child deformers left as they were.
 * @property Boolean          approximate          Whether a resample only approximated a warp's old map.
 */
internal class LatticeRewrite(
	val model: PuppetModel,
	val unconvertedDrawables: List<DrawableId>,
	val unconvertedDeformers: List<DeformerId>,
	val approximate: Boolean,
) {
	/** How many children the rewrite could not keep in place. */
	val unconvertedCount: Int get() = unconvertedDrawables.size + unconvertedDeformers.size
}

/**
 * Resamples each warp in [sizes] onto a new grid and re-expresses children when the mapping changes.
 *
 * @param PuppetModel                  model The model the lattices are resized in.
 * @param Map<DeformerId, LatticeSize> sizes Each resized warp's new resolution.
 * @return LatticeRewrite The resized model and what it could not keep exact.
 */
internal fun latticeResizeOf(model: PuppetModel, sizes: Map<DeformerId, LatticeSize>): LatticeRewrite =
	latticeRewriteOf(model, sizes.keys) { warp ->
		val size = sizes.getValue(warp.id)
		val divisions = 1..LATTICE_DIVISION_MAX

		if (size.rows !in divisions || size.columns !in divisions) {
			null
		} else {
			warp.resampledTo(size.rows, size.columns).takeIf { resized -> resized !== warp }?.let { resized ->
				resized to !warp.isExactRefinementTo(size.rows, size.columns)
			}
		}
	}

/**
 * Switches [warpId] between bilinear ([quad]) and triangle-split mapping and re-expresses its children.
 *
 * @param PuppetModel model  The model the warp is in.
 * @param DeformerId  warpId The warp.
 * @param Boolean     quad   The new mapping: true for bilinear.
 * @return LatticeRewrite The model with the mapping switched and what it could not keep in place.
 */
internal fun quadToggledOf(model: PuppetModel, warpId: DeformerId, quad: Boolean): LatticeRewrite =
	latticeRewriteOf(model, listOf(warpId)) { warp ->
		if (warp.isQuadTransform == quad) null else warp.copy(isQuadTransform = quad) to true
	}

/**
 * Rewrites each warp of [warpIds], parents first, with [rewrite], keeping its children in place whenever the rewrite
 * says the old map did not survive.
 *
 * @param PuppetModel            model   The model the warps are in.
 * @param Collection<DeformerId> warpIds The warps to rewrite.
 * @param Function               rewrite The rewritten warp and whether its map changed, or null to leave the warp alone.
 * @return LatticeRewrite The rewritten model and what it could not keep exact.
 */
private fun latticeRewriteOf(
	model: PuppetModel,
	warpIds: Collection<DeformerId>,
	rewrite: (Deformer.Warp) -> Pair<Deformer.Warp, Boolean>?,
): LatticeRewrite {
	val unconvertedDrawables = ArrayList<DrawableId>()
	val unconvertedDeformers = ArrayList<DeformerId>()
	var approximate = false
	var current = model

	for (warpId in warpIds.sortedBy { deformerId -> model.deformerChain(deformerId).size }) {
		val warp = current.deformerById[warpId] as? Deformer.Warp ?: continue
		val (rewritten, mapChanged) = rewrite(warp) ?: continue
		val withWarp = current.copy(deformers = current.deformers.map { deformer -> if (deformer.id == warpId) rewritten else deformer })

		if (!mapChanged) {
			current = withWarp

			continue
		}

		val kept = warpChildrenKeptInPlace(current, withWarp, warpId)
		unconvertedDrawables.addAll(kept.unconvertedDrawables)
		unconvertedDeformers.addAll(kept.unconvertedDeformers)
		approximate = approximate || rewritten.rows != warp.rows || rewritten.columns != warp.columns
		current = kept.model
	}

	return LatticeRewrite(current, unconvertedDrawables, unconvertedDeformers, approximate)
}