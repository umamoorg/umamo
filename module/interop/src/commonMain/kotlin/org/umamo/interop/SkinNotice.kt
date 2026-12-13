package org.umamo.interop

import org.umamo.runtime.model.Drawable

/**
 * The one notice an export raises for the drawables that carry bone weights, which neither Cubism format holds, or
 * null when none of [drawables] does.  The written file keeps each one as a plain mesh under its parent deformer, so
 * what its bones would move is lost; both the CMO3 and the MOC3 export raise it through here.
 *
 * @param Iterable<Drawable> drawables The exported drawables, in document order.
 * @return ExportNotice? The document-level notice naming the drawables with a skin, or null.
 */
internal fun skinNotExportedNotice(drawables: Iterable<Drawable>): ExportNotice? {
	val drawableNames = drawables.filter { drawable -> drawable.skin != null }.map { drawable -> drawable.name }

	if (drawableNames.isEmpty()) {
		return null
	}

	return ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinNotExported(drawableNames))
}