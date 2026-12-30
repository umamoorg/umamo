package org.umamo.editor.desktop.viewport

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.umamo.render.ContentBounds
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.DeformerId
import org.umamo.ui.viewport.AreaCameraKey
import org.umamo.ui.viewport.AreaOverlays
import org.umamo.ui.viewport.CameraSurface
import org.umamo.ui.viewport.RenderedFrame
import org.umamo.ui.viewport.UvSceneContent
import org.umamo.ui.viewport.withHoveredDeformer
import java.util.concurrent.ConcurrentHashMap

/**
 * Which content an area renders: the posed puppet (2D viewport), or the UV editor's flat surface.
 *
 * WHICH flat surface - a packed atlas page or a source layer's artwork - is not recorded here.  That
 * belongs to [AreaSlot.uvContent], which carries the kind together with its payload; splitting it
 * across two fields would let a switch be observed half applied.
 */
internal enum class RenderScene {
	Puppet2D,
	UvScene,
}

/** The surface a scene's camera frames, which is what a remembered camera is keyed by beside its area. */
internal val RenderScene.cameraSurface: CameraSurface
	get() =
		when (this) {
			RenderScene.Puppet2D -> CameraSurface.Viewport
			RenderScene.UvScene -> CameraSurface.Uv
		}

/**
 * Which flat surface a UV-editor camera frames: one atlas page, or one source layer.  A view of one means
 * nothing over another - a page of thousands of texels and a layer of a few hundred share only their
 * origin - so a UV-editor area keeps a view per surface.
 */
internal sealed interface UvSurfaceId {
	/**
	 * An atlas page, by index.
	 *
	 * @property Int? pageIndex The page, or null for the untextured fallback's unit square.
	 */
	data class Page(val pageIndex: Int?) : UvSurfaceId

	/**
	 * A source layer, by its key in the document's source-art store.
	 *
	 * @property String layerKey The layer's key.
	 */
	data class Layer(val layerKey: String) : UvSurfaceId
}

/** The surface this content shows: its identity, never its pixels, so a re-decoded layer is the same surface. */
internal val UvSceneContent.surfaceId: UvSurfaceId
	get() =
		when (this) {
			is UvSceneContent.AtlasPage -> UvSurfaceId.Page(pageIndex)
			is UvSceneContent.SourceLayer -> UvSurfaceId.Layer(layerKey)
		}

/**
 * A camera together with the UV surface it frames, published as ONE value so the two cannot tear: a pan on the
 * UI thread racing a surface switch on the render thread can lose one update at worst, never file a view under
 * the wrong surface.
 *
 * @property ViewportCamera camera  The pan / zoom.
 * @property UvSurfaceId?   surface The UV surface it frames, or null for a puppet area's view of the world.
 */
internal data class FramedCamera(val camera: ViewportCamera, val surface: UvSurfaceId?)

/**
 * What a UV-editor view is remembered under for the session: one area showing one surface.
 *
 * @property String      areaId  The hosting leaf's area id.
 * @property UvSurfaceId surface The page or layer the view frames.
 */
internal data class AreaUvSurfaceKey(val areaId: String, val surface: UvSurfaceId)

/**
 * The rectangle a UV-editor fit frames: the shown surface, widened to take in every shown mesh that reaches
 * past it.  A placement moved off the page carries its islands with it, and a fit that only knew the page
 * would frame everything but the thing just moved.
 *
 * @param ContentBounds  surfaceBounds The shown surface's rectangle.
 * @param ContentBounds? islandExtent  The shown meshes' bounds, or null for none.
 * @return ContentBounds The union of the two.
 */
internal fun uvFitBounds(surfaceBounds: ContentBounds, islandExtent: ContentBounds?): ContentBounds {
	if (islandExtent == null) {
		return surfaceBounds
	}

	val minX = minOf(surfaceBounds.minX, islandExtent.minX)
	val minY = minOf(surfaceBounds.minY, islandExtent.minY)
	val maxX = maxOf(surfaceBounds.minX + surfaceBounds.width, islandExtent.minX + islandExtent.width)
	val maxY = maxOf(surfaceBounds.minY + surfaceBounds.height, islandExtent.minY + islandExtent.height)

	return ContentBounds(minX, minY, maxX - minX, maxY - minY)
}

