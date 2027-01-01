package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/** Configurable test [RestPose] defaulting to null rest positions and no-op midpoint placement. */
internal class TestRestPose(
	private val rests: (PuppetModel, DrawableId, DeformerId) -> FloatArray? = { _, _, _ -> null },
	private val place: (PuppetModel, DrawableId, DrawableGeometry, IntArray) -> DrawableGeometry = { _, _, split, _ -> split },
	private val placeGlued: (PuppetModel, Map<DrawableId, IntArray>) -> Map<DrawableId, DrawableGeometry> = { _, _ -> emptyMap() },
) : RestPose {
	override fun restsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray? = rests(model, drawableId, deformerId)

	override fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry = place(model, drawableId, split, midpointEnds)

	override fun placeGluedMidpoints(model: PuppetModel, midpointEnds: Map<DrawableId, IntArray>): Map<DrawableId, DrawableGeometry> = placeGlued(model, midpointEnds)
}