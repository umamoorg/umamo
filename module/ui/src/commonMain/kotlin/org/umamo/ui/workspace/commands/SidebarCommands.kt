package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.workspace.SpaceScope
import org.umamo.ui.workspace.sidebar.AreaSidebarHub
import org.umamo.ui.workspace.sidebar.SidebarState

/**
 * Commands stepping the hovered work surface's sidebar to the next or previous tab, wrapping at either end.
 *
 * @param AreaSidebarHub areaSidebars The work surfaces' per-area sidebar state registry.
 * @param CommandRouting routing      Resolves which area the pointer means at dispatch time.
 * @return List<Command> The commands to register.
 */
internal fun sidebarCommands(areaSidebars: AreaSidebarHub, routing: CommandRouting): List<Command> {
	/**
	 * The sidebar state of the area the pointer last touched, or null when none is registered under it.
	 *
	 * @return SidebarState? The hovered area's sidebar state, or null.
	 */
	fun hoveredSidebar(): SidebarState? = routing.hovered()?.areaId?.let { areaId -> areaSidebars.forArea(areaId) }

	return commandTable(
		CommandTable.Sidebar,
		Command(
			"view.sidebar.nextTab",
			title = Res.string.cmd_view_sidebar_next_tab,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredSidebar()?.selectAdjacentTab(1)
		},
		Command(
			"view.sidebar.previousTab",
			title = Res.string.cmd_view_sidebar_previous_tab,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredSidebar()?.selectAdjacentTab(-1)
		},
	)
}