/** The camera and pixel size of a registered area, resolved for a CPU pick.  Null-camera areas do not appear. */
internal data class AreaView(val camera: ViewportCamera, val width: Int, val height: Int)

/**
 * Per-area render state, shared between the UI thread ([ViewportAreaRegistry]) and the render thread
 * ([OffscreenRenderEngine]).  Field-ownership contract:
 *
 *   - The @Volatile fields are written by the UI thread and read by the render thread (a volatile publish of
 *     immutable values or plain scalars): scene, uvContent, uvIslandExtent, overlays, width, height,
 *     refitRequested.
 *     framing is written by both: the UI thread's pan / zoom and the render thread's establish, each
 *     replacing the whole value.
 *   - imageState / cameraState are thread-safe StateFlows; either thread may set them.
 *   - refCount is touched only on the UI thread (register/unregister run as composition effects).
 *   - The remaining plain fields (inFlight, rendered*, *RenderBumpDone) are render-thread-only bookkeeping.
 */
internal class AreaSlot {
	// Whether this area renders the posed puppet or the UV editor's flat surface.  Set by whichever
	// registration claimed the slot last (register vs registerUvScene): switching an area's editor type in
	// place registers the new space before the old one releases, so a live slot CAN change kind.  WHICH
	// flat surface is carried by uvContent below.  UI thread writes, render thread reads - a volatile publish.
	@Volatile
	var scene: RenderScene = RenderScene.Puppet2D

	// Published as one reference so the render thread never observes a torn kind/payload switch.
	@Volatile
	var uvContent: UvSceneContent? = null

	// Written before uvContent and read after it so new content sees its matching extent.
	@Volatile
	var uvIslandExtent: ContentBounds? = null

	// What the area draws beyond its scene: its grid geometry and its frame's overlays (grid lines, axes, mesh
	// overlay, wireframe).  One volatile publish of one immutable value, compared by VALUE for freshness, so a toggle
	// re-renders this area alone and never counts against the others.  The editor's defaults until the area's
	// host pushes its own, which it does as it registers.
	@Volatile
	var overlays: AreaOverlays = AreaOverlays.Default

	@Volatile
	var width: Int = 0

	@Volatile
	var height: Int = 0
	val imageState = MutableStateFlow<RenderedFrame?>(null)

	// The per-area camera (pan/zoom) with the UV surface it frames. null until the render thread computes the
	// initial fit (it needs the area size + content bounds); thereafter each pan / zoom swaps in a new immutable
	// value (a volatile publish), and the render thread swaps it again when a UV area's shown surface is no
	// longer the one it frames. cameraState mirrors the camera for the overlay readout.
	@Volatile
	var framing: FramedCamera? = null

	/** The area's current pan / zoom, or null before the first fit. */
	val camera: ViewportCamera?
		get() = framing?.camera

	// Set by the Fit command (UI thread), cleared by the render thread, which then recomputes a fresh fit
	// (ignoring any remembered camera).  A flag rather than camera=null so the old view shows until the refit
	// lands, and so refit beats the workspace-restore path.
	@Volatile
	var refitRequested: Boolean = false
	val cameraState = MutableStateFlow<ViewportCamera?>(null)

	// Ref-counted because tree collapse briefly overlaps register(new) and unregister(old) for the same id.
	var refCount: Int = 0

	// Render-thread-only bookkeeping (no synchronization needed).
	var inFlight: Boolean = false
	var renderedWidth: Int = -1
	var renderedHeight: Int = -1
	var renderedParamsVersion: Long = -1
	var renderedCamera: ViewportCamera? = null
	var puppetRenderBumpDone: Long = -1
	var atlasRenderBumpDone: Long = -1
	var renderedUvContent: UvSceneContent? = null
	var renderedOverlays: AreaOverlays? = null

	// Render-thread-only resize-throttle bookkeeping: the last size the loop observed, when it last
	// changed, when the last resize-driven render was issued (all System.nanoTime), and the
	// supersample scale of the last issued render (a 1x interactive frame stays size-stale so the
	// settle pass re-renders it at full quality).
	var observedWidth: Int = 0
	var observedHeight: Int = 0
	var sizeChangedNanos: Long = 0L
	var resizeRenderNanos: Long = 0L
	var renderedScale: Int = -1
}

