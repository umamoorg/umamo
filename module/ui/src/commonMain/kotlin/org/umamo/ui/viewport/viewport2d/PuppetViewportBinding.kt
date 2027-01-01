package org.umamo.ui.viewport.viewport2d

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.shownPendingDeformerForms
import org.umamo.edit.shownSelection
import org.umamo.edit.switchOwnerTo
import org.umamo.render.DecodedImage
import org.umamo.render.GridColors
import org.umamo.render.LayerDrawPlan
import org.umamo.render.LayerRasterBatch
import org.umamo.render.SourceArtRasters
import org.umamo.render.ViewportCamera
import org.umamo.render.buildLayerDrawPlan
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.visibleDrawableIds
import org.umamo.storage.UmamoLog
import org.umamo.ui.LocalSettings
import org.umamo.ui.model.DrawableThumbnailProvider
import org.umamo.ui.model.PuppetRenderSync
import org.umamo.ui.theme.LocalRestingPointerIcon
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.umamoPointerIcon
import org.umamo.ui.viewport.AreaCameraKey
import org.umamo.ui.viewport.AreaOverlaysPublisher
import org.umamo.ui.viewport.AtlasPageBinding
import org.umamo.ui.viewport.LiveMeshPreview
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.LocalLiveMeshPreview
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.OverlapPickerPopup
import org.umamo.ui.viewport.OverlapState
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.PuppetViewportServiceFactory
import org.umamo.ui.viewport.ViewportColorSetting
import org.umamo.ui.viewport.ViewportRegionOverlay
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.areaNavigationLoop
import org.umamo.ui.viewport.gizmo.editMeshOverlaySizes
import org.umamo.ui.viewport.overlapStateFrom
import org.umamo.ui.viewport.rememberMeshOverlayPalette
import org.umamo.ui.viewport.resyncAfterElementGesture
import org.umamo.ui.viewport.tracksAreaPointer
import org.umamo.ui.viewport.viewportColor
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.ViewportHost

/*
 * World-space 2D viewport surface: binds an area to the render service (this file) and stacks the
 * Edit/Object gizmos, relation pick, 2D cursor, and HUD over the rendered puppet.  UV-editor
 * counterparts live in `uv`; shared code lives in `gizmo` or the viewport root.
 */

/** Number of source layers decoded per batch before handing them to the renderer. */
private const val SOURCE_LAYER_FILL_CHUNK = 8

/**
 * Bundle of the viewport host, render service, and preview seams provided by the app shell.
 *
 * Per-area camera controllers are registered individually into the shared `AreaCameraHub` rather
 * than carried here.
 *
 * @property ViewportHost              host       The Viewport2D host injected into the editor shell.
 * @property DrawableThumbnailProvider thumbnails Art-mesh previews for Outliner hover (`LocalDrawableThumbnails`).
 * @property PuppetRenderSync          renderSync Streams transient preview models to the renderer (`LocalPuppetRenderSync`).
 * @property PuppetViewportService     service    The shared render service (`LocalPuppetViewportService`).
 */
class PuppetViewportBinding(
	val host: ViewportHost,
	val thumbnails: DrawableThumbnailProvider,
	val renderSync: PuppetRenderSync,
	val service: PuppetViewportService,
)

/**
 * Tracks drawables lacking usable source artwork during a display-mode session (unmapped drawables
 * or layers that fail to decode).  Budget-driven residency omissions are excluded.
 */
private class SourceArtworkGaps {
	private var plan: LayerDrawPlan = LayerDrawPlan.EMPTY
	private val undecodable = HashSet<String>()
	private var reportedCount = 0
	private var reportedUnavailable = false

	/**
	 * Resets gap tracking for a new layer mapping.
	 *
	 * @param LayerDrawPlan plan The new layer mapping.
	 */
	fun reset(plan: LayerDrawPlan) {
		this.plan = plan
		undecodable.clear()
		reportedCount = 0
		reportedUnavailable = false
	}

