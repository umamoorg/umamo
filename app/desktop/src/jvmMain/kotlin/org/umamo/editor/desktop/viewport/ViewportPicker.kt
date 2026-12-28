package org.umamo.editor.desktop.viewport

import androidx.compose.ui.graphics.ImageBitmap
import org.umamo.render.ContentBounds
import org.umamo.render.FrameOverlays
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.pick.PickCandidate
import org.umamo.render.pick.centroidsOf
import org.umamo.render.pick.deformerCenters
import org.umamo.render.pick.deformerHitsAt
import org.umamo.render.pick.pickAllDrawables
import org.umamo.render.pick.pickDrawable
import org.umamo.render.pick.screenToWorldX
import org.umamo.render.pick.screenToWorldZ
import org.umamo.render.puppet.DeformerOverlay
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.render.puppet.deformerShapesDrawnIn
import org.umamo.render.puppet.deformersDrawnIn
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.atlasKeyByDrawable
import org.umamo.runtime.model.drawableNameByDrawable
import org.umamo.runtime.model.partNameByDrawable
import org.umamo.runtime.model.pickableIndicesByDrawable
import org.umamo.runtime.model.pickableUvsByDrawable
import org.umamo.ui.model.DrawableThumbnailProvider
import org.umamo.ui.model.thumbnails.DrawableThumbnailer

/**
 * CPU-side hit-testing and thumbnails over the renderer's posed pick geometry and retained atlas
 * pixels.  UI thread only; never touches GL.
 *
 * @property PuppetRenderer renderer The renderer, for its pure-CPU pickGeometry() and drawnOrder().
 * @property PuppetTextures textures The atlas pages, for the alpha gate and page sizes.
 */
