package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * What applying modifiers has to know of the default pose.  Whoever applies them supplies it, since it takes evaluating
 * the puppet.
 */
interface RestPose {
	/**
	 * Returns where a drawable's vertices rest in a deformer's space.
	 *
	 * @param PuppetModel model      The puppet.
	 * @param DrawableId  drawableId The drawable.
	 * @param DeformerId  deformerId The deformer.
	 * @return FloatArray? Interleaved `(x, y)`, NaN for a vertex the deformer cannot reach, or null when the default pose does
	 *                     not draw the drawable or the deformer.
	 */
	fun restsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray?

	/**
	 * Moves the midpoints added to a drawable's mesh to where the default pose draws the middle of their edges, before
	 * any glue pulls at them.
	 *
	 * Halfway between two vertices in a bent warp's space is drawn beside the edge and not on it, so the art would change
	 * as soon as the edge is split.
	 *
	 * @param PuppetModel      model        The puppet, with the drawable as it was before the split.
	 * @param DrawableId       drawableId   The drawable.
	 * @param DrawableGeometry split        Its mesh with the midpoints added halfway in every space.
	 * @param IntArray         midpointEnds The ends of the added vertices, as in [ModifierResult.Modified.midpointEnds].
	 * @return DrawableGeometry The mesh with its midpoints placed, or [split] itself when all are where they belong.
	 */
	fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry

	/**
	 * Moves the midpoints of meshes that are glued together so that glue pulls each, at the default pose, by the average
	 * of what it pulls the two ends.
	 *
	 * Glue holds vertices, so a midpoint beside a seam would stay behind as an end of its edge is pulled away.  A mesh that
	 * is not visible at the default pose keeps its midpoints.
	 *
	 * @param PuppetModel               model        The puppet, holding only the meshes of one group and the glues between them.
	 * @param Map<DrawableId, IntArray> midpointEnds The ends of the vertices added to each mesh that has midpoints.
	 * @return Map<DrawableId, DrawableGeometry> The meshes of which a midpoint had to move.
	 */
	fun placeGluedMidpoints(model: PuppetModel, midpointEnds: Map<DrawableId, IntArray>): Map<DrawableId, DrawableGeometry>
}