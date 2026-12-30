package org.umamo.render.puppet

import org.umamo.render.ContentBounds
import org.umamo.render.eval.DeformedGeometry
import org.umamo.render.eval.listedPointsExtent
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * The side of the square an empty model with no canvas frames, in world units: room to start drawing in,
 * around the world origin, at a zoom where the grid reads as a grid.
 */
private const val EMPTY_FRAME_EXTENT = 1000f

/**
 * Computes the world-space extent of a deformed pose's shown drawables for `view.fit`.
 *
 * Hidden drawables are excluded so a hidden guide or background does not stretch the framing.
 *
 * @param DeformedGeometry geometry The CPU-evaluated pose to measure.
 * @param Set<DrawableId>  shownIds The drawables actually drawn (the resolved visibility cascade).
 * @return ContentBounds? The extent with each span floored at 1, or null when no shown drawable has a vertex.
 * @note Returns null when nothing is visible so the caller frames [emptyContentBoundsOf] instead of
 *       the float-extreme sentinel bounds.
 */
internal fun contentBoundsOf(geometry: DeformedGeometry, shownIds: Set<DrawableId>): ContentBounds? =
	listedPointsExtent(geometry.worldPositions, shownIds)?.let { extent ->
		ContentBounds(extent.minX, extent.minY, maxOf(extent.maxX - extent.minX, 1f), maxOf(extent.maxY - extent.minY, 1f))
	}

/**
 * Returns the framing bounds used when nothing is visible: the document canvas, or a square around
 * the world origin if the model has no canvas.
 *
 * @param PuppetModel model The model being framed.
 * @return ContentBounds The rectangle to fit.
 */
internal fun emptyContentBoundsOf(model: PuppetModel): ContentBounds =
	canvasBoundsOf(model)
		?: ContentBounds(model.worldOriginX - EMPTY_FRAME_EXTENT / 2f, model.worldOriginZ - EMPTY_FRAME_EXTENT / 2f, EMPTY_FRAME_EXTENT, EMPTY_FRAME_EXTENT)

/**
 * The document's canvas rectangle in world space, or null for a model that carries no canvas.
 *
 * World space is canvas x with canvas y negated, so a canvas spanning [0, width] x [0, height] occupies
 * x in [0, width] and y in [-height, 0] here.
 *
 * @param PuppetModel model The model whose canvas to place.
 * @return ContentBounds? The canvas rectangle, or null when either canvas dimension is not positive.
 */
fun canvasBoundsOf(model: PuppetModel): ContentBounds? =
	if (model.canvasWidth > 0f && model.canvasHeight > 0f) {
		ContentBounds(0f, -model.canvasHeight, model.canvasWidth, model.canvasHeight)
	} else {
		null
	}