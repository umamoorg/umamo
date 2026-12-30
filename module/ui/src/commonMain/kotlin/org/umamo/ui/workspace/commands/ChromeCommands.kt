package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.help.ProjectInfo
import org.umamo.ui.resources.*
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.area.AreaDragController
import org.umamo.ui.workspace.area.SplitterDragCancelController
import org.umamo.ui.workspace.layout.WorkspaceLayoutController
import org.umamo.ui.workspace.rowdrag.RowDragCancelController

/**
 * Shell-chrome commands: overlay toggles, project links, drag cancels, and workspace tab navigation.
 *
 * @param ShellOverlayState            overlays           The overlay flags the toggles flip.
 * @param AreaDragController           dragController     The area corner drag state area.dragCancel aborts.
 * @param SplitterDragCancelController splitterDragCancel The divider-drag seam area.dragCancel also aborts,
 *                                                        reaching SplitContainer's local drag session.
 * @param RowDragCancelController      rowDragCancel      The row-drag seam row.dragCancel invokes.
 * @param WorkspaceLayoutController    workspaces         The layout state workspace.prev/next shift.
 * @param Function                     openLink           Opens a project URL through the platform's handler.
 * @return List<Command> The commands to register.
 */
internal fun chromeCommands(
	overlays: ShellOverlayState,
	dragController: AreaDragController,
	splitterDragCancel: SplitterDragCancelController,
	rowDragCancel: RowDragCancelController,
	workspaces: WorkspaceLayoutController,
	openLink: (url: String) -> Unit,
): List<Command> =
	commandTable(
		CommandTable.Chrome,
		Command(
			"palette.toggle",
			title = Res.string.cmd_command_palette,
			availability = CommandAvailability { !overlays.paletteVisible },
			keymapCategory = KeymapCategory.Edit,
		) { overlays.paletteVisible = !overlays.paletteVisible },
		// Cancels whichever kind of area drag is in flight.
		Command(
			"area.dragCancel",
			title = null,
		) {
			dragController.cancelDrag()
			splitterDragCancel.cancel?.invoke()
		},
		// Panel row-drag cancel, dispatched from the shell's Escape precedence.
		Command(
			"row.dragCancel",
			title = null,
		) { rowDragCancel.cancel?.invoke() },
		// Preferences dialog; wired through the Edit menu, Ctrl/Cmd+,, and the palette.
		Command(
			"edit.preferences",
			title = Res.string.cmd_preferences,
			group = CommandSection.EditSettings,
			groupLabel = Res.string.menu_preferences,
			keymapCategory = KeymapCategory.Edit,
		) {
			overlays.settingsVisible = !overlays.settingsVisible
		},
		// Help dialogs, reachable from the Help menu and the palette.
		Command(
			"help.credits",
			title = Res.string.menu_credits,
			group = CommandSection.HelpAbout,
		) {
			overlays.creditsVisible = !overlays.creditsVisible
		},
		Command(
			"help.about",
			title = Res.string.menu_about,
			group = CommandSection.HelpAbout,
		) {
			overlays.aboutVisible = !overlays.aboutVisible
		},
		// Reopens Quick Setup (which otherwise runs automatically on first launch).
		Command(
			"help.quickSetup",
			title = Res.string.menu_quick_setup,
			group = CommandSection.HelpSetup,
		) {
			overlays.quickSetupVisible = !overlays.quickSetupVisible
		},
		// Project links, using the same URLs shown in the About dialog.
		Command(
			"help.sourceCode",
			title = Res.string.menu_source_code,
			group = CommandSection.HelpLinks,
		) {
			openLink(ProjectInfo.SOURCE_CODE_URL)
		},
		Command(
			"help.webSite",
			title = Res.string.menu_web_site,
			group = CommandSection.HelpLinks,
		) {
			openLink(ProjectInfo.WEB_SITE_URL)
		},
		Command(
			"help.documentation",
			title = Res.string.menu_documentation,
			group = CommandSection.HelpLinks,
		) {
			openLink(ProjectInfo.DOCUMENTATION_URL)
		},
		// Workspace tab navigation for the Workspace menu, tab menus, and palette.
		Command(
			"workspace.prev",
			title = Res.string.cmd_workspace_prev,
			group = CommandSection.WorkspaceSwitch,
			keymapCategory = KeymapCategory.Workspace,
		) {
			workspaces.switchBy(-1)
		},
		Command(
			"workspace.next",
			title = Res.string.cmd_workspace_next,
			group = CommandSection.WorkspaceSwitch,
			keymapCategory = KeymapCategory.Workspace,
		) {
			workspaces.switchBy(1)
		},
	)