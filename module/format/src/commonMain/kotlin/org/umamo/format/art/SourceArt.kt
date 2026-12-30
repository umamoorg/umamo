package org.umamo.format.art

import org.umamo.format.FormatCodec
import org.umamo.format.ReadOnlyCodec
import kotlin.jvm.JvmInline

/**
 * Stable identity of a source-art layer, format-agnostic.
 *
 * A value class, so a raw layer name cannot be passed where a layer id is expected.  The meaning
 * of the wrapped value depends on the source: a CLIP or Krita layer uuid, a PSD lyid when the file
 * carries one, else a name/path fallback ([SourceLayer.idIsStable] says which).
 *
 * The `kotlin.jvm.JvmInline` import is load-bearing, not noise: `kotlin.jvm.*` is a default import
 * only on JVM targets, so without it this file stops compiling the moment a non-JVM target
 * (Kotlin/Native, for iPadOS) is added.  The annotation is an optional expectation, so non-JVM
 * targets simply ignore it.
 */
@JvmInline
value class LayerId(val raw: String)

/**
 * Position and size of a layer on the source canvas, in pixels, with a top-left origin (the
 * image/PSD convention).  The renderer flips Y when mapping to GL's bottom-left origin.
 * [AlphaAnalysis.opaqueBounds] reuses this shape raster-locally, with left/top relative to the
 * raster's own origin instead of the canvas.
 */
data class LayerBounds(
	val left: Int,
	val top: Int,
	val width: Int,
	val height: Int,
) {
	/** The rectangle's area in pixels; zero for an empty one. */
	val area: Long get() = if (width <= 0 || height <= 0) 0L else width.toLong() * height.toLong()

	/**
	 * How much of the union of this rectangle and [other] both cover: 1 for the same rectangle, 0 for
	 * disjoint ones - the overlap measure a layer matcher scores a candidate's placement on.
	 *
	 * @param LayerBounds other The other rectangle.
	 * @return Float The intersection over the union, 0 when either rectangle is empty.
	 */
	fun intersectionOverUnion(other: LayerBounds): Float {
		if (area == 0L || other.area == 0L) {
			return 0f
		}

		val overlapWidth = minOf(left + width, other.left + other.width) - maxOf(left, other.left)
		val overlapHeight = minOf(top + height, other.top + other.height) - maxOf(top, other.top)

		if (overlapWidth <= 0 || overlapHeight <= 0) {
			return 0f
		}

		val intersection = overlapWidth.toLong() * overlapHeight.toLong()

		return intersection.toFloat() / (area + other.area - intersection).toFloat()
	}
}

/**
 * How a layer composites onto what's beneath it - the full PSD/Clip Studio/Krita blend-mode set.
 *
 * Source art (PSD, CLIP, KRA) shares essentially the same blend-mode vocabulary, so the neutral
 * model carries it verbatim rather than collapsing it.  A renderer that only supports a subset
 * (Cubism drawables are Normal/Add/Multiply) maps the rest down at draw time - that is a render
 * concern, not a reason to discard the source's intent here.  Defaults to [Normal] (source-over).
 * CSP-specific names noted: [GlowDodge] and [AddGlow] are CSP's clamped Color-Dodge/Add variants;
 * [Luminosity] is CSP's "Brightness".
 */
enum class LayerBlend {
	Normal,
	Darken,
	Multiply,
	ColorBurn,
	LinearBurn,
	Subtract,
	DarkerColor,
	Lighten,
	Screen,
	ColorDodge,
	GlowDodge,
	Add,
	AddGlow,
	LighterColor,
	Overlay,
	SoftLight,
	HardLight,
	VividLight,
	LinearLight,
	PinLight,
	HardMix,
	Difference,
	Exclusion,
	Hue,
	Saturation,
	Color,
	Luminosity,
	Divide,
}

/**
 * What kind of source layer this is - chiefly, whether it carries ingestible raster pixels.
 *
 * A raster-ingesting consumer cares most about [Raster] (has decodable pixels) versus everything
 * else (no stored raster).  The non-raster kinds are still surfaced so a consumer can report or
 * skip them knowingly rather than treating them as empty raster layers: [Text] and [Vector] are
 * object layers whose content is regenerated from object data on load (no persisted raster);
 * [Adjustment] is a procedural correction/filter layer; [Fill] is a paper/solid-fill layer.
 */
