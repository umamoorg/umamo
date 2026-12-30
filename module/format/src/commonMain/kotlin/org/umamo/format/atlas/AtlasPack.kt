package org.umamo.format.atlas

import org.umamo.format.art.DEFAULT_ALPHA_THRESHOLD
import org.umamo.format.art.LayerBounds
import org.umamo.format.art.LayerRaster
import org.umamo.format.art.SourceArt
import org.umamo.format.art.SourceLayer
import org.umamo.format.art.analyzeAlpha
import org.umamo.format.raster.RasterImage
import kotlin.math.ceil
import kotlin.math.floor

/*
 * Atlas packer: packs source-layer rasters into pages and returns a placement report.
 * Kept separate from `art` so `art` does not depend on `raster`.
 */

/**
 * Extra area a tile's placement must keep clear, in raster-local pixels (e.g., an art mesh extending
 * outside the opaque bounds).  Edges are exclusive on right/bottom and may extend past the raster.
 *
 * @property Int left   The reserved rect's left edge.
 * @property Int top    The reserved rect's top edge.
 * @property Int right  The reserved rect's right edge, exclusive.
 * @property Int bottom The reserved rect's bottom edge, exclusive.
 */
public data class AtlasPackReserve(
	val left: Int,
	val top: Int,
	val right: Int,
	val bottom: Int,
) {
	init {
		require(right >= left && bottom >= top) { "reserve must not be inverted: $left..$right x $top..$bottom" }
	}
}

/**
 * Pre-decided tile placement that stays fixed while free tiles pack around it.
 *
 * Stored as a full tile-to-page affine so rotated, scaled, or sub-pixel placements are preserved.
 *
 * @property Int        pageIndex  The page the tile stays on.
 * @property FloatArray tileToPage The affine (m00, m01, m02, m10, m11, m12) mapping tile pixels to
 *                                 page pixels, both frames y-down ([AtlasTilePlacement]'s convention).
 */
public class AtlasPackFixed(
	public val pageIndex: Int,
	public val tileToPage: FloatArray,
) {
	init {
		require(pageIndex >= 0) { "fixed page index must not be negative: $pageIndex" }
		require(tileToPage.size == 6) { "a fixed placement needs a 2x3 affine, got ${tileToPage.size} components" }
	}
}

/**
 * One tile to pack: a stable key plus the straight-alpha pixels to place.
 *
 * Pixels are taken by reference and never mutated, matching how the flat-raster adapter hands a
 * buffer through; the caller must not mutate [rgba] while a pack is running.
 *
 * A plain class, not a data class: it wraps a pixel buffer whose generated structural equality would
 * deep-compare on every call, the same reason [LayerRaster] and [RasterImage] are plain classes.
 *
 * @property String            key     The tile's stable identity, unique within one pack.
 * @property Int               width   The raster width in pixels.
 * @property Int               height  The raster height in pixels.
 * @property ByteArray         rgba    RGBA8888 pixels, straight alpha, row-major from the top row.
 * @property AtlasPackReserve? reserve Extra area to keep clear around this tile (a mesh's reach),
 *                                     unioned with the opaque trim; null reserves the trim alone.
 * @property AtlasPackFixed?   fixed   Where the tile already sits and stays, or null to let the
 *                                     packer place it.
 */
public class AtlasPackItem(
	public val key: String,
	public val width: Int,
	public val height: Int,
	public val rgba: ByteArray,
	public val reserve: AtlasPackReserve? = null,
	public val fixed: AtlasPackFixed? = null,
) {
	init {
		require(width >= 0 && height >= 0) { "tile '$key' has negative dimensions: $width x $height" }
		require(rgba.size.toLong() == width.toLong() * height.toLong() * 4L) {
			"tile '$key' rgba size ${rgba.size} does not match $width x $height x 4"
		}
	}
}

/**
 * How to pack.
 *
 * @property Int     maxPageSize         The square page side pages are packed against, in pixels.
 * @property Int     gutter              Transparent spacing reserved around every tile and at the page border.
 * @property Int     extrude             How many pixels of gutter around each tile carry its edge color, at zero alpha.
 * @property Boolean allowRotation       Whether a tile may be quarter-turned to pack tighter.
 * @property Boolean powerOfTwoPages     Whether final page dimensions round up to a power of two.
 * @property Boolean squarePages         Whether final pages are square, as every corpus atlas is.
 * @property Boolean shrinkPages         Whether pages size themselves to the document instead of staying at [maxPageSize].
 * @property Int     alphaThreshold      Minimum alpha byte (1..255) for a pixel to count as opaque when trimming.
 * @property Int     minimumOpaquePixels Tiles with fewer opaque pixels than this are reported rather than packed.
 */
