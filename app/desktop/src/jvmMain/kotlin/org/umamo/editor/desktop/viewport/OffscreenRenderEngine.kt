package org.umamo.editor.desktop.viewport

import kotlinx.coroutines.Deferred
import org.lwjgl.opengl.GL11
import org.umamo.format.raster.RasterImage
import org.umamo.render.ContentBounds
import org.umamo.render.FrameBackdrop
import org.umamo.render.LayerDrawPlan
import org.umamo.render.PuppetTextures
import org.umamo.render.SupersampledSurface
import org.umamo.render.ViewportCamera
import org.umamo.render.gl.GlRenderDevice
import org.umamo.render.puppet.ModelUpdateKind
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.storage.UmamoLog
import org.umamo.ui.viewport.AreaOverlays
import org.umamo.ui.viewport.AtlasPageBinding
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.UvSceneContent

/*
 * The desktop render engine.  This file is the GL-owning wiring: the thread, the context, the renderer
 * and its surface, the hand-off state the thread keeps, and the loop that runs one tick's four steps in
 * order.  Its parts:
 *   - EngineRenderInputs.kt: the render inputs the UI thread publishes, with their change detection
 *     and the two render versions the loop folds into per-area freshness.
 *   - AtlasPairingDecision.kt: the pure rule pairing a published model with the pages composed for it.
 *   - PoseHandoff.kt: the pure rule for whether a tick's hand-off must also rebuild the pose.
 *   - CanvasReframeRule.kt: the pure rule for when a canvas change refits the views of the puppet.
 *   - AreaFreshness.kt: the resize throttle, the size observation, and the pure fresh / deferred /
 *     render decision per area.
 *   - SceneContentBounds.kt: the rectangle an area's fit frames, per scene kind.
 *   - PlacementGhostRule.kt: the pure rule for when a UV area's placement preview drops its ghost.
 *   - FrameReadbackQueue.kt: the asynchronous read-backs in flight and their publication to the slots.
 *   - SnapshotQueue.kt: the image captures the UI thread asks for, served between frames.
 *   - FirstFrameDump.kt: the UMAMO_DUMP_PNG developer dump.
 * The areas, their cameras, and the registry the loop walks are ViewportAreaRegistry.kt; the facade
 * that composes all of this with the picker is OffscreenPuppetService.kt.
 */

/**
 * Framebuffer pixels per display pixel while supersampling is on: the whole pipeline renders 2x and
 * box-downscales on resolve.  Supersampling off collapses the scale to 1.
 */
internal const val RENDER_SUPERSAMPLE = 2

/** Idle poll when nothing changed and no read-back is in flight (about 60 Hz wake to pick up new params). */
private const val IDLE_MILLIS = 16L

/** Short poll while a read-back is in flight, so its result is collected with low latency. */
private const val BUSY_MILLIS = 1L

/**
 * Dedicated daemon render thread owning the GL context, [PuppetRenderer], supersample surface, and
 * async PBO read-back queue.  Everything from [renderLoop] down runs on the render thread; callers
 * use [start], [dispose], [requestSnapshot], and the CPU-only reads on [puppetRenderer].
 *
 * @param PuppetModel    puppet   The rig to render.
 * @param PuppetTextures textures The atlas page(s) the renderer uploads at initGl: the same instance [inputs]
 *                                was built over, so the applied binding it seeds tags the pages actually resident.
 * @property LiveParams           liveParams The shared parameter hand-off (drives re-render on change).
 * @property ViewportAreaRegistry registry   The area slots this engine renders and fits.
 * @property EngineRenderInputs   inputs     The render inputs the UI thread pushes, read each frame.
 */
