package org.umamo.edit

/** Sculpting brushes that deform mesh and lattice points under the pointer. */
enum class BrushKind {
	/** Drags points that were inside the brush radius at pointer press. */
	Grab,

	/** Pushes points along the stroke direction as the brush moves over them. */
	Push,

	/** Relaxes point spacing inside the brush radius. */
	Smooth,

	/** Pulls points toward the brush center. */
	Pinch,
}

/**
 * A brush armed in a specific viewport.  Unlike [ActiveSelectTool], it stays armed after another tool runs and after
 * an undo.
 *
 * @property BrushKind brush  The armed brush kind.
 * @property String    areaId The area id of the viewport where this brush is active.
 */
data class ArmedBrush(val brush: BrushKind, val areaId: String)