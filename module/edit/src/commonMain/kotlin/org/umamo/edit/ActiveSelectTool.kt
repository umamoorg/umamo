package org.umamo.edit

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
	 * +/- resize the circle; Esc, RMB, or Enter exit.
	 *
	 * @property String areaId The arming viewport's area id.
	 */
	data class Circle(override val areaId: String) : ActiveSelectTool
}