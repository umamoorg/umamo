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
 * Creates (and starts) the platform render service for one open document.  Desktop supplies the
 * offscreen GLFW/LWJGL engine; Android has no GLES sibling yet and passes no factory, so its viewport
 * areas render placeholders.  Injected into rememberPuppetViewportHost so the whole viewport composable
 * stack stays common.
 */
typealias PuppetViewportServiceFactory = (PuppetModel, PuppetTextures, LiveParams) -> PuppetViewportService

/**
 * A rendered puppet frame together with the camera it was rendered with.  The engine renders
 * asynchronously, so a frame lands a few ticks behind the live state; the gizmo overlays project their
 * chrome through [camera] so it stays glued to the raster during pan and zoom instead of racing ahead of
 * it, and the mesh overlay is drawn into the pixels themselves.  Bundling both in one immutable value keeps
 * the publish atomic, so the bitmap and its camera can never tear apart across the frame flow.
 *
 * @property ImageBitmap    bitmap The area's rendered pixels (already downscaled to the area size).
 * @property ViewportCamera camera The camera the pixels were rendered with.
 */
data class RenderedFrame(val bitmap: ImageBitmap, val camera: ViewportCamera)

/**
 * What a UV-editor area draws: its surface, and the mesh overlay over it when the area shows one.
 *
 * Two shapes rather than one nullable image because the atlas page is addressed by INDEX into the
 * document's pages (the engine resolves the pixels itself, and re-uses the textures it already
 * uploaded for the puppet) while a source layer arrives as pixels the engine has never seen.  Keeping
 * them distinct is also what lets an area switch between them without re-registering.
 *
 * The overlay (and over a page, the placement drag's preview) rides the content rather than a channel of
 * its own, so a surface and what is drawn over it reach the render thread as one value and can never
 * mismatch, and the area's freshness (the rendered content against the current one, by equality) sees a
 * new overlay without a version of its own.  A [DirectMeshOverlay] and a [PlacementPreview] compare by
 * identity, so only a newly published one re-renders the area.  The camera keys only the surface.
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
	 *   overlay, or null for none.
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
 * A page set paired with the atlas value whose placements it renders.
 *
 * The pairing is what lets the engine apply a model and its pages ATOMICALLY: pages and model reach
 * the render thread on independent channels, and on undo the baseline model would land frames before
 * the baseline pages - repacked pixels under baseline coordinates - unless the loop can see which
 * atlas a page set belongs to and hold an atlas-changing model until its pages arrive.
 *
 * A plain class, not a data class: it carries pixel buffers, and the engine compares bindings by
 * identity and their atlases by the model's own identity-then-equality rule.
 *
 * @property PuppetAtlas    atlas    The atlas value the pages were composed for.
 * @property PuppetTextures textures The page pixels and the drawable-to-page map.
 */
class AtlasPageBinding(
	val atlas: PuppetAtlas,
	val textures: PuppetTextures,
)

/**
 * Which surface a camera frames.  The puppet's world space and a texture's pixel space share nothing, so a view of
 * one means nothing over the other: an area switched from the UV editor to the 2D viewport must not inherit the
 * page's pan and zoom, and each keeps its own for the day the area switches back.
 */
enum class CameraSurface {
	/** The posed puppet, in world units (the 2D viewport). */
	Viewport,

	/** A flat texture surface - an atlas page or a source layer - in its own pixels (the UV editor). */
	Uv,
}

/**
 * What a remembered camera belongs to: one area, showing one kind of surface.
 *
 * @property String        areaId  The hosting leaf's area id.
 * @property CameraSurface surface The surface the camera frames.
 */
data class AreaCameraKey(val areaId: String, val surface: CameraSurface)

