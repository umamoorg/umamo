package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/** Answers for the default pose that a test makes up: no rest positions and every midpoint left where it is, unless it says otherwise. */
internal class TestRestPose(
	private val rests: (PuppetModel, DrawableId, DeformerId) -> FloatArray? = { _, _, _ -> null },
	private val place: (PuppetModel, DrawableId, DrawableGeometry, IntArray) -> DrawableGeometry = { _, _, split, _ -> split },
	private val placeGlued: (PuppetModel, Map<DrawableId, IntArray>) -> Map<DrawableId, DrawableGeometry> = { _, _ -> emptyMap() },
) : RestPose {
	override fun restsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray? = rests(model, drawableId, deformerId)

	override fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry = place(model, drawableId, split, midpointEnds)

	override fun placeGluedMidpoints(model: PuppetModel, midpointEnds: Map<DrawableId, IntArray>): Map<DrawableId, DrawableGeometry> = placeGlued(model, midpointEnds)
}