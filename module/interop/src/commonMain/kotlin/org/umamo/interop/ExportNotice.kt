package org.umamo.interop

import org.umamo.runtime.model.RuntimeFeature

/**
 * An advisory finding from a CMO3 or MOC3 export.
 *
 * Exports always write; nothing is silently dropped.  Unexpressible edits surface as
 * [UnsupportedChange], and features stripped for the chosen target version surface as
 * [FeatureStripped].
 */
sealed interface ExportNotice {
	/**
	 * An edit the export lowering did not persist into the written file.
	 *
	 * @property ExportEntityCategory category The kind of thing the finding is about.
	 * @property String?              subject  The affected entity's id, or null for a document-level
	 *                                         finding, whose [reason] names the field itself.
	 * @property ExportNoticeReason   reason   Why the lowering could not carry the edit.
	 */
	data class UnsupportedChange(
		val category: ExportEntityCategory,
		val subject: String?,
		val reason: ExportNoticeReason,
	) : ExportNotice

	/**
	 * Drawables whose base geometry or UVs diverged from the imported geometry/UV weld.  The export
	 * writes them as authored (the official editor renders the same displaced result Umamo shows),
	 * but Cubism couples geometry and UVs at the neutral form, so its own mesh-edit / re-atlas
	 * operations may re-derive and corrupt the mapping.
	 *
	 * @property List drawableNames The affected drawables' display names.
	 */
	data class WeldDivergence(val drawableNames: List<String>) : ExportNotice

	/**
	 * A feature removed from the written file because the export target version predates it.  The
	 * session document retains the feature, so re-exporting at a higher version restores it.
	 *
	 * @property RuntimeFeature feature  The stripped feature.
	 * @property List           subjects The affected entities' display names, in document order.
	 */
	data class FeatureStripped(
		val feature: RuntimeFeature,
		val subjects: List<String>,
	) : ExportNotice

	/**
	 * Some drawables lacked original source layers, so the CMO3 used a synthesized stand-in document
	 * sliced from the atlas pages.  The file opens in Cubism Editor, but those layers cannot be
	 * refreshed from upstream art until the original layered source (PSD/CLIP/KRA) is reconciled.
	 *
	 * @property Int pageCount The number of atlas pages the stand-in source was built from.
	 */
	data class MissingSourceArt(val pageCount: Int) : ExportNotice
}

/**
 * Formats an export notice as a stable English log line for the editor log and CLI output.
 *
 * @param ExportNotice notice The notice to describe.
 * @return String The log text.
 */
fun describeExportNotice(notice: ExportNotice): String =
	when (notice) {
		is ExportNotice.UnsupportedChange -> {
			if (notice.subject == null) {
				"[${notice.category}] ${notice.reason}"
			} else {
				"[${notice.category}] ${notice.subject}: ${notice.reason}"
			}
		}

		is ExportNotice.WeldDivergence -> {
			"weld divergence on ${notice.drawableNames.joinToString()}"
		}

		is ExportNotice.FeatureStripped -> {
			"${notice.feature} is not in the exported moc version; removed from " +
				notice.subjects.take(8).joinToString() +
				if (notice.subjects.size > 8) " (+${notice.subjects.size - 8} more)" else ""
		}

		is ExportNotice.MissingSourceArt -> {
			"no source artwork: the CMO3 was built around a stand-in document rebuilt from ${notice.pageCount} atlas page(s), " +
				"so its layers are atlas slices rather than the original artwork"
		}
	}

/**
 * The entity category an [ExportNotice.UnsupportedChange] applies to.  For [Keyform], the notice's
 * subject is the owning drawable or part.
 */
enum class ExportEntityCategory {
	Parameter,
	ParameterGroup,
	Part,
	Deformer,
	Drawable,
	Glue,
	Document,
	Keyform,
}

/**
 * The format written by an export.  Narrower than [org.umamo.format.FileKind] so exhaustive `when`
 * expressions only cover export targets.
 */
enum class ExportFormat {
	Cmo3,
	Moc3,
}

/**
 * The advisory outcome of one export, recording what the written file does not carry.
 *
 * CMO3 and MOC3 both report through this one type, so the UI handles notices once; [format] keeps the
 * report attributable, since no notice names the file family it is about.
 *
 * @property ExportFormat format  The format the export wrote.
 * @property List         notices The findings, empty for a fully-lowered export.
 */
data class ExportReport(val format: ExportFormat, val notices: List<ExportNotice>) {
	/** True when the export lowered everything with nothing to warn about. */
	val isEmpty: Boolean get() = notices.isEmpty()
}