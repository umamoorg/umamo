package org.umamo.render.device

import org.umamo.render.ContentBounds
import org.umamo.render.GridColors
import org.umamo.render.glsl.MAX_BLEND_CORNERS
import org.umamo.render.glsl.MAX_CORNERS

// Per-draw and per-pass shader inputs as plain structs.  Each backend marshals these into its own
// layout (GL uniforms, MSL structs), avoiding reflection (unavailable on Kotlin/Native) and keeping
// commonMain independent of std140/MSL alignment rules.

/** The camera's world→NDC affine: `ndc = world * (scaleX, scaleY) + (offsetX, offsetY)`. */
public data class WorldToNdc(val scaleX: Float, val scaleY: Float, val offsetX: Float, val offsetY: Float)

/**
 * One drawable's per-pose deform inputs: active morph corners and baked parent transform.
 *
 * Mutable and reused across draws: backends must marshal every field synchronously and never retain
 * the instance.
 *
 * @property Int        cornerCount  Active corners, 0..MAX_CORNERS.
 * @property IntArray   cornerCell   Each active corner's keyform cell linear index; length MAX_CORNERS.
 * @property FloatArray cornerWeight Each active corner's blend weight; length MAX_CORNERS.
 * @property Int        blendCount   Active blend-shape corners, 0..MAX_BLEND_CORNERS.
 * @property IntArray   blendCell    Each active blend-shape corner's delta column index; length MAX_BLEND_CORNERS.
 * @property FloatArray blendWeight  Each active blend-shape corner's weight; length MAX_BLEND_CORNERS.
 * @property Int        deltaColumns Columns per vertex in the delta texture, grid cells and blend-shape columns together.
 * @property Int        parentType   0 = direct, 1 = rotation, 2 = warp.
 * @property FloatArray rotation     Rotation affine (c12, c13, c14, c15, ox, oy); read when parentType == 1.
 * @property Int        warpColumns  Warp lattice columns; read when parentType == 2.
 * @property Int        warpRows     Warp lattice rows; read when parentType == 2.
 * @property Boolean    warpBilinear Bilinear vs triangle blend; read when parentType == 2.
 */
public class DeformUniforms {
	var cornerCount: Int = 0
	val cornerCell: IntArray = IntArray(MAX_CORNERS)
	val cornerWeight: FloatArray = FloatArray(MAX_CORNERS)

	// Blend-shape delta columns (appended after the grid cells in the delta texture); zero-blend
	// drawables keep blendCount == 0 so the shader loop never runs.
	var blendCount: Int = 0
	val blendCell: IntArray = IntArray(MAX_BLEND_CORNERS)
	val blendWeight: FloatArray = FloatArray(MAX_BLEND_CORNERS)
	var deltaColumns: Int = 1
	var parentType: Int = 0
	val rotation: FloatArray = FloatArray(6)
	var warpColumns: Int = 0
	var warpRows: Int = 0
	var warpBilinear: Boolean = false
}

/**
 * One draw's fragment inputs, shared by the puppet and atlas-page pipelines.
 *
 * Mutable and reused on the same contract as [DeformUniforms].
 *
 * @property Boolean    useTexture     Sample [DrawTextures.atlas] rather than the flat color below.
 * @property Float      colorRed       Flat color red,   used when [useTexture] is false.
 * @property Float      colorGreen     Flat color green, used when [useTexture] is false.
 * @property Float      colorBlue      Flat color blue,  used when [useTexture] is false.
 * @property Float      colorAlpha     Flat color alpha, used when [useTexture] is false.
 * @property Float      opacity        The pose-blended opacity, multiplied into alpha.
 * @property Boolean    useMask        Multiply alpha by the mask coverage.
 * @property Boolean    invertMask     Use 1 - coverage instead.
 * @property Float      multiplyRed    Per-drawable multiply-color red   (identity 1), applied before premultiply.
 * @property Float      multiplyGreen  Per-drawable multiply-color green (identity 1).
 * @property Float      multiplyBlue   Per-drawable multiply-color blue  (identity 1).
 * @property Float      screenRed      Per-drawable screen-color red   (identity 0).
 * @property Float      screenGreen    Per-drawable screen-color green (identity 0).
 * @property Float      screenBlue     Per-drawable screen-color blue  (identity 0).
 * @property Float      highlight      How far to tint toward the highlight color (0 = untinted).
 * @property Float      highlightRed   Highlight tint red.
 * @property Float      highlightGreen Highlight tint green.
 * @property Float      highlightBlue  Highlight tint blue.
 * @property Int        drawOrder      The drawable's back-to-front index (1 = the backmost) its covering fragments
 *                                     write into a pass's draw-order target; 0 writes nothing (a drawable that tints rather than covers).
 * @property Float      orderOpacity   The product of the enclosing composites' opacities, which the drawn alpha is
 *                                     scaled by before the order threshold, since a composite's layer draws its children at full opacity.
 * @property FloatArray uvAffine       The 2x3 row-major affine (m00, m01, m02, m10, m11, m12) applied to the
 *                                     interpolated texture coordinate before sampling.  Identity leaves the stored mapping alone; a
 *                                     drawable sampling its SOURCE ARTWORK instead of the packed atlas carries the transform between
 *                                     those two frames here, so the same stored coordinates address either image.  Rides on the fragment
 *                                     uniforms deliberately: the glue draw path marshals only these, so a vertex-stage home would
 *                                     silently miss glue meshes.
 */
