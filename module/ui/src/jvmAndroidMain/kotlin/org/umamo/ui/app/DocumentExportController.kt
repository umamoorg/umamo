package org.umamo.ui.app

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okio.IOException
import org.jetbrains.compose.resources.getString
import org.umamo.edit.NoticePlacement
import org.umamo.format.FileKind
import org.umamo.interop.ExportReport
import org.umamo.interop.describeExportNotice
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.storage.UmamoLog
import org.umamo.storage.writeReplacing
import org.umamo.ui.document.DocumentFile
import org.umamo.ui.document.Moc3Document
import org.umamo.ui.document.Moc3ExportSessionOptions
import org.umamo.ui.document.existingBundleFiles
import org.umamo.ui.document.exportedModelFor
import org.umamo.ui.document.prepareMoc3Export
import org.umamo.ui.document.renderCmo3Export
import org.umamo.ui.document.writeMoc3Bundle
import org.umamo.ui.progress.ProgressLabels
import org.umamo.ui.progress.track
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.alert_export_failed
import org.umamo.ui.resources.alert_export_incomplete
import org.umamo.ui.resources.confirm_export_overwrite_files
import org.umamo.ui.resources.dialog_overwrite
import org.umamo.ui.resources.export_failed_unexpected
import org.umamo.ui.workspace.AlertRequest
import org.umamo.ui.workspace.ConfirmRequest
import org.umamo.ui.workspace.export.ExportOptionsRequest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Clock

/**
 * CMO3 and MOC3 exports for one open document.  Export CMO3 reconciles onto a fresh read of a
 * CMO3-origin document's retained graph (or synthesizes one otherwise); Export MOC3 bakes fresh
 * from the model.  Neither modifies the open document.
 *
 * Scoped to its [OpenPuppet] so the document, session, and page set stay matched for the controller's
 * lifetime.  The export commands re-register whenever it is recreated.
 *
 * @property EditorAppServices        services          The app's shared collaborators.
 * @property OpenPuppet?              puppet            The open puppet document with its session and pages, or null.
 * @property DocumentFile?            file              Where the document saves, which names the exports; null with
 *                                                      no document.
 * @property Moc3ExportSessionOptions moc3ExportOptions The MOC3 export dialog's session memory, sticky for the
 *                                                      application's life and never persisted, so it outlives this controller.
 */
