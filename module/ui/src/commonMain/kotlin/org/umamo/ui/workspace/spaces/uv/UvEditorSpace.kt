package org.umamo.ui.workspace.spaces.uv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.transform.atlasPageEditFrame
import org.umamo.edit.transform.sourceLayerEditFrame
import org.umamo.render.puppet.OverlayColor
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.atlasBindingForTile
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.rememberCommandMenu
import org.umamo.ui.kit.menu.ContextMenuArea
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.model.LocalPuppetTextures
import org.umamo.ui.model.LocalPuppetViewportService
import org.umamo.ui.model.LocalSourceArtRasters
import org.umamo.ui.resources.Res
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.viewport.ApplicationGridMirror
import org.umamo.ui.viewport.AreaOverlaysPublisher
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.OverlapPickerPopup
import org.umamo.ui.viewport.OverlapState
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.UvSceneContent
import org.umamo.ui.viewport.ViewportRegionOverlay
import org.umamo.ui.viewport.areaNavigationLoop
import org.umamo.ui.viewport.gizmo.editMeshOverlaySizes
import org.umamo.ui.viewport.overlapStateFrom
import org.umamo.ui.viewport.rememberAreaPointerUse
import org.umamo.ui.viewport.tracksAreaPointer
import org.umamo.ui.viewport.uv.LocalUvSidebarSurface
import org.umamo.ui.viewport.uv.PlacementDragStatus
import org.umamo.ui.viewport.uv.UvCursorOverlay
import org.umamo.ui.viewport.uv.UvEditGizmoOverlay
import org.umamo.ui.viewport.uv.UvHudOverlay
import org.umamo.ui.viewport.uv.UvObjectGizmoOverlay
import org.umamo.ui.viewport.uv.UvPlacementSceneState
import org.umamo.ui.viewport.uv.UvPlacementSurface
import org.umamo.ui.viewport.uv.UvShownScene
import org.umamo.ui.viewport.uv.UvSidebarSurface
import org.umamo.ui.viewport.uv.UvSpaceCamera
import org.umamo.ui.viewport.uv.publishUvScene
import org.umamo.ui.viewport.uv.restFrontRank
import org.umamo.ui.viewport.uv.uvIslandPick
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.LocalAreaCameraHub
import org.umamo.ui.workspace.LocalAreaOverlayHub
import org.umamo.ui.workspace.LocalAreaToolbarHub
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.sidebar.LocalAreaSidebarHub
import org.umamo.ui.workspace.sidebar.SidebarDrawer
import org.umamo.ui.workspace.spaces.PlaceholderSpace
import org.umamo.ui.workspace.toolbar.WorkSurfaceToolbar

/*
 * UV editor space: body (this file), header controls (`UvLayerPickerChip.kt`), underlay raster
 * (`UvPageUnderlay.kt`), and view state (`UvEditorViewState.kt`).  Overlays and gestures live in
 * `org.umamo.ui.viewport.uv`.
 */

/**
 * UV editor context menu holding UV operations only; area actions stay on the header.
 */
internal val UV_CONTEXT_ROWS: List<CommandMenuRow> =
	listOf(
		CommandMenuRow.Members(CommandFamily.UvMirror),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("mesh.generateFromArt"),
		CommandMenuRow.Single("mesh.generateQuad"),
	)

/**
 * UV editor space displaying an atlas page or source layer under its UV islands, sharing selection
 * 1:1 with the 2D viewport.
 *
 * Rendered by the shared offscreen GL engine and blitted by [UvPageUnderlay].  Overlays lock to the
 * frame camera so they stay aligned with the raster during pan and zoom.
 *
 * @param AreaScope scope The hosting area context.
 */