public data class AtlasPackOptions(
	val maxPageSize: Int = 4096,
	val gutter: Int = 2,
	val extrude: Int = 2,
	val allowRotation: Boolean = false,
	val powerOfTwoPages: Boolean = true,
	val squarePages: Boolean = true,
	val shrinkPages: Boolean = true,
	val alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
	val minimumOpaquePixels: Int = 1,
)

/**
 * Where one tile landed, in whole page pixels.
 *
 * [pageX] / [pageY] locate the tile itself, not its gutter footprint.  The trim fields say which part
 * of the source raster was packed: a tile is trimmed to its opaque bounds, so the source pixel
 * (trimLeft + tileX, trimTop + tileY) is what sits at the placed position.  A [quarterTurns] of 1
 * means the tile was rotated one counter-clockwise quarter turn in the page's y-down frame, which
 * swaps its on-page width and height.
 *
 * @property String key          The packed tile's key.
 * @property Int    pageIndex    The page it landed on.
 * @property Int    pageX        The tile's left edge on the page.
 * @property Int    pageY        The tile's top edge on the page.
 * @property Int    trimLeft     The opaque bounds' left edge within the source raster.
 * @property Int    trimTop      The opaque bounds' top edge within the source raster.
 * @property Int    trimWidth    The opaque bounds' width, before any rotation.
 * @property Int    trimHeight   The opaque bounds' height, before any rotation.
 * @property Int    quarterTurns 0 for upright, 1 for one counter-clockwise quarter turn.
 */
public data class AtlasPackPlacement(
	val key: String,
	val pageIndex: Int,
	val pageX: Int,
	val pageY: Int,
	val trimLeft: Int,
	val trimTop: Int,
	val trimWidth: Int,
	val trimHeight: Int,
	val quarterTurns: Int,
) {
	/** The tile's width on the page, after any quarter turn. */
	public val pageWidth: Int
		get() = if (quarterTurns == 0) trimWidth else trimHeight

	/** The tile's height on the page, after any quarter turn. */
	public val pageHeight: Int
		get() = if (quarterTurns == 0) trimHeight else trimWidth
}

/** Why a tile was not packed. */
public enum class AtlasPackSkipReason {
	/** Nothing in the raster met the alpha threshold - an empty layer, or a transparent placeholder. */
	NoOpaquePixels,

	/** The tile has opaque pixels but fewer than the configured minimum. */
	BelowMinimumCoverage,

	/** The trimmed tile plus its gutter does not fit a page even on its own. */
	LargerThanPage,

	/**
	 * The tile is fixed at a spot that does not fit inside the largest page the pack may use - its
	 * opaque art runs past the right or bottom edge.  Reserve and gutter alone spilling past the edge
	 * do not refuse: they are clamped, the way a free pack's page-border gutter is.
	 */
	FixedOutsidePage,
}

/**
 * One tile that was not packed, and why.
 *
 * @property String              key    The tile's key.
 * @property AtlasPackSkipReason reason Why it was left out.
 */
public data class AtlasPackSkip(
	val key: String,
	val reason: AtlasPackSkipReason,
)

/**
 * One fixed tile the pack kept where it was: the page it stayed on, the trim it painted there, and
 * the affine it painted through.  A tile with nothing opaque is kept too, with an empty trim: it
 * painted nothing, and its reserve held its spot.
 *
 * A plain class: [tileToPage] is an array.
 *
 * @property String     key        The tile's key.
 * @property Int        pageIndex  The page it stayed on.
 * @property Int        trimLeft   The opaque bounds' left edge within the source raster.
 * @property Int        trimTop    The opaque bounds' top edge within the source raster.
 * @property Int        trimWidth  The opaque bounds' width.
 * @property Int        trimHeight The opaque bounds' height.
 * @property FloatArray tileToPage The affine it was painted through, as the caller gave it.
 */
public class AtlasPackFixedPlacement(
	public val key: String,
	public val pageIndex: Int,
	public val trimLeft: Int,
	public val trimTop: Int,
	public val trimWidth: Int,
	public val trimHeight: Int,
	public val tileToPage: FloatArray,
)

