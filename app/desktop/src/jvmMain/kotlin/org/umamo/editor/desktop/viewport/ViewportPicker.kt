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
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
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
	// Mutable because a repack swaps the page set and the alpha gate must sample the current atlas.
	private var textures: PuppetTextures,
	model: PuppetModel,
) {
	// Triangle indices for visible, meshed drawables only.
	private var pickableIndices: Map<DrawableId, IntArray> = model.pickableIndicesByDrawable()

	// Full-atlas UVs [0, 1] for sampling atlas alpha at the hit point.
	private var pickableUvs: Map<DrawableId, FloatArray> = model.pickableUvsByDrawable()

	// Drawable id -> owning part name for overlap-picker labels.
	private var partNameByDrawableId: Map<DrawableId, String> = model.partNameByDrawable()

	// Drawable id -> display name for overlap-picker labels.
	private var drawableNameByDrawableId: Map<DrawableId, String> = model.drawableNameByDrawable()

	// Drawable id -> drawable for looking up the atlas page during alpha sampling.
	private var drawableById: Map<DrawableId, Drawable> = model.drawables.associateBy { drawable -> drawable.id }

	// Shared art-mesh preview cache for the overlap picker and Outliner hover.
	private val thumbnailer = DrawableThumbnailer(model, textures)

	/**
	 * Swaps the atlas page set after a repack or undo so alpha checks and thumbnails match the viewport.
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
			drawableById = model.drawables.associateBy { drawable -> drawable.id }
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
		// Screen (y-down) to world (z-up), inverse of worldToNdc.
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
	 * Returns all opaque drawables under `(cursorXpx, cursorYpx)` front-to-back with centrality, using the
	 * same hit and alpha gate as [pickAt].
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
	 * Returns world-space centroids for every posed drawable, hidden ones included, for region select to filter.
	 *
	 * @return Map The per-drawable [x, y] world centroid.
	 */
	fun drawableWorldCentroids(): Map<DrawableId, FloatArray> {
		val geometry = renderer.pickGeometry() ?: return emptyMap()

		return centroidsOf(geometry.worldPositions)
	}

	/**
	 * Returns drawn deformers under the cursor ordered best-first, matching [deformerShapesDrawnIn].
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
	 * Returns world-space centers for deformers drawn under [overlays], for box and circle select.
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
	 * Returns a cropped art preview from the shared thumbnailer, or null if untextured or mesh-less.
	 *
	 * @param DrawableId id The drawable to preview.
	 * @return ImageBitmap The cropped preview, or null when untextured or mesh-less.
	 */
	fun thumbnailFor(id: DrawableId): ImageBitmap? = thumbnailer.thumbnailFor(id)

	/**
	 * Returns the shared thumbnail provider for Outliner hover previews.
	 *
	 * @return DrawableThumbnailProvider The shared provider.
	 */
	fun thumbnails(): DrawableThumbnailProvider = thumbnailer

	/**
	 * Returns the owning part's name for [id], or null if it is at the root.
	 *
	 * @param DrawableId id The drawable to look up.
	 * @return String The owning part's name, or null.
	 */
	fun partNameFor(id: DrawableId): String? = partNameByDrawableId[id]

	/**
	 * Returns the display name for [id], or null if it is not pickable.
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
		drawableById[id]?.let(textures::atlasIndexOf)?.let { atlasIndex ->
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
		val atlasIndex = drawableById[id]?.let(textures::atlasIndexOf) ?: return 1f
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