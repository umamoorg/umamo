package org.umamo.render.glsl

// The limits and binding points the shader sources and the backends must agree on.
//
// These are a CONTRACT, not tuning knobs: each is interpolated into the GLSL below and read by the
// backend that fills the matching uniform, so the two cannot be changed independently.  They live here,
// beside the sources that interpolate them, so the shaders never hardcode a bare number that a changed
// constant would silently disagree with.

/**
 * The most keyform-grid corners a single mesh's morph can blend at once.
 *
 * A hard ceiling, not a guess: it sizes the `cornerCell` / `cornerWeight` uniform arrays, so a mesh with
 * more active corners has the surplus dropped rather than blended.  16 corners is a 4-dimensional
 * keyform grid (2^4).
 */
internal const val MAX_CORNERS = 16

/**
 * The most blend-shape delta columns a single mesh can have active at once.
 *
 * Sizes the `blendCell` / `blendWeight` uniform arrays - the additive blend-shape pass's analogue
 * of [MAX_CORNERS], kept SEPARATE so blend shapes add no uniform traffic to a model that has none.
 * Corpus maximum is 18 active forms (Model C: 9 bindings x 2 bracketing keys); 32 gives headroom at a
 * worst-case cost of 64 uniform components against GL 3.3 / GLES 3.0's guaranteed 1024.  Surplus
 * contributions are dropped deterministically, with the same cap applied CPU-side.
 */
internal const val MAX_BLEND_CORNERS = 32

/**
 * The most glue affecters one model can weld on the GPU.
 *
 * Sizes the `glueIntensity` uniform array.  A model's glue #65 and beyond render UNWELDED rather than
 * failing - the renderer drops them when resolving the pose.  A shader contract, so raising it means
 * raising the array here and re-checking the uniform budget, not just editing a number.
 */
internal const val MAX_GLUES = 64

/**
 * How many deformers the GPU's skin blend sums for one vertex: its parent, where the parent keeps weight on it,
 * and its influences.  A mesh with a vertex past this is blended on the CPU.
 *
 * Sizes the blend's two vertex attributes, an `ivec4` and a `vec4`.  A shader contract, so raising it means
 * widening those attributes on every backend, not just editing a number.
 */
internal const val MAX_SKIN_SOURCES = 4

/**
 * How strongly a selected drawable tints toward the selection accent (0 = untinted, 1 = fully the accent).
 * A subtle wash, so the art stays readable under the highlight.
 */
internal const val SELECTION_TINT_STRENGTH = 0.35f

// Texture units, shared across every program so the per-mesh deform uniforms can be set the same way
// regardless of which program is bound. atlas/mask are fragment-stage; delta/cp/position are
// vertex-stage (texture fetch).
internal const val UNIT_ATLAS = 0
internal const val UNIT_MASK = 1
internal const val UNIT_DELTA = 2
internal const val UNIT_CP = 3
internal const val UNIT_POSITION = 4

// The composite pass's two extra fragment samplers: the rendered layer (the isolated subtree's
// buffer) and the destination snapshot it blends against.
internal const val UNIT_LAYER = 5
internal const val UNIT_DEST = 6

// The overlay edge program's draw-order sampler, the side target the order pass wrote.
internal const val UNIT_DRAW_ORDER = 7

/**
 * The drawn alpha at which a pixel of a drawable counts as covering what is behind it in the draw-order
 * pass: half covered counts as hidden, so a faint strand or a soft edge hides no wire while solid art does.
 */
internal const val DRAW_ORDER_ALPHA_THRESHOLD = 0.5f