/**
 * The packing outcome: composed pages plus [placements], [fixed], and [skipped] partitioning the
 * input keys.  Plain class because [pages] holds pixel buffers.
 *
 * @property List pages      The composed atlas pages, in page-index order.
 * @property List placements Where each packed tile landed, in the caller's input order.
 * @property List skipped    The tiles left out, in the caller's input order.
 * @property List fixed      The tiles kept where they were, in the caller's input order.
 */
public class AtlasPackResult(
	public val pages: List<RasterImage>,
	public val placements: List<AtlasPackPlacement>,
	public val skipped: List<AtlasPackSkip>,
	public val fixed: List<AtlasPackFixedPlacement> = emptyList(),
) {
	/**
	 * The fraction of a page's area covered by tile pixels, ignoring gutters and extrusion.  A packed
	 * tile covers its trim; a fixed tile covers its trim through its affine's area scale.
	 *
	 * @param Int pageIndex The page to measure.
	 * @return Float The covered fraction, in 0.0..1.0.
	 */
	public fun pageOccupancy(pageIndex: Int): Float {
		val page = pages[pageIndex]
		var covered = 0.0

		for (placement in placements) {
			if (placement.pageIndex == pageIndex) {
				covered += placement.trimWidth.toDouble() * placement.trimHeight.toDouble()
			}
		}

		for (kept in fixed) {
			if (kept.pageIndex == pageIndex) {
				val affine = kept.tileToPage
				val areaScale = kotlin.math.abs(affine[0] * affine[4] - affine[1] * affine[3])
				covered += kept.trimWidth.toDouble() * kept.trimHeight.toDouble() * areaScale
			}
		}

		return (covered / (page.width.toDouble() * page.height.toDouble())).toFloat()
	}
}

/**
 * A fixed tile's page footprint before the pack decides a page side: its trim widened by its reserve,
 * through its affine, rounded out to pixels and grown by the gutter on every side.
 *
 * @property Int itemIndex The fixed item.
 * @property Int pageIndex The page it stays on.
 * @property Int left      The footprint's left edge, gutter included, clamped to the page.
 * @property Int top       The footprint's top edge, gutter included, clamped to the page.
 * @property Int right     The footprint's right edge, exclusive, gutter included, clamped to the page.
 * @property Int bottom    The footprint's bottom edge, exclusive, gutter included, clamped to the page.
 * @property Int artRight  The opaque art's right edge, exclusive - what decides whether the tile fits.
 * @property Int artBottom The opaque art's bottom edge, exclusive.
 */
private class FixedFootprint(
	val itemIndex: Int,
	val pageIndex: Int,
	val left: Int,
	val top: Int,
	val right: Int,
	val bottom: Int,
	val artRight: Int,
	val artBottom: Int,
) {
	/**
	 * The footprint as the rect packer's seed.
	 *
	 * @return RectPackSeed The seed: the page and the footprint's rectangle.
	 */
	fun toSeed(): RectPackSeed = RectPackSeed(pageIndex, left, top, right - left, bottom - top)
}

/**
 * Packs tiles into atlas pages and composes the page pixels.
 *
 * Deterministic: tiles are ordered by descending max side, descending area, then key.  Items with
 * [AtlasPackItem.fixed] stay at their given page and affine; free tiles pack around them.
 *
 * @param List             items   The tiles to pack; keys must be unique.
 * @param AtlasPackOptions options The packing policy.
 * @return AtlasPackResult The composed pages, the placements, the tiles kept fixed, and the tiles left out.
 */
