package org.umamo.edit

/** Sculpting brushes that deform mesh and lattice points under the pointer. */
enum class BrushKind {
	/** Drags points that were inside the brush radius at pointer press. */
	Grab,

	/** Pushes points along the stroke direction as the brush moves over them. */
	Push,

	/** Evens out the spacing of the points inside the brush radius. */
	Relax,

	/** Pulls points toward the brush center. */
	Pinch,
}

/** Whether the brush has a Lock Borders setting. */
val BrushKind.canLockBorders: Boolean
	get() =
		when (this) {
			BrushKind.Relax -> true
			BrushKind.Grab, BrushKind.Push, BrushKind.Pinch -> false
		}

/** Whether the brush has a Method setting. */
val BrushKind.hasRelaxMethods: Boolean
	get() =
		when (this) {
			BrushKind.Relax -> true
			BrushKind.Grab, BrushKind.Push, BrushKind.Pinch -> false
		}

/**
 * Whether every dab does its work where it lands, so that a click already changes something and holding still goes on
 * with it.  The other brushes carry points along with the pointer and do nothing until it moves.
 */
val BrushKind.worksInPlace: Boolean
	get() =
		when (this) {
			BrushKind.Relax, BrushKind.Pinch -> true
			BrushKind.Grab, BrushKind.Push -> false
		}

/**
 * A brush armed in a specific viewport.  Unlike [ActiveSelectTool], it stays armed after another tool runs and after
 * an undo.
 *
 * @property BrushKind brush  The armed brush kind.
 * @property String    areaId The area id of the viewport where this brush is active.
 */
data class ArmedBrush(val brush: BrushKind, val areaId: String)