/**
 * Owns the registered viewport areas and their cameras.  The register/resize/camera-navigation surface runs
 * on the UI thread; [OffscreenRenderEngine] iterates the same [areas] map on the render thread and calls
 * [establishCamera] to fit newly-sized areas.  The shared state is safe across the two threads: the slot map
 * is a ConcurrentHashMap, per-area hand-off fields are @Volatile, and the camera flows are StateFlows.
 */
internal class ViewportAreaRegistry {
	/** The registered areas, keyed by stable area id.  Iterated by the render engine; mutated by the UI thread. */
	val areas = ConcurrentHashMap<String, AreaSlot>()

	// Cameras retained across workspace switches, keyed by area and surface kind (never evicted; session-bounded).
	private val rememberedCameras = ConcurrentHashMap<AreaCameraKey, ViewportCamera>()

	// Session-only per-page/layer UV views; never saved.
	private val uvSurfaceCameras = ConcurrentHashMap<AreaUvSurfaceKey, ViewportCamera>()

	// The areas that have shown a UV surface this session.  Until an area has, its remembered UV view can only
	// be the one the document was saved with, which belongs to whichever surface the area opens on.
	private val uvShownAreaIds = ConcurrentHashMap.newKeySet<String>()

	/**
	 * Every remembered camera, by area and surface - the areas shown now and the ones a workspace switch put away.
	 *
	 * @return Map A copy of the remembered cameras.
	 */
	fun cameras(): Map<AreaCameraKey, ViewportCamera> = HashMap(rememberedCameras)

	/**
	 * Remembers [cameras] as though each area had been shown with it, so an area registering for the first time
	 * opens on its saved view rather than a fit.  Meant for the moment the engine is built, before any area
	 * registers; an area that already has a camera keeps it.
	 *
	 * @param Map cameras The saved cameras, by area and surface.
	 */
	fun seedCameras(cameras: Map<AreaCameraKey, ViewportCamera>) {
		for ((cameraKey, camera) in cameras) {
			rememberedCameras.putIfAbsent(cameraKey, camera)
		}
	}

	// Zoom increments in percentage points, fed from settings (viewport.zoomStep*Percent): the fine step is
	// one wheel notch / keyboard press, the coarse step is the Shift-held variant.  Defaults mirror
	// defaultSettings.json.  UI thread only.
	@Volatile
	var zoomStepPercent: Float = 1f

	@Volatile
	var zoomStepCoarsePercent: Float = 5f

	/**
	 * Registers a viewport area and returns the flow of images to display for it.  Re-registering an id that
	 * is still live (the same area's leaf rebuilt during a tree collapse - see [AreaSlot.refCount]) returns
	 * the existing slot and its last image, so the surviving viewport keeps rendering instead of being
	 * orphaned.
	 *
	 * @param String areaId The hosting area's stable id.
	 * @return StateFlow The area's image stream (null until the first render completes).
	 */
	fun register(areaId: String): StateFlow<RenderedFrame?> {
		val slot = areas.getOrPut(areaId) { AreaSlot() }
		claim(slot, RenderScene.Puppet2D, content = null, islandExtent = null)
		slot.refCount++

		return slot.imageState
	}

	/**
	 * Registers a UV-editor area (the flat image underlay) and returns its image flow.
	 *
	 * @param String         areaId       The hosting area's stable id.
	 * @param UvSceneContent content      What the area draws.
	 * @param ContentBounds? islandExtent The shown meshes' display-space bounds, or null for none.
	 * @return StateFlow The area's image stream (null until the first render completes).
	 */
	fun registerUvScene(areaId: String, content: UvSceneContent, islandExtent: ContentBounds?): StateFlow<RenderedFrame?> {
		val slot = areas.getOrPut(areaId) { AreaSlot() }
		claim(slot, RenderScene.UvScene, content, islandExtent)
		slot.refCount++

		return slot.imageState
	}

