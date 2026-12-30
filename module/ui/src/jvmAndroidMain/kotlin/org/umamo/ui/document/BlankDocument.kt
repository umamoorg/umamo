package org.umamo.ui.document

import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.canvasCenterWorldOriginX
import org.umamo.runtime.model.canvasCenterWorldOriginZ
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.initialLiveParams

/** The canvas a new document starts with, in canvas pixels, until artwork brings a size of its own. */
const val BLANK_DOCUMENT_CANVAS_SIZE = 1200f

/**
 * Empty document with no source file, used at startup and by File > New.  Starts with a square canvas of
 * [BLANK_DOCUMENT_CANVAS_SIZE] until the first artwork import supplies its own canvas and parameters.
 */
class BlankDocument(
	override val puppet: PuppetModel,
	override val textures: PuppetTextures,
	override val artRasters: SourceArtRasters,
	override val liveParams: LiveParams,
) : PuppetDocument {
	override val path: String? = null
}

/**
 * Creates a new empty document with a square canvas of [BLANK_DOCUMENT_CANVAS_SIZE] and no parameters;
 * the parameter template seeds on the first artwork import.
 *
 * @return BlankDocument The new document.
 */
fun newBlankDocument(): BlankDocument {
	val puppet =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
			canvasWidth = BLANK_DOCUMENT_CANVAS_SIZE,
			canvasHeight = BLANK_DOCUMENT_CANVAS_SIZE,
			// The canvas center, the same default origin every importer derives.
			worldOriginX = canvasCenterWorldOriginX(BLANK_DOCUMENT_CANVAS_SIZE),
			worldOriginZ = canvasCenterWorldOriginZ(BLANK_DOCUMENT_CANVAS_SIZE),
		)

	return BlankDocument(
		puppet = puppet,
		// No pages, and the convention a pack at open writes (premultipliedAlpha = false), so the first
		// artwork to land composes its pages the way an artwork-opened document's were.
		textures = PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false),
		// Dedicated store, not SourceArtRasters.EMPTY, so added artwork does not leak across blank documents.
		artRasters = SourceArtRasters { null },
		liveParams = initialLiveParams(puppet),
	)
}