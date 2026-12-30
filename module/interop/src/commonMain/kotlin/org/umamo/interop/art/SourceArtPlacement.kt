package org.umamo.interop.art

import org.umamo.format.art.LayerBounds
import org.umamo.format.art.SourceArt
import org.umamo.format.art.SourceGroup
import org.umamo.format.art.SourceLayer
import org.umamo.runtime.model.ArtSource

/*
 * Places each imported artwork file into the document canvas frame at read time so downstream
 * inventory, meshing, and reload comparisons share one coordinate space.
 */

/**
 * Translation from a file's canvas to the document canvas in world pixels: x right, z up.  Canvas
 * top (y down) shifts by -z.
 *
 * @property Int x Horizontal offset of the file's top-left corner from the document's top-left corner.
 * @property Int z Vertical offset (up) of the file's top-left corner from the document's top-left corner.
 */
data class CanvasOffset(val x: Int, val z: Int) {
	/** Whether this offset moves nothing. */
	val isZero: Boolean get() = x == 0 && z == 0

	companion object {
		/** The offset of a file that shares the document's frame. */
		val Zero: CanvasOffset = CanvasOffset(0, 0)
	}
}

/**
 * Shifts every layer's bounds by [offset] onto the document canvas.
 *
 * Layer rasters keep their object identity so the decode memo and renderer texture cache stay valid.
 *
 * @param CanvasOffset offset The translation.
 * @return SourceArt The placed art.
 */
fun SourceArt.placedBy(offset: CanvasOffset): SourceArt {
	if (offset.isZero) {
		return this
	}

	return PlacedSourceArt(this, offset)
}

/**
 * Shifts this art by [source]'s recorded canvas offset.
 *
 * @param ArtSource source The file's record.
 * @return SourceArt The placed art.
 */
fun SourceArt.placedFor(source: ArtSource): SourceArt = placedBy(CanvasOffset(source.offsetX, source.offsetZ))

/** A file's art shifted onto the document canvas; see [placedBy]. */
private class PlacedSourceArt(
	private val original: SourceArt,
	offset: CanvasOffset,
) : SourceArt {
	override val layers: List<SourceLayer> = original.layers.map { layer -> PlacedSourceLayer(layer, offset) }
	override val groups: List<SourceGroup> get() = original.groups
	override val widthPx: Int get() = original.widthPx
	override val heightPx: Int get() = original.heightPx
}

/** One layer shifted onto the document canvas, identical to the original except for where it sits. */
private class PlacedSourceLayer(
	private val original: SourceLayer,
	offset: CanvasOffset,
) : SourceLayer by original {
	override val bounds: LayerBounds =
		LayerBounds(
			left = original.bounds.left + offset.x,
			// Canvas y runs down and z runs up, so a file placed higher has a smaller top.
			top = original.bounds.top - offset.z,
			width = original.bounds.width,
			height = original.bounds.height,
		)
}