	/**
	 * Records layers that failed to decode.
	 *
	 * @param Set<String> layerKeys The undecodable layer keys.
	 * @return Boolean True if any new key was added.
	 */
	fun addUndecodable(layerKeys: Set<String>): Boolean = undecodable.addAll(layerKeys)

	/**
	 * Emits a notice when the count of missing-artwork drawables increases.
	 *
	 * @param EditorSession session The session carrying the notice.
	 */
	fun report(session: EditorSession) {
		val total = plan.unresolvedDrawableCount + plan.drawableIdsUsing(undecodable).size

		if (total <= reportedCount) {
			return
		}

		reportedCount = total
		// Log the exact count because the notice has no format arguments; it only flags the mixed fallback.
		UmamoLog.warn("source-artwork display: $total drawable(s) have no usable artwork and stay on the atlas")
		session.emitNotice("notice.display.partialSourceArtwork", NoticePlacement.NearCursor)
	}

	/**
	 * Emits a notice once per mapping when no mapped layer is displayable, mirroring the
	 * renderer's all-or-nothing activation gate.
	 *
	 * @param EditorSession session The session carrying the notice.
	 */
	fun reportUnavailableIfUnengaged(session: EditorSession) {
		if (reportedUnavailable) {
			return
		}

		val wanted = plan.layerByteCostByKey.keys - undecodable

		if (wanted.isNotEmpty()) {
			return
		}

		reportedUnavailable = true
		UmamoLog.warn("source-artwork display: requested, but no artwork is displayable; the puppet stays on the atlas")
		session.emitNotice("notice.display.sourceArtworkUnavailable", NoticePlacement.NearCursor)
	}
}

/**
 * Resolves the drawables to tint and the active drawable id for Object mode only.
 *
 * Suppressed in Edit and Pose modes so the tint does not conflict with the mesh gizmo or imply
 * that deformer edits act on drawables.
 *
 * @param Selection  selection        The committed object selection.
 * @param EditorMode mode             The current editor mode.
 * @param Selection? previewSelection Transient selection from an active circle stroke, or null.
 * @return Pair<Set<DrawableId>, DrawableId?> Tinted drawables paired with the active drawable id, or null.
 */
internal fun selectionTintOf(selection: Selection, mode: EditorMode, previewSelection: Selection?): Pair<Set<DrawableId>, DrawableId?> {
	if (mode != EditorMode.Object) {
		return emptySet<DrawableId>() to null
	}

	// Non-drawable active targets and live strokes yield null, tinting all selected drawables uniformly.
	val shown = shownSelection(selection, previewSelection)

	return shown.selectedDrawableIds() to (shown.active as? SelectionTarget.Drawable)?.id
}

/**
 * Creates a [PuppetViewportBinding] backed by a [PuppetViewportService] owned by this composition.
 *
 * @param PuppetModel                  puppet         Initial document model used to build the service.
 * @param AtlasPageBinding             atlasPages     Effective atlas pages; re-published when repacks or undo swap them.
 * @param SourceArtRasters             artRasters     Source artwork pixels for source-artwork display mode.
 * @param LiveParams                   liveParams     Shared parameter hand-off.
 * @param EditorSession                session        Document session driving selection, tint, and visibility.
 * @param PuppetViewportServiceFactory serviceFactory Creates and starts the platform render service.
 * @param Map                          initialCameras Saved cameras by area and surface (docs/format/UMA.md § 7.3), read once at creation.
 * @return PuppetViewportBinding The host, render service, thumbnails, and preview sync seam.
 */
