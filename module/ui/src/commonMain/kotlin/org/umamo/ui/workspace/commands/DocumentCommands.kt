package org.umamo.ui.workspace.commands

import org.umamo.interop.ExportReport
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandTable
import org.umamo.ui.document.DocumentOpenFailure
import org.umamo.ui.model.repack.AtlasRepackReport
import org.umamo.ui.resources.*
import org.umamo.ui.workspace.AlertRequest
import org.umamo.ui.workspace.ConfirmRequest
import org.umamo.ui.workspace.DialogAlternative
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.export.ExportOptionsRequest

/**
 * Actions available when prompting about unsaved edits before replacing a document or quitting.
 *
 * @property Function  discard Proceeds without saving.
 * @property Function? save    Saves and then proceeds on success, or null when the document is read-only.
 */
class DirtyDocumentPrompt(
	val discard: () -> Unit,
	val save: (() -> Unit)?,
)

/**
 * The confirm a dirty document's prompt raises: Save (the default) / Don't Save / Cancel when a save is
 * possible, else the plain discard-or-cancel pair, worded for a replace or for quitting.
 *
 * @param DirtyDocumentPrompt prompt   The actions.
 * @param Boolean             quitting True for the quit guard's wording, false for a document replace.
 * @return ConfirmRequest The request.
 */
private fun dirtyDocumentRequest(prompt: DirtyDocumentPrompt, quitting: Boolean): ConfirmRequest {
	val save = prompt.save

	return if (save != null) {
		ConfirmRequest(
			message = if (quitting) Res.string.confirm_save_before_quit else Res.string.confirm_save_before_replace,
			confirmLabel = Res.string.dialog_save,
			alternative = DialogAlternative(Res.string.dialog_dont_save) { prompt.discard() },
			onConfirm = save,
		)
	} else {
		ConfirmRequest(
			message = if (quitting) Res.string.confirm_quit_unsaved else Res.string.confirm_discard_unsaved,
			confirmLabel = if (quitting) Res.string.dialog_quit_without_saving else Res.string.dialog_discard,
			onConfirm = prompt.discard,
		)
	}
}

/**
 * Argument-only document-report commands dispatched by the app layer into the shell's modal chrome.
 *
 * @param ShellOverlayState overlays The overlay state the confirms and the alerts go through.
 * @return List<Command> The commands to register.
 */
internal fun documentCommands(overlays: ShellOverlayState): List<Command> =
	commandTable(
		CommandTable.Document,
		Command(
			"document.openFailed",
			title = null,
		) { argument ->
			(argument as? DocumentOpenFailure)?.let { failure -> overlays.openFailure = failure }
		},
		// Prompt before replacing a dirty document; Save is the default when writable.
		Command(
			"document.confirmReplace",
			title = null,
		) { argument ->
			(argument as? DirtyDocumentPrompt)?.let { prompt -> overlays.pendingConfirm = dirtyDocumentRequest(prompt, quitting = false) }
		},
		// Prompt before quitting with unsaved changes, skipping duplicates if a quit prompt is already queued.
		Command(
			"document.confirmExit",
			title = null,
		) { argument ->
			(argument as? DirtyDocumentPrompt)?.let { prompt ->
				if (!overlays.confirmQueued { queued -> queued.message == Res.string.confirm_save_before_quit || queued.message == Res.string.confirm_quit_unsaved }) {
					overlays.pendingConfirm = dirtyDocumentRequest(prompt, quitting = true)
				}
			}
		},
		// A CMO3 or MOC3 export finished with advisory notices; the shell shows them in a modal alert.
		Command(
			"document.exportReport",
			title = null,
		) { argument ->
			(argument as? ExportReport)?.let { report -> overlays.exportReport = report }
		},
		// Modal report of tiles that prevented an atlas repack.
		Command(
			"document.repackReport",
			title = null,
		) { argument ->
			(argument as? AtlasRepackReport)?.let { report -> overlays.repackReport = report }
		},
		// Export options dialog; the request's continuation runs the export with confirmed options.
		Command(
			"document.exportOptions",
			title = null,
		) { argument ->
			(argument as? ExportOptionsRequest)?.let { request -> overlays.pendingExportOptions = request }
		},
		// Caller-built confirmation dialog (for example, export overwrite) routed into the confirm queue.
		Command(
			"document.confirm",
			title = null,
		) { argument ->
			(argument as? ConfirmRequest)?.let { request -> overlays.pendingConfirm = request }
		},
		// A ready-built message from the app layer with nothing to decide - a read-only open, a failed save.
		Command(
			"document.alert",
			title = null,
		) { argument ->
			(argument as? AlertRequest)?.let { request -> overlays.pendingAlert = request }
		},
	)