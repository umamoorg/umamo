package org.umamo.render.pick

import org.umamo.render.ViewportCamera
import org.umamo.render.puppet.DeformerPoints
import org.umamo.render.puppet.DeformerShape
import org.umamo.runtime.model.DeformerId

/*
 * Picking a deformer by its drawn shape, in screen space through the area's camera, so the hit radii are
 * on-screen pixels at every zoom, centered on the points and lines as they are drawn: a click lands on a
 * deformer exactly where it is drawn, and nowhere else.  A full lattice's every control point and grid line
 * is a target; a slim lattice's are its four corners and its outer edges, so the art inside it stays clickable.
 * A bone is a target on its head and tail, along its kite's lines, and anywhere inside the kite, which is filled.
 */

/** The rank of a hit on a dotted point, ahead of one on a line. */
private const val POINT_TIER = 0

/** The rank of a hit on a line, ahead of one inside a fill. */
private const val EDGE_TIER = 1

/** The rank of a hit inside a fill alone. */
private const val FILL_TIER = 2

/** The corners of one fill triangle. */
private const val TRIANGLE_CORNERS = 3

/**
 * The deformers whose drawn shape lies under the pointer, best first: one with a dotted point within
 * [pointRadiusPx] of the pointer ranks above one with only a drawn line within [lineRadiusPx], and that above one
 * the pointer is only inside the fill of.  Each tier goes nearer first, and a tie goes to the deformer later in
 * [shapes]' order - in the model's order, the child drawn over its parent.  A line takes a narrower band than a
 * point so the art between a dense lattice's lines stays clickable.
 *
 * @param Map<DeformerId, DeformerShape> shapes         The drawn shapes that can be picked, in the model's deformer
 *   order ([org.umamo.render.puppet.deformerShapesDrawnIn]).
 * @param Float                          pointerX       The pointer x in screen pixels.
 * @param Float                          pointerY       The pointer y in screen pixels.
 * @param Float                          pointRadiusPx  How near a dotted point must be, in screen pixels.
 * @param Float                          lineRadiusPx   How near a line must be, in screen pixels.
 * @param ViewportCamera                 camera         The projecting camera.
 * @param Int                            viewportWidth  The viewport width in pixels.
 * @param Int                            viewportHeight The viewport height in pixels.
 * @return List<DeformerId> The hit deformers, best first; empty when none is near.
 */
fun deformerHitsAt(
	shapes: Map<DeformerId, DeformerShape>,
	pointerX: Float,
	pointerY: Float,
	pointRadiusPx: Float,
	lineRadiusPx: Float,
	camera: ViewportCamera,
	viewportWidth: Int,
	viewportHeight: Int,
): List<DeformerId> {
	val hits = ArrayList<DeformerHit>()
	var modelIndex = 0

	for ((deformerId, shape) in shapes) {
		val pointHit = nearestVertex(shape.positions, pointerX, pointerY, pointRadiusPx, camera, viewportWidth, viewportHeight, shape.dotCount)
		val edgeHit = if (pointHit == null) nearestEdge(shape.positions, shape.edgeEndpoints, pointerX, pointerY, lineRadiusPx, camera, viewportWidth, viewportHeight) else null

		when {
			pointHit != null -> {
				hits.add(DeformerHit(deformerId, POINT_TIER, pointHit.distancePx, modelIndex))
			}

			edgeHit != null -> {
				hits.add(DeformerHit(deformerId, EDGE_TIER, edgeHit.distancePx, modelIndex))
			}

			hitTestFace(shape.positions, shape.fillTriangles, TRIANGLE_CORNERS, pointerX, pointerY, camera, viewportWidth, viewportHeight) != null -> {
				hits.add(DeformerHit(deformerId, FILL_TIER, 0f, modelIndex))
			}
		}

		modelIndex++
	}

	hits.sortWith(compareBy<DeformerHit> { hit -> hit.tier }.thenBy { hit -> hit.distancePx }.thenByDescending { hit -> hit.modelIndex })

	return hits.map { hit -> hit.deformerId }
}

/**
 * Each deformer's center in world space ([DeformerPoints.center]): what a box or circle select tests, as a
 * drawable's centroid is for its art.
 *
 * @param Map<DeformerId, DeformerPoints> points The deformers.
 * @return Map<DeformerId, FloatArray> A two-element [x, z] center per deformer, in the same order.
 */
fun deformerCenters(points: Map<DeformerId, DeformerPoints>): Map<DeformerId, FloatArray> = points.mapValues { (_, deformerPoints) -> deformerPoints.center }

/**
 * One deformer under the pointer, with what ranks it.
 *
 * @property DeformerId deformerId The deformer.
 * @property Int        tier [POINT_TIER], [EDGE_TIER], or [FILL_TIER].
 * @property Float      distancePx The pointer's distance to the nearest hit point or line, in screen pixels; zero inside
 *   a fill.
 * @property Int        modelIndex The deformer's place in the model's order, the tie-break.
 */
private class DeformerHit(
	val deformerId: DeformerId,
	val tier: Int,
	val distancePx: Float,
	val modelIndex: Int,
)