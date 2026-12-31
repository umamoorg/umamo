package org.umamo.edit

import kotlinx.coroutines.flow.StateFlow
import org.umamo.runtime.model.DrawableId

/**
 * Transient, un-snapshotted tool state that coordinates viewport overlays: modal operator latches,
 * armed select tools, zoom region, axis constraint, stroke previews, pie menus, and parked parameter
 * choices.  [EditorSession] exposes this surface by delegation; the session's begin/arm extensions
 * enforce mode, selection, and pose guards before setting a latch.
 */
interface SessionToolLatches {
	/**
	 * The active modal mesh operator (Grab / Scale / Rotate) with its initiating viewport area, or null.
	 * Observed only by the initiating area's gizmo overlay.
	 */
	val activeMeshOperator: StateFlow<ActiveOperator?>

	/**
	 * The active modal object operator (Grab / Scale / Rotate over whole items) with its initiating
	 * viewport area, or null.  Separate from [activeMeshOperator] so the object and mesh overlays do
	 * not cross-capture gestures.
	 */
	val activeObjectOperator: StateFlow<ActiveOperator?>

	/**
	 * The active modal UV operator (Grab / Scale / Rotate over texture coordinates or art placements)
	 * with its initiating UV-editor area, or null.  Separate from the viewport latches so overlays do
	 * not cross-capture gestures.
	 */
	val activeUvOperator: StateFlow<ActiveOperator?>

	/**
	 * The single active modal transform operator from any of the three mutually exclusive families, or
	 * null.  An instantaneous read for callers such as the shell's modal key ladder.
	 */
	val activeOperator: ActiveOperator?

	/**
	 * Whether no transient gesture, modal operator, armed select tool, or pie menu is active.  Used to
	 * defer watched-file reloads until the user finishes dragging.  An armed brush does not count, since it stays
	 * armed for as long as the user works with it.
	 */
	val isQuiescent: Boolean

	/**
	 * Cancels whichever modal transform operator is running, if any.
	 */
	fun clearActiveOperator()

	/**
	 * Transient preview of an in-flight Object-mode circle-select stroke, or null.  Shown in place of
	 * [EditorSession.selection] until the stroke commits once on release via [EditorSession.setSelection].
	 */
	val previewSelection: StateFlow<Selection?>

	/**
	 * Publishes the transient circle-stroke preview selection (see [previewSelection]); pass null to clear it.
	 *
	 * @param Selection? selection What the stroke has painted so far, or null to clear.
	 */
	fun setPreviewSelection(selection: Selection?)

	/**
	 * Transient preview of an in-flight Edit-mode circle-select stroke, or null.  Shown in place of
	 * [EditorSession.meshSelection] until the stroke commits once on release via [EditorSession.setMeshSelection].
	 */
	val meshPreviewSelection: StateFlow<MeshSelection?>

	/**
	 * Publishes the transient Edit-mode circle-stroke preview (see [meshPreviewSelection]); pass null to
	 * clear it.
	 *
	 * @param MeshSelection? selection The selection the stroke has painted so far, or null to clear.
	 */
	fun setMeshPreviewSelection(selection: MeshSelection?)

	/**
	 * True while a box or circle select drag is held in a viewport or UV area, so navigation does not
	 * pan, Escape cancels the gesture, and undo/redo wait for release.
	 */
	val viewportGestureActive: StateFlow<Boolean>

	/**
	 * Publishes whether a select drag is held (see [viewportGestureActive]).
	 *
	 * @param Boolean active True while the overlay's select drag owns the pointer.
	 */
	fun setViewportGestureActive(active: Boolean)

	/**
	 * The currently armed selection tool (Box or Circle), or null.
	 */
	val activeSelectTool: StateFlow<ActiveSelectTool?>

	/**
	 * The brush armed in a viewport, or null.  It stays armed while other tools run and through an undo, until it is
	 * put down ([clearBrush]), its viewport closes ([releaseArea]), or the session leaves what a brush can edit
	 * ([takesBrush]).
	 */
	val armedBrush: StateFlow<ArmedBrush?>

	/** Puts the armed brush down. */
	fun clearBrush()

	/**
	 * The viewport area id whose Zoom Region gesture (Shift+B) is armed, or null.  Mode-agnostic.
	 */
	val zoomRegionArmedArea: StateFlow<String?>

	/**
	 * True while the active mesh operator suppresses proportional editing (for example, duplicate and
	 * rip auto-grabs that place fresh copies).  Reset whenever the operator latches or clears.
	 */
	val activeMeshOperatorSuppressesProportional: Boolean

