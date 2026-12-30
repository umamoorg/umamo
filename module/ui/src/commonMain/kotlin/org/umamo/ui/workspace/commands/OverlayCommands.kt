package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.workspace.AreaOverlayHub
import org.umamo.ui.workspace.SpaceScope

/**
 * Registers the Show Overlays master command and one toggle command per [OverlayToggle] entry, acting on
 * the hovered work surface's overlay state.
 *
 * @param AreaOverlayHub areaOverlays    The work surfaces' per-area overlay state registry.
 * @param CommandRouting routing         Resolves which area the pointer means at dispatch time.
 * @param Boolean        viewportPresent Whether a viewport / render service exists (gates availability).
 * @return List<Command> The commands to register.
 */
internal fun overlayCommands(areaOverlays: AreaOverlayHub, routing: CommandRouting, viewportPresent: Boolean): List<Command> {
	val hasViewport = CommandAvailability { viewportPresent }

	/**
	 * The overlay state of the area the pointer last touched, or null when none is registered under it -
	 * then the command is a no-op.
	 *
	 * @return ViewportOverlayState? The hovered area's overlay state, or null.
	 */
	fun hoveredOverlays(): ViewportOverlayState? = routing.hovered()?.areaId?.let { areaId -> areaOverlays.forArea(areaId) }

	val toggles =
		OverlayToggle.entries.map { toggle ->
			Command(
				"view.overlay.${toggle.key}",
				title = toggle.commandTitle,
				availability = hasViewport,
				spaces = if (OverlaySurface.UvEditor in toggle.surfaces) SpaceScope.WorkSurfaces else SpaceScope.Viewport2D,
			) {
				hoveredOverlays()?.flip(toggle)
			}
		}

	return commandTable(
		CommandTable.Overlay,
		// Master toggle preserves individual toggle states for when overlays are turned back on.
		Command(
			"view.overlay.all",
			title = Res.string.cmd_view_overlay_all,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredOverlays()?.let { state -> state.showOverlays = !state.showOverlays }
		},
		*toggles.toTypedArray(),
	)
}