	/**
	 * Claims [slot] for [scene].  Writes content before [AreaSlot.scene] for UV areas and clears
	 * framing/image last on kind changes so the render thread cannot restore the old surface's view.
	 *
	 * @param AreaSlot        slot         The slot to claim.
	 * @param RenderScene     scene        The kind of area registering.
	 * @param UvSceneContent? content      What a UV area draws; null for a puppet area.
	 * @param ContentBounds?  islandExtent The shown meshes' bounds a UV area's fit takes in; null for a puppet area.
	 */
	private fun claim(slot: AreaSlot, scene: RenderScene, content: UvSceneContent?, islandExtent: ContentBounds?) {
		val kindChanged = slot.scene != scene

		when (scene) {
			RenderScene.UvScene -> {
				slot.uvIslandExtent = islandExtent
				slot.uvContent = content
				slot.scene = scene
			}

			RenderScene.Puppet2D -> {
				slot.scene = scene
				slot.uvContent = null
				slot.uvIslandExtent = null
			}
		}

		if (kindChanged) {
			// The old surface's view stays remembered under its own key for the day the area switches back; this
			// one is re-established from the new surface's remembered view, or a fit.  The last frame goes too:
			// it shows the old surface, and the new space's overlays would be drawn over it until the next lands.
			slot.framing = null
			slot.cameraState.value = null
			slot.imageState.value = null
		}
	}

	/**
	 * Retargets what an already-registered UV-editor area draws, and the mesh extent its fit takes in; only a
	 * registration moves an area between the puppet and the UV family.  The camera follows on the render
	 * thread, which swaps the view as it establishes the next frame ([establishCamera]).
	 *
	 * @param String         areaId       The UV-editor area to retarget.
	 * @param UvSceneContent content      The new content to draw.
	 * @param ContentBounds? islandExtent The shown meshes' display-space bounds, or null for none.
	 */
	fun setUvSceneContent(areaId: String, content: UvSceneContent, islandExtent: ContentBounds?) {
		val slot = areas[areaId] ?: return

		if (slot.scene == RenderScene.Puppet2D) {
			return
		}

		applyUvContent(slot, content, islandExtent)
	}

	/**
	 * Publishes one UV content choice onto a slot, kind and payload inseparably, with the mesh extent measured
	 * over it.  The extent goes first, so a render thread that sees the new content also sees the extent that
	 * belongs to it.
	 *
	 * @param AreaSlot       slot         The slot to retarget.
	 * @param UvSceneContent content      What the area draws.
	 * @param ContentBounds? islandExtent The shown meshes' display-space bounds, or null for none.
	 */
	private fun applyUvContent(slot: AreaSlot, content: UvSceneContent, islandExtent: ContentBounds?) {
		slot.uvIslandExtent = islandExtent
		slot.uvContent = content
	}

	/**
	 * Publishes what an area draws beyond its scene; a no-op for an unregistered area.  The area's hovered
	 * deformer ([setDeformerHover]) carries over onto the new value, since the pointer owns it, not the overlay
	 * state the value comes from.
	 *
	 * @param String       areaId   The area.
	 * @param AreaOverlays overlays The area's render options.
	 */
	fun setAreaOverlays(areaId: String, overlays: AreaOverlays) {
		val slot = areas[areaId] ?: return
		slot.overlays = overlays.withHoveredDeformer(slot.overlays.frame.hoveredDeformer)
	}

	/**
	 * Sets the deformer an area draws in the hover color because the pointer is over its lattice or bone there, or
	 * null for none; a no-op for an unregistered area.  It rides the area's overlays, which freshness compares by
	 * value, so a change re-renders this area alone and the same deformer again renders nothing.  UI thread, like
	 * [setAreaOverlays], so the two never interleave their read and store.
	 *
	 * @param String      areaId     The area.
	 * @param DeformerId? deformerId The hovered deformer, or null.
	 */
	fun setDeformerHover(areaId: String, deformerId: DeformerId?) {
		val slot = areas[areaId] ?: return
		slot.overlays = slot.overlays.withHoveredDeformer(deformerId)
	}

	/**
	 * The render options an area last published, or null when it is not registered.
	 *
	 * @param String areaId The area.
	 * @return AreaOverlays? The area's options, or null.
	 */
	fun areaOverlays(areaId: String): AreaOverlays? = areas[areaId]?.overlays

