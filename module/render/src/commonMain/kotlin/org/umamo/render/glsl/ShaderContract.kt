package org.umamo.render.glsl

// Limits and texture binding points shared between the shader sources and backends.

/**
 * Maximum keyform-grid corners blended per mesh (16 = 4D grid, `2^4`).
 * Sizes `cornerCell` and `cornerWeight`; surplus corners are dropped.
 */
internal const val MAX_CORNERS = 16

/**
 * Maximum active blend-shape delta columns per mesh.
 * Sizes `blendCell` and `blendWeight` separately from [MAX_CORNERS] so models without blend shapes
 * pay no extra uniform traffic.  Surplus contributions are dropped deterministically (CPU and GPU).
 */
internal const val MAX_BLEND_CORNERS = 32

/**
 * Maximum glue affecters welded on the GPU.  Sizes `glueIntensity`; glues beyond this render unwelded.
 */
internal const val MAX_GLUES = 64

/**
 * How far a glue weld may move a vertex, in world units.  A weld that would move one this far or further, or
 * to a position that is not a number, is left out and the vertex keeps its own position, which guards the
 * draw against a partner whose region of the store holds no pose.  Read by the store draw's shader and by the
 * CPU's copy of its weld.
 */
internal const val WELD_REACH_LIMIT = 100000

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