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
 * The overlay visibility commands, one per catalog toggle under the Show Overlays master, dispatching to the work
 * surface the pointer last touched: each 2D viewport and UV editor registers its area's overlay state into the shared
 * hub, and every command flips the hovered area's toggle through it (Blender's hovered-area routing, the same rule as
 * the view commands) - one lookup, no per-space branch, and a no-op when the pointer is over no work surface, or over
 * one that does not offer the overlay.  They apply whenever a viewport is present (a document open on a platform with a
 * renderer); without one they hide from the palette instead of registering as no-ops.
 *
 * The popover rows write the same state directly; these are the palette's and the keymap's path onto it.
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
		// The Show Overlays master (Blender's Shift+Alt+Z): every overlay of the area at once, each toggle kept as set
		// for when it comes back.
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