@Composable
fun rememberPuppetViewportHost(
	puppet: PuppetModel,
	atlasPages: AtlasPageBinding,
	artRasters: SourceArtRasters,
	liveParams: LiveParams,
	session: EditorSession,
	serviceFactory: PuppetViewportServiceFactory,
	initialCameras: Map<AreaCameraKey, ViewportCamera> = emptyMap(),
): PuppetViewportBinding {
	// Omit atlasPages from the remember key: repacks and undo swap textures into the live service below
	// without tearing down the GL engine or per-area cameras.
	val service =
		remember(puppet, liveParams) {
			// Seed cameras before any area registers below.
			serviceFactory(puppet, atlasPages.textures, liveParams).also { created -> created.seedCameras(initialCameras) }
		}
	DisposableEffect(service) {
		onDispose { service.dispose() }
	}
	// First emission re-publishes the construction pair, which the renderer skips by identity.
	LaunchedEffect(service, atlasPages) {
		service.setAtlasPages(atlasPages)
	}
	// Bridge session selection and mode to the render thread for drawable tinting.
	LaunchedEffect(service, session) {
		combine(session.selection, session.mode, session.previewSelection, ::selectionTintOf)
			.distinctUntilChanged()
			.collect { (drawableIds, activeDrawableId) ->
				service.setSelection(drawableIds)
				service.setActiveSelection(activeDrawableId)
			}
	}
	// Bridge model edits and Parts-panel visibility to the render thread.
	LaunchedEffect(service, session) {
		session.model.collect { model ->
			service.setModel(model)
			service.setShownDrawables(model.visibleDrawableIds())
		}
	}
	// Sizes flow into the derivation instead of keying the effect, avoiding restarts on density changes.
	val meshOverlaySizes = rememberUpdatedState(editMeshOverlaySizes(LocalDensity.current))
	val overlayDemand = remember(service) { OverlayDemand() }
	// Live preview model written by renderSync so UV areas, sidebar weights, and art overlays stay in sync.
	val previewedModel = remember(service, session) { mutableStateOf<PuppetModel?>(null) }
	LaunchedEffect(service, session) {
		publishMeshOverlay(service, session, snapshotFlow { meshOverlaySizes.value }, overlayDemand, snapshotFlow { previewedModel.value })
	}
	// The host is created outside the shell, so active area leaves publish the shell's LiveMeshPreview here.
	val livePreviewLink = remember(service) { mutableStateOf<LiveMeshPreview?>(null) }
	val cageDrags =
		remember(livePreviewLink) {
			snapshotFlow {
				livePreviewLink.value?.let { preview ->
					CageDragPreview(preview.latticeWorldByDeformer, preview.latticeFormsByDeformer, preview.latticeDepthByDeformer, preview.boneWorldByDeformer, preview.envelopeByBone)
				}
			}
		}
	val deformerSizes = rememberUpdatedState(deformerOverlaySizes(LocalDensity.current))
	val relationPickLink = remember(service) { mutableStateOf<RelationPickController?>(null) }
	LaunchedEffect(service, session) {
		publishDeformerOverlay(service, session, snapshotFlow { deformerSizes.value }, snapshotFlow { relationPickLink.value?.request }, overlayDemand, cageDrags)
	}
	// Publish the edited warp/bone cage driven by liveParams so parameter scrubs move it each frame.
	LaunchedEffect(service, session) {
		publishLatticeCage(
			service,
			session,
			snapshotFlow { meshOverlaySizes.value },
			cageDrags,
			snapshotFlow { liveParams.observed },
		)
	}
	val artworkGaps = remember(service, artRasters) { SourceArtworkGaps() }

	// Build the source-artwork plan up front, then stream layer rasters in bounded chunks so heap usage
	// stays small.  The renderer keeps showing the atlas until every mapped layer lands; `delivered`
	// avoids re-decoding layers retained across plan rebuilds, and collectLatest cancels stale streams.
	LaunchedEffect(service, artRasters) {
		val delivered = HashSet<String>()
		session.model
			// Include atlas in the key so repacks rebuild the plan with updated tile placements.
			.map { model -> Triple(model.rendersFromSourceLayers, model.atlas, model.drawables.map { drawable -> drawable.id }) }
			.distinctUntilChanged()
			.collectLatest { (fromSourceLayers, atlas, _) ->
				if (!fromSourceLayers || atlas.tiles.isEmpty()) {
					delivered.clear()
					artworkGaps.reset(LayerDrawPlan.EMPTY)
					service.setSourceLayerPlan(LayerDrawPlan.EMPTY)

					if (fromSourceLayers) {
						artworkGaps.reportUnavailableIfUnengaged(session)
					}

					return@collectLatest
				}

				val model = session.model.value
				val plan = withContext(Dispatchers.Default) { buildLayerDrawPlan(model) }
				artworkGaps.reset(plan)
				service.setSourceLayerPlan(plan)
				artworkGaps.report(session)

				delivered.retainAll(plan.layerByteCostByKey.keys)
				val outstanding = plan.layerByteCostByKey.keys.filterNot { layerKey -> layerKey in delivered }

				for (chunk in outstanding.chunked(SOURCE_LAYER_FILL_CHUNK)) {
					val decoded = HashMap<String, DecodedImage>()
					val undecodable = HashSet<String>()
					withContext(Dispatchers.Default) {
						for (layerKey in chunk) {
							val image = artRasters.decodeRaster(AtlasTileId(layerKey))

							if (image == null) {
								undecodable.add(layerKey)
							} else {
								decoded[layerKey] = image
							}
						}
					}
					delivered.addAll(chunk)
					service.deliverSourceLayerRasters(LayerRasterBatch(decoded, undecodable))

					if (artworkGaps.addUndecodable(undecodable)) {
						artworkGaps.report(session)
					}
				}

				artworkGaps.reportUnavailableIfUnengaged(session)
			}
	}
	// Push pending Pose-mode deformer overrides (suppressed in Edit mode by shownPendingDeformerForms).
	LaunchedEffect(service, session) {
		session.shownPendingDeformerForms.collect { shown -> service.setPoseOverrides(shown) }
	}
	val settings = LocalSettings.current
	LaunchedEffect(service, settings, session) {
		/** Pushes the current viewport settings into the render service. */
		fun applyViewportSettings() {
			service.zoomStepPercent =
				(settings.getDouble(ViewportSettings.ZOOM_STEP_KEY) ?: ViewportSettings.ZOOM_STEP_DEFAULT).toFloat()
			service.zoomStepCoarsePercent =
				(
					settings.getDouble(ViewportSettings.ZOOM_STEP_COARSE_KEY)
						?: ViewportSettings.ZOOM_STEP_COARSE_DEFAULT
				).toFloat()
			service.zoomStepScales =
				settings.getBoolean(ViewportSettings.ZOOM_STEP_SCALES_KEY) ?: ViewportSettings.ZOOM_STEP_SCALES_DEFAULT
			service.supersampleEnabled =
				settings.getBoolean(ViewportSettings.SUPERSAMPLE_KEY) ?: ViewportSettings.SUPERSAMPLE_DEFAULT
			service.supersampleWhileResizing =
				settings.getBoolean(ViewportSettings.SUPERSAMPLE_WHILE_RESIZING_KEY)
					?: ViewportSettings.SUPERSAMPLE_WHILE_RESIZING_DEFAULT
			// The highlight mix has no alpha term.
			val highlight = settings.viewportColor(ViewportColorSetting.SelectionHighlight)
			service.setSelectionHighlightColor(highlight.red, highlight.green, highlight.blue)
			val activeHighlight = settings.viewportColor(ViewportColorSetting.ActiveSelectionHighlight)
			service.setActiveSelectionHighlightColor(activeHighlight.red, activeHighlight.green, activeHighlight.blue)
		}
		applyViewportSettings()
		settings.changes.collect { key ->
			if (key.startsWith("viewport.")) {
				applyViewportSettings()
			}
		}
	}
	// Keep themed grid colors live.  `surround` and `frame` apply only to the UV scene; the 2D grid ignores them.
	val gridPalette = LocalUmamoColors.current
	val surfaceFrameWidthPx = with(LocalDensity.current) { 1.dp.toPx() }
	LaunchedEffect(service, gridPalette, surfaceFrameWidthPx) {
		service.gridColors =
			GridColors(
				backgroundRed = gridPalette.viewportGridBackground.red,
				backgroundGreen = gridPalette.viewportGridBackground.green,
				backgroundBlue = gridPalette.viewportGridBackground.blue,
				majorRed = gridPalette.viewportGridLineMajor.red,
				majorGreen = gridPalette.viewportGridLineMajor.green,
				majorBlue = gridPalette.viewportGridLineMajor.blue,
				minorRed = gridPalette.viewportGridLineMinor.red,
				minorGreen = gridPalette.viewportGridLineMinor.green,
				minorBlue = gridPalette.viewportGridLineMinor.blue,
				surroundRed = gridPalette.panelBackground.red,
				surroundGreen = gridPalette.panelBackground.green,
				surroundBlue = gridPalette.panelBackground.blue,
				frameRed = gridPalette.panelBorder.red,
				frameGreen = gridPalette.panelBorder.green,
				frameBlue = gridPalette.panelBorder.blue,
				frameWidthPx = surfaceFrameWidthPx,
			)
	}
	val meshOverlayPalette = rememberMeshOverlayPalette()
	LaunchedEffect(service, meshOverlayPalette) {
		service.setMeshOverlayPalette(meshOverlayPalette)
	}

	return remember(service, session) {
		val host =
			ViewportHost { areaId, modifier ->
				// Key on service so a service swap re-registers instead of collecting the disposed engine's flows.
				val imageFlow = remember(areaId, service) { service.register(areaId) }
				val overlayState = LocalAreaOverlays.current
				AreaOverlaysPublisher(service, areaId, overlayState)
				OverlayDemandPublisher(overlayDemand, areaId, overlayState)
				val livePreview = LocalLiveMeshPreview.current
				val relationPick = LocalRelationPick.current
				SideEffect {
					livePreviewLink.value = livePreview
					relationPickLink.value = relationPick
				}
				val cameraFlow = remember(areaId, service) { service.cameraFlow(areaId) }
				DisposableEffect(areaId, service) {
					onDispose { service.unregister(areaId) }
				}
				// Leaving composition mid-gesture (join, space switch, tab switch) skips overlay teardown;
				// release the area here and resync if a modal operator was active.
				DisposableEffect(areaId, session) {
					onDispose {
						if (session.releaseArea(areaId)) {
							service.setModel(session.model.value)
						}
					}
				}
				val image by imageFlow.collectAsState()
				val camera by cameraFlow.collectAsState()
				// Key on the cursor so theme overrides update the cached icon without per-frame lookups.
				val panCursor = LocalUmamoCursors.nsewScroll
				val grabCursor = remember(panCursor) { umamoPointerIcon(panCursor) }
				// Innermost hover icon so shell busy pointers stay visible over the canvas.
				val restingCursor = LocalRestingPointerIcon.current
				var panning by remember(areaId) { mutableStateOf(false) }
				var overlap by remember(areaId) { mutableStateOf<OverlapState?>(null) }
				// Tracked on the host so pointer-addressed commands still have coordinates when gizmo overlays do not mount.
				val areaPointer = remember(areaId) { mutableStateOf(Offset.Zero) }
				BoxWithConstraints(modifier = modifier.fillMaxSize()) {
					val widthPx = constraints.maxWidth
					val heightPx = constraints.maxHeight
					LaunchedEffect(widthPx, heightPx) {
						service.resize(areaId, widthPx, heightPx)
					}
					Box(
						modifier =
							Modifier
								.fillMaxSize()
								.pointerHoverIcon(if (panning) grabCursor else restingCursor)
								.tracksAreaPointer(areaId, areaPointer)
								.pointerInput(areaId, relationPick) {
									areaNavigationLoop(service, areaId, session, pickArmed = { relationPick.request != null }) { panning = it }
								},
					) {
						image?.let { rendered ->
							Image(
								bitmap = rendered.bitmap,
								contentDescription = null,
								modifier = Modifier.fillMaxSize(),
								contentScale = ContentScale.FillBounds,
							)
						}
						overlap?.let { state ->
							OverlapPickerPopup(
								anchor = state.anchor,
								entries = state.entries,
								defaultIndex = state.defaultIndex,
								onPick = { id ->
									state.pick(id)
									overlap = null
								},
								onDismiss = { overlap = null },
							)
						}
						// Alt+Q overlap picker switches the active edited owner (mesh, lattice, or bone).
						val requestSwitchOverlap: (Offset, List<ObjectPickCandidate>) -> Unit = { position, candidates ->
							overlap = overlapStateFrom(service, session.model.value, position, candidates) { target -> session.switchOwnerTo(target) }
						}
						// Element gizmo (Edit/Pose).  Projects with image?.camera to stay locked to the displayed frame.
						ViewportEditGizmoOverlay(
							areaId = areaId,
							service = service,
							session = session,
							camera = image?.camera,
							widthPx = widthPx,
							heightPx = heightPx,
							areaPointer = areaPointer,
							onOverlapRequest = requestSwitchOverlap,
						)
						// Object gizmo (sibling of the element gizmo; both self-gate).  Projects with image?.camera.
						ViewportObjectGizmoOverlay(
							areaId = areaId,
							service = service,
							session = session,
							camera = image?.camera,
							widthPx = widthPx,
							heightPx = heightPx,
							areaPointer = areaPointer,
							onOverlapRequest = { position, candidates ->
								overlap =
									overlapStateFrom(service, session.model.value, position, candidates) { target ->
										session.setSelection(SelectionOps.replace(target))
									}
							},
							onSwitchOverlapRequest = requestSwitchOverlap,
						)
						// Mounted above the gizmos so an armed Zoom Region drag captures input in Edit mode too.
						ViewportRegionOverlay(
							areaId = areaId,
							service = service,
							session = session,
							camera = camera,
							widthPx = widthPx,
							heightPx = heightPx,
						)
						// Mounted above the gizmos so an armed eyedropper claims clicks before Object-mode picking.
						ViewportPickOverlay(
							areaId = areaId,
							service = service,
							onOverlapRequest = { position, candidates ->
								overlap =
									overlapStateFrom(service, session.model.value, position, candidates) { target ->
										relationPick.resolve(target)
									}
							},
						)
						// World-anchored marker locked to the frame camera.
						Cursor2dOverlay(
							session = session,
							camera = image?.camera,
							widthPx = widthPx,
							heightPx = heightPx,
						)
						// Topmost non-interactive HUD; uses liveCamera so the zoom readout updates immediately on wheel input.
						ViewportHudOverlay(
							areaId = areaId,
							session = session,
							liveCamera = camera,
						)
					}
				}
			}
		// Render-sync seam for UV-editor modal previews; resync restores the committed model on cancel/teardown.
		val renderSync =
			object : PuppetRenderSync {
				override val preview: State<PuppetModel?> get() = previewedModel

				override fun previewModel(model: PuppetModel) {
					previewedModel.value = model
					service.setModel(model)
				}

				override fun previewPose(forms: DeformerFormOverrides) {
					service.setPosePreview(forms)
				}

				override fun resync() {
					// Clear before restoring the renderer so readers never observe a dropped preview.
					previewedModel.value = null
					service.resyncAfterElementGesture(session)
				}
			}
		PuppetViewportBinding(
			host,
			service.thumbnails(),
			renderSync,
			service,
		)
	}
}