package org.umamo.ui.viewport

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.StateFlow
import org.umamo.format.raster.RasterImage
import org.umamo.render.ContentBounds
import org.umamo.render.DecodedImage
import org.umamo.render.FrameBackdrop
import org.umamo.render.GridColors
import org.umamo.render.LayerDrawPlan
import org.umamo.render.LayerRasterBatch
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.pick.PickCandidate
import org.umamo.render.puppet.DeformerOverlay
import org.umamo.render.puppet.DirectMeshOverlay
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.PlacementPreview
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.model.DrawableThumbnailProvider

/**
 * Creates and starts the platform render service for one open document.  Desktop supplies the offscreen
 * GLFW/LWJGL engine; Android passes no factory and renders placeholders.
 */
typealias PuppetViewportServiceFactory = (PuppetModel, PuppetTextures, LiveParams) -> PuppetViewportService

/**
 * A rendered puppet frame paired atomically with the camera used to render it, so overlays project
 * through [camera] and stay aligned during pan and zoom.
 *
 * @property ImageBitmap    bitmap The area's rendered pixels (downscaled to area size).
 * @property ViewportCamera camera The camera the pixels were rendered with.
 */
data class RenderedFrame(val bitmap: ImageBitmap, val camera: ViewportCamera)

/**
 * Describes the surface and optional overlays that a UV-editor area draws.  Atlas pages are indexed into the
 * document's textures while source layers supply their own decoded pixels.  [DirectMeshOverlay] and
 * [PlacementPreview] compare by identity so only newly published values trigger a re-render.
 */
sealed interface UvSceneContent {
	/** The area's mesh overlay, in the surface's display positions, or null for none. */
	val overlay: DirectMeshOverlay?

	/**
	 * One of the document's packed atlas pages.
	 *
	 * @property Int?               pageIndex The page to draw, or null for none (grid only).
	 * @property DirectMeshOverlay? overlay   The mesh overlay drawn over it, or null for none.
	 * @property PlacementPreview?  placement The placement drag's preview drawn between the page and the
	 *                                        overlay, or null for none.
	 */
	data class AtlasPage(
		val pageIndex: Int?,
		override val overlay: DirectMeshOverlay? = null,
		val placement: PlacementPreview? = null,
	) : UvSceneContent

	/**
	 * A source layer's own artwork, decoded by the caller.
	 *
	 * The key is the layer's identity and the image is only its pixels: the engine remembers a view per
	 * layer by the key, so a re-decoded image of the same layer keeps the view it had.
	 *
	 * @property String             layerKey The shown layer's key in the document's source-art store.
	 * @property DecodedImage?      image    The layer raster to draw, or null for none (grid only).
	 * @property DirectMeshOverlay? overlay  The mesh overlay drawn over it, or null for none.
	 */
	data class SourceLayer(val layerKey: String, val image: DecodedImage?, override val overlay: DirectMeshOverlay? = null) : UvSceneContent
}

/**
 * A page texture set paired with the atlas value it was composed for, allowing the render loop to apply
 * an atlas-changing model and its pages atomically.  Compared by identity (not a data class).
 *
 * @property PuppetAtlas    atlas    The atlas value the pages were composed for.
 * @property PuppetTextures textures The page pixels and the drawable-to-page map.
 */
class AtlasPageBinding(
	val atlas: PuppetAtlas,
	val textures: PuppetTextures,
)

/**
 * Which coordinate surface a camera frames.  Each area keeps separate cameras per surface so switching
 * between the 2D viewport and the UV editor preserves both views.
 */
enum class CameraSurface {
	/** The posed puppet, in world units (the 2D viewport). */
	Viewport,

	/** A flat texture surface (an atlas page or source layer) in pixel space. */
	Uv,
}

/**
 * Identifies the area and surface kind that a remembered camera belongs to.
 *
 * @property String        areaId  The hosting leaf's area id.
 * @property CameraSurface surface The surface the camera frames.
 */
data class AreaCameraKey(val areaId: String, val surface: CameraSurface)

/**
 * Platform seam between the common viewport UI and a puppet render engine.  Calls happen on the UI
 * thread; implementations publish immutable snapshots to their render thread internally.  Picking is
 * synchronous on the CPU.
 */
interface PuppetViewportService {
	/** The fine zoom increment in percentage points (one wheel notch / key press), fed from settings. */
	var zoomStepPercent: Float

	/** The coarse (Shift-held) zoom increment in percentage points, fed from settings. */
	var zoomStepCoarsePercent: Float