/**
 * The platform seam between the common viewport UI and a puppet render engine.  The engine owns a GPU
 * context on its own thread, renders the posed puppet per registered area, and publishes each frame as
 * a Compose ImageBitmap; the common `Viewport2D` composable, the navigation/pick pointer loop, and the
 * Edit-mode gizmo overlay drive it exclusively through this interface.  Desktop implements it with an
 * offscreen GLFW/LWJGL service; Android's GLES sibling implements the same surface when it lands.
 *
 * Threading contract: everything here is called from the UI thread; implementations publish to their
 * render thread internally (volatile swaps of immutable values).  Picking is CPU-side and synchronous.
 */
interface PuppetViewportService {
	/** The fine zoom increment in percentage points (one wheel notch / key press), fed from settings. */
	var zoomStepPercent: Float

	/** The coarse (Shift-held) zoom increment in percentage points, fed from settings. */
	var zoomStepCoarsePercent: Float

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
	 *         camera it was rendered at so the overlay can reproject it against the live camera.
	 */
	fun register(areaId: String): StateFlow<RenderedFrame?>

	/**
	 * Registers a UV-EDITOR area - the flat image-under-wireframe surface - rather than the posed puppet.
	 * Same reference-counted lifecycle and [RenderedFrame] flow as [register] (the frame's bitmap is the
	 * rendered image, its camera the one it was rendered at), driven by the same per-area camera surface
	 * ([cameraFlow] / [resize] / [pan] / [zoomAtCursor] / [zoomCentered] / [fit] / [fitWorldRect] /
	 * [actualSize] / [unregister]) - only the rendered content differs.  The engine fits that content's
	 * rectangle, widened to [islandExtent], rather than the puppet content bounds.
	 *
	 * The camera is kept per SURFACE as well as per area: each page and each layer the area shows keeps the
	 * view it was left with for the rest of the session, and one the area has never shown is fitted.  Those
	 * per-surface views are session state only - [cameras] reports just the view of the surface on screen,
	 * which is the one a save writes (docs/format/UMA.md § 7.3).
	 *
	 * Retarget it with [setUvSceneContent] as the editor's shown content changes; do NOT re-register,
	 * which takes a second reference-counted hold the area never releases.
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
	 * Sets what [areaId] draws beyond its scene: its grid geometry and its frame overlays.  Compared by value
	 * when the area's freshness is judged, so a changed value re-renders that area alone and an equal one renders
	 * nothing.  A no-op for an unregistered area.
	 *
	 * @param String       areaId   The area.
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
	 * Every camera the engine remembers, by area and surface: the areas shown now and the ones a workspace tab
	 * switch has put away.  What a save writes as each area's views (docs/format/UMA.md § 7.3).  A UV editor's
	 * entry is the view of the page or layer it shows now; the views it keeps for the others are not here.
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
	 * Frames a screen-pixel rectangle in [areaId], filling the viewport with the dragged box (the Zoom
	 * Region / Shift+B gesture).  Mode-agnostic - the camera does not distinguish Object from Edit mode.
	 *
	 * @param String areaId   The zoomed area.
	 * @param Float  leftPx   One horizontal box edge in viewport pixels.
	 * @param Float  topPx    One vertical box edge in viewport pixels.
	 * @param Float  rightPx  The other horizontal box edge in viewport pixels.
	 * @param Float  bottomPx The other vertical box edge in viewport pixels.
	 */
	fun zoomToRegion(areaId: String, leftPx: Float, topPx: Float, rightPx: Float, bottomPx: Float)

	/**
	 * Sets [areaId]'s camera to 1:1 (one content unit per pixel), centerd.
	 *
	 * @param String areaId The area to reset.
	 */
	fun actualSize(areaId: String)

	/**
	 * Fits the area's content inside [areaId], centerd: the puppet's content bounds, or a UV editor's shown
	 * surface widened to every shown mesh that reaches past it.
	 *
	 * @param String areaId The area to fit.
	 */
	fun fit(areaId: String)

	/**
	 * Fits a world-space rectangle inside [areaId], centerd - the Frame Selected camera move (the
	 * caller computes the selection's world bounds; this only frames them).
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
	 * Pushes the active (last-selected) drawable, so the engine tints it toward the active-selection color
	 * rather than the shared selection color and it reads apart from the rest of a multi-selection.  Null
	 * when nothing is active (Object mode with no drawable active, an in-flight preview stroke, or Edit
	 * mode, whose tint is suppressed anyway).  The engine re-renders on a change.
	 *
	 * @param DrawableId? id The active drawable id, or null when none is active.
	 */
	fun setActiveSelection(id: DrawableId?)

