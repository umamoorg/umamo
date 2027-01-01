package org.umamo.ui.transform

import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.modifier.RestPose

/** [EvaluatedRestPose] that records the `midpointEnds` passed for each drawable. */
internal class RecordingRestPose : RestPose by EvaluatedRestPose {
	/** Edge endpoint indices for the midpoints added to each drawable, from its most recent placement. */
	val endsById = HashMap<DrawableId, IntArray>()

	override fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry {
		endsById[drawableId] = midpointEnds

		return EvaluatedRestPose.placeMidpoints(model, drawableId, split, midpointEnds)
	}
}