	/** Whether both zoom increments grow with the zoom, fed from settings. */
	var zoomStepScales: Boolean

	/** Whether settled frames render supersampled at all, fed from settings; off is 1x everywhere. */
	var supersampleEnabled: Boolean

	/** Whether frames rendered mid-resize keep the supersample, fed from settings; off drops them to 1x. */
	var supersampleWhileResizing: Boolean

	/** The grid backdrop colors (background / major / minor), fed from the editor theme; a change forces a redraw. */
	var gridColors: GridColors

	/**
	 * Registers a viewport area and returns the flow its rendered frames arrive on.  Reference-counted
	 * per [areaId]: register/unregister pair across the area's composable life.
	 *
	 * @param String areaId The hosting area's stable id.
	 * @return StateFlow The frame flow (null until the first render lands); each frame carries the
	 *                   camera it was rendered at so the overlay can reproject it against the live camera.
	 */
	fun register(areaId: String): StateFlow<RenderedFrame?>

	/**
	 * Registers a UV-editor area using the same reference-counted lifecycle and camera API as [register].
	 * The engine fits the content rectangle widened to [islandExtent].  Per-surface views are kept for the
	 * session, while [cameras] reports only the currently shown surface (docs/format/UMA.md § 7.3).
	 *
	 * Call [setUvSceneContent] to retarget the area; do not re-register.
	 *
	 * @param String         areaId       The hosting UV-editor area's stable id.
	 * @param UvSceneContent content      What to draw (an atlas page or a source layer image).
	 * @param ContentBounds? islandExtent The shown meshes' display-space bounds, or null for none.
	 * @return StateFlow The frame flow (null until the first render lands).
	 */
	fun registerUvScene(areaId: String, content: UvSceneContent, islandExtent: ContentBounds?): StateFlow<RenderedFrame?>

	/**
	 * Retargets what an already-registered [registerUvScene] area draws, including switching between an
	 * atlas page and a source layer, and updates the mesh extent its fit covers.  A switch to another
	 * surface brings back the view the area left that surface with, or fits one it has not shown yet.  A
	 * no-op for an unregistered area or a puppet (2D) area.
	 *
	 * @param String         areaId       The UV-editor area to retarget.
	 * @param UvSceneContent content      The new content to draw.
	 * @param ContentBounds? islandExtent The shown meshes' display-space bounds, or null for none.
	 */
	fun setUvSceneContent(areaId: String, content: UvSceneContent, islandExtent: ContentBounds?)

	/**
	 * Sets extra overlays rendered for [areaId].  Compared by value so unchanged updates do not re-render.
	 *
	 * @param String       areaId   The area id.
	 * @param AreaOverlays overlays The area's render options.
	 */
	fun setAreaOverlays(areaId: String, overlays: AreaOverlays)

	/**
	 * The render options [areaId] last pushed, or null when it is not registered: what an image capture framed
	 * by that area takes, so the capture draws the grid and the axes the area shows.
	 *
	 * @param String areaId The area.
	 * @return AreaOverlays? The area's options, or null.
	 */
	fun areaOverlays(areaId: String): AreaOverlays?

	/**
	 * Releases one registration of [areaId]; the engine drops the area's resources at zero.
	 *
	 * @param String areaId The area to release.
	 */
	fun unregister(areaId: String)

	/**
	 * The flow of [areaId]'s pan/zoom camera (null until the first fit), for readouts and overlays.
	 *
	 * @param String areaId The area whose camera to observe.
	 * @return StateFlow The camera flow.
	 */
	fun cameraFlow(areaId: String): StateFlow<ViewportCamera?>

	/**
	 * Returns all remembered cameras by area and surface for saving (docs/format/UMA.md § 7.3).  For a UV
	 * editor, reports only the currently displayed page or layer's view.
	 *
	 * @return Map The cameras.
	 */
	fun cameras(): Map<AreaCameraKey, ViewportCamera>

	/**
	 * Gives the engine the cameras a document was saved with, before any area registers: an area that has one for
	 * the surface it shows opens on it instead of fitting its content.  A key no area ever takes costs nothing.
	 *
	 * @param Map cameras The saved cameras, by area and surface.
	 */
	fun seedCameras(cameras: Map<AreaCameraKey, ViewportCamera>)

	/**
	 * Reports [areaId]'s current size in pixels; the engine re-renders at the new size.
	 *
	 * @param String areaId The resized area.
	 * @param Int    width  The new width in pixels.
	 * @param Int    height The new height in pixels.
	 */
	fun resize(areaId: String, width: Int, height: Int)