@Composable
internal fun UvEditorSpace(scope: AreaScope) {
	val committedModel = LocalPuppet.current
	// Read the live preview model so other UV editors follow modal drags in real time.
	val model = LocalPuppetRenderSync.current?.preview?.value ?: committedModel
	val session = LocalEditorSession.current
	val textures = LocalPuppetTextures.current
	val service = LocalPuppetViewportService.current

	// Taken before the service gate so the header overlay controls work without a renderer.
	val viewState = scope.spaceState(UV_EDITOR_VIEW_STATE_KEY) { UvEditorViewState() }
	ApplicationGridMirror(viewState.overlays)

	// No CPU underlay fallback; show a placeholder when the GL viewport service is absent.
	if (model == null || session == null || service == null) {
		PlaceholderSpace("")

		return
	}

	val mode by session.mode.collectAsState()
	val meshSelection by session.meshSelection.collectAsState()
	val objectSelection by session.selection.collectAsState()

	// Resolve source-layer view when requested and artwork is available; null falls back to page view.
	val artRasters = LocalSourceArtRasters.current
	val layerView =
		if (viewState.textureSelection is UvTextureSelection.SourceLayer) {
			resolveUvEditorLayer(model, meshSelection, objectSelection)
		} else {
			null
		}

	val resolvedPage = resolveUvEditorPage(model, meshSelection, objectSelection, textures, viewState.textureSelection)

	// Collected above the early return so a document with textures but no meshes can still pin a page.
	val liveEffectivePageIndex = rememberUpdatedState(resolvedPage?.pageIndex)
	val livePageCount = rememberUpdatedState(textures?.atlases?.size ?: 0)
	LaunchedEffect(session, scope.areaId) {
		session.uvPageRequests.collect { request ->
			if (request.areaId != scope.areaId) {
				return@collect
			}

			viewState.textureSelection =
				uvPageSelectionAfter(request.kind, viewState.textureSelection, liveEffectivePageIndex.value, livePageCount.value)
		}
	}
	// Both views share this display space of texels of whatever is shown, with the v-flip (UvDisplayMapping).
	// One of the two resolutions must have produced a surface or there is nothing to show at all.
	val pageIndex = resolvedPage?.pageIndex
	val displayWidth = layerView?.width ?: resolvedPage?.pageWidth
	val displayHeight = layerView?.height ?: resolvedPage?.pageHeight

	if (displayWidth == null || displayHeight == null) {
		return
	}

	// Remembered without selection styling inputs so selection churn does not rebuild membership.
	val shownDrawables =
		remember(model, textures, layerView, pageIndex, mode, meshSelection.drawableIds) {
			if (layerView != null) {
				shownLayerDrawables(model, mode, meshSelection, layerView.layerKey)
			} else {
				shownUvDrawables(model, mode, meshSelection, textures, pageIndex)
			}
		}
	// Shared between display projection and alpha-gated picking so wireframes and hit tests agree.
	val geometryCache = remember(scope.areaId) { UvGizmoGeometryCache() }
	val shownUvs =
		remember(shownDrawables, model, layerView) {
			geometryCache.surfaceUvs(shownDrawables, model, layerView)
		}
	val geometries =
		remember(shownDrawables, shownUvs, displayWidth, displayHeight) {
			geometryCache.geometries(shownDrawables, shownUvs, displayWidth, displayHeight)
		}
	val liveGeometries = rememberUpdatedState(geometries)

	// Derive the edit frame from the layer itself so it stays constant as Edit mode narrows shownDrawables.
	val editFrame =
		remember(layerView, model.atlas, displayWidth, displayHeight) {
			val layerBinding =
				if (layerView != null) {
					model.atlasBindingForTile(AtlasTileId(layerView.layerKey))
				} else {
					null
				}
			val layerFrame =
				if (layerView != null && layerBinding != null) {
					sourceLayerEditFrame(layerBinding, layerView.width, layerView.height)
				} else {
					null
				}
			layerFrame ?: atlasPageEditFrame(displayWidth, displayHeight)
		}

	// Combine rest-pose front rank with CPU pick adapters so overlapping islands resolve by opaque alpha
	// on the displayed image, falling back to mesh bounds when no island is opaque.
	val frontRank = remember(model) { restFrontRank(model) }
	val shownImage =
		if (layerView != null) {
			artRasters?.rasterFor(AtlasTileId(layerView.layerKey))
		} else {
			pageIndex?.let { resolvedIndex -> textures?.atlases?.getOrNull(resolvedIndex) }
		}
	val islandPick =
		remember(geometries, frontRank, shownUvs, shownImage) {
			uvIslandPick(geometries = geometries, frontRank = frontRank, uvsById = shownUvs, image = shownImage)
		}

	// Register once and switch page/layer via publishUvScene to avoid leaking reference-counted holds.
	// Resolving shownImage above triggers lazy raster decode on first sight.
	val sceneContent =
		if (layerView != null) {
			UvSceneContent.SourceLayer(layerView.layerKey, shownImage)
		} else {
			UvSceneContent.AtlasPage(pageIndex)
		}
	val islandExtent = remember(geometries) { shownIslandExtent(geometries) }
	// Keyed on service too so a service swap re-registers instead of collecting a disposed engine.
	val imageFlow = remember(scope.areaId, service) { service.registerUvScene(scope.areaId, sceneContent, islandExtent) }
	AreaOverlaysPublisher(service, scope.areaId, viewState.overlays)
	// Use the live camera for the zoom readout because image?.camera lags by a few frames.
	val cameraFlow = remember(scope.areaId, service) { service.cameraFlow(scope.areaId) }
	val circleStrokeState = remember(scope.areaId) { mutableStateOf<MeshSelection?>(null) }
	val placementSceneState = remember(scope.areaId) { UvPlacementSceneState() }
	// Published off the UI thread so edits and preview drags update every UV area showing the mesh.
	val scrim = LocalUmamoColors.current.overlayScrim
	val scrimColor = remember(scrim) { OverlayColor(scrim.red, scrim.green, scrim.blue, scrim.alpha) }
	val shownScene =
		remember(sceneContent, islandExtent, model, geometries, frontRank, scrimColor) {
			UvShownScene(sceneContent, islandExtent, model, geometries, frontRank, scrimColor)
		}
	val liveShownScene = rememberUpdatedState(shownScene)
	val overlaySizes = rememberUpdatedState(editMeshOverlaySizes(LocalDensity.current))
	LaunchedEffect(scope.areaId, service, session) {
		publishUvScene(
			service = service,
			areaId = scope.areaId,
			session = session,
			shownScene = snapshotFlow { liveShownScene.value },
			circleStroke = snapshotFlow { circleStrokeState.value },
			sizes = snapshotFlow { overlaySizes.value },
			placement = snapshotFlow { placementSceneState.snapshot() },
		)
	}
	DisposableEffect(scope.areaId, service) {
		onDispose { service.unregister(scope.areaId) }
	}
	val image by imageFlow.collectAsState()
	val liveCamera by cameraFlow.collectAsState()
	// Per-surface proportional radius in display texels, hoisted here because both UvEditGizmoOverlay
	// and UvHudOverlay share it.
	val radiusSurface = UvRadiusSurfaceKey(displayWidth, displayHeight, layerView?.layerKey)
	val proportionalRadiusDisplay = rememberUvProportionalRadius(viewState.proportionalRadii, radiusSurface)
	DisposableEffect(viewState.proportionalRadii, radiusSurface) {
		viewState.proportionalRadii.shownSurface = radiusSurface
		onDispose { viewState.proportionalRadii.shownSurface = null }
	}

	// Tracked on the host so pointer-addressed requests stay valid while the Edit overlay is unmounted.
	val areaPointer = remember(scope.areaId) { mutableStateOf(Offset.Zero) }

	var overlap by remember(scope.areaId) { mutableStateOf<OverlapState?>(null) }

	// Null over source layers or when the document retains no source art.
	val placementSurface =
		remember(layerView, pageIndex, displayWidth, displayHeight, artRasters, shownImage) {
			if (layerView == null && pageIndex != null && artRasters != null) {
				UvPlacementSurface(displayWidth, displayHeight, artRasters, shownImage)
			} else {
				null
			}
		}
	// Hoisted because UvObjectGizmoOverlay writes it and UvHudOverlay reads it.
	val placementDragStatus = remember(scope.areaId) { mutableStateOf<PlacementDragStatus?>(null) }

	// Release any gesture latched from this area when it is disposed.
	DisposableEffect(scope.areaId, session) {
		onDispose { session.releaseArea(scope.areaId) }
	}

	val areaCameraHub = LocalAreaCameraHub.current
	DisposableEffect(scope.areaId, areaCameraHub, session, service) {
		// Evaluated lazily on each Frame Selected; Object mode narrows to selected islands only.
		val ops =
			UvSpaceCamera(service, session, scope.areaId) {
				if (session.mode.value == EditorMode.Edit) {
					liveGeometries.value
				} else {
					val selectedIds =
						session.selection.value.targets
							.mapNotNull { target -> (target as? SelectionTarget.Drawable)?.id }
							.toSet()
					liveGeometries.value.filter { geometry -> geometry.drawableId in selectedIds }
				}
			}
		areaCameraHub?.register(scope.areaId, ops)
		onDispose { areaCameraHub?.unregister(scope.areaId) }
	}

	// Registered only once a surface is shown so shell overlay commands, T, and N target this area.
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

	val sidebarSurface =
		remember(editFrame, geometries, proportionalRadiusDisplay, placementSurface, placementSceneState) {
			UvSidebarSurface(editFrame, geometries, proportionalRadiusDisplay, placementSurface, placementSceneState)
		}
	val passPointerThrough = !rememberAreaPointerUse(session, scope.areaId).chromeTakesPointer

	// Overrides the AreaLeaf area menu within the viewport; area actions stay on the header.
	val uvContextMenu = rememberCommandMenu(UV_CONTEXT_ROWS)

	val uiColors = LocalUmamoColors.current
	BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
		val widthPx = constraints.maxWidth
		val heightPx = constraints.maxHeight
		LaunchedEffect(widthPx, heightPx) {
			service.resize(scope.areaId, widthPx, heightPx)
		}
		ContextMenuArea(itemsOnOpen = uvContextMenu, modifier = Modifier.fillMaxSize()) {
			Box(
				modifier =
					Modifier
						.fillMaxSize()
						.background(uiColors.panelBackground)
						// Cache overlay drawing in its own layer so sibling repaints do not re-rasterize it.
						.graphicsLayer()
						.clipToBounds()
						.tracksAreaPointer(scope.areaId, areaPointer)
						// Placed on the parent so pan and zoom still receive events after child overlays run.
						.pointerInput(session, scope.areaId) {
							areaNavigationLoop(service, scope.areaId, session)
						},
			) {
				CompositionLocalProvider(LocalAreaOverlays provides viewState.overlays) {
					UvPageUnderlay(rendered = image)
					overlap?.let { state ->
						OverlapPickerPopup(
							anchor = state.anchor,
							entries = state.entries,
							defaultIndex = state.defaultIndex,
							onPick = { pickedId ->
								state.pick(pickedId)
								overlap = null
							},
							onDismiss = { overlap = null },
						)
					}
					// Mode-exclusive sibling overlays (both self-gate).  The same pair handles atlas pages
					// and source layers via `editFrame` and `islandPick`, locked to image?.camera.
					UvObjectGizmoOverlay(
						areaId = scope.areaId,
						session = session,
						geometries = geometries,
						islandPick = islandPick,
						frame = editFrame,
						camera = image?.camera,
						widthPx = widthPx,
						heightPx = heightPx,
						placementSurface = placementSurface,
						placementDragStatusState = placementDragStatus,
						placementSceneState = placementSceneState,
						onOverlapRequest = { position, candidates ->
							overlap =
								overlapStateFrom(service, session.model.value, position, candidates) { picked ->
									session.setSelection(SelectionOps.replace(picked))
								}
						},
					)
					UvEditGizmoOverlay(
						areaId = scope.areaId,
						session = session,
						geometries = geometries,
						frame = editFrame,
						camera = image?.camera,
						widthPx = widthPx,
						heightPx = heightPx,
						areaPointer = areaPointer,
						proportionalRadiusDisplayState = proportionalRadiusDisplay,
						circleStrokeState = circleStrokeState,
					)
					// Mounted above the gizmos so an armed Zoom Region drag captures input; reads liveCamera only as an init gate.
					ViewportRegionOverlay(
						areaId = scope.areaId,
						service = service,
						session = session,
						camera = liveCamera,
						widthPx = widthPx,
						heightPx = heightPx,
					)
					// Shared atlas-space cursor converted through editFrame so both views show the same point.
					UvCursorOverlay(
						session = session,
						frame = editFrame,
						camera = image?.camera,
						widthPx = widthPx,
						heightPx = heightPx,
					)
					// Topmost non-interactive HUD.  Annotates the session's active mesh even when it lives on another page.
					UvHudOverlay(
						areaId = scope.areaId,
						session = session,
						liveCamera = liveCamera,
						proportionalRadiusDisplay = proportionalRadiusDisplay.value,
						placementDragStatus = placementDragStatus.value,
					)
				}
			}
		}

		// Siblings outside the surface clip and graphics layer so clicks on the toolbar and drawer stay isolated from navigation.
		WorkSurfaceToolbar(
			areaId = scope.areaId,
			space = SpaceKind.UvEditor,
			visibility = viewState.toolbar,
			passPointerThrough = passPointerThrough,
			modifier = Modifier.align(Alignment.CenterStart),
		)
		CompositionLocalProvider(LocalUvSidebarSurface provides sidebarSurface) {
			SidebarDrawer(
				areaId = scope.areaId,
				space = SpaceKind.UvEditor,
				state = viewState.sidebar,
				passPointerThrough = passPointerThrough,
				modifier = Modifier.align(Alignment.CenterEnd),
			)
		}
	}
}