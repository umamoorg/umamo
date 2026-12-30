package org.umamo.ui.document

import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.viewport.ImageExportOptions

/**
 * In-memory MOC3 export dialog options for the current app session (never persisted to settings).
 *
 * Toggles stick across documents, while pixels per unit sticks only per document path and re-seeds
 * from the model on a document change.  Kept as a plain class because the dialog copies the value
 * into its own state on open.
 */
class Moc3ExportSessionOptions {
	private var confirmed: Moc3ExportOptions? = null
	private var confirmedDocumentPath: String? = null

	/**
	 * Returns the options to open the export dialog with for [documentPath].
	 *
	 * @param String?     documentPath The document's path identity, or null for an unsaved document
	 *                                 whose scale always re-seeds from [puppet].
	 * @param PuppetModel puppet       The model used to seed the scale on a document change.
	 * @return Moc3ExportOptions The initial dialog options.
	 */
	fun dialogOptionsFor(documentPath: String?, puppet: PuppetModel): Moc3ExportOptions {
		val remembered = confirmed ?: moc3ExportDialogDefaults()
		val seededScale =
			if (documentPath != null && confirmedDocumentPath == documentPath) {
				remembered.pixelsPerUnitOverride ?: Moc3Export.mocPixelsPerUnitFor(puppet)
			} else {
				Moc3Export.mocPixelsPerUnitFor(puppet)
			}

		return remembered.copy(pixelsPerUnitOverride = seededScale)
	}

	/**
	 * Records [options] on dialog confirm so choices survive a cancelled file picker.
	 *
	 * @param String?           documentPath The document confirmed on, or null if unsaved.
	 * @param Moc3ExportOptions options      The confirmed options.
	 */
	fun recordConfirmed(documentPath: String?, options: Moc3ExportOptions) {
		confirmed = options
		confirmedDocumentPath = documentPath
	}
}

/**
 * In-memory Export Image dialog options for the current app session (never persisted to settings).
 *
 * All choices stick across documents; the dialog handles falling back from unavailable regions.
 */
class ImageExportSessionOptions {
	private var confirmed: ImageExportOptions? = null

	/**
	 * Returns the last confirmed options, or [ImageExportOptions.Default] before any confirmation.
	 *
	 * @return ImageExportOptions The initial dialog options.
	 */
	fun dialogOptions(): ImageExportOptions = confirmed ?: ImageExportOptions.Default

	/**
	 * Records [options] on dialog confirm so choices survive a cancelled file picker.
	 *
	 * @param ImageExportOptions options The confirmed options.
	 */
	fun recordConfirmed(options: ImageExportOptions) {
		confirmed = options
	}
}

/**
 * Returns first-launch defaults for the MOC3 export dialog matching the official Cubism Editor:
 * hidden objects and guides are excluded unless ticked, and all sidecars are included.
 *
 * Differs from [Moc3ExportOptions.Default], which preserves everything for options-less callers.
 *
 * @return Moc3ExportOptions The dialog defaults.
 */
fun moc3ExportDialogDefaults(): Moc3ExportOptions =
	Moc3ExportOptions(
		exportHiddenParts = false,
		exportHiddenDrawables = false,
		exportGuideImageParts = false,
	)