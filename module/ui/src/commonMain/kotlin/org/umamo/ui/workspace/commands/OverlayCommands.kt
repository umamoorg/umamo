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
 * The overlay visibility commands: the Show Overlays master, then one per toggle of the overlay catalog
 * ([OverlayToggle]).  Each flips the overlay on the work surface the pointer last touched, and does nothing with no work
 * surface there or on one that does not offer the overlay.  Without a viewport (no document open, or a platform with no
 * renderer) they hide from the palette instead of registering as no-ops.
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
		// The Show Overlays master: every overlay of the area at once, each toggle kept as set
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