package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.viewport.CameraController
import org.umamo.ui.workspace.AreaCameraHub
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceScope

/**
 * Viewport navigation commands, routed to the hovered area's camera controller via [cameras].
 *
 * @param AreaCameraHub  cameras         The camera-bearing areas' per-area controller registry.
 * @param CommandRouting routing         Resolves which area the pointer means at dispatch time.
 * @param Boolean        viewportPresent Whether a viewport / render service exists (gates availability).
 * @return List<Command> The commands to register.
 */
internal fun viewCommands(cameras: AreaCameraHub, routing: CommandRouting, viewportPresent: Boolean): List<Command> {
	val hasViewport = CommandAvailability { viewportPresent }

	/**
	 * Returns the hovered area's camera controller, or null when that area registers none.
	 *
	 * @return CameraController? The hovered area's camera controller, or null.
	 * @note Kind-agnostic so new camera-bearing spaces only need to register a controller and join
	 *       SpaceScope.WorkSurfaces.
	 */
	fun hoveredCamera(): CameraController? = routing.hovered()?.areaId?.let { areaId -> cameras.forArea(areaId) }

	return commandTable(
		CommandTable.View,
		Command(
			"view.fit",
			title = Res.string.cmd_view_fit,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.fit()
		},
		Command(
			"view.zoomActualSize",
			title = Res.string.cmd_view_actual_size,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.actualSize()
		},
		Command(
			"view.zoomIn",
			title = Res.string.cmd_view_zoom_in,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.zoomIn(coarse = false)
		},
		Command(
			"view.zoomOut",
			title = Res.string.cmd_view_zoom_out,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.zoomOut(coarse = false)
		},
		// Coarse zoom steps; titled so they also appear in the palette.
		Command(
			"view.zoomInCoarse",
			title = Res.string.cmd_view_zoom_in_coarse,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.zoomIn(coarse = true)
		},
		Command(
			"view.zoomOutCoarse",
			title = Res.string.cmd_view_zoom_out_coarse,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.zoomOut(coarse = true)
		},
		// Arms a box-drag gesture to frame the hovered surface.
		Command(
			"view.zoomRegion",
			title = Res.string.cmd_view_zoom_region,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.armZoomRegion()
		},
		// Fits the camera to the selection bounds in the hovered viewport or UV editor.
		Command(
			"view.frameSelected",
			title = Res.string.cmd_view_frame_selected,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredCamera()?.frameSelected()
		},
	)
}

/**
 * Context-aware Frame All command that dispatches to `keyform.frameAll` or `view.fit`.
 *
 * Kept ungated so `keyform.frameAll` still works when no render service is available.
 *
 * @param CommandRegistry commandRegistry The registry the resolved command is invoked through.
 * @param CommandRouting  routing         Resolves which editor the pointer means at dispatch time.
 * @return List<Command> The commands to register.
 */
internal fun frameCommands(commandRegistry: CommandRegistry, routing: CommandRouting): List<Command> =
	commandTable(
		CommandTable.View,
		Command(
			"frame.all",
			title = Res.string.cmd_frame_all,
			spaces = SpaceScope.WorkSurfacesAndSheet,
		) {
			val target = if (routing.isHovering(SpaceKind.KeyformSheet)) "keyform.frameAll" else "view.fit"
			commandRegistry.invoke(target)
		},
	)