public fun packAtlas(
	items: List<AtlasPackItem>,
	options: AtlasPackOptions = AtlasPackOptions(),
): AtlasPackResult {
	require(options.maxPageSize > 0) { "maxPageSize must be positive: ${options.maxPageSize}" }
	require(options.gutter >= 0) { "gutter must be non-negative: ${options.gutter}" }
	require(options.extrude in 0..options.gutter) {
		"extrude must be in 0..gutter (${options.gutter}) so no tile's extrusion reaches another: ${options.extrude}"
	}
	require(options.alphaThreshold in 1..255) { "alphaThreshold must be in 1..255: ${options.alphaThreshold}" }
	require(options.minimumOpaquePixels >= 0) {
		"minimumOpaquePixels must be non-negative: ${options.minimumOpaquePixels}"
	}
	require(items.distinctBy { item -> item.key }.size == items.size) {
		"atlas pack item keys must be unique; duplicates make the packing order ambiguous"
	}

	// Trim to opaque bounds (widened to any caller reserve) plus gutter.
	val trims = arrayOfNulls<LayerBounds>(items.size)
	val reserves = arrayOfNulls<LayerBounds>(items.size)
	val skipped = ArrayList<AtlasPackSkip>()
	val requests = ArrayList<RectPackRequest>(items.size)
	val fixedFootprints = ArrayList<FixedFootprint>()

	for ((itemIndex, item) in items.withIndex()) {
		val analysis = analyzeAlpha(item.width, item.height, item.rgba, options.alphaThreshold)
		val heldFixed = item.fixed

		// A fixed tile stays where it is whatever its art holds.  With nothing opaque it paints nothing,
		// but its reserve (its meshes' reach), or with none its whole raster, still keeps every other tile
		// off the spot its drawables sample.
		if (heldFixed != null && (analysis == null || analysis.opaquePixelCount < options.minimumOpaquePixels)) {
			val reach = item.reserve
			val bounds =
				affineBounds(
					heldFixed.tileToPage,
					(reach?.left ?: 0).toFloat(),
					(reach?.top ?: 0).toFloat(),
					(reach?.right ?: item.width).toFloat(),
					(reach?.bottom ?: item.height).toFloat(),
				)
			fixedFootprints.add(
				FixedFootprint(
					itemIndex = itemIndex,
					pageIndex = heldFixed.pageIndex,
					left = floor(bounds[0] - options.gutter).toInt().coerceAtLeast(0),
					top = floor(bounds[1] - options.gutter).toInt().coerceAtLeast(0),
					right = ceil(bounds[2] + options.gutter).toInt().coerceIn(0, options.maxPageSize),
					bottom = ceil(bounds[3] + options.gutter).toInt().coerceIn(0, options.maxPageSize),
					artRight = 0,
					artBottom = 0,
				),
			)

			continue
		}

		if (analysis == null) {
			skipped.add(AtlasPackSkip(item.key, AtlasPackSkipReason.NoOpaquePixels))

			continue
		}

		if (analysis.opaquePixelCount < options.minimumOpaquePixels) {
			skipped.add(AtlasPackSkip(item.key, AtlasPackSkipReason.BelowMinimumCoverage))

			continue
		}

		val trim = analysis.opaqueBounds
		val reserveLeft = minOf(trim.left, item.reserve?.left ?: trim.left)
		val reserveTop = minOf(trim.top, item.reserve?.top ?: trim.top)
		val reserveRight = maxOf(trim.left + trim.width, item.reserve?.right ?: (trim.left + trim.width))
		val reserveBottom = maxOf(trim.top + trim.height, item.reserve?.bottom ?: (trim.top + trim.height))
		trims[itemIndex] = trim
		reserves[itemIndex] = LayerBounds(reserveLeft, reserveTop, reserveRight - reserveLeft, reserveBottom - reserveTop)
		val fixed = item.fixed

		if (fixed != null) {
			val bounds = affineBounds(fixed.tileToPage, reserveLeft.toFloat(), reserveTop.toFloat(), reserveRight.toFloat(), reserveBottom.toFloat())
			val artBounds =
				affineBounds(fixed.tileToPage, trim.left.toFloat(), trim.top.toFloat(), (trim.left + trim.width).toFloat(), (trim.top + trim.height).toFloat())
			// Clamp overhangs at top/left; at right/bottom, only the opaque art decides whether the tile
			// fits, so a clamped reserve/gutter from a prior free pack does not reject the tile.
			fixedFootprints.add(
				FixedFootprint(
					itemIndex = itemIndex,
					pageIndex = fixed.pageIndex,
					left = floor(bounds[0] - options.gutter).toInt().coerceAtLeast(0),
					top = floor(bounds[1] - options.gutter).toInt().coerceAtLeast(0),
					right = ceil(bounds[2] + options.gutter).toInt().coerceIn(0, options.maxPageSize),
					bottom = ceil(bounds[3] + options.gutter).toInt().coerceIn(0, options.maxPageSize),
					artRight = ceil(artBounds[2]).toInt().coerceAtLeast(0),
					artBottom = ceil(artBounds[3]).toInt().coerceAtLeast(0),
				),
			)

			continue
		}

		requests.add(
			RectPackRequest(
				itemIndex = itemIndex,
				width = reserveRight - reserveLeft + 2 * options.gutter,
				height = reserveBottom - reserveTop + 2 * options.gutter,
			),
		)
	}

	requests.sortWith(
		compareByDescending<RectPackRequest> { request -> maxOf(request.width, request.height) }
			.thenByDescending { request -> request.width.toLong() * request.height.toLong() }
			.thenBy { request -> items[request.itemIndex].key },
	)

	// A fixed tile whose ART runs past the largest page can never be kept; every other one seeds each
	// trial pack, so the side the pack settles on always holds them all.
	val keptFootprints = ArrayList<FixedFootprint>(fixedFootprints.size)

	for (footprint in fixedFootprints) {
		if (footprint.artRight > options.maxPageSize || footprint.artBottom > options.maxPageSize) {
			skipped.add(AtlasPackSkip(items[footprint.itemIndex].key, AtlasPackSkipReason.FixedOutsidePage))
		} else {
			keptFootprints.add(footprint)
		}
	}

	val seeds = keptFootprints.map { footprint -> footprint.toSeed() }
	val packingSide = choosePackingSide(requests, seeds, options)
	val layout = packRects(requests, packingSide, options.allowRotation, seeds)

	for (itemIndex in layout.oversizedItemIndices) {
		skipped.add(AtlasPackSkip(items[itemIndex].key, AtlasPackSkipReason.LargerThanPage))
	}

	val pageWidths = IntArray(layout.usedWidths.size)
	val pageHeights = IntArray(layout.usedHeights.size)

	for (pageIndex in layout.usedWidths.indices) {
		val sizes = finalPageSize(layout.usedWidths[pageIndex], layout.usedHeights[pageIndex], packingSide, options)
		pageWidths[pageIndex] = sizes.first
		pageHeights[pageIndex] = sizes.second
	}

	val placementByItemIndex = arrayOfNulls<AtlasPackPlacement>(items.size)

	for (slot in layout.slots) {
		val item = items[slot.itemIndex]
		val trim = checkNotNull(trims[slot.itemIndex]) { "packed tile '${item.key}' has no trim" }
		val reserve = checkNotNull(reserves[slot.itemIndex]) { "packed tile '${item.key}' has no reserve" }
		// Record the trim's page position, not the reservation's; under a counter-clockwise quarter
		// turn, reserve-local (u, v) maps to (v, reserveWidth - u).
		val trimOffsetX = trim.left - reserve.left
		val trimOffsetY = trim.top - reserve.top
		val placedOffsetX = if (slot.rotated) trimOffsetY else trimOffsetX
		val placedOffsetY = if (slot.rotated) reserve.width - trimOffsetX - trim.width else trimOffsetY
		placementByItemIndex[slot.itemIndex] =
			AtlasPackPlacement(
				key = item.key,
				pageIndex = slot.pageIndex,
				pageX = slot.x + options.gutter + placedOffsetX,
				pageY = slot.y + options.gutter + placedOffsetY,
				trimLeft = trim.left,
				trimTop = trim.top,
				trimWidth = trim.width,
				trimHeight = trim.height,
				quarterTurns = if (slot.rotated) 1 else 0,
			)
	}

	val placements = placementByItemIndex.filterNotNull()

	// The free tiles compose through the packer's blit; the fixed tiles then paint over the same
	// buffers in input order through the affine painter, exactly as a derivation paints them.
	val pages = composeAtlasPages(pageWidths, pageHeights, items, placements, options.extrude)
	val fixedPlacements = ArrayList<AtlasPackFixedPlacement>(keptFootprints.size)

	for (footprint in keptFootprints) {
		val item = items[footprint.itemIndex]
		val fixed = checkNotNull(item.fixed) { "fixed tile '${item.key}' lost its placement" }
		val trim = trims[footprint.itemIndex]

		// A fixed tile with nothing opaque has no trim and paints nothing; it is still kept.
		if (trim == null) {
			fixedPlacements.add(AtlasPackFixedPlacement(item.key, footprint.pageIndex, 0, 0, 0, 0, fixed.tileToPage))

			continue
		}

		val page = pages[footprint.pageIndex]
		paintTilePlacement(page.rgba, page.width, page.height, item, trim, fixed.tileToPage, options.extrude)
		fixedPlacements.add(AtlasPackFixedPlacement(item.key, footprint.pageIndex, trim.left, trim.top, trim.width, trim.height, fixed.tileToPage))
	}

	val inputOrderByKey = items.withIndex().associate { (itemIndex, item) -> item.key to itemIndex }

	return AtlasPackResult(
		pages = pages,
		placements = placements,
		skipped = skipped.sortedBy { skip -> inputOrderByKey.getValue(skip.key) },
		fixed = fixedPlacements,
	)
}