	/**
	 * Pushes which artwork every drawable would display from, or [LayerDrawPlan.EMPTY] to display from
	 * the packed atlas.
	 *
	 * The mapping is published whole and takes effect at once; the PIXELS follow separately and
	 * progressively, through [deliverSourceLayerRasters].  That split is
	 * deliberate: a document can reference hundreds of layers, and decoding them all to switch display
	 * mode is what would stall the switch - or exhaust memory before it finished.
	 *
	 * @param LayerDrawPlan plan Each drawable's mapping into the document's artwork.
	 */
	fun setSourceLayerPlan(plan: LayerDrawPlan)

	/**
	 * Hands decoded artwork to the engine, filling in the plan pushed by [setSourceLayerPlan].
	 *
	 * Decoding must happen off both the UI and render threads, and the batch is consumed rather than
	 * retained, so the caller may - and should - drop its own reference as soon as this returns.  That
	 * is what lets a document's artwork be streamed in chunks instead of held decoded all at once.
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
	 * Pushes the atlas page set the current model's placements render from.
	 *
	 * The session owns the effective pages - a repack composes new ones and undo brings the old ones
	 * back - so the pages arrive through a seam like the model does.  The engine swaps GPU pages and
	 * re-stamps every resident's binding as one operation, and applies an atlas-CHANGING model only
	 * together with the binding composed for it (see [AtlasPageBinding]).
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
	 * Sets the mesh overlay every 2D area draws over the art: the Edit-mode wireframe, dots, and face fills
	 * of the session meshes, or null for none.  The value holds no positions (the renderer reads the art's
	 * own deformed positions), so a gesture's preview pushes leave it as it is; a new value replaces the
	 * old by identity.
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
	 * Sets which deformers every 2D area draws over the art, and in which role, or null for none: a warp as its
	 * lattice, a rotation as a bone.  The value holds no positions (the renderer reads each shape off the pose it
	 * draws), so a pose change leaves it as it is; a new value replaces the old by identity.  An area draws the idle
	 * ones of a kind only while it shows every deformer of that kind, and none of them while it hides its overlays.
	 *
	 * @param DeformerOverlay? overlay The deformers, or null.
	 */
	fun setDeformerOverlay(overlay: DeformerOverlay?)

	/**
	 * Sets the deformer [areaId] draws in the hover color because the pointer is over its lattice or bone there, or
	 * null for none.  The area's frames carry it ([org.umamo.render.FrameOverlays.hoveredDeformer]), so only that
	 * area re-renders, and the other areas showing the same deformer keep its role's color.  Transient view state:
	 * never saved, and carried over every later [setAreaOverlays] of the area until it is set again.  A no-op for an
	 * unregistered area.
	 *
	 * @param String      areaId     The area the pointer is in.
	 * @param DeformerId? deformerId The hovered deformer, or null for none.
	 */
	fun setDeformerHover(areaId: String, deformerId: DeformerId?)

	/**
	 * Sets the cage every 2D area draws over the art from positions of its own, or null for none: the cage of each
	 * warp an Edit- or Pose-mode session shapes, or of each bone an Edit-mode session edits.  Drawn under the Show
	 * Overlays master like the mesh overlay; a new value replaces the old by identity, and a drag frame re-uploads
	 * only the position arrays it replaced.
	 *
	 * @param DirectMeshOverlay? overlay The cage, or null.
	 */
	fun setEditDirectOverlay(overlay: DirectMeshOverlay?)