enum class SourceLayerKind {
	Raster,
	Text,
	Vector,
	Adjustment,
	Fill,
	Unknown,
}

/**
 * Which of the four output channels a layer writes when composited; a disabled channel passes
 * through from the content below instead of being written by this layer.  Defaults to all enabled,
 * since most sources do not expose per-channel masking.  Krita's channelflags populates this; a
 * disabled alpha is the same underlying signal as inherit-alpha clipping (see SourceLayer.clipped).
 */
data class ChannelMask(
	val red: Boolean,
	val green: Boolean,
	val blue: Boolean,
	val alpha: Boolean,
) {
	companion object {
		/** All channels enabled - the default when a source exposes no per-channel masking. */
		val ALL: ChannelMask = ChannelMask(red = true, green = true, blue = true, alpha = true)
	}
}

/**
 * Decoded pixels for one layer: RGBA8888, straight (non-premultiplied) alpha, row-major from
 * the top, sized to the layer's cropped [bounds][SourceLayer.bounds] (not the full canvas).
 *
 * A plain class, not a `data class`: it wraps a large [rgba] buffer for which generated structural
 * equals/hashCode would be a footgun (a deep array compare on every call).  Identity equality is the
 * right default here.
 */
class LayerRaster(
	val width: Int,
	val height: Int,
	val rgba: ByteArray,
)

/**
 * Whether this raster matches [other] in dimensions and RGBA bytes.
 *
 * @param LayerRaster other The raster to compare with.
 * @return Boolean True when both rasters have identical size and pixel data.
 */
fun LayerRaster.hasPixelsOf(other: LayerRaster): Boolean = width == other.width && height == other.height && rgba.contentEquals(other.rgba)

/**
 * Whether every pixel of this raster is fully transparent - a layer the artist erased to nothing, as
 * opposed to one that merely fell under an import's alpha threshold.
 *
 * @return Boolean True when no pixel has any alpha.
 */
fun LayerRaster.isFullyTransparent(): Boolean {
	var offset = 3

	while (offset < rgba.size) {
		if (rgba[offset].toInt() != 0) {
			return false
		}

		offset += 4
	}

	return true
}

/**
 * One layer of ingested source art, neutral across PSD/CLIP/KRA.  [id] is the re-import join key;
 * [groupPath] is the slash-joined group hierarchy used as the PSD fallback key when [id] is weak.
 */
interface SourceLayer {
	val id: LayerId
	val name: String
	val groupPath: String

	/**
	 * What kind of layer this is.  Defaults to [SourceLayerKind.Raster] - the common case and the only
	 * kind the PSD/KRA readers emit - so only readers that surface non-raster layers (CLIP) override
	 * it.  A raster-only consumer ingests [SourceLayerKind.Raster] and skips the rest.
	 */
	val kind: SourceLayerKind get() = SourceLayerKind.Raster

	/**
	 * Whether this layer is shown (the eye toggle).  Defaults to true.  A hidden layer is still read and
	 * surfaced so the consumer can decide whether to ingest or skip it; a layer can also be effectively
	 * hidden by an ancestor folder being hidden ([SourceGroup.visible]).
	 */
	val visible: Boolean get() = true

	/**
	 * Whether [id] is a format-minted identity that survives a rename or reorder in the art program (a
	 * CLIP or Krita layer uuid, a PSD lyid), as opposed to a name-and-order fallback that holds only as
	 * long as the artist's layer organization does.  Defaults to true because every reader mints a
	 * stable id wherever the format offers one; a reader overrides it to false for the layers where it
	 * had to fall back.  The re-import join trusts a stable key outright and routes the rest through
	 * review.
	 */
	val idIsStable: Boolean get() = true

	/** Draw order within the source document (top-most first), used to disambiguate fallbacks. */
	val order: Int

	/** Where this layer sits on the source canvas. */
	val bounds: LayerBounds

	/** Layer opacity, 0.0..1.0 (PSD stores 0..255). */
	val opacity: Float

	/**
	 * True if this is a clipping-mask layer: its output is clipped to the alpha of the first
	 * non-clipped ("base") layer below it in the same group (Photoshop "clip to layer below").
	 */
	val clipped: Boolean

