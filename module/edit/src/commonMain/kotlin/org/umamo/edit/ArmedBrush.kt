package org.umamo.edit

/** The brushes that move mesh and lattice points under the pointer. */
enum class BrushKind {
	/** Drags the points that were under the brush at the press. */
	Grab,

	/** Pushes points along the stroke as the brush passes over them. */
	Push,

	/** Evens out the spacing of the points under the brush. */
	Smooth,

	/** Draws points toward the middle of the brush. */
	Pinch,
}

/**
 * A brush picked over one viewport, which stays armed from stroke to stroke.  Unlike an [ActiveSelectTool] it is still
 * armed after another tool runs and after an undo.
 *
 * @property BrushKind brush  The brush.
 * @property String    areaId The viewport it was picked over, the only one it paints in.
 */
data class ArmedBrush(val brush: BrushKind, val areaId: String)