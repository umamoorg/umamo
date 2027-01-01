package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * Default-pose queries and midpoint placement hooks required during modifier evaluation.
 */
interface RestPose {
	/**
	 * Returns where a drawable's vertices rest in a deformer's space.
	 *
	 * @param PuppetModel model      The puppet.
	 * @param DrawableId  drawableId The drawable.
	 * @param DeformerId  deformerId The deformer.
	 * @return FloatArray? Interleaved `(x, y)`, NaN for a vertex the deformer cannot reach, or null when either is inactive
	 *                     in the default pose.
	 */
	fun restsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray?

	/**
	 * Repositions added midpoints to their default-pose edge midpoints before glue adjustments.
	 *
	 * Linear interpolation in a curved warp's local space falls off the deformed edge, which would shift the artwork upon
	 * splitting.
	 *
	 * @param PuppetModel      model        The puppet containing the pre-split drawable.
	 * @param DrawableId       drawableId   The drawable.
	 * @param DrawableGeometry split        Geometry with midpoints initially interpolated linearly.
	 * @param IntArray         midpointEnds Endpoint pairs for added vertices, as in [ModifierResult.Modified.midpointEnds].
	 * @return DrawableGeometry Geometry with adjusted midpoints, or [split] itself when unchanged.
	 */
	fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry

	/**
	 * Repositions midpoints on glued meshes so each tracks the averaged default-pose glue pull of its endpoints.
	 *
	 * Meshes invisible in the default pose are left unchanged.
	 *
	 * @param PuppetModel               model        Puppet restricted to one connected group of glued meshes and their glues.
	 * @param Map<DrawableId, IntArray> midpointEnds Endpoint pairs keyed by drawable id for meshes with added midpoints.
	 * @return Map<DrawableId, DrawableGeometry> Updated geometry keyed by drawable id for meshes whose midpoints moved.
	 */
	fun placeGluedMidpoints(model: PuppetModel, midpointEnds: Map<DrawableId, IntArray>): Map<DrawableId, DrawableGeometry>
}