	/**
	 * Whether a mesh operator of [kind], latched as the active one, applies proportional editing
	 * weights: every operator except Vertex Slide, unless suppressed at latch time.
	 *
	 * @param MeshOperatorKind kind The latched operator's kind.
	 * @return Boolean True when the gesture takes proportional weights.
	 */
	fun meshOperatorTakesProportional(kind: MeshOperatorKind): Boolean

	/**
	 * True while the active mesh operator can rotate in depth (a Pose-mode Rotate, where X and Z lock
	 * the rotation axis).  Reset whenever the operator latches or clears.
	 */
	val activeMeshOperatorRotatesInDepth: Boolean

	/**
	 * Whether a mesh operator of [kind], latched as the active one, can rotate in depth (see
	 * [activeMeshOperatorRotatesInDepth]).
	 *
	 * @param MeshOperatorKind kind The latched operator's kind.
	 * @return Boolean True when the gesture can turn about X or Z.
	 */
	fun meshOperatorRotatesInDepth(kind: MeshOperatorKind): Boolean

	/**
	 * True while the active mesh operator is placing vertices just made (the Grab a Duplicate starts), whose default
	 * form goes with them.  Reset whenever a step is recorded or the operator ends.
	 */
	val activeMeshOperatorPlacesNewVertices: Boolean

	/** Clears the active modal mesh operator (the overlay calls this on confirm or cancel). */
	fun clearMeshOperator()

	/** Clears the active modal object operator (the overlay calls this on confirm or cancel). */
	fun clearObjectOperator()

	/** Clears the active modal UV operator (the overlay calls this on confirm or cancel). */
	fun clearUvOperator()

	/**
	 * Sets the Circle-select brush radius (clamped) and remembers it for the next arm.  Updates a live
	 * Circle tool in place so the overlay redraws.
	 *
	 * @param Float radiusPx The requested radius in viewport pixels.
	 */
	fun setCircleRadius(radiusPx: Float)

	/** Grows the Circle-select radius by one step (numpad +); a no-op unless a Circle tool is live. */
	fun growCircleRadius()

	/** Shrinks the Circle-select radius by one step (numpad -); a no-op unless a Circle tool is live. */
	fun shrinkCircleRadius()

	/** Clears any armed Box / Circle select tool (the overlay calls this on completion, Esc, or RMB). */
	fun clearSelectTool()

	/**
	 * Arms the Zoom Region gesture (Shift+B) for [areaId] in any mode, clearing active operators and
	 * select tools so only one overlay captures input.
	 *
	 * @param String areaId The viewport area the gesture will run in (the pointer's active area).
	 */
	fun armZoomRegion(areaId: String)

	/** Disarms the Zoom Region gesture (the overlay calls this on completion, Esc, or RMB). */
	fun disarmZoomRegion()

	/**
	 * Releases every latch held by [areaId], leaving other areas untouched.  Called when a leaf leaves
	 * composition mid-gesture (join, space switch, or workspace switch) without running its teardown.
	 *
	 * @param String areaId The area leaving composition.
	 * @return Boolean True when a modal operator initiated by the area was released so the caller can
	 *                 resync the renderer to the committed model.
	 */
	fun releaseArea(areaId: String): Boolean

	/**
	 * The axis lock for the active modal operator, or null when unconstrained.  Cleared whenever an
	 * operator latches or clears.
	 */
	val axisConstraint: StateFlow<TransformAxisConstraint?>

	/**
	 * Toggles the modal axis constraint (pressing the active axis clears it; pressing the other
	 * switches).  No-ops unless a Grab, Scale, or depth-rotating Rotate operator is active.
	 *
	 * @param TransformAxisConstraint axis The axis whose lock to toggle.
	 */
	fun toggleAxisConstraint(axis: TransformAxisConstraint)

	/**
	 * The radial pie menu currently open over the viewport, or null.
	 */
	val activePieMenu: StateFlow<PieMenuKind?>

	/**
	 * Opens a pie menu over the viewport.
	 *
	 * @param PieMenuKind kind The pie to open.
	 */
	fun openPieMenu(kind: PieMenuKind)

	/** Closes the open pie menu (entry picked, Escape, or a click outside). */
	fun closePieMenu()

	/**
	 * A parked keyform edit awaiting axis disambiguation, or null.  Resumed via
	 * [EditorSession.resolveParameterChoice] once the user picks a parameter.
	 */
	val pendingParameterChoice: StateFlow<ParameterChoiceRequest?>

	/**
	 * Parks a keyform edit until the user picks the axis it writes on.
	 *
	 * @param ParameterChoiceRequest request The parked edit and the axes to choose between.
	 */
	fun requestParameterChoice(request: ParameterChoiceRequest)

	/** Abandons the parked keyform edit (Escape, or a click outside the prompt). */
	fun cancelParameterChoice()
}