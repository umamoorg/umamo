package org.umamo.ui.workspace.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.action.CommandPalette
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.paletteCommands
import org.umamo.ui.document.DocumentOpenError
import org.umamo.ui.help.AboutDialog
import org.umamo.ui.help.CreditsDialog
import org.umamo.ui.kit.dialog.ConfirmDialog
import org.umamo.ui.kit.dialog.DialogChoice
import org.umamo.ui.kit.dialog.MessageDialog
import org.umamo.ui.model.repack.AtlasRepackRefusalReason
import org.umamo.ui.model.repack.AtlasRepackReport
import org.umamo.ui.resources.*
import org.umamo.ui.settings.QuickSetupDialog
import org.umamo.ui.settings.SettingsWindow
import org.umamo.ui.workspace.HoveredSurfaceTracker
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.export.ExportOptionsDialog
import org.umamo.ui.workspace.export.exportReportMessage

/**
 * Renders the shell's modal overlays in stacking order as siblings of the content column so their
 * scrims cover the entire window.
 *
 * Call order matches stacking order, the reverse of the modal key ladder.  Each alert is keyed on
 * its arrival instance so the next queued alert gets a fresh dialog.
 *
 * @param ShellOverlayState     overlays        The modal chrome flags and alert queues.
 * @param CommandRegistry       commandRegistry The registry the palette lists and dispatches into.
 * @param HoveredSurfaceTracker hoveredSurfaces The tracker supplying the space the palette opened over.
 */
@Composable
internal fun ShellModalOverlays(
	overlays: ShellOverlayState,
	commandRegistry: CommandRegistry,
	hoveredSurfaces: HoveredSurfaceTracker,
) {
	if (overlays.paletteVisible) {
		// Capture once per open so the listed commands match the surface the scrim freezes underneath.
		val paletteSurfaceKind = remember { hoveredSurfaces.observedKind }
		// Avoid re-querying every availability while other modals arrive or leave.
		val paletteList =
			remember(commandRegistry.revision, paletteSurfaceKind) {
				paletteCommands(commandRegistry.all(), paletteSurfaceKind)
			}
		CommandPalette(
			commands = paletteList,
			onDismiss = { overlays.paletteVisible = false },
			onInvoke = { command ->
				overlays.paletteVisible = false
				commandRegistry.invoke(command.id)
			},
		)
	}

	// The Help dialogs, below preferences as Escape closes them after it.
	if (overlays.creditsVisible) {
		CreditsDialog(onDismiss = { overlays.creditsVisible = false })
	}

	if (overlays.aboutVisible) {
		AboutDialog(onDismiss = { overlays.aboutVisible = false })
	}

	// The preferences overlay; auto-saves every change, so closing it is the only action it needs.
	if (overlays.settingsVisible) {
		SettingsWindow(onDismiss = { overlays.settingsVisible = false })
	}

	// Quick Setup, open on a first run.  Above preferences and the Help dialogs, and below the alerts,
	// so a message a first launch raises (a read-only document from the command line) still shows
	// over it.
	if (overlays.quickSetupVisible) {
		QuickSetupDialog(onDismiss = { overlays.quickSetupVisible = false })
	}

	// Export options dialog (its number field owns focus); modal alerts paint above it.
	overlays.pendingExportOptions?.let { request ->
		ExportOptionsDialog(
			request = request,
			onDismiss = { overlays.pendingExportOptions = null },
		)
	}
	// Repack refusal report listing tiles that prevented the repack from running at all.
	overlays.repackReport?.let { report ->
		key(report) {
			MessageDialog(
				message = repackReportMessage(report),
				onDismiss = { overlays.dismissRepackReport(report) },
			)
		}
	}
	// Advisory export report shown after the file has already been written.
	overlays.exportReport?.let { report ->
		key(report) {
			MessageDialog(
				message = exportReportMessage(report),
				onDismiss = { overlays.dismissExportReport(report) },
			)
		}
	}
	// A message the app layer raised (document.alert), in the same modal family.
	overlays.pendingAlert?.let { alert ->
		key(alert) {
			MessageDialog(
				message = stringResource(alert.message, *alert.arguments.toTypedArray()),
				onDismiss = { overlays.dismissAlert(alert) },
				alternative =
					alert.alternative?.let { alternative ->
						DialogChoice(stringResource(alternative.label)) { overlays.chooseAlertAlternative(alert) }
					},
			)
		}
	}
	// The file-open failure alert, the highest of the modal alerts below the confirm dialog.
	overlays.openFailure?.let { failure ->
		key(failure) {
			MessageDialog(
				message = stringResource(openFailureMessage(failure.error), failure.displayName),
				onDismiss = { overlays.dismissOpenFailure(failure) },
			)
		}
	}
	// Confirm dialog paints last so it floats above all other overlays and alerts.
	overlays.pendingConfirm?.let { request ->
		key(request) {
			ConfirmDialog(
				// Format only when arguments exist so literal '%' characters stay intact.
				message =
					if (request.arguments.isEmpty()) {
						stringResource(request.message)
					} else {
						stringResource(request.message, *request.arguments.toTypedArray())
					},
				onConfirm = { overlays.confirmPending(request) },
				onCancel = { overlays.cancelPending(request) },
				confirmLabel = stringResource(request.confirmLabel),
				cancelLabel = stringResource(request.cancelLabel),
				alternative =
					request.alternative?.let { alternative ->
						DialogChoice(stringResource(alternative.label)) { overlays.choosePendingAlternative(request) }
					},
			)
		}
	}
}

