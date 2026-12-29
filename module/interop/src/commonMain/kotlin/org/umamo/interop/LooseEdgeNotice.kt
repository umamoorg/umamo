package org.umamo.interop

import org.umamo.runtime.model.Drawable

/**
 * Builds the document-level notice for drawables with loose edges in formats that drop them, or null if none exist.
 *
 * @param Iterable<Drawable> drawables Exported drawables in document order.
 * @return ExportNotice? The notice naming the affected drawables, or null.
 */
internal fun looseEdgesDroppedNotice(drawables: Iterable<Drawable>): ExportNotice? {
	val drawableNames = drawables.filter { drawable -> drawable.mesh?.looseEdges?.isNotEmpty() == true }.map { drawable -> drawable.name }

	if (drawableNames.isEmpty()) {
		return null
	}

	return ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.LooseEdgesDropped(drawableNames))
}