public class FragmentUniforms {
	var useTexture: Boolean = false
	var colorRed: Float = 0f
	var colorGreen: Float = 0f
	var colorBlue: Float = 0f
	var colorAlpha: Float = 0f
	var opacity: Float = 1f
	var useMask: Boolean = false
	var invertMask: Boolean = false
	var multiplyRed: Float = 1f
	var multiplyGreen: Float = 1f
	var multiplyBlue: Float = 1f
	var screenRed: Float = 0f
	var screenGreen: Float = 0f
	var screenBlue: Float = 0f
	var highlight: Float = 0f
	var highlightRed: Float = 0f
	var highlightGreen: Float = 0f
	var highlightBlue: Float = 0f
	var drawOrder: Int = 0
	var orderOpacity: Float = 1f

	// Reused in place like other fields.  Identity, not zeroes, which would collapse UVs to one texel.
	val uvAffine: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)
}

/**
 * Textures sampled by a single draw.  Null means the slot is unused.
 *
 * Mutable and reused per draw under the same contract as [DeformUniforms].
 *
 * @property GpuTexture? atlas             The art texture the draw samples - the packed atlas page, or the
 *                                         drawable's source artwork when the puppet displays from that - or null to draw the flat color.
 * @property GpuTexture? maskCoverage      The clip mask's coverage, or null when unmasked.
 * @property GpuTexture? deltaTexture      The mesh's morph delta table (deform draws only).
 * @property GpuTexture? warpControlPoints The parent warp's baked control points, or null when the parent
 *                                         is not a warp.
 */
public class DrawTextures {
	public var atlas: GpuTexture? = null
	public var maskCoverage: GpuTexture? = null
	public var deltaTexture: GpuTexture? = null
	public var warpControlPoints: GpuTexture? = null

	/** The rendered layer a [composite draw][CompositeUniforms] blends in. */
	public var compositeLayer: GpuTexture? = null

	/** The destination snapshot the composite blends against (a copy of the target so far). */
	public var destinationSnapshot: GpuTexture? = null
}

/**
 * One composite draw's inputs: which color/alpha blend to compute in-shader, the composite's
 * pose-blended channels, and its optional clip-mask sampling.
 *
 * Mutable and reused on the same contract as [DeformUniforms].  The mode ints are the MOC3 packed
 * encodings' halves (colorMode 0-17, alphaMode 0-4 - see BlendModeMapping); the composite shader
 * switches on them, and the pure reference `compositeReference` documents the exact math.
 *
 * @property Int     colorMode     The color blend mode int (0-17).
 * @property Int     alphaMode     The alpha blend mode int (0-4).
 * @property Float   opacity       The composite opacity (0..1), applied to the layer before blending.
 * @property Float   multiplyRed   Multiply color red (identity 1).
 * @property Float   multiplyGreen Multiply color green (identity 1).
 * @property Float   multiplyBlue  Multiply color blue (identity 1).
 * @property Float   screenRed     Screen color red (identity 0).
 * @property Float   screenGreen   Screen color green (identity 0).
 * @property Float   screenBlue    Screen color blue (identity 0).
 * @property Boolean useMask       Multiply the layer's alpha by the mask coverage.
 * @property Boolean invertMask    Use 1 - coverage instead.
 */
