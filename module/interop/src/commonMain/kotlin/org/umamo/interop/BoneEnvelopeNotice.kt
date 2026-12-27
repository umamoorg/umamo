package org.umamo.interop

import org.umamo.runtime.model.Deformer

/**
 * The one notice an export raises for the bones with an envelope of their own, which no format but UMA holds, or null
 * when none of [bones] has one.  Weights already worked out from an envelope are the skin's and are written as they are.
 *
 * @param Iterable<Deformer.Rotation> bones The exported bones, in document order.
 * @return ExportNotice? The document-level notice naming the bones, or null.
 */
internal fun boneEnvelopesDroppedNotice(bones: Iterable<Deformer.Rotation>): ExportNotice? {
	val boneNames = bones.filter { bone -> bone.envelope != null }.map { bone -> bone.name }

	if (boneNames.isEmpty()) {
		return null
	}

	return ExportNotice.UnsupportedChange(ExportEntityCategory.Deformer, null, ExportNoticeReason.BoneEnvelopesDropped(boneNames))
}