/**
 * Builds pack items from this document's layers, one per layer, keyed by its stable layer id.
 *
 * Layer kind, visibility, and sliver policy are the caller's to apply through [include], as with
 * alpha analysis; the default packs every layer.
 *
 * A duplicate layer id (possible from the PSD name-and-order fallback, where no lyid is written) is
 * disambiguated with the layer's draw order rather than rejected, since the collision is an artifact
 * of a weak source key and not a caller mistake.
 *
 * @param Function include Which layers to pack; defaults to all of them.
 * @return List One pack item per included layer, in document draw order.
 */
public fun SourceArt.atlasPackItems(include: (SourceLayer) -> Boolean = { true }): List<AtlasPackItem> {
	val usedKeys = HashSet<String>()

	return layers.filter(include).map { layer ->
		var key = layer.id.raw

		if (!usedKeys.add(key)) {
			key = "${layer.id.raw}#${layer.order}"
			usedKeys.add(key)
		}

		AtlasPackItem(key, layer.raster.width, layer.raster.height, layer.raster.rgba)
	}
}

/**
 * Chooses the smallest power-of-two page side that fits without adding pages or overflowing items.
 *
 * Packing straight against [AtlasPackOptions.maxPageSize] and cropping spreads small documents
 * along the top edge and wastes area when squared up.
 *
 * @param List             requests The footprints to be packed.
 * @param List             seeds    The fixed footprints every trial must keep.
 * @param AtlasPackOptions options  The packing policy.
 * @return Int The page side to pack against.
 */
