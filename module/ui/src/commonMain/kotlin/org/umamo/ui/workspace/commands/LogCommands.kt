package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons

/**
 * Diagnostic-log export command, available whenever the shell is running.
 *
 * @param Function onExportLog Writes the retained log buffer to a picked file.
 * @return List<Command> The commands to register.
 */
internal fun logCommands(onExportLog: () -> Unit): List<Command> =
	commandTable(
		CommandTable.Log,
		Command(
			"logs.export",
			title = Res.string.logs_export,
			icon = LocalUmamoIcons.floppy,
		) { onExportLog() },
	)

/**
 * Opens the session log folder in the platform file manager; registered only on hosts that support it.
 *
 * @param Function onOpenLogFolder Opens the folder.
 * @return List<Command> The commands to register.
 */
internal fun logFolderCommands(onOpenLogFolder: () -> Unit): List<Command> =
	commandTable(
		CommandTable.Log,
		Command(
			"help.openLogFolder",
			title = Res.string.menu_open_log_folder,
			group = CommandSection.HelpLogs,
		) { onOpenLogFolder() },
	)