/**
 * Builds the repack refusal alert's text from the localized header followed by one line per refused tile.
 *
 * The tile names are document data, shown verbatim; only the reasons are localized.
 *
 * @param AtlasRepackReport report The refusal report.
 * @return String The multiline alert text.
 */
@Composable
private fun repackReportMessage(report: AtlasRepackReport): String {
	val lines = ArrayList<String>(report.refusals.size + 1)
	lines.add(stringResource(Res.string.repack_report_message))

	for (refusal in report.refusals) {
		val reasonText =
			stringResource(
				when (refusal.reason) {
					AtlasRepackRefusalReason.LargerThanPage -> Res.string.repack_report_larger_than_page
					AtlasRepackRefusalReason.NoOpaquePixels -> Res.string.repack_report_no_opaque_pixels
					AtlasRepackRefusalReason.BelowMinimumCoverage -> Res.string.repack_report_below_minimum_coverage
					AtlasRepackRefusalReason.Undecodable -> Res.string.repack_report_undecodable
					AtlasRepackRefusalReason.DegeneratePlacement -> Res.string.repack_report_degenerate_placement
					AtlasRepackRefusalReason.PinnedOffPage -> Res.string.repack_report_pinned_off_page
				},
			)
		lines.add("• ${refusal.tileName} - $reasonText")
	}

	return lines.joinToString(separator = "\n")
}

/**
 * Resolves a document-open failure to its localized alert message resource.  Every message takes the
 * file's display name as its one format argument.
 *
 * @param DocumentOpenError error The failure reason reported by the document loader.
 * @return StringResource The message resource for the file-open alert dialog.
 */
private fun openFailureMessage(error: DocumentOpenError): StringResource =
	when (error) {
		DocumentOpenError.ReadFailed -> Res.string.open_failed_read
		DocumentOpenError.Unrecognized -> Res.string.open_failed_unrecognized
		DocumentOpenError.NotOpenable -> Res.string.open_failed_not_openable
		DocumentOpenError.ParseFailed -> Res.string.open_failed_parse
		DocumentOpenError.MissingManifest -> Res.string.open_failed_missing_manifest
		DocumentOpenError.MissingTexture -> Res.string.open_failed_missing_texture
		DocumentOpenError.NoArtLayers -> Res.string.open_failed_no_art_layers
		DocumentOpenError.NewerFormat -> Res.string.open_failed_newer_format
	}