	/**
	 * Pans [areaId]'s camera by a pointer delta in viewport pixels.
	 *
	 * @param String areaId   The panned area.
	 * @param Float  deltaXpx The horizontal delta in pixels.
	 * @param Float  deltaYpx The vertical delta in pixels.
	 */
	fun pan(areaId: String, deltaXpx: Float, deltaYpx: Float)

	/**
	 * Zooms [areaId] one step toward/away from the cursor position (the wheel gesture).
	 *
	 * @param String  areaId    The zoomed area.
	 * @param Boolean zoomIn    True to zoom in, false to zoom out.
	 * @param Boolean coarse    True for the coarse (Shift) step.
	 * @param Float   cursorXpx The cursor x in viewport pixels (the zoom anchor).
	 * @param Float   cursorYpx The cursor y in viewport pixels (the zoom anchor).
	 */
	fun zoomAtCursor(areaId: String, zoomIn: Boolean, coarse: Boolean, cursorXpx: Float, cursorYpx: Float)

	/**
	 * Zooms [areaId] one step about its center (the keyboard/menu gesture).
	 *
	 * @param String  areaId The zoomed area.
	 * @param Boolean zoomIn True to zoom in, false to zoom out.
	 * @param Boolean coarse True for the coarse (Shift) step.
	 */
	fun zoomCentered(areaId: String, zoomIn: Boolean, coarse: Boolean)

	/**
	 * Frames a screen-pixel rectangle in [areaId], filling the viewport with the dragged box.
	 *
	 * @param String areaId   The zoomed area.
	 * @param Float  leftPx   One horizontal box edge in viewport pixels.
	 * @param Float  topPx    One vertical box edge in viewport pixels.
	 * @param Float  rightPx  The other horizontal box edge in viewport pixels.
	 * @param Float  bottomPx The other vertical box edge in viewport pixels.
	 */
	fun zoomToRegion(areaId: String, leftPx: Float, topPx: Float, rightPx: Float, bottomPx: Float)

	/**
	 * Sets [areaId]'s camera to 1:1 (one content unit per pixel), centered.
	 *
	 * @param String areaId The area to reset.
	 */
	fun actualSize(areaId: String)

	/**
	 * Fits the area's content inside [areaId], centered: the puppet's content bounds, or a UV editor's shown
	 * surface widened to every shown mesh that reaches past it.
	 *
	 * @param String areaId The area to fit.
	 */
	fun fit(areaId: String)

	/**
	 * Fits a world-space rectangle inside [areaId], centered.
	 *
	 * @param String areaId The area to frame in.
	 * @param Float  minX   The rectangle's minimum world x.
	 * @param Float  minZ   The rectangle's minimum world z (up).
	 * @param Float  maxX   The rectangle's maximum world x.
	 * @param Float  maxZ   The rectangle's maximum world z (up).
	 */
	fun fitWorldRect(areaId: String, minX: Float, minZ: Float, maxX: Float, maxZ: Float)

	/**
	 * Pushes the selected drawables; the engine re-renders their tint.
	 *
	 * @param Set<DrawableId> ids The selected drawable ids.
	 */
	fun setSelection(ids: Set<DrawableId>)

	/**
	 * Pushes the active (last-selected) drawable for distinct highlighting, or null when none is active.
	 *
	 * @param DrawableId? id The active drawable id, or null when none is active.
	 */
	fun setActiveSelection(id: DrawableId?)

	/**
	 * Pushes the artwork mapping for every drawable, or [LayerDrawPlan.EMPTY] to use the packed atlas.
	 * Pixels follow progressively via [deliverSourceLayerRasters] so switching modes does not stall waiting
	 * for every layer to decode.
	 *
	 * @param LayerDrawPlan plan Each drawable's mapping into the document's artwork.
	 */
	fun setSourceLayerPlan(plan: LayerDrawPlan)

	/**
	 * Streams decoded artwork into the engine for the plan set by [setSourceLayerPlan].  Decoding must run
	 * off both the UI and render threads; the batch is consumed and not retained.
	 *
	 * @param LayerRasterBatch batch The decoded artwork.
	 */
	fun deliverSourceLayerRasters(batch: LayerRasterBatch)

	/**
	 * Pushes the drawables actually shown (the resolved Parts-panel visibility cascade).
	 *
	 * @param Set<DrawableId> ids The shown drawable ids.
	 */
	fun setShownDrawables(ids: Set<DrawableId>)

	/**
	 * Pushes the latest model after a committed edit or undo/redo (draw order, mesh preview, visibility).
	 *
	 * @param PuppetModel model The current model.
	 */
	fun setModel(model: PuppetModel)