public class CompositeUniforms {
	public var colorMode: Int = 0
	public var alphaMode: Int = 0
	public var opacity: Float = 1f
	public var multiplyRed: Float = 1f
	public var multiplyGreen: Float = 1f
	public var multiplyBlue: Float = 1f
	public var screenRed: Float = 0f
	public var screenGreen: Float = 0f
	public var screenBlue: Float = 0f
	public var useMask: Boolean = false
	public var invertMask: Boolean = false
}

/**
 * The grid backdrop's inputs for one pass.
 *
 * @property WorldToNdc     worldToNdc     The affine the fragment inverts to recover its world position.
 * @property Int            viewportWidth  The framebuffer width, for the fragment's screen-to-world math.
 * @property Int            viewportHeight The framebuffer height.
 * @property Float          originX        World x the lattice is anchored on (a major line crosses it).
 * @property Float          originY        World y the lattice is anchored on.
 * @property Float          majorSpacingX  Major line spacing along X, in world units.
 * @property Float          majorSpacingY  Major line spacing along Y, in world units.
 * @property Int            subdivisions   Minor lines per major cell.
 * @property Float          lineWidthPx    Line half-width in framebuffer pixels (accounts for supersampling).
 * @property GridColors     colors         The background / major / minor colors, and a UV scene's surround and
 *                                         border colors.
 * @property ContentBounds? surface        The shown surface a UV scene draws (world units), or null for the 2D
 *                                         viewport's unbounded grid: with a surface the grid paints only inside it, the border just outside its
 *                                         edge, and the surround color beyond.
 * @property Float          frameWidthPx   The border's width in framebuffer pixels (render scale applied).
 */
public data class GridUniforms(
	val worldToNdc: WorldToNdc,
	val viewportWidth: Int,
	val viewportHeight: Int,
	val originX: Float,
	val originY: Float,
	val majorSpacingX: Float,
	val majorSpacingY: Float,
	val subdivisions: Int,
	val lineWidthPx: Float,
	val colors: GridColors,
	val surface: ContentBounds? = null,
	val frameWidthPx: Float = 0f,
)

/**
 * One axis line's inputs.
 *
 * @property Float   linePositionNdc The line's fixed coordinate, in NDC.
 * @property Boolean vertical        True for the vertical axis, false for the horizontal one.
 * @property Float   red             Line red.
 * @property Float   green           Line green.
 * @property Float   blue            Line blue.
 */
public data class AxisLineUniforms(
	val linePositionNdc: Float,
	val vertical: Boolean,
	val red: Float,
	val green: Float,
	val blue: Float,
)

/**
 * Inputs for one mesh-overlay draw.  Mutable and reused under the [DeformUniforms] contract.
 *
 * The camera comes from [RenderPassEncoder.setCamera]; `viewportWidth` and `viewportHeight` are the
 * pass viewport in framebuffer pixels.  `sizePx` is the line half-width or dot radius (render scale
 * applied).  Colors are straight RGBA; the shader premultiplies.  An active draw paints one
 * primitive at `activeIndexA` (vertex dot), `activeIndexA`/`B` (edge), or `activeIndexA`/`B`/`C`
 * (face dot), ignoring instance buffers.  `cullOrder >= 0` culls edge fragments behind closer
 * drawables via the draw-order texture (`-1` disables culling).  `backAlpha` scales alpha for
 * back-facing primitives; `warningDraw` draws only flagged warning primitives in `idleColor`;
 * `holeRadiusPx > 0` draws dot rings.
 *
 * `weightOpacity`, `zeroWeightColor`, and `zeroWeightCeiling` configure the weight fill.
 */
public class OverlayDrawUniforms {
	var baseOffset: Int = 0
	var viewportWidth: Float = 0f
	var viewportHeight: Float = 0f
	var sizePx: Float = 0f
	var holeRadiusPx: Float = 0f
	var fillIdle: Boolean = true
	val idleColor: FloatArray = FloatArray(4)
	val selectedColor: FloatArray = FloatArray(4)
	val activeColor: FloatArray = FloatArray(4)
	var activeDraw: Boolean = false
	var activeIndexA: Int = -1
	var activeIndexB: Int = -1
	var activeIndexC: Int = -1
	var cullOrder: Int = -1
	var backAlpha: Float = 1f
	var weightOpacity: Float = 1f
	val zeroWeightColor: FloatArray = FloatArray(4)
	var zeroWeightCeiling: Float = 0f
	var warningDraw: Boolean = false
}