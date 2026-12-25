package org.umamo.render.eval

import org.umamo.runtime.eval.boneTailLocal
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain

/**
 * Where a deformer sits in world space at one pose: what the Properties panel shows as its transform.
 * World space is the one the viewport draws in, x right and z up; the deform cascade itself runs y-down, so
 * every vertical value here is that cascade's y negated.
 */
sealed interface DeformerPlacement {
	/**
	 * A warp deformer's lattice bounds: the box around its control points as the lattice is drawn.
	 *
	 * @property Float worldMinX The lattice's left edge.
	 * @property Float worldMinZ The lattice's bottom edge.
	 * @property Float worldMaxX The lattice's right edge.
	 * @property Float worldMaxZ The lattice's top edge.
	 */
	class Warp(val worldMinX: Float, val worldMinZ: Float, val worldMaxX: Float, val worldMaxZ: Float) : DeformerPlacement

	/**
	 * A rotation deformer's pivot, the head of its bone, with its own angle and scale and where its tail lands.  The
	 * angle and scale are the deformer's own (its base angle plus what its keyforms and blend shapes add, and the
	 * scale those same keyforms and blend shapes give it), not the world values every ancestor composes onto them:
	 * under a warp the world angle carries an inherited part probed from the lattice, which moves whenever the
	 * lattice does.  The tail is the bone's length along its axis put through the whole transform, so it is where
	 * the viewport draws it.
	 *
	 * @property Float worldPivotX  The pivot's world x.
	 * @property Float worldPivotZ  The pivot's world z.
	 * @property Float angleDegrees The deformer's own angle in degrees.
	 * @property Float scale        The deformer's own scale.
	 * @property Float worldTailX   The tail's world x.
	 * @property Float worldTailZ   The tail's world z.
	 */
	class Rotation(
		val worldPivotX: Float,
		val worldPivotZ: Float,
		val angleDegrees: Float,
		val scale: Float,
		val worldTailX: Float,
		val worldTailZ: Float,
	) : DeformerPlacement
}

/**
 * Resolves where [deformerId] sits at [parameters], baking the deformer and its ancestors alone, so a panel
 * reading one deformer never pays for the whole rig.  Parameters resolve as the renderer resolves them: the
 * pose's value, else the parameter's default, and blend shapes measure from the real defaults, so the
 * answer is where the viewport draws the deformer.
 *
 * @param PuppetModel           model         The rig.
 * @param Map                   parameters    Parameter id -> value (partial; the rest default).
 * @param DeformerId            deformerId    The deformer to place.
 * @param DeformerFormOverrides formOverrides Pending forms by deformer, standing in for those deformers' grid blends,
 *   so an unkeyed pose is placed where the viewport draws it.
 * @return DeformerPlacement? The placement, or null when the model does not hold the deformer, or the
 *   renderer would not draw it: unkeyed, out of its keyed range, or under an ancestor that is.
 */
fun deformerPlacement(
	model: PuppetModel,
	parameters: Map<ParameterId, Float>,
	deformerId: DeformerId,
	formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty,
): DeformerPlacement? {
	val chain = ancestorChain(model, deformerId)

	if (chain.isEmpty()) {
		return null
	}

	val pose = PoseParameters(model, parameters)

	return when (val world = buildDeformerWorlds(chain, pose.paramValue, pose.defaultValue, formOverrides = formOverrides)[deformerId]) {
		is WarpWorld -> warpPlacement(world)
		is RotationWorld -> rotationPlacement(world, (chain.last() as? Deformer.Rotation)?.length ?: 0f)
		null -> null
	}
}

/**
 * The deformer and every ancestor the model holds ([deformerChain]), root first - the order the bake builds them in.
 * A chain cut short by a cycle is one the full bake never builds, so the shortened bake does not build it either.
 *
 * @param PuppetModel model      The rig.
 * @param DeformerId  deformerId The deformer the chain ends at.
 * @return List<Deformer> The chain, root first; empty when the model does not hold the deformer.
 */
internal fun ancestorChain(model: PuppetModel, deformerId: DeformerId): List<Deformer> = model.deformerChain(deformerId).reversed()

/**
 * A warp's lattice bounds from its baked world control points.
 *
 * @param WarpWorld world The warp's baked world.
 * @return DeformerPlacement.Warp? The bounds, or null for a lattice with no points.
 */
private fun warpPlacement(world: WarpWorld): DeformerPlacement.Warp? {
	val extent = pointExtentOf(world.controlPoints) ?: return null

	// The cascade's y grows downward, so its largest y is the lowest world z.
	return DeformerPlacement.Warp(worldMinX = extent.minX, worldMinZ = -extent.maxY, worldMaxX = extent.maxX, worldMaxZ = -extent.minY)
}

/**
 * A rotation's world pivot with its own angle and scale, and the tail of a bone of [length].
 *
 * @param RotationWorld world  The rotation's baked world.
 * @param Float         length The bone's length, in its own space.
 * @return DeformerPlacement.Rotation The placement.
 */
private fun rotationPlacement(world: RotationWorld, length: Float): DeformerPlacement.Rotation {
	val tailLocal = boneTailLocal(length)
	val tail = FloatArray(2)
	world.xform.apply(tailLocal[0], tailLocal[1], tail, 0)

	// The cascade's y grows downward, so world z is its negative.
	return DeformerPlacement.Rotation(
		worldPivotX = world.xform.ox,
		worldPivotZ = -world.xform.oy,
		angleDegrees = world.ownAngleDegrees,
		scale = world.ownScale,
		worldTailX = tail[0],
		worldTailZ = -tail[1],
	)
}