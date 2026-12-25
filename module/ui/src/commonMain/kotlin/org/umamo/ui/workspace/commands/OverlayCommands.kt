package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.workspace.AreaOverlayHub
import org.umamo.ui.workspace.SpaceScope

/**
 * The overlay visibility commands, dispatching to the work surface the pointer last touched: each 2D
 * viewport and UV editor registers its area's overlay state into the shared hub, and every command flips
 * the hovered area's flag through it (Blender's hovered-area routing, the same rule as the view commands) -
 * one lookup, no per-space branch, and a no-op when the pointer is over no work surface.  They apply
 * whenever a viewport is present (a document open on a platform with a renderer); without one they hide
 * from the palette instead of registering as no-ops.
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

	/**
	 * The overlay state of the area the pointer last touched when that area is a 2D viewport, or null
	 * otherwise - the resolver for the overlays only a 2D viewport has, so a UV editor's state is never
	 * written a flag its surface has no row for (which would make a save write the block as edited).
	 *
	 * @return ViewportOverlayState? The hovered 2D viewport's overlay state, or null.
	 */
	fun hovered2DOverlays(): ViewportOverlayState? = hoveredOverlays()?.takeIf { state -> state.surface == OverlaySurface.Viewport2D }

	return commandTable(
		CommandTable.Overlay,
		// The Show Overlays master (Blender's Shift+Alt+Z): every overlay of the area at once, each row's own
		// flag kept for when it comes back.
		Command(
			"view.overlay.all",
			title = Res.string.cmd_view_overlay_all,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredOverlays()?.let { state -> state.showOverlays = !state.showOverlays }
		},
		Command(
			"view.overlay.grid",
			title = Res.string.cmd_view_overlay_grid,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredOverlays()?.let { state -> state.showGrid = !state.showGrid }
		},
		// The world axes are the 2D viewport's alone - a UV editor's surface has none and its catalog offers no
		// row for them - so the command is scoped to it and flips only a hovered 2D viewport's flag.
		Command(
			"view.overlay.axes",
			title = Res.string.cmd_view_overlay_axes,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.showAxes = !state.showAxes }
		},
		Command(
			"view.overlay.cursor",
			title = Res.string.cmd_view_overlay_cursor,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredOverlays()?.let { state -> state.showCursor = !state.showCursor }
		},
		Command(
			"view.overlay.info",
			title = Res.string.cmd_view_overlay_info,
			availability = hasViewport,
			spaces = SpaceScope.WorkSurfaces,
		) {
			hoveredOverlays()?.let { state -> state.showInfo = !state.showInfo }
		},
		// The selection tint is the 2D viewport's alone, like the axes: a UV editor's surface draws no art to
		// tint and offers no row for it, so this flips only a hovered 2D viewport's flag.
		Command(
			"view.overlay.selectionTint",
			title = Res.string.cmd_view_overlay_selection_tint,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.showSelectionTint = !state.showSelectionTint }
		},
		// The warp lattices and the bones are the 2D viewport's alone, like the selection tint: a UV editor shows no
		// deformer.
		Command(
			"view.overlay.warps",
			title = Res.string.cmd_view_overlay_warps,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.showWarps = !state.showWarps }
		},
		Command(
			"view.overlay.bones",
			title = Res.string.cmd_view_overlay_bones,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.showBones = !state.showBones }
		},
		// The wireframe is the 2D viewport's alone, like the axes: a UV editor's islands are its click targets
		// and it offers no row for it, so this too flips only a hovered 2D viewport's flag.
		Command(
			"view.overlay.wireframe",
			title = Res.string.cmd_view_overlay_wireframe,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.showWireframe = !state.showWireframe }
		},
		// The wireframe's culling qualifies the wireframe, so it is the 2D viewport's alone like it.
		Command(
			"view.overlay.wireframeCulling",
			title = Res.string.cmd_view_overlay_wireframe_culling,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.cullHiddenWireframe = !state.cullHiddenWireframe }
		},
		// The vertex group weights are the 2D viewport's alone: they draw over the art's own faces.
		Command(
			"view.overlay.weights",
			title = Res.string.cmd_view_overlay_weights,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.showWeights = !state.showWeights }
		},
		// The lattice cage's back-facing dimming is the 2D viewport's alone: a UV editor edits no lattice.
		Command(
			"view.overlay.dimBackFacing",
			title = Res.string.cmd_view_overlay_dim_back_facing,
			availability = hasViewport,
			spaces = SpaceScope.Viewport2D,
		) {
			hovered2DOverlays()?.let { state -> state.dimBackFacing = !state.dimBackFacing }
		},
	)
}