	/**
	 * Releases one hold on [areaId], removing the slot when its ref-count reaches zero.
	 *
	 * @param String areaId The area id to release.
	 */
	fun unregister(areaId: String) {
		val slot = areas[areaId] ?: return
		slot.refCount--

		if (slot.refCount <= 0) {
			areas.remove(areaId)
		}
	}

	/**
	 * Returns the flow of the area's current camera, for the overlay zoom readout.  The viewport composable
	 * registers the area before reading this, so it attaches to the existing slot.
	 *
	 * @param String areaId The area id.
	 * @return StateFlow The area's camera stream (null until the first fit).
	 */
	fun cameraFlow(areaId: String): StateFlow<ViewportCamera?> =
		areas.getOrPut(areaId) { AreaSlot() }.cameraState

	/**
	 * Updates an area's requested pixel size; the render thread re-renders it at the new size.  A no-op for an
	 * unregistered id - registration always precedes the size report, so resize must never resurrect a slot
	 * the ref-count has already dropped (that would leak a zero-ref slot the render loop renders forever).
	 *
	 * @param String areaId The area id.
	 * @param Int    width  The new width in pixels.
	 * @param Int    height The new height in pixels.
	 */
	fun resize(areaId: String, width: Int, height: Int) {
		val slot = areas[areaId] ?: return
		slot.width = width
		slot.height = height
	}

	/**
	 * Pans the area's camera by a screen-pixel drag (grab style).  No-op before the initial fit exists.
	 *
	 * @param String areaId   The area id.
	 * @param Float  deltaXpx Horizontal drag in pixels.
	 * @param Float  deltaYpx Vertical drag in pixels.
	 */
	fun pan(areaId: String, deltaXpx: Float, deltaYpx: Float) {
		updateCamera(areaId) { camera -> camera.panByScreen(deltaXpx, deltaYpx) }
	}

	/**
	 * Zooms the area's camera about a cursor position (wheel zoom) by one configured step, pinning the world
	 * point under the cursor.  The step (fine or coarse Shift step) comes from settings.
	 *
	 * @param String  areaId    The area id.
	 * @param Boolean zoomIn    True to zoom in, false to zoom out.
	 * @param Boolean coarse    Use the coarse (Shift) step.
	 * @param Float   cursorXpx Cursor X in pixels.
	 * @param Float   cursorYpx Cursor Y in pixels.
	 */
	fun zoomAtCursor(areaId: String, zoomIn: Boolean, coarse: Boolean, cursorXpx: Float, cursorYpx: Float) {
		val slot = areas[areaId] ?: return
		val width = slot.width
		val height = slot.height
		val step = stepFor(coarse)
		val deltaPercent = if (zoomIn) step else -step
		updateCamera(areaId) { camera ->
			camera.zoomAtCursorByPercent(
				deltaPercent,
				step,
				cursorXpx,
				cursorYpx,
				width,
				height,
			)
		}
	}

	/**
	 * Frames a screen-pixel rectangle in the area's camera (Zoom Region / Shift+B): the box fills the
	 * viewport, letterboxed on the looser axis.  A no-op before the first fit or when the area has no size yet.
	 *
	 * @param String areaId   The area id.
	 * @param Float  leftPx   One horizontal box edge in viewport pixels.
	 * @param Float  topPx    One vertical box edge in viewport pixels.
	 * @param Float  rightPx  The other horizontal box edge in viewport pixels.
	 * @param Float  bottomPx The other vertical box edge in viewport pixels.
	 */
	fun zoomToRegion(areaId: String, leftPx: Float, topPx: Float, rightPx: Float, bottomPx: Float) {
		val slot = areas[areaId] ?: return
		val width = slot.width
		val height = slot.height

		if (width <= 0 || height <= 0) {
			return
		}

		updateCamera(areaId) { camera -> camera.framingScreenRect(leftPx, topPx, rightPx, bottomPx, width, height) }
	}

