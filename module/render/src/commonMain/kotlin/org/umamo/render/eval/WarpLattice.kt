package org.umamo.render.eval

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformersWithAncestors

/**
 * A warp's lattice at one pose in its parent's space (before and after blend shapes) and in world space.
 *
 * @property Int                rows          The lattice's cell count along v.
 * @property Int                columns       The lattice's cell count along u.
 * @property FloatArray         gridLocal     Grid-blended control points (or pending lattice) in parent space.
 * @property FloatArray         local [gridLocal] plus blend shapes in parent space.
 * @property FloatArray         world         The rendered lattice in world space (x right, z up).
 * @property ParentSpaceMapping parentMapping Mapping between parent space and world space at this pose.
 * @property LatticeDepth       gridDepth     Per-point depth from the pending lattice or blended grid.
 */
class WarpLattice internal constructor(
	val rows: Int,
	val columns: Int,
	val gridLocal: FloatArray,
	val local: FloatArray,
	val world: FloatArray,
	val parentMapping: ParentSpaceMapping,
	val gridDepth: LatticeDepth,
)

/**
 * Resolves [deformerId]'s lattice at [parameters] by baking only its ancestor chain.
 *
 * @param PuppetModel           model         The rig.
 * @param Map                   parameters    Parameter id -> value (partial; the rest default).
 * @param DeformerId            deformerId    The warp.
 * @param DeformerFormOverrides formOverrides Pending forms standing in for grid blends.
 * @return WarpLattice? The lattice, or null if absent or not drawn at this pose.
 */
fun warpLatticeAt(
	model: PuppetModel,
	parameters: Map<ParameterId, Float>,
	deformerId: DeformerId,
	formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty,
): WarpLattice? = WarpLatticeResolver(model, parameters, formOverrides, listOf(deformerId)).lattice(deformerId)

/**
 * Batch resolver for warp lattices at one (model, pose), baking the union of the named warps' ancestor
 * chains once (or all deformers when [warpIds] is null).
 *
 * @param PuppetModel             model         The rig.
 * @param Map                     parameters    Parameter id -> value (partial; the rest default).
 * @param DeformerFormOverrides   formOverrides Pending forms standing in for grid blends.
 * @param Collection<DeformerId>? warpIds       The warps to bake for, or null for every deformer.
 */
class WarpLatticeResolver(
	private val model: PuppetModel,
	parameters: Map<ParameterId, Float>,
	private val formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty,
	warpIds: Collection<DeformerId>? = null,
) {
	private val pose = PoseParameters(model, parameters)

	// Baked on the first request, so a resolver asked about nothing bakes nothing.  Each chain is root first and a
	// shared ancestor joins once, so the bake builds the union in about one pass.
	private val worlds: Map<DeformerId, DeformerWorld> by lazy {
		val deformers = warpIds?.let { ids -> model.deformersWithAncestors(ids) } ?: model.deformers
		buildDeformerWorlds(deformers, pose.paramValue, pose.defaultValue, formOverrides = formOverrides)
	}

	/**
	 * Warp [deformerId]'s lattice at this pose.  A warp the resolver was not made for is answered only when a named
	 * warp's chain holds it.
	 *
	 * @param DeformerId deformerId The warp.
	 * @return WarpLattice? The lattice, or null when the model holds no warp by that id or it is not drawn.
	 */
	fun lattice(deformerId: DeformerId): WarpLattice? {
		val warp = model.deformerById[deformerId] as? Deformer.Warp ?: return null

		return latticeOf(warp, pose, worlds, formOverrides)
	}
}

/**
 * The lattice of [warp] from a bake that holds its world and its ancestors'.
 *
 * @param Deformer.Warp         warp          The warp.
 * @param PoseParameters        pose          The pose's lookups.
 * @param Map                   worlds        The baked deformer worlds.
 * @param DeformerFormOverrides formOverrides The pending forms the bake used.
 * @return WarpLattice? The lattice, or null when the bake did not build the warp (it is not drawn).
 */
private fun latticeOf(
	warp: Deformer.Warp,
	pose: PoseParameters,
	worlds: Map<DeformerId, DeformerWorld>,
	formOverrides: DeformerFormOverrides,
): WarpLattice? {
	val warpWorld = worlds[warp.id] as? WarpWorld ?: return null
	val gridForm = warpGridForm(warp, pose.paramValue, formOverrides.lattices[warp.id]) ?: return null
	val gridLocal = gridForm.controlPoints
	val local = gridLocal.copyOf()
	addWarpBlendDeltas(warp, pose.paramValue, pose.defaultValue, local)
	val world = warpWorld.worldControlPoints()
	// A parent the model does not hold is treated as the root, exactly as the bake treats it.
	val parentWorld = warp.parent?.let { parentId -> worlds[parentId] }

	return WarpLattice(warp.rows, warp.columns, gridLocal, local, world, ParentSpaceMapping(parentWorld), gridForm.depth)
}