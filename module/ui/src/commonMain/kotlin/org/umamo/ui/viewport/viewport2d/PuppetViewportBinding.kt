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
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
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
import org.umamo.edit.gestureOwnsAreaPointer
import org.umamo.edit.pinsPose
import org.umamo.edit.shownPendingChannelEdits
import org.umamo.edit.shownPendingDeformerForms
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
import org.umamo.ui.viewport.ViewportColorSettings
import org.umamo.ui.viewport.ViewportRegionOverlay
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.editMeshOverlaySizes
import org.umamo.ui.viewport.overlapStateFrom
import org.umamo.ui.viewport.parseSelectionHighlightColor
import org.umamo.ui.viewport.rememberViewportOverlayColors
import org.umamo.ui.viewport.resyncAfterElementGesture
import org.umamo.ui.viewport.toMeshOverlayPalette
import org.umamo.ui.viewport.tracksAreaPointer
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.ViewportHost

/*
 * The 2D viewport surface, in world space: the host that binds an area to the render service (this
 * file), the overlays it stacks over the posed puppet (the Edit and Object gizmos, the relation pick, the
 * 2D cursor, the HUD), and what those overlays run - the session-request handlers, the operation-strip
 * registrations, and the area's camera.  The UV editor's counterparts are in uv.  The two surfaces never
 * import each other: what both need is in gizmo or at the viewport root.
 */

/**
 * The viewport host plus its render service and preview seams, returned together so the app can inject
 * the host into the editor shell and provide the service / thumbnails / render-sync into their locals.
 * The per-area camera controllers are not carried here: each viewport / UV leaf registers its own
 * into the shared AreaCameraHub, and the view commands resolve the hovered area through that hub.
 *
 * @property ViewportHost host The Viewport2D host injected into the editor shell.
 * @property DrawableThumbnailProvider thumbnails Art-mesh previews for the Outliner hover (LocalDrawableThumbnails).
 * @property PuppetRenderSync renderSync Streams transient preview models to the renderer (LocalPuppetRenderSync).
 * @property PuppetViewportService service The render service itself (LocalPuppetViewportService), so the UV
 *           editor can register a UV-editor area and drive its camera through the same engine.
 */
class PuppetViewportBinding(
	val host: ViewportHost,
	val thumbnails: DrawableThumbnailProvider,
	val renderSync: PuppetRenderSync,
	val service: PuppetViewportService,
)

/** How many layers one fill pass decodes before handing them over, so visible art lands early. */
private const val SOURCE_LAYER_FILL_CHUNK = 8

/**
 * How much of the puppet has no source artwork to display from, across a whole display-mode session.
 *
 * Two sources that only make sense added together: drawables the document retains no recoverable art
 * for (known when the mapping is built) and drawables whose art will not decode (discovered only when
 * something tries).  Residency is deliberately NOT one of them - artwork the renderer left on the
 * atlas for budget is still artwork the document has, and reporting that as a gap would turn a memory
 * decision into a fidelity warning.
 */
private class SourceArtworkGaps {
	private var plan: LayerDrawPlan = LayerDrawPlan.EMPTY
	private val undecodable = HashSet<String>()
	private var reportedCount = 0
	private var reportedUnavailable = false

	/**
	 * Starts over against a new mapping.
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
	 * Records layers that would not decode.
	 *
	 * @param Set<String> layerKeys The layers that failed.
	 * @return Boolean True when this added something not already known.
	 */
	fun addUndecodable(layerKeys: Set<String>): Boolean = undecodable.addAll(layerKeys)

	/**
	 * Tells the rigger once per increase, so a chunked fill does not repeat itself.
	 *
	 * @param EditorSession session The session carrying the notice.
	 */
	fun report(session: EditorSession) {
		val total = plan.unresolvedDrawableCount + plan.drawableIdsUsing(undecodable).size

		if (total <= reportedCount) {
			return
		}

		reportedCount = total
		// A partly-recoverable document displays from a mix, which must not read as a clean switch.  The
		// count goes to the log because the notice carries no arguments; the message's job is only to stop
		// the mix from being silent.
		UmamoLog.warn("source-artwork display: $total drawable(s) have no usable artwork and stay on the atlas")
		session.emitNotice("notice.display.partialSourceArtwork", NoticePlacement.NearCursor)
	}

