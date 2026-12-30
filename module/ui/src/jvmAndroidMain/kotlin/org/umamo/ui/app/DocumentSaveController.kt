package org.umamo.ui.app

import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import org.umamo.edit.NoticePlacement
import org.umamo.format.FileKind
import org.umamo.format.raster.RasterImage
import org.umamo.format.uma.UmaModel
import org.umamo.render.FrameBackdrop
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.storage.platformFileFromSavedPath
import org.umamo.ui.document.Cmo3Document
import org.umamo.ui.document.Moc3Document
import org.umamo.ui.document.PuppetDocument
import org.umamo.ui.document.UMA_THUMBNAIL_SIZE
import org.umamo.ui.document.UmaWriteOutcome
import org.umamo.ui.document.addRecentFile
import org.umamo.ui.document.fileDisplayName
import org.umamo.ui.document.umamoWriterInfo
import org.umamo.ui.document.writeUmaDocument
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.alert_save_failed
import org.umamo.ui.viewport.AreaOverlays
import org.umamo.ui.viewport.fitSquare
import org.umamo.ui.workspace.AlertRequest
import org.umamo.ui.workspace.commands.DirtyDocumentPrompt
import org.umamo.ui.workspace.editorstate.EDITOR_STATE_AREAS
import org.umamo.ui.workspace.editorstate.EDITOR_STATE_SESSION
import org.umamo.ui.workspace.editorstate.sessionStateJson
import kotlin.time.Duration.Companion.milliseconds

/**
 * Maximum time a save waits for the viewport renderer to capture its thumbnail before compositing one on the CPU.
 */
private const val THUMBNAIL_RENDER_TIMEOUT_MILLIS = 5_000L

/**
 * Handles Save, Save As, and dirty-document guards before replacing the document or quitting.
 *
 * Lives for the application lifetime and reads the active document via [EditorAppServices.current] on each call
 * so registered file commands and the exit guard always act on the currently open document.
 *
 * @property EditorAppServices services Shared app services.
 */