	/**
	 * Previews deformers at new forms in every 2D area without a model push: each entry, a warp's lattice or a bone's
	 * pivot, stands in for that deformer's grid blend at the pose (its blend shapes still add on top), so its art and
	 * everything nested under it follow, and the deformer layer and the picks read the moved deformer.  An Object-mode
	 * warp drag, a Pose-mode lattice drag, or a move of a bone publishes one per frame; a model push that
	 * changes a deformer's forms re-poses the whole rig and rebuilds the picker, which a drag cannot afford.
	 * [DeformerFormOverrides.Empty] clears the preview; the same instance again is a no-op.
	 *
	 * @param DeformerFormOverrides forms Each previewed deformer's form in its parent's space, before blend shapes.
	 */
	fun setPosePreview(forms: DeformerFormOverrides)

	/**
	 * Tells the panels where a running Object-mode gesture has each drawable it moves whole.  The art itself is
	 * previewed by a model push ([setModel]), which goes to the renderer alone, so without this a moved drawable's
	 * Transform rows would hold still until the gesture landed.  An empty map clears it.
	 *
	 * @param Map<DrawableId, FloatArray> world Each moving drawable's points in world space, interleaved x, z.
	 */
	fun setDrawablePreview(world: Map<DrawableId, FloatArray>)

	/**
	 * Poses deformers at the session's pending Pose-mode forms in every 2D area, each standing in for that deformer's
	 * grid blend at the pose; a [setPosePreview] entry for the same deformer wins while a gesture runs.  The viewport
	 * binding keeps it in step with the session, and a pose gesture's end writes it first, so the frame after the
	 * preview clears already shows what was committed.  [DeformerFormOverrides.Empty] clears it; the same instance
	 * again is a no-op.
	 *
	 * @param DeformerFormOverrides forms Each pending deformer's form in its parent's space, before blend shapes.
	 */
	fun setPoseOverrides(forms: DeformerFormOverrides)

	/**
	 * The deformers whose drawn lattice or bone lies under the cursor in [areaId], best first: a dotted point within
	 * [pointRadiusPx] ahead of a line within [lineRadiusPx], and that ahead of the inside of a bone's body, nearer
	 * first, and a tie to the deformer later in the model.  Only what the area draws can be hit: nothing while it
	 * hides its overlays, and the idle ones of a kind only while it shows every deformer of that kind.
	 *
	 * @param String areaId        The clicked area.
	 * @param Float  cursorXpx     The cursor x in viewport pixels.
	 * @param Float  cursorYpx     The cursor y in viewport pixels.
	 * @param Float  pointRadiusPx How near a dotted point must be, in viewport pixels.
	 * @param Float  lineRadiusPx  How near a line must be, in viewport pixels.
	 * @return List<DeformerId> The hit deformers, best first.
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
	 * Every visible drawable's world-space geometry centroid at the current pose - the mean of its posed
	 * world vertices, interleaved as [x, y].  Object-mode box / circle select caches this at gesture start
	 * (the pose is fixed for the whole drag) and tests each drawable's centroid against the region.  World
	 * space, so it is area-independent: the caller projects with the area's own camera.  Empty until the
	 * first frame's geometry lands.
	 *
	 * @return Map<DrawableId, FloatArray> Per-drawable [x, y] world centroid.
	 */
	fun drawableWorldCentroids(): Map<DrawableId, FloatArray>

	/**
	 * Renders the posed puppet into an image: what the 2D viewport draws, through [frame]'s camera at its
	 * size, over [backdrop], with no selection tint, gizmos, or other editor chrome.  The pose, the shown
	 * drawables, and the artwork are the viewport's own at the moment the render thread takes the request.
	 *
	 * @param ImageFrame    frame    The camera and pixel size to render.
	 * @param FrameBackdrop backdrop What the puppet is drawn over.
	 * @param AreaOverlays  overlays The grid geometry, and the grid lines and axes a grid backdrop draws.
	 * @return RasterImage? The image, straight alpha, top row first; null when the renderer cannot render
	 *   (its context never came up, it was disposed, or the render failed).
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
	 * The shown drawables' world-space extent at the current pose - what the viewport draws, measured, where
	 * [fit] frames the rest pose.  CPU-side, on the calling thread.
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