	/**
	 * Tells the rigger when the requested display mode cannot engage AT ALL, once per mapping.
	 *
	 * The renderer's own gate is all or nothing: it engages only when every displayable layer is
	 * resident, and displayable means the plan maps it and it decodes.  So "nothing displayable" -
	 * an empty mapping, or every mapped layer undecodable - leaves the mode requested but silently
	 * never engaging, with the toggle set and the puppet unchanged.  This is that condition computed
	 * from the producer's own state, mirroring the renderer's wanted-set test exactly.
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
 * The selection tint the viewport draws: the drawables it tints and the active one tinted apart, only in Object
 * mode.  In Edit mode the highlight would fight the mesh gizmo overlay, and Pose mode acts on deformers, so a tinted
 * drawable would read as something it poses.  Derived from the mode rather than stashed, so leaving either mode
 * restores the tint with the selection never touched.
 *
 * @param Selection selection The committed object selection.
 * @param EditorMode mode The editor mode.
 * @param Set<DrawableId>? previewSelection An in-flight object circle stroke's painted drawables, or null.
 * @return Pair<Set<DrawableId>, DrawableId?> The tinted drawables and the active one, or null for none.
 */
internal fun selectionTintOf(selection: Selection, mode: EditorMode, previewSelection: Set<DrawableId>?): Pair<Set<DrawableId>, DrawableId?> =
	when {
		mode != EditorMode.Object -> {
			emptySet<DrawableId>() to null
		}

		// An in-flight object circle stroke paints a transient preview; while it is live the tint shows exactly what
		// the stroke has painted, with no active drawable yet, so drawables light up plain under the brush before the
		// stroke commits.
		previewSelection != null -> {
			previewSelection to null
		}

		// Otherwise the committed selection's drawables tint, its active (last-selected) drawable apart.  A part or
		// deformer active target yields no active, so every selected drawable tints plain.
		else -> {
			selection.selectedDrawableIds() to (selection.active as? SelectionTarget.Drawable)?.id
		}
	}

/**
 * Builds a [PuppetViewportBinding] backed by a [PuppetViewportService]: the puppet renders on the engine's own
 * thread and shows as a Compose `Image` with a per-area pan/zoom camera, so the gizmos and the HUD layer over it as
 * ordinary Compose content.  The service is created through [serviceFactory] and owned for the life of this
 * composition (one document).
 *
 * @param PuppetModel puppet The rig to render (the document's model at open; the service builds from it).
 * @param AtlasPageBinding atlasPages The session's effective atlas pages, paired with their atlas value;
 *   re-published into the live service when a repack (or its undo) swaps them.
 * @param SourceArtRasters artRasters The document's source artwork pixels, for the source-artwork display.
 * @param LiveParams liveParams The shared parameter hand-off.
 * @param EditorSession session The per-document session (its selection drives picking + tint, its model
 *   drives the visibility re-render).
 * @param PuppetViewportServiceFactory serviceFactory Creates (and starts) the platform render service.
 * @param Map initialCameras The cameras the document was saved with, by area and surface (docs/format/UMA.md § 7.3);
 *   read once, as the service is built.
 * @return PuppetViewportBinding The host, the render service, and the preview seams the shell and app wire up.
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
	// The page set is deliberately NOT a key: the session swaps pages mid-document (a repack, or its
	// undo), and that flows into the LIVE service below - re-keying here would tear down the whole GL
	// engine and every per-area camera for what is a texture upload.
	val service =
		remember(puppet, liveParams) {
			// Seeded here, inside the remember, so the cameras are in place before any area below registers.
			serviceFactory(puppet, atlasPages.textures, liveParams).also { created -> created.seedCameras(initialCameras) }
		}
	DisposableEffect(service) {
		onDispose { service.dispose() }
	}
	// The effective pages, following the session's atlas resolution.  The first fire re-publishes the
	// construction pair, which the renderer recognizes by identity and skips.
	LaunchedEffect(service, atlasPages) {
		service.setAtlasPages(atlasPages)
	}
	// Bridge the session's selection to the render thread: push the selected drawable ids (the only kind the
	// viewport tints) plus the active (last-selected) one, so it re-renders the tint with the active drawable
	// distinguished from the rest of a multi-selection.  The session is the source of truth, so this also
	// follows an undo/redo that changes the selection.  Mirrors how settings/liveparams reach the render thread.
	// What tints in which mode is selectionTintOf's rule.
	LaunchedEffect(service, session) {
		combine(session.selection, session.mode, session.previewSelection, ::selectionTintOf)
			.distinctUntilChanged()
			.collect { (drawableIds, activeDrawableId) ->
				service.setSelection(drawableIds)
				service.setActiveSelection(activeDrawableId)
			}
	}
	// Bridge the session's model to the render thread on every committed edit or undo/redo: push the whole
	// model (so a layer reorder re-sorts the draw order) and the resolved Parts-panel visibility cascade (so
	// an eyeball toggle hides / re-shows art).  Edit mode renders the same model as Object mode — the gizmo
	// overlay projects itself onto the real deformed geometry, so there is no edit-view transform here.
	LaunchedEffect(service, session) {
		session.model.collect { model ->
			service.setModel(model)
			service.setShownDrawables(model.visibleDrawableIds())
		}
	}
	// The mesh overlay the renderer draws over the art in every 2D area - the Edit cage, and the wireframe of
	// the shown meshes while some area asks for it: derived off the UI thread from the mode, the mesh selection
	// (or a live brush stroke), the model, and the areas' demand, and published only when what it shows
	// changes - a Grab's preview pushes and its confirm move positions, which the overlay does not carry.  The
	// sizes reach the running derive as a flow rather than as an effect key, so a density change never
	// restarts it mid-derive; the demand is keyed on the service, as the areas that fill it are.
	val meshOverlaySizes = rememberUpdatedState(editMeshOverlaySizes(LocalDensity.current))
	val wireframeDemand = remember(service) { WireframeDemand() }
	LaunchedEffect(service, session) {
		publishMeshOverlay(service, session, snapshotFlow { meshOverlaySizes.value }, wireframeDemand.wanted)
	}
	// The deformers every 2D area draws over the art in Object and Pose mode: which warps' lattices and which bones,
	// in which role.  The renderer reads their shapes off the pose it draws, so only a mode, selection, model, or
	// armed-pick change publishes.
	val deformerSizes = rememberUpdatedState(deformerOverlaySizes(LocalDensity.current))
	val relationPickLink = remember(service) { mutableStateOf<RelationPickController?>(null) }
	LaunchedEffect(service, session) {
		publishDeformerOverlay(service, session, snapshotFlow { deformerSizes.value }, snapshotFlow { relationPickLink.value?.request })
	}
	// The cage of the warps an Edit or Pose session shapes, drawn from positions of its own: the lattice as the shown
	// pose draws it, or the points a rest drag has moved (the art stays put) or the forms a posed drag previews (the
	// art follows).  The window's live mesh preview carries the drag; the shell provides it to what it composes and the
	// host is built outside the shell, so the host learns it through its areas.  The pose is the hand-off's, so a
	// scrub carries the cage along frame by frame.
	val livePreviewLink = remember(service) { mutableStateOf<LiveMeshPreview?>(null) }
	LaunchedEffect(service, session) {
		publishLatticeCage(
			service,
			session,
			snapshotFlow { meshOverlaySizes.value },
			snapshotFlow { livePreviewLink.value?.let { preview -> CageDragPreview(preview.latticeWorldByDeformer, preview.latticeFormsByDeformer, preview.latticeDepthByDeformer, preview.boneWorldByDeformer) } },
			snapshotFlow { liveParams.observed },
		)
	}
	// How many drawables have no usable artwork: the mapping failures the plan knows up front, plus the
	// ones whose layer turned out not to decode, which only a decode can discover.  Never residency -
	// the renderer keeps every mapped layer or engages nothing, so there is no third case to confuse it
	// with.
	val artworkGaps = remember(service, artRasters) { SourceArtworkGaps() }

	// Source-artwork display, end to end: work out the mapping, then stream the pixels in behind it.
	//
	// The mapping is cheap (it decodes nothing) so it is built for the whole document and published
	// whole, and rebuilt whenever the mode flips or the drawable set changes - a duplicate needs its own
	// mapping.  The pixels then follow in chunks, each handed over and released before the next is
	// decoded, so the heap holds one chunk rather than the document's whole artwork; a rig whose layers
	// would be a gigabyte decoded streams in a few tens of megabytes.
	//
	// The renderer engages nothing until the last chunk lands, so this is a fill, not a fade-in: the
	// puppet shows its atlas throughout and then flips whole.  That is the mode's contract - it exists
	// to inspect the artwork, and a puppet drawn half from each would say nothing trustworthy about it.
	//
	// `delivered` is what makes a mapping rebuild cheap: the renderer keeps every layer the new plan
	// still maps, so only genuinely new ones need decoding.  collectLatest abandons an in-flight stream
	// when the mapping changes under it.
	LaunchedEffect(service, artRasters) {
		val delivered = HashSet<String>()
		session.model
			// The ATLAS is part of the key, not just the drawable set: a placement is model state a repack
			// authors, and a plan built before it moved would keep sampling the art at its old spot.
			.map { model -> Triple(model.rendersFromSourceLayers, model.atlas, model.drawables.map { drawable -> drawable.id }) }
			.distinctUntilChanged()
			.collectLatest { (fromSourceLayers, atlas, _) ->
				if (!fromSourceLayers || atlas.tiles.isEmpty()) {
					delivered.clear()
					artworkGaps.reset(LayerDrawPlan.EMPTY)
					service.setSourceLayerPlan(LayerDrawPlan.EMPTY)

					if (fromSourceLayers) {
						// Requested with nothing to show: the toggle is set and nothing on screen moves.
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

				// The fill is complete, so the displayable set is final: a mapping whose every layer
				// proved undecodable (or that mapped nothing) has left the renderer unengaged for good.
				artworkGaps.reportUnavailableIfUnengaged(session)
			}
	}
	// Mirror the session's pose into the render-thread hand-off so undo / redo (and any committed scrub)
	// re-poses the viewport.  Mid-drag previews already take the faster direct path (the Parameters panel
	// writes this same volatile through LiveParamsAdapter.preview), so this fires only at gesture
	// boundaries and on undo, not per frame — and a commit re-publishes the identical map, a no-op.
	//
	// Edit mode overrides the DISPLAYED pose to neutral (an empty map — the renderer falls back to every
	// parameter's default): Edit mode edits the neutral state of the base mesh, so the whole puppet snaps
	// to rest for its duration.  Display-only by construction — session.pose is never touched, so leaving
	// Edit mode restores the Object-mode pose with no stash.  Every preview goes through LiveParamsAdapter,
	// which refuses it while the pose is pinned, so none can bypass this override.
	LaunchedEffect(service, session) {
		combine(session.pose, session.mode) { pose, mode ->
			if (mode.pinsPose) emptyMap() else pose
		}.collect { effectivePose -> liveParams.values = effectivePose }
	}
	// Pending unkeyed channel edits mirror the same way, and are suppressed in Edit mode for the same
	// reason the pose is: Edit mode shows the neutral base, so an in-flight channel edit must not tint it.
	// Publishing them into the same volatile hand-off is what makes a typed-but-unkeyed value show in the
	// viewport at all - it is session state, so it can never reach the renderer inside the model.
	LaunchedEffect(service, session) {
		session.shownPendingChannelEdits.collect { effectiveOverrides -> liveParams.channelOverrides = effectiveOverrides }
	}
	// Pending Pose-mode lattices reach the renderer the same way and are suppressed in Edit mode for the same
	// reason: each stands in for its warp's grid blend at the pose, so the art follows the shape a key would capture.
	LaunchedEffect(service, session) {
		session.shownPendingDeformerForms.collect { shown -> service.setPoseOverrides(shown) }
	}
	// Feed the zoom-increment settings into the service and keep them live as settings change; the keys,
	// defaults, and highlight parser are shared with the preferences window via ViewportSettings.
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
			service.supersampleEnabled =
				settings.getBoolean(ViewportSettings.SUPERSAMPLE_KEY) ?: ViewportSettings.SUPERSAMPLE_DEFAULT
			service.supersampleWhileResizing =
				settings.getBoolean(ViewportSettings.SUPERSAMPLE_WHILE_RESIZING_KEY)
					?: ViewportSettings.SUPERSAMPLE_WHILE_RESIZING_DEFAULT
			val (red, green, blue) = parseSelectionHighlightColor(settings.getString(ViewportColorSettings.SELECTION_HIGHLIGHT_KEY))
			service.setSelectionHighlightColor(red, green, blue)
			val (activeRed, activeGreen, activeBlue) =
				parseSelectionHighlightColor(settings.getString(ViewportColorSettings.ACTIVE_SELECTION_HIGHLIGHT_KEY))
			service.setActiveSelectionHighlightColor(activeRed, activeGreen, activeBlue)
		}
		applyViewportSettings()
		settings.changes.collect { key ->
			if (key.startsWith("viewport.")) {
				applyViewportSettings()
			}
		}
	}
	// Feed the themed grid-backdrop colors into the service and keep them live: LocalUmamoColors already
	// resolves the active scheme (including "system"), so a theme switch recomposes with new colors and this
	// effect re-pushes them, re-tinting the viewport backdrop.  Compose Color components are 0..1 sRGB, exactly
	// what the grid shader mixes.  A UV area's scene also paints the panel color around its surface and the
	// panel border, 1 dp wide, just outside the surface's edge; the 2D grid ignores both.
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
	// The mesh overlay's colors, from the user's viewport.meshEdit settings, live: an edit in the preferences
	// recomposes this with a new palette and the effect re-pushes it.  Its own effect rather than the
	// settings listener above, which parses colors without their alpha.
	val meshOverlayPalette = rememberViewportOverlayColors().toMeshOverlayPalette()
	LaunchedEffect(service, meshOverlayPalette) {
		service.setMeshOverlayPalette(meshOverlayPalette)
	}

	return remember(service, session) {
		val host =
			object : ViewportHost {
				@Composable
				override fun Viewport2D(areaId: String, modifier: Modifier) {
					// Keyed on the service too: an area's registration belongs to one service instance, and
					// a slot remembered across a service swap would keep collecting the disposed engine's
					// flows and never register with the live one.
					val imageFlow = remember(areaId, service) { service.register(areaId) }
					// The area's render options - its grid geometry and which overlays its frames draw - follow
					// the overlay state the body provides through the local; a standalone shell provides none.
					// The same state says whether this area asks for the wireframe the document's overlay carries.
					val overlayState = LocalAreaOverlays.current
					AreaOverlaysPublisher(service, areaId, overlayState)
					WireframeDemandPublisher(wireframeDemand, areaId, overlayState)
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
					// The area-death cleanup: a leaf can leave composition MID-GESTURE (a corner-join, a
					// space switch via the header dropdown, a workspace tab switch), which cancels the
					// overlay's latch effect WITHOUT running its teardown branch - stranding the renderer
					// on the un-committed preview and orphaning the latch.  Release everything this area
					// holds, and when that was a modal operator resync the raster to the committed model.
					DisposableEffect(areaId, session) {
						onDispose {
							if (session.releaseArea(areaId)) {
								service.setModel(session.model.value)
							}
						}
					}
					val image by imageFlow.collectAsState()
					val camera by cameraFlow.collectAsState()
					// Keyed on the cursor, not remembered bare: this composable recomposes per rendered frame
					// (image), so the lookup is worth caching, but a keyless remember would serve stale art
					// forever once the cursor set changed (a per-theme override).
					val panCursor = LocalUmamoCursors.nsewScroll
					val grabCursor = remember(panCursor) { umamoPointerIcon(panCursor) }
					// Not the plain pointer between pans: this node is the viewport's innermost hover icon, so
					// the shell's busy pointer shows over the canvas only through it.
					val restingCursor = LocalRestingPointerIcon.current
					var panning by remember(areaId) { mutableStateOf(false) }
					var overlap by remember(areaId) { mutableStateOf<OverlapState?>(null) }
					// Where the pointer last was in this area, tracked at the HOST rather than inside a gizmo
					// overlay.  A pointer-addressed command (Alt+Q switch-object, rip, select-linked) has to
					// know where the cursor is, and a gizmo overlay holding that knowledge would not mount
					// in the very states those commands exist to escape - Edit mode with every selected
					// drawable behind a hidden ancestor, say.  Tracked here, it survives them.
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
									.pointerInput(areaId) {
										viewportNavigation(service, areaId, session) { panning = it }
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
							// Alt+Q over a stack: picking a row switches the edited mesh, the posed lattice, or onto a
							// bone (never the object selection alone - that follows inside the switch).  Both gizmos
							// ask through it, the element gizmo over what it edits and the whole-object one while bones
							// are posed.
							val requestSwitchOverlap: (Offset, List<ObjectPickCandidate>) -> Unit = { position, candidates ->
								overlap = overlapStateFrom(service, session.model.value, position, candidates) { target -> session.switchOwnerTo(target) }
							}
							// The element gizmo of Edit and Pose mode over the puppet image: the element selection, the
							// modal transforms, and their chrome; the mesh or cage itself is in the image (the overlays
							// published above).  It self-gates on a mode that edits elements with something in the
							// session, so it is inert (and passes input through) otherwise.  It projects with the DISPLAYED
							// frame's camera, not the live one: the raster lands a few frames behind, and the frame's
							// camera keeps the chrome glued to it during pan and zoom.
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
							// The whole-object gizmo: the exclusive sibling of the element gizmo (each self-gates).  It
							// owns the whole primary-button surface wherever whole objects are selected - Object mode,
							// and Pose mode while bones are posed: the click pick (including the Alt overlap popup), the
							// un-armed box drag, the armed box / circle tools, and in Object mode G / S / R.  Same
							// frame-camera projection as the element gizmo so the affordance stays glued to the art.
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
							// The Zoom Region overlay sits on top of the gizmo so it captures the drag in Edit mode
							// too; it self-gates on the session's armed-area flag, so it is inert (and passes input
							// through) in every other area and whenever Zoom Region is not armed.
							ViewportRegionOverlay(
								areaId = areaId,
								service = service,
								session = session,
								camera = camera,
								widthPx = widthPx,
								heightPx = heightPx,
							)
							// The relation-pick overlay sits above the gizmos so an armed eyedropper claims the
							// click before Object mode's pick would change the selection.  It self-gates on the
							// shell's pick slot, so it is inert (and passes input through) whenever none is armed.
							// Its Alt stack opens the same popup, whose row binds the pick and selects nothing.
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
							// The 2D cursor marker: a control's world-anchored marker (not HUD chrome), so it
							// draws in its own layer above the gizmo chrome and below the HUD text.  Locked to
							// the frame camera like every world-anchored overlay drawing.
							Cursor2dOverlay(
								session = session,
								camera = image?.camera,
								widthPx = widthPx,
								heightPx = heightPx,
							)
							// The HUD layer draws topmost (the modal-op status badge, the active-mesh info chip,
							// and the zoom readout).  It installs no pointer input, so it never steals a gesture
							// from the overlays below.  The zoom readout takes the LIVE camera - the wheel
							// updates it immediately, where the frame camera lags the raster.  The near-cursor
							// notices and the radial pie menus render at the SHELL level
							// (ShellCursorOverlays.kt): one instance above the whole area tree, escaping this
							// viewport's clipped bounds.
							ViewportHudOverlay(
								areaId = areaId,
								session = session,
								liveCamera = camera,
							)
						}
					}
				}
			}
		// The render-sync seam the UV editor's modal previews stream through: preview pushes go straight
		// to the render thread (transient, like the Edit overlay's own setModel calls), and resync
		// restores the session's committed model after a cancel / teardown.
		// Created once per service/session with the host above, so its preview state lives as long as the
		// handle every surface reads it through.
		val renderSync =
			object : PuppetRenderSync {
				// Published to the composition as well as the render thread, so a UV area that is not the
				// one being dragged in follows the gesture instead of waiting for the commit.
				private val previewState = mutableStateOf<PuppetModel?>(null)

				override val preview: State<PuppetModel?> get() = previewState

				override fun previewModel(model: PuppetModel) {
					previewState.value = model
					service.setModel(model)
				}

				override fun previewPose(forms: DeformerFormOverrides) {
					service.setPosePreview(forms)
				}

				override fun resync() {
					// Cleared before the renderer is restored: a surface reading the preview must never be
					// left holding one the renderer has already dropped.
					previewState.value = null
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

/**
 * The viewport pointer loop: middle-mouse drag pans (grab) and the wheel zooms toward the cursor (Shift for
 * the coarse step).  Picking is NOT handled here - the mode's gizmo overlay above owns the primary button.
 *
 * @param PuppetViewportService service The render service to drive.
 * @param String areaId The area this viewport hosts.
 * @param EditorSession session The session whose armed tools gate this layer.
 * @param Function setPanning Reports whether a middle-mouse pan is in progress (drives the grab cursor).
 * @note This loop stamps NOTHING about where the pointer is.  Every workspace leaf carries that (see
 *   stampsHoveredSurface), and commands resolve their area from it at dispatch; a viewport-only second
 *   answer here would disagree with that one the moment the pointer moved to another space, so there is
 *   deliberately none.
 */
private suspend fun PointerInputScope.viewportNavigation(
	service: PuppetViewportService,
	areaId: String,
	session: EditorSession,
	setPanning: (Boolean) -> Unit,
) {
	awaitPointerEventScope {
		var panAnchor: Offset? = null

		while (true) {
			val event = awaitPointerEvent()
			val change = event.changes.firstOrNull() ?: continue

			// THIS AREA'S modal operator (G / S / R), armed Box / Circle select tool, or armed Zoom Region
			// - or an in-flight un-armed box drag (area-less: pointer capture pins its events to the
			// dragging overlay) - owns the pointer: the overlay above consumes the event, but this
			// navigation layer does not check isConsumed, so it must skip pan / zoom explicitly -
			// otherwise a Circle MMB-erase would also pan, its wheel-resize would also zoom, and an
			// object G / S / R grab would pan.  A gesture latched in ANOTHER area does not block: its
			// events never reach here, so this area keeps panning and zooming during it (Blender
			// parity).
			if (session.gestureOwnsAreaPointer(areaId)) {
				continue
			}

			when (event.type) {
				PointerEventType.Scroll -> {
					val shiftHeld = event.keyboardModifiers.isShiftPressed
					// AWT reroutes Shift+wheel into a horizontal scroll (the delta arrives in x with y
					// zero), so the coarse step's own modifier would hide the wheel motion - read the x
					// delta when Shift is held.  Sign convention matches y (wheel up = negative).
					val scrollSteps =
						if (change.scrollDelta.y != 0f) {
							change.scrollDelta.y
						} else if (shiftHeld) {
							change.scrollDelta.x
						} else {
							0f
						}

					if (scrollSteps != 0f) {
						// One step per notch (wheel up = negative = zoom in); Shift selects the coarse step.
						service.zoomAtCursor(
							areaId,
							zoomIn = scrollSteps < 0f,
							coarse = shiftHeld,
							cursorXpx = change.position.x,
							cursorYpx = change.position.y,
						)
						change.consume()
					}
				}

				else -> {
					if (event.buttons.isTertiaryPressed) {
						if (panAnchor == null) {
							setPanning(true)
						}

						val anchor = panAnchor

						if (anchor != null) {
							val delta = change.position - anchor

							if (delta != Offset.Zero) {
								service.pan(areaId, delta.x, delta.y)
							}
						}

						panAnchor = change.position
						change.consume()
					} else {
						if (panAnchor != null) {
							setPanning(false)
						}

						panAnchor = null
					}
				}
			}
		}
	}
}