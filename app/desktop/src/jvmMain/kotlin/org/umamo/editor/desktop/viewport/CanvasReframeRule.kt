package org.umamo.editor.desktop.viewport

import org.umamo.runtime.model.PuppetModel
import kotlin.math.abs

/** The share of the larger canvas a width or height must change by before the views of the puppet are refitted. */
private const val REFRAMING_CANVAS_CHANGE = 0.1f

/**
 * Whether taking up a model changes the canvas so much that a view framed on the old one no longer suits it,
 * as a first artwork import into a new document does.  The answer is the same in both directions, so an undo
 * reframes whenever the edit it takes back did.
 *
 * @param PuppetModel? before The model shown until now, or null on the first tick, whose views are the ones the document opened with.
 * @param PuppetModel  after  The model being taken up.
 * @return Boolean True when the views of the puppet should be refitted.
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