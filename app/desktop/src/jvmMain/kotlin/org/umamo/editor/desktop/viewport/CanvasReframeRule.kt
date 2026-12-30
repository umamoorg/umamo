package org.umamo.editor.desktop.viewport

import org.umamo.runtime.model.PuppetModel
import kotlin.math.abs

/** The share of the larger canvas a width or height must change by before the views of the puppet are refitted. */
private const val REFRAMING_CANVAS_CHANGE = 0.1f

/**
 * Whether a canvas size change is large enough to refit puppet views (for example, the first
 * artwork import into a new document).  Symmetric so undo reframes whenever the edit did.
 *
 * @param PuppetModel? before The previous model, or null on the first tick.
 * @param PuppetModel  after  The new model.
 * @return Boolean True when puppet views should refit.
 */
internal fun canvasChangeReframes(before: PuppetModel?, after: PuppetModel): Boolean =
	before != null &&
		(changesConsiderably(before.canvasWidth, after.canvasWidth) || changesConsiderably(before.canvasHeight, after.canvasHeight))

/**
 * Whether one canvas dimension changed by more than [REFRAMING_CANVAS_CHANGE].
 *
 * @param Float before The dimension until now, 0 for a model with no canvas.
 * @param Float after  The new dimension.
 * @return Boolean True for a considerable change.
 */
private fun changesConsiderably(before: Float, after: Float): Boolean = abs(after - before) > REFRAMING_CANVAS_CHANGE * maxOf(before, after)