	/**
	 * Zooms the area's camera about its center (keyboard zoom in/out) by one configured step.
	 *
	 * @param String  areaId The area id.
	 * @param Boolean zoomIn True to zoom in, false to zoom out.
	 * @param Boolean coarse Use the coarse (Shift) step.
	 */
	fun zoomCentered(areaId: String, zoomIn: Boolean, coarse: Boolean) {
		val step = stepFor(coarse)
		val deltaPercent = if (zoomIn) step else -step
		updateCamera(areaId) { camera -> camera.zoomedByPercent(deltaPercent, step) }
	}

	/**
	 * Sets the area's camera to true 1:1 about its center (actual size / 100%).
	 *
	 * @param String areaId The area id.
	 */
	fun actualSize(areaId: String) {
		updateCamera(areaId) { camera -> camera.withActualSize() }
	}

	/**
	 * Refits the area's camera to the content on the next render tick by flagging it - the render thread,
	 * which owns the content bounds and the current size, recomputes the fit in [establishCamera].
	 *
	 * @param String areaId The area id.
	 */
	fun fit(areaId: String) {
		val slot = areas[areaId] ?: return
		slot.refitRequested = true
	}

	/**
	 * Refits every view of the puppet, for a canvas that changed under them ([canvasChangeReframes]).  An area
	 * showing it refits on its next establish; one a workspace switch put away, or that shows the UV editor for
	 * now, forgets its view of the puppet and fits when it shows the puppet again.  UV views are left alone.
	 *
	 * Called on the render thread once the renderer holds the new model, so no area can spend its refit on the
	 * outgoing content.
	 */
	fun refitPuppetViews() {
		rememberedCameras.keys.removeAll { cameraKey -> cameraKey.surface == CameraSurface.Viewport }

		for (slot in areas.values) {
			if (slot.scene == RenderScene.Puppet2D) {
				slot.refitRequested = true
			}
		}
	}

	/**
	 * Fits a world-space rectangle inside the area, centered (the Frame Selected camera move).  A no-op before
	 * the first fit or when the area has no size yet.
	 *
	 * @param String areaId The area id.
	 * @param Float  minX   The rectangle's minimum world x.
	 * @param Float  minZ   The rectangle's minimum world z (up).
	 * @param Float  maxX   The rectangle's maximum world x.
	 * @param Float  maxZ   The rectangle's maximum world z (up).
	 */
	fun fitWorldRect(areaId: String, minX: Float, minZ: Float, maxX: Float, maxZ: Float) {
		val slot = areas[areaId] ?: return
		val width = slot.width
		val height = slot.height

		if (width <= 0 || height <= 0 || maxX < minX || maxZ < minZ) {
			return
		}

		// A degenerate rect (a single vertex) still frames: ContentBounds spans are clamped to >= 1 world unit
		// by the fit, so the camera centers on the point at a sane zoom.
		updateCamera(areaId) {
			ViewportCamera.fit(ContentBounds(minX, minZ, maxX - minX, maxZ - minZ), width, height)
		}
	}

	/**
	 * The camera and size of an area for a CPU pick, or null when the area is unregistered, unsized, or has
	 * no camera yet (before the first fit).
	 *
	 * @param String areaId The area id.
	 * @return AreaView The area's camera and pixel size, or null.
	 */
	fun viewFor(areaId: String): AreaView? {
		val slot = areas[areaId] ?: return null
		val camera = slot.camera ?: return null

		return AreaView(camera, slot.width, slot.height)
	}

