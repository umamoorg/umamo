package org.umamo.edit

/** The brush radius (viewport px) a freshly armed Circle-select tool starts at. */
const val DEFAULT_CIRCLE_RADIUS_PX: Float = 40f

/** The smallest Circle-select brush radius (viewport px); the wheel / numpad clamp to it. */
const val MIN_CIRCLE_RADIUS_PX: Float = 5f

/** The largest Circle-select brush radius (viewport px); the wheel / numpad clamp to it. */
const val MAX_CIRCLE_RADIUS_PX: Float = 500f

/** How much one wheel notch or numpad +/- press changes the Circle-select radius (viewport px). */
const val CIRCLE_RADIUS_STEP_PX: Float = 8f

/**
 * Latched Edit-mode selection tool driven by the gizmo overlay (the selection analog of
 * [MeshOperatorKind]).  Null when no tool is armed; transient editor state, never snapshotted.
 */
sealed interface ActiveSelectTool {
	/** Area id of the viewport that armed this tool, scoping overlay input to that split view. */
	val areaId: String

	/**
	 * Box select (B): shows crosshair guides and rubber-bands a box on the next drag, then disarms.
	 *
	 * @property String areaId The arming viewport's area id.
	 */
	data class BoxArmed(override val areaId: String) : ActiveSelectTool

	/**
	 * Circle select (C): drags paint selection (middle or Shift+primary erases); wheel and numpad
	 * +/- resize [radiusPx]; Esc, RMB, or Enter exit.
	 *
	 * @property Float  radiusPx The brush radius in viewport pixels.
	 * @property String areaId   The arming viewport's area id.
	 */
	data class Circle(val radiusPx: Float, override val areaId: String) : ActiveSelectTool
}