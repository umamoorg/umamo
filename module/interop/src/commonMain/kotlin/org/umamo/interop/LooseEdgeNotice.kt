package org.umamo.interop

import org.umamo.runtime.model.Drawable

/**
 * The one notice an export raises for the drawables with loose edges in a format that holds none, or null when none of
 * [drawables] has one.
 *
 * @param Iterable<Drawable> drawables The exported drawables, in document order.
 * @return ExportNotice? The document-level notice naming the drawables, or null.
 */
internal fun looseEdgesDroppedNotice(drawables: Iterable<Drawable>): ExportNotice? {
	val drawableNames = drawables.filter { drawable -> drawable.mesh?.looseEdges?.isNotEmpty() == true }.map { drawable -> drawable.name }

	if (drawableNames.isEmpty()) {
		return null
	}

	return ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.LooseEdgesDropped(drawableNames))
}