private fun choosePackingSide(
	requests: List<RectPackRequest>,
	seeds: List<RectPackSeed>,
	options: AtlasPackOptions,
): Int {
	if (!options.shrinkPages || (requests.isEmpty() && seeds.isEmpty())) {
		return options.maxPageSize
	}

	val baseline = packRects(requests, options.maxPageSize, options.allowRotation, seeds)
	val fitting = requests.filter { request -> request.width <= options.maxPageSize && request.height <= options.maxPageSize }

	if (fitting.isEmpty() && seeds.isEmpty()) {
		return options.maxPageSize
	}

	val largestRequest = fitting.maxOfOrNull { request -> maxOf(request.width, request.height) } ?: 1
	val farthestSeed = seeds.maxOfOrNull { seed -> maxOf(seed.x + seed.width, seed.y + seed.height) } ?: 1
	var side = roundUpToPowerOfTwo(maxOf(largestRequest, farthestSeed, 1))

	while (side < options.maxPageSize) {
		val trial = packRects(requests, side, options.allowRotation, seeds)

		if (trial.usedWidths.size <= baseline.usedWidths.size &&
			trial.oversizedItemIndices.size == baseline.oversizedItemIndices.size
		) {
			return side
		}

		side = side shl 1
	}

	return options.maxPageSize
}

/**
 * Resolves one page's final dimensions from the extent the packer actually used.
 *
 * @param Int              usedWidth   The rightmost footprint edge on the page, gutter included.
 * @param Int              usedHeight  The lowest footprint edge on the page, gutter included.
 * @param Int              packingSide The page side the pack ran against.
 * @param AtlasPackOptions options     The packing policy.
 * @return Pair The page width and height in pixels.
 */
private fun finalPageSize(usedWidth: Int, usedHeight: Int, packingSide: Int, options: AtlasPackOptions): Pair<Int, Int> {
	if (!options.shrinkPages) {
		return packingSide to packingSide
	}

	var width = usedWidth
	var height = usedHeight

	if (options.squarePages) {
		width = maxOf(width, height)
		height = width
	}

	if (options.powerOfTwoPages) {
		width = roundUpToPowerOfTwo(width)
		height = roundUpToPowerOfTwo(height)
	}

	return minOf(width, packingSide) to minOf(height, packingSide)
}

/**
 * Rounds a positive extent up to the next power of two.
 *
 * @param Int extent The extent in pixels; at least 1.
 * @return Int The smallest power of two that is at least [extent].
 */
private fun roundUpToPowerOfTwo(extent: Int): Int {
	var size = 1

	while (size < extent) {
		size = size shl 1
	}

	return size
}