internal class DocumentSaveController(
	private val services: EditorAppServices,
) {
	/**
	 * Whether Save can write right now (a writable puppet document is open).
	 *
	 * @return Boolean True when saving is permitted.
	 */
	fun canSaveNow(): Boolean {
		val context = services.current()

		return context.document is PuppetDocument && context.file?.canSave == true
	}

	/**
	 * Saves the open document, prompting for a path on Save As or when the document has no `.uma` path yet.
	 *
	 * Snapshots the context, model, atlas pages, and editor state on the calling thread, then writes off-thread.
	 * Marks the session saved against that snapshot so concurrent edits keep the document dirty.
	 *
	 * @param Boolean  saveAs  True to prompt for a destination even when the document already has a path.
	 * @param Function onSaved Invoked after the file is written; skipped on cancel or failure.
	 */
	fun save(saveAs: Boolean, onSaved: () -> Unit = {}) {
		val context = services.current()
		val puppet = context.puppet ?: return
		val file = context.file ?: return
		val activeSession = puppet.session

		if (!file.canSave) {
			return
		}

		if (file.saving) {
			activeSession.emitNotice("notice.document.saveBusy", NoticePlacement.StatusBar)

			return
		}

		// Track the in-flight save so quit and replace wait for it in afterPendingWrites.
		file.saveJob =
			services.scope.async {
				val knownPath = file.umaPath
				val destination =
					if (!saveAs && knownPath != null) {
						platformFileFromSavedPath(knownPath)
					} else {
						// The native save dialog owns the overwrite prompt for single-file .uma saves.
						services.filePicker.saveFile(file.suggestedBaseName ?: services.untitledName(), FileKind.Uma.extension) ?: return@async false
					}
				val snapshot = activeSession.model.value
				val binding = puppet.pageBinding()
				// Editor state rides the save without marking the document dirty (UMA §7).
				val editorState =
					buildJsonObject {
						put(EDITOR_STATE_AREAS, context.areaViewStates.gather(context.viewport.service?.cameras().orEmpty()))
						put(EDITOR_STATE_SESSION, sessionStateJson(activeSession.viewState(), activeSession.pose.value, snapshot))
					}
				val base = file.base ?: UmaModel.create(umamoWriterInfo())
				file.saving = true
				activeSession.emitNotice("notice.document.saving", NoticePlacement.StatusBar)
				val outcome =
					try {
						writeUmaDocument(puppet.document, base, snapshot, binding, editorState, destination, renderedThumbnail(context.viewport))
					} finally {
						file.saving = false
					}

				when (outcome) {
					is UmaWriteOutcome.Written -> {
						activeSession.markSaved(snapshot)
						val path = destination.absolutePath()
						file.umaPath = path
						file.base = outcome.uma
						services.settings.addRecentFile(path)
						UmamoLog.info("saved $path")
						activeSession.emitNotice("notice.document.saved", NoticePlacement.StatusBar, listOf(fileDisplayName(path)))

						// Show the origin-format loss notice once per document, after the saved notice.
						if (!file.lossNoticeShown) {
							file.lossNoticeShown = true

							// Log the full list because the status bar notice is brief.
							when (puppet.document) {
								is Cmo3Document -> {
									UmamoLog.info("saved $path from a CMO3: its physics, guides, keyform notes, random pose, model state sets, user data, and other editor settings are not in the .uma; CMO3 exports from this session still keep them, one exported after reopening the .uma will not")
									activeSession.emitNotice("notice.document.cmo3Loss", NoticePlacement.StatusBar)
								}

								is Moc3Document -> {
									UmamoLog.info("saved $path from a MOC3: physics, motions, expressions, user data, and pose are not in the .uma")
									activeSession.emitNotice("notice.document.moc3Loss", NoticePlacement.StatusBar)
								}

								else -> {}
							}
						}

						onSaved()
						true
					}

					is UmaWriteOutcome.Failed -> {
						services.commandRegistry.invoke("document.alert", AlertRequest(Res.string.alert_save_failed, listOf(destination.name, outcome.reason)))
						false
					}
				}
			}
	}

	/**
	 * Renders the saved `.uma` thumbnail with the viewport renderer (UMA §5.6), fitted into a square over transparency.
	 *
	 * @param DocumentViewportSlot viewport Viewport slot holding the live render service.
	 * @return RasterImage? Rendered thumbnail, or null if unavailable or timed out.
	 */
	private suspend fun renderedThumbnail(viewport: DocumentViewportSlot): RasterImage? {
		val service = viewport.service ?: return null
		val bounds = service.visibleContentBounds() ?: return null
		val thumbnail =
			withTimeoutOrNull(THUMBNAIL_RENDER_TIMEOUT_MILLIS.milliseconds) {
				service.renderImage(fitSquare(bounds, UMA_THUMBNAIL_SIZE), FrameBackdrop.Transparent, AreaOverlays.Default)
			}

		if (thumbnail == null) {
			UmamoLog.warn("save: the renderer did not draw the thumbnail; compositing it instead")
		}

		return thumbnail
	}

	/**
	 * Runs [action] once no save or model export is in flight.
	 *
	 * @param Function action Callback invoked when writes are idle.
	 */
	private fun afterPendingWrites(action: () -> Unit) {
		services.afterRunningExport {
			val context = services.current()
			val file = context.file

			if (file == null) {
				action()

				return@afterRunningExport
			}

			file.afterPendingSave(
				services.scope,
				onWaiting = { context.session?.emitNotice("notice.document.waitingForSave", NoticePlacement.StatusBar) },
				action = action,
			)
		}
	}

	/**
	 * Builds the choices for a dirty-document confirmation prompt.
	 *
	 * @param Function onDiscard Action to run after discarding the unsaved edits.
	 * @param Function onSaved   Action to run after completing a save.
	 * @return DirtyDocumentPrompt Prompt actions with save omitted when saving is unavailable.
	 */
	private fun dirtyDocumentPrompt(onDiscard: () -> Unit, onSaved: () -> Unit): DirtyDocumentPrompt =
		DirtyDocumentPrompt(
			discard = onDiscard,
			save = if (canSaveNow()) ({ save(saveAs = false, onSaved = onSaved) }) else null,
		)

	/**
	 * Runs [proceed] to replace the open document, confirming first if there are unsaved edits.
	 *
	 * @param Function proceed Action that replaces the document.
	 */
	fun confirmIfDirty(proceed: () -> Unit) {
		afterPendingWrites {
			if (services.current().session?.dirty?.value == true) {
				services.commandRegistry.invoke("document.confirmReplace", dirtyDocumentPrompt(onDiscard = proceed, onSaved = proceed))
			} else {
				proceed()
			}
		}
	}

	/**
	 * Runs [exit], confirming first if the document has unsaved edits and waiting for pending writes.
	 *
	 * @param Function exit Closes the application.
	 */
	fun confirmExit(exit: () -> Unit) {
		afterPendingWrites {
			if (services.current().session?.dirty?.value == true) {
				UmamoLog.info("quit: unsaved edits, asking")
				services.commandRegistry.invoke(
					"document.confirmExit",
					dirtyDocumentPrompt(
						onDiscard = { exitWhenIdle(exit, discarded = services.current().session?.model?.value) },
						onSaved = { exitWhenIdle(exit) },
					),
				)
			} else {
				UmamoLog.info("quit: nothing unsaved")
				exitWhenIdle(exit)
			}
		}
	}

	/**
	 * Runs [exit] once nothing is being written for other editors or as an export.  The document stays editable during
	 * that wait, so what was edited or is being saved by the end of it goes through [confirmExit] again.
	 *
	 * @param Function     exit      Closes the application.
	 * @param PuppetModel? discarded The unsaved model the user chose not to save, or null for none.
	 */
	private fun exitWhenIdle(exit: () -> Unit, discarded: PuppetModel? = null) {
		services.exitAfterWrites {
			val context = services.current()
			val session = context.session
			val losesEdits = session != null && session.dirty.value && session.model.value !== discarded

			if (losesEdits || context.file?.saving == true) {
				confirmExit(exit)
			} else {
				exit()
			}
		}
	}
}