internal class OffscreenRenderEngine(
	puppet: PuppetModel,
	textures: PuppetTextures,
	private val liveParams: LiveParams,
	private val registry: ViewportAreaRegistry,
	private val inputs: EngineRenderInputs,
) {
	// The GL backend the renderer draws through; render-thread-owned, like every GL object here.
	private val device = GlRenderDevice()

	// The renderer and its GL handles, owned by the render thread.  What each frame draws beyond the scene
	// (the grid lines, the world axes, the mesh overlay, the wireframe) is each area's own, handed over per render.
	private val renderer = PuppetRenderer(puppet, textures, device)

	/** The shared renderer, exposed so the facade can build the CPU picker over its pickGeometry()/drawnOrder(). */
	val puppetRenderer: PuppetRenderer
		get() = renderer

	private val context = createOffscreenGlContext()

	// The supersampled draw + display-size resolve target pair, device-owned and backend-neutral.
	private val surface = SupersampledSurface(device, RENDER_SUPERSAMPLE)

	// The read-backs in flight, issued per area render and collected front-first each tick.  Render-thread only.
	private val readbacks = FrameReadbackQueue(device)

	// The image captures the UI thread has asked for, served between frames and answered null at shutdown.
	private val snapshots = SnapshotQueue()

	// The UMAMO_DUMP_PNG developer dump, render-thread-owned like the frames it reads.
	private val firstFrameDump = FirstFrameDump()

	@Volatile
	private var running = true

	// The one gate the capture loop polls between captures and a capture polls between its tiles, so a
	// shutdown stops either at its next step.
	private val stillRunning: () -> Boolean = { running }

	// Which UV scenes the renderer keeps per tick: an area still registered and still showing a UV surface.
	private val isLiveUvArea: (String) -> Boolean = { areaId -> registry.areas[areaId]?.scene == RenderScene.UvScene }

	// Daemon so it can never block JVM exit; clean teardown still happens via dispose() -> join.
	private val renderThread = Thread({ renderLoop() }, "umamo-offscreen-gl").apply { isDaemon = true }

	// --- Hand-off state (render-thread only after start()) ---

	// The pair the render thread has actually applied; read by the UV fit path (contentBoundsFor) and the
	// placement ghost rule (placementToDraw), which also run on the render thread.  Seeded from the inputs'
	// construction-time pair, whose pages are the ones initGl uploads, so the loop's first tick applies
	// nothing unless a binding was pushed before the thread started.
	private var appliedAtlasBinding: AtlasPageBinding = inputs.initialAtlasBinding

	// The pose inputs the renderer last posed with, each compared by identity: all five are swapped
	// wholesale on the UI thread, so a reference change is exactly "something moved".
	private var lastParams: Map<ParameterId, Float>? = null
	private var lastOverrides: Map<KeyableTarget, ChannelValue>? = null
	private var lastFormOverrides: DeformerFormOverrides? = null
	private var lastFormPreview: DeformerFormOverrides? = null
	private var lastShown: Set<DrawableId>? = null

	// The model the renderer was last pointed at, and the artwork mapping it was last handed.
	private var lastModel: PuppetModel? = null
	private var lastLayerPlan: LayerDrawPlan? = null

	// The pose version: bumped whenever the renderer re-poses, takes up a new model, or takes up new pages,
	// so every puppet area re-renders once.
	private var paramsVersion = 0L

	/** Starts the render thread (call once). */
	fun start() {
		renderThread.start()
	}

	/** Stops the render thread and releases the GL context.  Blocks briefly to join. */
	fun dispose() {
		running = false
		renderThread.join(2000)
		snapshots.close()
	}

	/**
	 * Queues an image capture of the current pose for the render thread, which takes it up between frames
	 * with the latest model, pages, artwork, shown set, and pose applied.
	 *
	 * Always completes: with the premultiplied pixels, or with null when the render thread cannot serve it
	 * (a shutdown racing the request still sweeps it up - see [SnapshotQueue.request]).
	 *
	 * @param ViewportCamera camera   The capture's camera.
	 * @param Int            width    The image width in pixels.
	 * @param Int            height   The image height in pixels.
	 * @param FrameBackdrop  backdrop What the puppet is drawn over.
	 * @param AreaOverlays   overlays The grid geometry, and the grid lines and axes a grid backdrop draws.
	 * @return Deferred<RasterImage?> The premultiplied pixels, top row first, or null.
	 */
	fun requestSnapshot(camera: ViewportCamera, width: Int, height: Int, backdrop: FrameBackdrop, overlays: AreaOverlays): Deferred<RasterImage?> =
		snapshots.request(camera, width, height, backdrop, overlays)

	/**
	 * The render thread body: create the context, then loop - collect finished read-backs, hand the
	 * renderer what was published, serve the captures, render the changed areas, and idle when there is
	 * nothing to do.
	 */
	private fun renderLoop() {
		if (!context.createAndMakeCurrent()) {
			UmamoLog.warn("[GL] offscreen context unavailable (${context.backendName}): ${context.failureReason() ?: "no reason given"}; viewport will stay blank")
			// The context releases what a failed attempt made; this is the engine's own guarantee that the thread
			// ends holding nothing, whatever backend it ran.
			context.destroy()
			snapshots.close()

			return
		}

		UmamoLog.info("[GL] offscreen via ${context.backendName}: ${context.describeContext()}")

		try {
			renderer.initGl()
			warnOversizedPages(appliedAtlasBinding.textures)

			while (running) {
				readbacks.collect(registry.areas)
				applyHandoffs()
				// Captures run after the hand-offs, so each one shows exactly the state the areas are about
				// to render.
				serveSnapshots()
				val pendingWork = scheduleAreas()

				if (!pendingWork) {
					Thread.sleep(IDLE_MILLIS)
				} else if (readbacks.hasPending) {
					Thread.sleep(BUSY_MILLIS)
				}
			}
		} finally {
			teardown()
		}
	}

	/**
	 * Logs each page of [textures] past this GPU's texture limit, which the renderer uploads scaled down, so a
	 * soft viewport on a small GPU is explained in the log.
	 *
	 * @param PuppetTextures textures The page set just handed to the renderer.
	 */
	private fun warnOversizedPages(textures: PuppetTextures) {
		val maxEdge = device.maxTextureSize()

		for ((pageIndex, page) in textures.atlases.withIndex()) {
			if (page.width > maxEdge || page.height > maxEdge) {
				UmamoLog.warn("[GL] atlas page ${pageIndex + 1} is ${page.width}x${page.height}, past this GPU's $maxEdge px texture limit; the viewport shows it scaled down")
			}
		}
	}

	/**
	 * Hands the renderer what the UI thread published since the last tick, bumping [paramsVersion] for each
	 * hand-off that changes what the puppet areas show.
	 */
	private fun applyHandoffs() {
		val params = liveParams.values
		val shown = inputs.shownDrawables
		// Pages and model apply as a consistent PAIR - the decision itself is pure and tested
		// (resolveAtlasPairing); this block only carries it out.
		val pairing = resolveAtlasPairing(inputs.model, inputs.atlasBinding, appliedAtlasBinding, lastModel)
		val orderModel = pairing.orderModel
		pairing.applyBinding?.let { binding ->
			// Freshness bumps happen at apply, not publish, so an area cannot stamp itself fresh over old pixels.
			renderer.setAtlasPages(binding.textures)
			warnOversizedPages(binding.textures)
			appliedAtlasBinding = binding
			paramsVersion++
			inputs.doAtlasRenderBump()
		}
		// The artwork hand-off, on the render thread where the uploads belong.  The mapping is
		// compared by identity: it is published whole, so a new reference IS the change.
		var artworkApplied = false
		val layerPlan = inputs.sourceLayerPlan

		if (layerPlan !== lastLayerPlan) {
			renderer.setSourceLayerPlan(layerPlan)
			lastLayerPlan = layerPlan
			artworkApplied = true
		}

		// Drain all queued batches so chunked deliveries are never stranded on the atlas.
		while (true) {
			val batch = inputs.pollRasterBatch() ?: break
			renderer.deliverSourceLayerRasters(batch)
			artworkApplied = true
		}

		// Bump at apply, matching page bindings, so areas cannot stamp fresh over outgoing artwork.
		if (artworkApplied) {
			paramsVersion++
		}

		// Rebuild pose/draw-list when any pose input, visibility set, or structural model change arrives.
		// All maps are replaced wholesale, so reference inequality detects changes.
		val overrides = liveParams.channelOverrides
		val formOverrides = liveParams.formOverrides
		val formPreview = liveParams.formPreview
		val modelChanged = orderModel !== lastModel
		val formsChanged = formOverrides !== lastFormOverrides || formPreview !== lastFormPreview
		val poseInputsChanged = params !== lastParams || overrides !== lastOverrides || formsChanged || shown !== lastShown

		if (poseInputsChanged || modelChanged) {
			renderer.setShownDrawables(shown)
			var modelUpdate: ModelUpdateKind? = null

			if (modelChanged) {
				// Re-point the renderer at the edited model so the next setPose re-derives the draw order
				// and (for a deformer reparent) the deform chain.
				modelUpdate = renderer.updateModel(orderModel)

				if (canvasChangeReframes(lastModel, orderModel)) {
					registry.refitPuppetViews()
				}

				lastModel = orderModel
			}

			if (poseFollowsHandoff(poseInputsChanged, modelUpdate)) {
				renderer.setPose(params, overrides, formOverrides + formPreview)
			}

			lastParams = params
			lastOverrides = overrides
			lastFormOverrides = formOverrides
			lastFormPreview = formPreview
			lastShown = shown
			paramsVersion++
		}
	}

	/**
	 * Serves every queued image capture with the state just handed to the renderer.  A capture applies the
	 * grid geometry and the frame overlays its request carries - the exporting area's - the same way an area
	 * render does; the renderer's camera, scale, and selection are left as the capture found them, and every
	 * area render sets its own anyway.
	 */
	private fun serveSnapshots() {
		snapshots.serve(stillRunning) { camera, width, height, backdrop, overlays ->
			renderer.setGrid(inputs.gridColors, overlays.grid.scale, overlays.grid.subdivisions)
			renderer.renderSnapshot(camera, width, height, backdrop, shouldContinue = stillRunning, overlays = overlays.frame)
		}
	}

	/**
	 * Walks the registered areas and renders each one whose last frame no longer covers what it shows,
	 * at the scale its size's motion allows.
	 *
	 * @return Boolean True when a read-back is in flight or was just issued, so the loop keeps its short
	 *                 poll; false lets it idle.
	 */
	private fun scheduleAreas(): Boolean {
		var pendingWork = readbacks.hasPending
		val nowNanos = System.nanoTime()
		val settleScale = if (inputs.supersampleEnabled) RENDER_SUPERSAMPLE else 1
		// With supersampling off both scales collapse to 1, so supersampleWhileResizing is
		// inert by construction (the preferences UI disables its checkbox to say so).
		val interactiveScale = if (inputs.supersampleWhileResizing) settleScale else 1
		val tick = RenderTick(paramsVersion, settleScale, interactiveScale, nowNanos)
		// A UV area that closed, or now shows the puppet, gives its overlay store and buffers back.
		renderer.retainUvScenes(isLiveUvArea)

		for ((areaId, slot) in registry.areas) {
			val width = slot.width
			val height = slot.height

			if (width <= 0 || height <= 0) {
				continue
			}

			// Before the in-flight gate: a size that changes during a read-back still restarts the
			// settle window.
			observeAreaSize(slot, width, height, nowNanos)

			if (slot.inFlight) {
				pendingWork = true

				continue // one read-back per area in flight; coalesces a flurry of slider moves
			}

			// Establish or refit the camera now that the size is known - the render thread owns the
			// content bounds; the registry restores a remembered camera or fits fresh, and swaps a UV
			// area's view when the page or layer it shows has changed.
			val camera = registry.establishCamera(slot, areaId, width, height) { scene, content -> contentBoundsFor(scene, content) }

			// The decision is pure and tested (decideAreaRender); this block only carries it out.
			// The render versions are read here, per area, so a bump landing mid-pass reaches the areas
			// judged after it.
			when (val decision = decideAreaRender(slot, width, height, camera, tick, inputs.puppetRenderBump, inputs.atlasRenderBump)) {
				AreaRenderDecision.Fresh -> {
					continue
				}

				AreaRenderDecision.Deferred -> {
					// Do not set pendingWork: sleeping IDLE_MILLIS avoids busy-spinning while still meeting settle/throttle windows.
					continue
				}

				is AreaRenderDecision.Render -> {
					if (width != slot.renderedWidth || height != slot.renderedHeight) {
						slot.resizeRenderNanos = nowNanos
					}

					issueRender(areaId, slot, width, height, camera, decision.scale)
					pendingWork = true
				}
			}
		}

		return pendingWork
	}

	/**
	 * Renders [slot] at [width] x [height] into the supersampled draw target, box-downscales it into the
	 * resolve framebuffer, then kicks off an asynchronous read-back gated by a fence.  Marks the slot
	 * in-flight; the result is posted later by [FrameReadbackQueue.collect].
	 *
	 * @param String         areaId      The area's id.
	 * @param AreaSlot       slot        The area being rendered.
	 * @param Int            width       The render width in pixels.
	 * @param Int            height      The render height in pixels.
	 * @param ViewportCamera camera      The view to project through.
	 * @param Int            renderScale Framebuffer pixels per display pixel for THIS render: the settle scale for
	 *                                   a still frame, the interactive scale while the size is in motion.
	 */
	private fun issueRender(
		areaId: String,
		slot: AreaSlot,
		width: Int,
		height: Int,
		camera: ViewportCamera,
		renderScale: Int,
	) {
		val renderWidth = width * renderScale
		val renderHeight = height * renderScale

		val drawTarget = surface.ensure(width, height, renderScale)

		// Supersample: render the whole pipeline (puppet, clip masks, grid) into the renderScale x draw
		// buffer, then box-downscale to display size on resolve.  The camera zoom and the grid line width scale
		// by the same factor so framing and backdrop are unchanged after the downscale.  The resolve target
		// is display-size whatever the scale, so read-back consumers never see the quality switch.
		renderer.setRenderScale(renderScale.toFloat())

		// Capture the render versions applied to this render so the freshness stamp below matches what was
		// actually drawn; a change after this point bumps them again and re-renders next iteration.
		val puppetRenderBumpDone = inputs.puppetRenderBump
		val atlasRenderBumpDone = inputs.atlasRenderBump

		// Read once, drawn and stamped from the same value, like the UV content below: the area's grid geometry
		// and the overlays its frame draws.
		val overlays = slot.overlays
		renderer.setGrid(inputs.gridColors, overlays.grid.scale, overlays.grid.subdivisions)
		renderer.setSelection(inputs.selection)
		renderer.setActiveSelection(inputs.activeSelection)
		// Read after versions so a publish landing mid-render leaves this area stale for the next pass.
		renderer.setMeshOverlay(inputs.meshOverlay)
		renderer.setDeformerOverlay(inputs.deformerOverlay)
		renderer.setEditDirectOverlay(inputs.editDirectOverlay)
		renderer.setMeshOverlayPalette(inputs.meshOverlayPalette)

		// The shown set is applied in the hand-off's pose block (before setPose filters the draw list by it).
		renderer.setSelectionHighlightColor(inputs.highlightRed, inputs.highlightGreen, inputs.highlightBlue)
		renderer.setActiveSelectionHighlightColor(inputs.activeHighlightRed, inputs.activeHighlightGreen, inputs.activeHighlightBlue)
		renderer.setCamera(camera.copy(zoom = camera.zoom * renderScale))

		// Read once, drawn and stamped from the same value: re-reading slot.uvContent between the draw and
		// the stamp below would let a switch land in between and mark the frame fresh for content it does
		// not show.
		val uvContent = slot.uvContent

		when (slot.scene) {
			RenderScene.Puppet2D -> {
				renderer.render(drawTarget, renderWidth, renderHeight, overlays = overlays.frame)
			}

			// A UV area draws its flat surface and the overlay its content carries instead; the pose / selection /
			// shown state pushed above are harmless no-ops for it (no UV draw reads any of them).  The overlay's
			// positions upload into the area's own store, keyed by the area id.
			RenderScene.UvScene -> {
				when (uvContent) {
					// An atlas page the engine already uploaded, addressed by index.
					// Its placement preview goes through the ghost rule against the pages applied right now.
					is UvSceneContent.AtlasPage -> {
						renderer.renderAtlasPage(
							drawTarget,
							uvContent.pageIndex,
							renderWidth,
							renderHeight,
							areaId,
							uvContent.overlay,
							placementToDraw(uvContent.placement, appliedAtlasBinding.atlas),
							overlays.frame,
						)
					}

					// Artwork the engine has never uploaded, so the renderer takes the pixels rather than an
					// index and caches the texture it makes from them.
					is UvSceneContent.SourceLayer -> {
						renderer.renderUnderlayImage(drawTarget, uvContent.image, renderWidth, renderHeight, areaId, uvContent.overlay, overlays.frame)
					}

					null -> {
						renderer.renderAtlasPage(drawTarget, null, renderWidth, renderHeight, areaId, null, null, overlays.frame)
					}
				}
			}
		}

		surface.resolve()

		// A synchronous client read-back; safe here because no PBO is bound yet.
		firstFrameDump.dumpOnce(device, surface.resolveTarget, width, height)

		// Bind the frame to the camera it was rendered at (the plain, non-supersampled camera), so the gizmo
		// chrome projects against it and stays glued to the raster during pan and zoom.  The resolve target
		// is capacity-sized (grow-only), so the read-back covers only the used region.
		readbacks.issue(device.beginReadback(surface.resolveTarget, width, height), areaId, camera)
		slot.inFlight = true
		slot.renderedWidth = width
		slot.renderedHeight = height
		slot.renderedScale = renderScale
		slot.renderedParamsVersion = paramsVersion
		slot.renderedCamera = camera
		slot.puppetRenderBumpDone = puppetRenderBumpDone
		slot.atlasRenderBumpDone = atlasRenderBumpDone
		slot.renderedUvContent = uvContent
		slot.renderedOverlays = overlays
	}

	/**
	 * Releases everything the render thread owns, in the one order that is safe.  Captures are answered
	 * before any GL teardown, which can itself throw: a caller awaiting one must hear back however this
	 * thread ends.  Then one glFinish, the disposers, and the context last.
	 */
	private fun teardown() {
		snapshots.close()
		// Single barrier before deleting GL objects so driver threads finish any in-flight copies.
		GL11.glFinish()
		// Abandon in-flight read-backs (the fences/staging are freed through the device); the surface
		// targets go the same way.  The context is destroyed last.
		readbacks.cancelAll()
		// The renderer's own device objects.  Source artwork and underlay images are created and
		// destroyed across its life rather than uploaded once, so they need releasing explicitly
		// rather than being left to die with the context.
		renderer.disposeGl()
		inputs.clearRasterBatches()
		surface.dispose()
		context.destroy()
	}

	/**
	 * The content rectangle an area's camera fits, resolved over the renderer's rest-pose bounds and the
	 * pages actually applied - see [sceneContentBounds].  Takes the kind and content the registry read
	 * rather than re-reading the slot, so the rectangle is of the surface the camera is filed under.
	 * Render thread only (reads the renderer's bounds and the applied binding).
	 *
	 * @param RenderScene     scene     The area's kind.
	 * @param UvSceneContent? uvContent What a UV-editor area shows; null for a puppet area.
	 * @return ContentBounds The rectangle to fit.
	 */
	private fun contentBoundsFor(scene: RenderScene, uvContent: UvSceneContent?): ContentBounds =
		sceneContentBounds(scene, uvContent, { renderer.contentBounds() }, appliedAtlasBinding.textures)
}