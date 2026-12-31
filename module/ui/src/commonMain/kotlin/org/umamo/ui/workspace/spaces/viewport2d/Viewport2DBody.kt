package org.umamo.ui.workspace.spaces.viewport2d

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.PointerShield
import org.umamo.ui.kit.menu.ContextMenuArea
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppetViewportService
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.viewport.ApplicationGridMirror
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.rememberAnyGestureLive
import org.umamo.ui.viewport.rememberAreaPointerUse
import org.umamo.ui.viewport.viewport2d.ViewportSpaceCamera
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.LocalAreaCameraHub
import org.umamo.ui.workspace.LocalAreaOverlayHub
import org.umamo.ui.workspace.LocalAreaToolbarHub
import org.umamo.ui.workspace.LocalViewportChrome
import org.umamo.ui.workspace.LocalViewportHost
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.sidebar.LocalAreaSidebarHub
import org.umamo.ui.workspace.sidebar.SidebarDrawer

/*
 * The 2D viewport space comprises the body (this file), its header controls, and the toolbar floating over the
 * surface (ViewportToolbarOverlay.kt).  The sidebar is the shared work-surface drawer of
 * org.umamo.ui.workspace.sidebar, and the surface itself is injected through ViewportHost and built in
 * org.umamo.ui.viewport.viewport2d.
 */

/**
 * Renders the 2D viewport surface with its floating tool toolbar and right sidebar drawer.
 *
 * Without a [LocalViewportHost], shows only the plain backdrop so the area does not imply an interactive
 * surface.  The context menu wraps only the surface (so chrome right-clicks reach the area menu) and stays
 * suppressed during any live gesture.
 *
 * @param AreaScope scope The hosting area context (its id keys the host's GL surface).
 */
@Composable
internal fun Viewport2DBody(scope: AreaScope) {
	val host = LocalViewportHost.current
	val chrome = LocalViewportChrome.current
	// Shared with the header's overlays control; created even without a host so settings persist.
	val viewState = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }
	// Register this area's camera controller for its lifetime so view commands target this area when active.
	val service = LocalPuppetViewportService.current
	val session = LocalEditorSession.current
	val areaCameraHub = LocalAreaCameraHub.current
	DisposableEffect(scope.areaId, service, session, areaCameraHub) {
		if (service != null && session != null && areaCameraHub != null) {
			areaCameraHub.register(scope.areaId, ViewportSpaceCamera(service, session, scope.areaId))
			onDispose { areaCameraHub.unregister(scope.areaId) }
		} else {
			onDispose { }
		}
	}
	// Register overlay, toolbar, and sidebar states unconditionally; commands gate their own availability.
	val overlayHub = LocalAreaOverlayHub.current
	val toolbarHub = LocalAreaToolbarHub.current
	val sidebarHub = LocalAreaSidebarHub.current
	DisposableEffect(scope.areaId, overlayHub, toolbarHub, sidebarHub) {
		overlayHub?.register(scope.areaId, viewState.overlays)
		toolbarHub?.register(scope.areaId, viewState.toolbar)
		sidebarHub?.register(scope.areaId, viewState.sidebar)
		onDispose {
			overlayHub?.unregister(scope.areaId)
			toolbarHub?.unregister(scope.areaId)
			sidebarHub?.unregister(scope.areaId)
		}
	}
	// Kept here so grid popover fields and snap commands work even without a renderer.
	ApplicationGridMirror(viewState.overlays)
	// Let active viewport gestures keep tracking the pointer when crossing over floating chrome.
	val passPointerThrough = !rememberAreaPointerUse(session, scope.areaId).chromeTakesPointer
	val contextMenu = rememberViewportContextMenu(session)
	val anyGestureLive = rememberAnyGestureLive(session)
	// Pass overlay visibility via local because the host seam accepts only the area id.
	CompositionLocalProvider(LocalAreaOverlays provides viewState.overlays) {
		Box(modifier = Modifier.fillMaxSize()) {
			ContextMenuArea(itemsOnOpen = contextMenu ?: { emptyList() }, modifier = Modifier.fillMaxSize(), suppressed = anyGestureLive || contextMenu == null) {
				if (host != null) {
					host.Viewport2D(scope.areaId, Modifier.fillMaxSize())
				} else {
					Box(modifier = Modifier.fillMaxSize().background(LocalUmamoColors.current.viewportGridBackground))
				}
			}

			if (viewState.toolbar.isShown(chrome.showToolbar)) {
				// Clipped to the strip's outline after the margin, so only the strip itself keeps the pointer.
				PointerShield(
					passPointerThrough = passPointerThrough,
					modifier =
						Modifier
							.align(Alignment.CenterStart)
							.padding(start = 6.dp)
							.clip(LocalUmamoShapes.current.small),
				) {
					ViewportToolbarOverlay()
				}
			}

			SidebarDrawer(
				areaId = scope.areaId,
				space = SpaceKind.Viewport2D,
				state = viewState.sidebar,
				passPointerThrough = passPointerThrough,
				modifier = Modifier.align(Alignment.CenterEnd),
			)
		}
	}
}