	/**
	 * Pushes the atlas page set paired with the atlas value it belongs to.  The engine applies an
	 * atlas-changing model only together with its matching binding (see [AtlasPageBinding]).
	 *
	 * @param AtlasPageBinding binding The pages plus the atlas value they belong to.
	 */
	fun setAtlasPages(binding: AtlasPageBinding)

	/**
	 * Sets the color selected drawables are tinted toward (0..1 sRGB components, from settings).
	 *
	 * @param Float red   The red component.
	 * @param Float green The green component.
	 * @param Float blue  The blue component.
	 */
	fun setSelectionHighlightColor(red: Float, green: Float, blue: Float)

	/**
	 * Sets the color the active drawable is tinted toward (0..1 sRGB components, from settings), distinct
	 * from the shared selection highlight so the active target of a multi-selection reads apart.
	 *
	 * @param Float red   The red component.
	 * @param Float green The green component.
	 * @param Float blue  The blue component.
	 */
	fun setActiveSelectionHighlightColor(red: Float, green: Float, blue: Float)

	/**
	 * Sets the mesh overlay drawn over the art in every 2D area, or null to clear.  Compared by identity.
	 *
	 * @param MeshOverlay? overlay The overlay, or null.
	 */
	fun setMeshOverlay(overlay: MeshOverlay?)

	/**
	 * Sets the colors the mesh overlay draws in, the nine Edit-mode element colors and the two placement
	 * colors (straight alpha, from settings).
	 *
	 * @param MeshOverlayPalette palette The palette.
	 */
	fun setMeshOverlayPalette(palette: MeshOverlayPalette)

	/**
	 * Sets which deformers every 2D area draws over the art, or null to clear.  Compared by identity.
	 *
	 * @param DeformerOverlay? overlay The deformer overlay, or null.
	 */
	fun setDeformerOverlay(overlay: DeformerOverlay?)

	/**
	 * Sets the deformer drawn in the hover color in [areaId], or null for none.  Transient view state that
	 * persists across [setAreaOverlays] calls until set again.  No-op for an unregistered area.
	 *
	 * @param String      areaId     The area the pointer is in.
	 * @param DeformerId? deformerId The hovered deformer, or null for none.
	 */
	fun setDeformerHover(areaId: String, deformerId: DeformerId?)

	/**
	 * Sets the direct-position cage overlay drawn in every 2D area, or null to clear.  Compared by identity.
	 *
	 * @param DirectMeshOverlay? overlay The cage overlay, or null.
	 */
	fun setEditDirectOverlay(overlay: DirectMeshOverlay?)

	/**
	 * Previews deformers at new forms in every 2D area without a model push.  Each entry stands in for that
	 * deformer's grid blend at the current pose (blend shapes still add on top).  [DeformerFormOverrides.Empty]
	 * clears the preview; passing the same instance is a no-op.
	 *
	 * @param DeformerFormOverrides forms Each previewed deformer's form in its parent's space, before blend shapes.
	 */
	fun setPosePreview(forms: DeformerFormOverrides)

	/**
	 * Publishes world-space points of drawables moved whole by an active Object-mode gesture so panels update
	 * live alongside the model push.  An empty map clears it.
	 *
	 * @param Map<DrawableId, FloatArray> world Each moving drawable's points in world space, interleaved x, z.
	 */
	fun setDrawablePreview(world: Map<DrawableId, FloatArray>)

	/**
	 * Poses deformers at pending Pose-mode forms in every 2D area.  [setPosePreview] overrides matching entries
	 * while a gesture runs.
	 *
	 * @param DeformerFormOverrides forms Pending deformer forms in parent space, before blend shapes.
	 */
	fun setPoseOverrides(forms: DeformerFormOverrides)

	/**
	 * Hit-tests drawn deformer lattices and bones in [areaId], ordered best first (points, lines, then bone bodies).
	 *
	 * @param String areaId        The clicked area.
	 * @param Float  cursorXpx     Cursor x in viewport pixels.
	 * @param Float  cursorYpx     Cursor y in viewport pixels.
	 * @param Float  pointRadiusPx Point hit radius in viewport pixels.
	 * @param Float  lineRadiusPx  Line hit radius in viewport pixels.
	 * @return List<DeformerId> Hit deformers, best first.
	 */
	fun deformerPicksAt(areaId: String, cursorXpx: Float, cursorYpx: Float, pointRadiusPx: Float, lineRadiusPx: Float): List<DeformerId>