internal class DocumentExportController(
	private val services: EditorAppServices,
	private val puppet: OpenPuppet?,
	private val file: DocumentFile?,
	private val moc3ExportOptions: Moc3ExportSessionOptions,
) {
	/** Whether there is a puppet document to export. */
	val canExport: Boolean = puppet != null

	/**
	 * Exports the open document to a picked `.cmo3` without clearing the dirty state, since only
	 * saving `.uma` marks the session saved.
	 */
	fun exportCmo3() {
		val exported = puppet ?: return
		val started =
			services.modelExports.tryStart(services.scope) {
				val suggestedName = file?.exportBaseName ?: services.untitledName()
				services.filePicker.saveFile(suggestedName, FileKind.Cmo3.extension)?.let { destination ->
					services.alertingExportFailures(destination.name) {
						writeCmo3(exported, destination, suggestedName)
					}
				}
			}

		if (!started) {
			exported.session.emitNotice("notice.document.exportBusy", NoticePlacement.StatusBar)
		}
	}

	/**
	 * Lowers the open document into a CMO3 off the UI thread and writes it atomically to [destination].
	 * CMO3-origin documents reconcile onto a working copy read from the archive, never the open graph.
	 *
	 * @param OpenPuppet   exported      The document being exported, with its session and pages.
	 * @param PlatformFile destination   The picked file.
	 * @param String       suggestedName The display name a synthesized skeleton records.
	 */
	private suspend fun writeCmo3(exported: OpenPuppet, destination: PlatformFile, suggestedName: String) {
		val puppetDocument = exported.document
		val edited = exportedModelFor(puppetDocument, exported.session)
		// Uses the document's own page set until a repack
		// composed a new one, which is exactly the gate the archive patch keys on.
		val effectiveTextures = exported.pageBinding().textures
		// Log both outcomes because an unedited export emits an empty report and skips page patching.
		UmamoLog.info(
			"export: model ${if (edited === puppetDocument.puppet) "is the unedited import" else "carries session edits"}" +
				" (atlas ${if (edited.atlas === puppetDocument.puppet.atlas) "unchanged" else "repacked"});" +
				" pages ${if (effectiveTextures === puppetDocument.textures) "are the document's own" else "are the session's (${effectiveTextures.atlases.size})"}",
		)
		val nowMillis = Clock.System.now().toEpochMilliseconds()
		val obfuscateKey = Random.nextInt()
		// The task ends before the report is raised, so neither the report nor the exported notice shows
		// behind it.
		val report =
			services.progress.track(ProgressLabels.MODEL_EXPORTING, listOf(destination.name)) {
				val rendered = withContext(Dispatchers.Default) { renderCmo3Export(puppetDocument, edited, effectiveTextures, suggestedName, nowMillis, obfuscateKey) }
				// Once the bytes exist they land: a torn-down composition must not leave half a file.
				withContext(NonCancellable) { destination.writeReplacing(rendered.bytes) }
				rendered.report
			}
		reportExport(report)
		UmamoLog.info("exported ${destination.absolutePath()}")
		exported.session.emitNotice("notice.document.exportedModel", NoticePlacement.StatusBar, listOf(destination.name))
	}

	/**
	 * Exports the open document's moc family.  Options first, destination second: the choices do not depend
	 * on where the family lands, and recording them on confirm - before the picker - keeps them sticky
	 * through a cancelled picker.
	 */
	fun exportMoc3() {
		val exported = puppet ?: return

		if (services.modelExports.isBusy) {
			exported.session.emitNotice("notice.document.exportBusy", NoticePlacement.StatusBar)

			return
		}

		val puppetDocument = exported.document
		val moc3Document = puppetDocument as? Moc3Document
		val seedModel = exportedModelFor(puppetDocument, exported.session)
		services.commandRegistry.invoke(
			"document.exportOptions",
			ExportOptionsRequest.Moc3(
				initial = moc3ExportOptions.dialogOptionsFor(puppetDocument.path, seedModel),
				physicsAvailable = moc3Document?.sidecars?.any { sidecar -> sidecar.kind == Moc3Sidecars.SidecarKind.Physics } == true,
				userDataAvailable = moc3Document?.sidecars?.any { sidecar -> sidecar.kind == Moc3Sidecars.SidecarKind.UserData } == true,
				canvasWidth = seedModel.canvasWidth,
				canvasHeight = seedModel.canvasHeight,
				onConfirm = { options ->
					moc3ExportOptions.recordConfirmed(puppetDocument.path, options)

					// Checked again: another export can have started while the options dialog was up.
					if (!services.modelExports.tryStart(services.scope) { prepareMoc3(exported, options) }) {
						exported.session.emitNotice("notice.document.exportBusy", NoticePlacement.StatusBar)
					}
				},
			),
		)
	}

	/**
	 * Picks a destination, builds the moc family off the UI thread, and writes it (prompting before
	 * overwriting existing sidecar or texture files).
	 *
	 * @param OpenPuppet        exported The document being exported, with its session and pages.
	 * @param Moc3ExportOptions options  What the rigger chose to include.
	 */
	private suspend fun prepareMoc3(exported: OpenPuppet, options: Moc3ExportOptions) {
		val puppetDocument = exported.document
		val destination = services.filePicker.saveFile(file?.exportBaseName ?: services.untitledName(), FileKind.Moc3.extension) ?: return
		// Re-read after the picker closes in case the session changed while the dialog was open.
		val edited = exportedModelFor(puppetDocument, exported.session)
		val effectiveTextures = exported.pageBinding().textures
		val bundle =
			services.alertingExportFailures(destination.name) {
				services.progress.track(ProgressLabels.MODEL_EXPORTING, listOf(destination.name)) {
					withContext(Dispatchers.Default) {
						prepareMoc3Export(
							document = puppetDocument,
							edited = edited,
							effectiveTextures = effectiveTextures,
							// FileKit appends the extension, so the picked handle's own name is authoritative.
							destinationName = destination.name,
							options = options,
						)
					}
				}
			} ?: return
		// Warn before overwriting companion files that the native save dialog did not ask about.
		val existing = existingBundleFiles(destination, bundle)

		if (existing.isEmpty()) {
			writeMoc3(exported, destination, bundle)

			return
		}

		services.commandRegistry.invoke(
			"document.confirm",
			ConfirmRequest(
				message = Res.string.confirm_export_overwrite_files,
				// List full filenames so the rigger sees every file that will be overwritten.
				arguments = listOf(existing.joinToString()),
				confirmLabel = Res.string.dialog_overwrite,
				// Re-acquire the gate because a dismissed confirm dialog has no callback to release it.
				onConfirm = {
					if (!services.modelExports.tryStart(services.scope) { writeMoc3(exported, destination, bundle) }) {
						exported.session.emitNotice("notice.document.exportBusy", NoticePlacement.StatusBar)
					}
				},
			),
		)
	}

	/**
	 * Writes a built moc family beside [destination] and reports it, naming whatever could not be written.
	 *
	 * @param OpenPuppet          exported    The document being exported, for its status notices.
	 * @param PlatformFile        destination The picked `.moc3` file.
	 * @param Moc3Sidecars.Bundle bundle      The family to write.
	 */
	private suspend fun writeMoc3(exported: OpenPuppet, destination: PlatformFile, bundle: Moc3Sidecars.Bundle) {
		services.alertingExportFailures(destination.name) {
			// Finish writing the whole bundle even if the composition is torn down mid-write.
			val unwritten =
				services.progress.track(ProgressLabels.MODEL_EXPORTING, listOf(destination.name)) {
					withContext(NonCancellable + Dispatchers.IO) { writeMoc3Bundle(destination, bundle) }
				}
			reportExport(bundle.report)

			if (unwritten.isEmpty()) {
				UmamoLog.info("exported ${bundle.files.size} file(s) as ${destination.absolutePath()}")
				exported.session.emitNotice("notice.document.exportedModel", NoticePlacement.StatusBar, listOf(destination.name))
			} else {
				// A moc without its manifest or a texture does not load, so this is never announced as exported.
				UmamoLog.error("export: wrote ${destination.absolutePath()} without ${unwritten.joinToString()}")
				services.commandRegistry.invoke("document.alert", AlertRequest(Res.string.alert_export_incomplete, listOf(destination.name, unwritten.joinToString())))
			}
		}
	}

	/**
	 * Surfaces an export's report by writing every notice to the log and showing the report in the alert the shell
	 * shows.  Both exports end this way - anything unrepresentable is stated, never dropped.
	 *
	 * @param ExportReport report The export's report.
	 */
	private fun reportExport(report: ExportReport) {
		for (notice in report.notices) {
			UmamoLog.warn("export: ${describeExportNotice(notice)}")
		}

		if (!report.isEmpty) {
			services.commandRegistry.invoke("document.exportReport", report)
		}
	}
}