	/** Compositing mode against the layers beneath. */
	val blend: LayerBlend

	/**
	 * Which output channels this layer contributes; a disabled channel passes through from below.
	 * Defaults to all enabled, as most sources do not expose per-channel masking.
	 */
	val channelMask: ChannelMask get() = ChannelMask.ALL

	/** Decoded pixels, cropped to [bounds]. */
	val raster: LayerRaster
}

/**
 * A folder/group in the source-art hierarchy, identified by its slash-joined [path] (the same path
 * the enclosed [SourceLayer]s carry in [SourceLayer.groupPath]).
 *
 * The flat model keys layers to their enclosing folders by path string rather than nesting; this
 * carries the per-folder attributes that a flattened leaf list would otherwise lose - chiefly the
 * folder [blend] and [opacity], which composite the whole group and are not equivalent to setting
 * each child layer's blend.  [passThrough] marks a folder that does not isolate (CSP "Through"): its
 * children blend straight onto what is below the folder, so [blend] is moot.
 */
interface SourceGroup {
	/** Slash-joined path identifying this folder, matching enclosed layers' [SourceLayer.groupPath]. */
	val path: String
	val name: String

	/** Whether the folder is shown; a hidden folder hides its whole subtree. */
	val visible: Boolean

	/** Folder opacity, 0.0..1.0. */
	val opacity: Float

	/** True if the folder itself is a clipping layer (clips to the layer below it). */
	val clipped: Boolean

	/** How the folder composites onto what is beneath it (ignored when [passThrough] is true). */
	val blend: LayerBlend

	/**
	 * True for a non-isolating "pass-through" folder (Clip Studio's default folder mode): the group's
	 * children composite directly against the layers below the folder rather than within an isolated
	 * group buffer.  When true, [blend] does not apply.
	 */
	val passThrough: Boolean
}

/**
 * A parsed source-art document: an ordered set of [SourceLayer]s, the [SourceGroup]s describing the
 * folders that enclose them (keyed by path), plus the document pixel bounds.
 *
 * [groups] defaults to empty, for art with no folder metadata.
 */
interface SourceArt {
	val layers: List<SourceLayer>
	val groups: List<SourceGroup> get() = emptyList()
	val widthPx: Int
	val heightPx: Int
}

/**
 * Effective on-screen visibility of [layer]: its own eye toggle folded together with every ancestor
 * folder's, found by walking [SourceLayer.groupPath] upward.
 *
 * This is the pre-flattened answer for consumers with no folder hierarchy of their own, such as the
 * source-art preview compositor.  The puppet-model import keeps the two flags apart instead (a
 * layer's own [SourceLayer.visible] seeds its drawable, a folder's [SourceGroup.visible] the part it
 * becomes), so the artist's per-layer intent survives re-showing a folder.  Use this for "should I
 * draw this now", not for "what is this layer's stored visibility".
 *
 * @param SourceLayer layer The layer to test; its [SourceLayer.groupPath] locates its folders.
 * @return Boolean Whether the layer should be drawn by a flat (folderless) consumer.
 */
fun SourceArt.isEffectivelyVisible(layer: SourceLayer): Boolean {
	if (!layer.visible) {
		return false
	}

	if (groups.isEmpty() || layer.groupPath.isEmpty()) {
		return true
	}

	val groupByPath = groups.associateBy { group -> group.path }
	var ancestorPath = layer.groupPath

	while (ancestorPath.isNotEmpty()) {
		val ancestor = groupByPath[ancestorPath]

		if (ancestor != null && !ancestor.visible) {
			return false
		}

		val lastSlash = ancestorPath.lastIndexOf('/')
		ancestorPath = if (lastSlash < 0) "" else ancestorPath.substring(0, lastSlash)
	}

	return true
}

/**
 * A [FormatCodec] whose in-memory model is the neutral [SourceArt] - one implementation per art
 * format (PSD, CLIP, KRA).  Folding the art readers into [FormatCodec] lets the format registry
 * detect and resolve them exactly like the binary model codecs (CMO3/MOC3), rather than through a
 * separate reader facade.  These formats are ingestion-only, so [ReadOnlyCodec] supplies the
 * refusing write - and every art FileKind has writable = false, which advertises that to callers
 * before they try.
 */
interface ArtReader : ReadOnlyCodec<SourceArt>