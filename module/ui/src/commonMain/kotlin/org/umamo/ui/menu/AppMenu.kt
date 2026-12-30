package org.umamo.ui.menu

import org.umamo.ui.action.CommandFamily

/**
 * The application menu bar, left to right: one command family per menu.  Each menu's rows, labels,
 * accelerators, and enabled states come directly from the command registry.  Desktop and tablet share this
 * list.
 */
val APP_MENU_BAR: List<CommandFamily> =
	listOf(
		CommandFamily.File,
		CommandFamily.Edit,
		CommandFamily.Select,
		CommandFamily.Workspace,
		CommandFamily.Help,
	)