/**
 * Runs one export's work and converts failures into an alert so a failed export does not crash
 * the session.  Cancellation passes through untouched.
 *
 * @param String   destinationName The file the export writes, named in the alert and the log.
 * @param Function work            The export's work.
 * @return T? The work's result, or null when it failed and was reported.
 */
internal suspend fun <T> EditorAppServices.alertingExportFailures(destinationName: String, work: suspend () -> T): T? =
	try {
		work()
	} catch (cancelled: CancellationException) {
		throw cancelled
	} catch (failure: OutOfMemoryError) {
		// The export's own allocations are unreachable once this unwinds, so the editor carries on.
		val limit = hostHeap?.let { launchHeap -> " (the heap may grow to ${describeHeapLimit(launchHeap.maxBytes)})" }.orEmpty()
		UmamoLog.error("export: ran out of memory writing $destinationName$limit", failure)
		commandRegistry.invoke("document.alert", exportOutOfMemoryAlert(destinationName, hostHeap))
		null
	} catch (failure: IOException) {
		UmamoLog.error("export: could not write $destinationName", failure)
		commandRegistry.invoke("document.alert", AlertRequest(Res.string.alert_export_failed, listOf(destinationName, failure.message ?: destinationName)))
		null
	} catch (failure: Exception) {
		UmamoLog.error("export: $destinationName failed", failure)
		commandRegistry.invoke("document.alert", AlertRequest(Res.string.alert_export_failed, listOf(destinationName, getString(Res.string.export_failed_unexpected))))
		null
	}