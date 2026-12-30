package org.umamo.interop.moc3.export

import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportFormat
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.runtime.model.DrawableId

/**
 * Collects advisory export notices in report order.
 *
 * Strip notices are added first and dropped-drawable notices are flushed last.  Passed explicitly
 * to producers so their signatures show whether they emit notices.
 */
internal class Moc3ExportNotices {
	private val collected = ArrayList<ExportNotice>()

	/** Everything reported so far, in report order. */
	val notices: List<ExportNotice> get() = collected

	/**
	 * The report to hand back with the document.
	 *
	 * @return ExportReport The advisory findings; empty for a fully-lowered export.
	 */
	fun report(): ExportReport = ExportReport(ExportFormat.Moc3, collected.toList())

	/**
	 * Adopts the version strip's notices, which describe losses taken before any lowering ran.
	 *
	 * @param List<ExportNotice> stripNotices The strip's findings.
	 */
	fun addStripNotices(stripNotices: List<ExportNotice>) {
		collected.addAll(stripNotices)
	}

	/**
	 * Records a finding built whole, such as a document-level one.
	 *
	 * @param ExportNotice notice The finding.
	 */
	fun add(notice: ExportNotice) {
		collected.add(notice)
	}

	/**
	 * Records a notice for something the lowering could not express.
	 *
	 * @param ExportEntityCategory category The entity category.
	 * @param String               subject  The entity's id.
	 * @param ExportNoticeReason   reason   Why it was not lowered.
	 */
	fun unsupported(category: ExportEntityCategory, subject: String, reason: ExportNoticeReason) {
		collected.add(ExportNotice.UnsupportedChange(category, subject, reason))
	}

	/**
	 * Reports every drawable omitted by the eligibility pass.
	 *
	 * Called last so drop notices follow per-object lowering notices.
	 *
	 * @param Map<DrawableId, ExportNoticeReason> droppedDrawables Each omitted drawable and why.
	 */
	fun reportDroppedDrawables(droppedDrawables: Map<DrawableId, ExportNoticeReason>) {
		for ((drawableId, reason) in droppedDrawables) {
			unsupported(ExportEntityCategory.Drawable, drawableId.raw, reason)
		}
	}
}