	/**
	 * The world-space center of every deformer [areaId] draws at the current pose, as [x, y]: the mean of a
	 * lattice's control points, the middle of a bone's length.  What box and circle select test a deformer by, as
	 * [drawableWorldCentroids] is for art.  Empty when the area draws none.
	 *
	 * @param String areaId The area.
	 * @return Map<DeformerId, FloatArray> Per-deformer [x, y] world center, in model order.
	 */
	fun deformerWorldCenters(areaId: String): Map<DeformerId, FloatArray>

	/**
	 * The world-space extent of the given deformers' lattices and bones at the current pose, whether or not any area
	 * draws them: what Frame Selected fits a selected warp or bone to.  CPU-side, on the calling thread.
	 *
	 * @param Set<DeformerId> ids The deformers.
	 * @return ContentBounds? The extent, or null when none of them is drawn at this pose.
	 */
	fun deformerWorldExtent(ids: Set<DeformerId>): ContentBounds?

	/**
	 * Hit-tests the front-most opaque drawable under the cursor, or null on empty canvas.
	 *
	 * @param String areaId    The clicked area.
	 * @param Float  cursorXpx The cursor x in viewport pixels.
	 * @param Float  cursorYpx The cursor y in viewport pixels.
	 * @return DrawableId? The hit drawable, or null.
	 */
	fun pickAt(areaId: String, cursorXpx: Float, cursorYpx: Float): DrawableId?

	/**
	 * Hit-tests every opaque drawable under the cursor, front-to-back (the overlap picker's rows).
	 *
	 * @param String areaId    The clicked area.
	 * @param Float  cursorXpx The cursor x in viewport pixels.
	 * @param Float  cursorYpx The cursor y in viewport pixels.
	 * @return List<PickCandidate> The candidates, front-to-back.
	 */
	fun pickAllAt(areaId: String, cursorXpx: Float, cursorYpx: Float): List<PickCandidate>

	/**
	 * Returns every posed drawable's world-space centroid ([x, y]) at the current pose, hidden ones included, for
	 * region selection to filter.  Empty until the first frame's geometry lands.
	 *
	 * @return Map<DrawableId, FloatArray> Per-drawable [x, y] world centroid.
	 */
	fun drawableWorldCentroids(): Map<DrawableId, FloatArray>

	/**
	 * Renders the posed puppet without editor chrome into an image through [frame] over [backdrop].
	 *
	 * @param ImageFrame    frame    Camera and pixel size to render.
	 * @param FrameBackdrop backdrop Backdrop behind the puppet.
	 * @param AreaOverlays  overlays Grid geometry and axis options for grid backdrops.
	 * @return RasterImage? Straight-alpha top-row-first image, or null when rendering is unavailable or fails.
	 */
	suspend fun renderImage(frame: ImageFrame, backdrop: FrameBackdrop, overlays: AreaOverlays): RasterImage?

	/**
	 * What a 2D viewport area shows right now, as a frame: its camera and its size in pixels.
	 *
	 * @param String areaId The area.
	 * @return ImageFrame? The area's frame, or null when it is not registered or has not been sized and fitted yet.
	 */
	fun areaView(areaId: String): ImageFrame?

	/**
	 * Returns the world-space extent of shown drawables at the current pose, computed synchronously on the
	 * calling thread.
	 *
	 * @return ContentBounds? The extent, or null before the first pose or when nothing shown has geometry.
	 */
	fun visibleContentBounds(): ContentBounds?

	/**
	 * A drawable's cached art thumbnail (the overlap-picker row image), or null when untextured.
	 *
	 * @param DrawableId id The drawable.
	 * @return ImageBitmap? The thumbnail, or null.
	 */
	fun thumbnailFor(id: DrawableId): ImageBitmap?

	/**
	 * The thumbnail provider backing [thumbnailFor], for `LocalDrawableThumbnails`.
	 *
	 * @return DrawableThumbnailProvider The provider.
	 */
	fun thumbnails(): DrawableThumbnailProvider

	/**
	 * The owning part's display name for a drawable (the overlap-picker row label), or null when partless.
	 *
	 * @param DrawableId id The drawable.
	 * @return String? The part name, or null.
	 */
	fun partNameFor(id: DrawableId): String?

	/**
	 * A drawable's own display name (the other half of an overlap-picker row label), or null when the
	 * model holds no such drawable.
	 *
	 * @param DrawableId id The drawable.
	 * @return String? The drawable's name, or null.
	 */
	fun drawableNameFor(id: DrawableId): String?

	/** Stops the engine and releases its GPU resources; the service is unusable afterwards. */
	fun dispose()
}