internal class ViewportPicker(
	private val renderer: PuppetRenderer,
	// var: the session swaps the page set on a repack, and the alpha gate must sample the pixels the
	// GPU is showing - see setTextures.
	private var textures: PuppetTextures,
	model: PuppetModel,
) {
	// Per-drawable triangle indices for hit-testing, restricted to the drawables actually shown (the
	// Parts-panel eyeball cascade) and to those carrying a triangle mesh.  Picking iterates the pose's
	// deformed positions and looks indices up here, so unshown / mesh-less drawables are never hit.
	private var pickableIndices: Map<DrawableId, IntArray> = model.pickableIndicesByDrawable()

	// Per-drawable UVs (full-atlas [0,1]) for the same pickable set, so picking can interpolate the hit
	// point's UV and sample the atlas alpha (rejecting clicks on a mesh's transparent triangle overhang).
	private var pickableUvs: Map<DrawableId, FloatArray> = model.pickableUvsByDrawable()

	// Drawable id -> owning part name, for the overlap-picker row labels.
	private var partNameByDrawableId: Map<DrawableId, String> = model.partNameByDrawable()

	// Drawable id -> its own name, the other half of an overlap-picker row label.
	private var drawableNameByDrawableId: Map<DrawableId, String> = model.drawableNameByDrawable()

	// Drawable id -> atlas lookup key: the source-format id the atlas map is keyed by, resolved through
	// textureSourceId so a duplicate samples its SOURCE's texels for the pick alpha gate.
	private var atlasKeyByDrawableId: Map<DrawableId, String> = model.atlasKeyByDrawable()

	// Art-mesh previews for the overlap picker (the same provider the Outliner hover uses).  Pure CPU over
	// the immutable atlas bytes, so it is built once and shared - a single cache across both consumers.
	private val thumbnailer = DrawableThumbnailer(model, textures)

	/**
	 * Swaps the atlas page set after a repack (or its undo), so the alpha gate and the thumbnails read
	 * the pixels the viewport is showing rather than the set the picker was built over.
	 *
	 * @param PuppetTextures next The new page set.
	 */
	fun setTextures(next: PuppetTextures) {
		if (next === textures) {
			return
		}

		textures = next
		thumbnailer.setTextures(next)
	}

	/**
	 * Refreshes model-derived caches after an edit or undo.  Lookup maps skip positions-only updates;
	 * [thumbnailer] always updates because its bounds cache depends on positions.
	 *
	 * @param PuppetModel model         The current model.
	 * @param Boolean     positionsOnly True when only mesh positions changed since the last update.
	 */
	fun updateModel(model: PuppetModel, positionsOnly: Boolean = false) {
		if (!positionsOnly) {
			pickableIndices = model.pickableIndicesByDrawable()
			pickableUvs = model.pickableUvsByDrawable()
			partNameByDrawableId = model.partNameByDrawable()
			drawableNameByDrawableId = model.drawableNameByDrawable()
			atlasKeyByDrawableId = model.atlasKeyByDrawable()
		}

		thumbnailer.updateModel(model)
	}

	/**
	 * Returns the front-most opaque drawable at `(cursorXpx, cursorYpx)` using the renderer's draw
	 * order and atlas-alpha gate, or null on a miss.
	 *
	 * @param ViewportCamera camera    The area's camera (screen-to-world inverse).
	 * @param Int            width     The area width in pixels.
	 * @param Int            height    The area height in pixels.
	 * @param Float          cursorXpx Cursor X in pixels (top-left origin).
	 * @param Float          cursorYpx Cursor Y in pixels (top-left origin).
	 * @return DrawableId The hit drawable, or null on a miss.
	 */
	fun pickAt(camera: ViewportCamera, width: Int, height: Int, cursorXpx: Float, cursorYpx: Float): DrawableId? {
		if (width <= 0 || height <= 0) {
			return null
		}

		val geometry = renderer.pickGeometry() ?: return null
		// Screen (y-down) to world (y-up), the inverse of the camera's worldToNdc - see ScreenSpacePick.
		val worldX = screenToWorldX(cursorXpx, camera, width)
		val worldZ = screenToWorldZ(cursorYpx, camera, height)

		return pickDrawable(
			worldX,
			worldZ,
			geometry.worldPositions,
			pickableIndices,
			pickableUvs,
			frontRankMap(),
			::sampleTexelAlpha,
		)
	}

	/**
	 * All opaque drawables under a viewport pixel, FRONT-TO-BACK with each one's centrality - for the
	 * Alt-click overlap-picker popup.  Same screen-to-world, hit, and alpha gate as [pickAt].
	 *
	 * @param ViewportCamera camera    The area's camera.
	 * @param Int            width     The area width in pixels.
	 * @param Int            height    The area height in pixels.
	 * @param Float          cursorXpx Cursor X in pixels (top-left origin).
	 * @param Float          cursorYpx Cursor Y in pixels (top-left origin).
	 * @return List The opaque candidates, front-to-back.
	 */
	fun pickAllAt(
		camera: ViewportCamera,
		width: Int,
		height: Int,
		cursorXpx: Float,
		cursorYpx: Float,
	): List<PickCandidate> {
		if (width <= 0 || height <= 0) {
			return emptyList()
		}

		val geometry = renderer.pickGeometry() ?: return emptyList()
		val worldX = screenToWorldX(cursorXpx, camera, width)
		val worldZ = screenToWorldZ(cursorYpx, camera, height)

		return pickAllDrawables(
			worldX,
			worldZ,
			geometry.worldPositions,
			pickableIndices,
			pickableUvs,
			frontRankMap(),
			::atlasSizeOf,
			::sampleTexelAlpha,
		)
	}

	/**
	 * Every visible drawable's world-space centroid at the current pose, for Object-mode region select.  Reads
	 * the same posed pick geometry as [pickAt] and reduces each drawable to its centroid; empty before the
	 * first frame's geometry lands.  Area-independent - the caller projects with its camera.
	 *
	 * @return Map The per-drawable [x, y] world centroid.
	 */
	fun drawableWorldCentroids(): Map<DrawableId, FloatArray> {
		val geometry = renderer.pickGeometry() ?: return emptyMap()

		return centroidsOf(geometry.worldPositions)
	}

	/**
	 * The deformers a frame drawing with [overlays] shows under the cursor, best first, over the same points the
	 * renderer draws ([PuppetRenderer.deformerWorldPoints]) in the shapes it draws them ([deformerShapesDrawnIn]): a
	 * slim lattice by its corners and outer edges, any other lattice by its whole grid, a bone by its kite.
	 *
	 * @param DeformerOverlay? overlay       The deformers the renderer holds, or null.
	 * @param FrameOverlays    overlays      The area's frame options, which decide which deformers it draws.
	 * @param ViewportCamera   camera        The area's camera.
	 * @param Int              width         The area's width in pixels.
	 * @param Int              height        The area's height in pixels.
	 * @param Float            cursorXpx     The cursor x in viewport pixels.
	 * @param Float            cursorYpx     The cursor y in viewport pixels.
	 * @param Float            pointRadiusPx How near a dotted point must be.
	 * @param Float            lineRadiusPx  How near a line must be.
	 * @return List<DeformerId> The hit deformers, best first.
	 */
	fun deformerPicksAt(
		overlay: DeformerOverlay?,
		overlays: FrameOverlays,
		camera: ViewportCamera,
		width: Int,
		height: Int,
		cursorXpx: Float,
		cursorYpx: Float,
		pointRadiusPx: Float,
		lineRadiusPx: Float,
	): List<DeformerId> {
		val drawn = deformerShapesDrawnIn(overlay, renderer.deformerWorldPoints(), overlays)

		return deformerHitsAt(drawn, cursorXpx, cursorYpx, pointRadiusPx, lineRadiusPx, camera, width, height)
	}

	/**
	 * The world-space center of each deformer a frame drawing with [overlays] shows, for box and circle select.
	 *
	 * @param DeformerOverlay? overlay  The deformers the renderer holds, or null.
	 * @param FrameOverlays    overlays The area's frame options.
	 * @return Map<DeformerId, FloatArray> The [x, y] world center per drawn deformer, in model order.
	 */
	fun deformerWorldCenters(overlay: DeformerOverlay?, overlays: FrameOverlays): Map<DeformerId, FloatArray> =
		deformerCenters(deformersDrawnIn(overlay, renderer.deformerWorldPoints(), overlays))

	/**
	 * The world-space extent of the given deformers' lattices and bones at the current pose.
	 *
	 * @param Set<DeformerId> ids The deformers.
	 * @return ContentBounds? The extent, or null when none of them is drawn at this pose.
	 */
	fun deformerWorldExtent(ids: Set<DeformerId>): ContentBounds? = renderer.deformerWorldExtent(ids)

	/**
	 * A small preview of a drawable's art for the overlap-picker popup, delegated to the shared thumbnailer
	 * (the same provider the Outliner hover uses).  Returns null for an untextured or mesh-less drawable.
	 *
	 * @param DrawableId id The drawable to preview.
	 * @return ImageBitmap The cropped preview, or null when untextured or mesh-less.
	 */
	fun thumbnailFor(id: DrawableId): ImageBitmap? = thumbnailer.thumbnailFor(id)

	/**
	 * The shared art-mesh thumbnail provider, exposed so the host can wire it to the Outliner hover preview.
	 *
	 * @return DrawableThumbnailProvider The shared provider.
	 */
	fun thumbnails(): DrawableThumbnailProvider = thumbnailer

	/**
	 * The name of the part a drawable belongs to, for the overlap-picker row labels, or null when the
	 * drawable sits at the root with no owning part.
	 *
	 * @param DrawableId id The drawable to look up.
	 * @return String The owning part's name, or null.
	 */
	fun partNameFor(id: DrawableId): String? = partNameByDrawableId[id]

	/**
	 * A drawable's own display name, for the overlap-picker row labels, or null when it is not pickable
	 * in the current model.
	 *
	 * @param DrawableId id The drawable to look up.
	 * @return String The drawable's name, or null.
	 */
	fun drawableNameFor(id: DrawableId): String? = drawableNameByDrawableId[id]

	/**
	 * The renderer's resolved back-to-front draw list as a front-rank map (higher index = more front).
	 *
	 * @return Map<DrawableId, Float> Each drawn drawable's rank, higher being nearer the front.
	 */
	private fun frontRankMap(): Map<DrawableId, Float> =
		renderer.drawnOrder().withIndex().associate { (index, id) -> id to index.toFloat() }

	/**
	 * The drawable's atlas page size (width, height) in texels, or null when it is untextured.
	 *
	 * @param DrawableId id The drawable.
	 * @return Pair<Int, Int>? The page's width and height in texels, or null.
	 */
	private fun atlasSizeOf(id: DrawableId): Pair<Int, Int>? =
		textures.atlasIndexByDrawableId[atlasKeyByDrawableId[id] ?: id.raw]?.let { atlasIndex ->
			textures.atlases.getOrNull(atlasIndex)?.let { image -> image.width to image.height }
		}

	/**
	 * Samples texel alpha (0..1) from the retained CPU atlas at `(u, v)`.  Untextured drawables return
	 * 1f; out-of-range UVs return 0f.
	 *
	 * @param DrawableId id The drawable.
	 * @param Float      u  The full-atlas U.
	 * @param Float      v  The full-atlas V.
	 * @return Float The texel alpha, 0..1.
	 */
	private fun sampleTexelAlpha(id: DrawableId, u: Float, v: Float): Float {
		val atlasIndex = textures.atlasIndexByDrawableId[atlasKeyByDrawableId[id] ?: id.raw] ?: return 1f
		val image = textures.atlases.getOrNull(atlasIndex) ?: return 1f

		if (!(u >= 0f && u < 1f && v >= 0f && v < 1f)) {
			return 0f
		}

		val px = (u * image.width).toInt().coerceAtMost(image.width - 1)
		val py = (v * image.height).toInt().coerceAtMost(image.height - 1)
		val alpha = image.rgba[(py * image.width + px) * 4 + 3].toInt() and 0xFF

		return alpha / 255f
	}
}