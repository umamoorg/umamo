package org.umamo.interop

import org.umamo.runtime.model.Deformer

/**
 * Returns a document-level notice for bones with custom envelopes (UMA-only), or null if none have one.
 * Baked weights from an envelope belong to the skin and are exported as-is.
 *
 * @param Iterable<Deformer.Rotation> bones The exported bones, in document order.
 * @return ExportNotice? The notice naming the affected bones, or null.
 */
internal fun boneEnvelopesDroppedNotice(bones: Iterable<Deformer.Rotation>): ExportNotice? {
	val boneNames = bones.filter { bone -> bone.envelope != null }.map { bone -> bone.name }

	if (boneNames.isEmpty()) {
		return null
	}

	return ExportNotice.UnsupportedChange(ExportEntityCategory.Deformer, null, ExportNoticeReason.BoneEnvelopesDropped(boneNames))
}