	/**
	 * Render-thread: returns the camera for [slot]'s current surface, recalling a saved view or fitting
	 * when needed (or always fitting when [AreaSlot.refitRequested] is set).  Reads scene and content
	 * once up front so fit, recall, and record refer to the same surface.
	 *
	 * @param AreaSlot slot          The area being established.
	 * @param String   areaId        The area id.
	 * @param Int      width         The current area width.
	 * @param Int      height        The current area height.
	 * @param Function contentBounds Supplies the rectangle of the scene and content it is handed, evaluated only
	 *                               when a fit is needed.
	 * @return ViewportCamera The area's current camera.
	 */
	fun establishCamera(
		slot: AreaSlot,
		areaId: String,
		width: Int,
		height: Int,
		contentBounds: (RenderScene, UvSceneContent?) -> ContentBounds,
	): ViewportCamera {
		val scene = slot.scene
		val content = slot.uvContent
		val shownSurface =
			when (scene) {
				RenderScene.Puppet2D -> null
				RenderScene.UvScene -> content?.surfaceId ?: UvSurfaceId.Page(null)
			}
		val framing = slot.framing
		val refit = slot.refitRequested

		if (framing != null && !refit && framing.surface == shownSurface) {
			return framing.camera
		}

		val recalled = if (refit) null else recallCamera(areaId, scene, shownSurface)
		val camera =
			recalled ?: run {
				val sceneBounds = contentBounds(scene, content)
				// Read after the content: the UI thread writes the extent first, so it belongs to this content.
				val fitBounds =
					when (scene) {
						RenderScene.Puppet2D -> sceneBounds
						RenderScene.UvScene -> uvFitBounds(sceneBounds, slot.uvIslandExtent)
					}
				ViewportCamera.fit(fitBounds, width, height)
			}
		slot.refitRequested = false
		publishCamera(slot, areaId, FramedCamera(camera, shownSurface))

		return camera
	}

	/**
	 * The view an area had of a surface, for an area establishing one without a refit, or null when it has none
	 * and the surface is fitted.
	 *
	 * A UV-editor area takes its own view of that page or layer first; its whole-UV view, what a saved document
	 * seeds, stands in only while the area has shown no UV surface this session ([uvShownAreaIds]).
	 *
	 * @param String       areaId  The area id.
	 * @param RenderScene  scene   The area's kind.
	 * @param UvSurfaceId? surface The UV surface shown, or null for a puppet area.
	 * @return ViewportCamera? The view to restore, or null to fit.
	 */
	private fun recallCamera(areaId: String, scene: RenderScene, surface: UvSurfaceId?): ViewportCamera? {
		if (surface == null) {
			return rememberedCameras[AreaCameraKey(areaId, scene.cameraSurface)]
		}

		uvSurfaceCameras[AreaUvSurfaceKey(areaId, surface)]?.let { remembered ->
			return remembered
		}

		if (areaId in uvShownAreaIds) {
			return null
		}

		return rememberedCameras[AreaCameraKey(areaId, CameraSurface.Uv)]
	}

	/**
	 * Makes [framing] the slot's camera and remembers it: under the area and its surface kind (what a save writes
	 * and a workspace switch restores) and, for a UV-editor view, under the page or layer it frames.  Keyed off the
	 * framing's own surface rather than the slot's current content, so a view is always filed with the surface it
	 * was taken of.
	 *
	 * @param AreaSlot     slot    The area's slot.
	 * @param String       areaId  The area id.
	 * @param FramedCamera framing The camera and the surface it frames.
	 */
	private fun publishCamera(slot: AreaSlot, areaId: String, framing: FramedCamera) {
		slot.framing = framing
		slot.cameraState.value = framing.camera
		val surface = framing.surface

		if (surface == null) {
			rememberedCameras[AreaCameraKey(areaId, CameraSurface.Viewport)] = framing.camera
		} else {
			rememberedCameras[AreaCameraKey(areaId, CameraSurface.Uv)] = framing.camera
			uvSurfaceCameras[AreaUvSurfaceKey(areaId, surface)] = framing.camera
			uvShownAreaIds.add(areaId)
		}
	}

	/**
	 * The zoom step in percentage points for this notch/press: the coarse (Shift) step or the fine step.
	 *
	 * @param Boolean coarse True for the coarse (Shift) step, false for the fine one.
	 * @return Float The step, in percentage points.
	 */
	private fun stepFor(coarse: Boolean): Float = if (coarse) zoomStepCoarsePercent else zoomStepPercent

	/**
	 * Applies [transform] to the area's current camera and publishes the result, still framing the surface it
	 * framed.  No-op before the initial fit (there is nothing to transform until the first frame establishes the
	 * view).
	 *
	 * @param String   areaId    The area id.
	 * @param Function transform Maps the current camera to its replacement.
	 */
	private fun updateCamera(areaId: String, transform: (ViewportCamera) -> ViewportCamera) {
		val slot = areas[areaId] ?: return
		val framing = slot.framing ?: return
		publishCamera(slot, areaId, framing.copy(camera = transform(framing.camera)))
	}
}