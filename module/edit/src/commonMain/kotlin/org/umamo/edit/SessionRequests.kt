package org.umamo.edit

import kotlinx.coroutines.flow.SharedFlow

/**
 * Fire-and-forget request buses from command handlers to the area that executes them (a viewport or UV
 * editor overlay, or the UV editor space itself), for operations that depend on state only the
 * receiving area holds.  [EditorSession] exposes this surface by delegation.
 */
interface SessionRequests {
	/**
	 * Geometry-dependent snap requests for the active mode's overlay.  Purely arithmetical snaps
	 * (cursor to world origin or grid) set the cursor directly.  The payload's area id elects one
	 * open viewport.
	 */
	val snapRequests: SharedFlow<SnapRequest>

	/**
	 * Requests a geometry-dependent snap (see [snapRequests]).
	 *
	 * @param SnapKind kind   The snap to perform.
	 * @param String?  areaId The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	fun requestSnap(kind: SnapKind, areaId: String?)

	/**
	 * To Shape requests for one viewport's overlay.  The payload carries the target shape and the
	 * dispatch-time resolved area id, which elects the executing viewport and its operation strip.
	 */
	val toShapeRequests: SharedFlow<ToShapeRequest>

	/**
	 * Requests a To Shape (see [toShapeRequests]).
	 *
	 * @param TargetShape shape  The surface to wrap the selected points onto.
	 * @param String?     areaId The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	fun requestToShape(shape: TargetShape, areaId: String?)

	/**
	 * Select Linked requests (L / Ctrl+L) for one overlay, carrying the flood variant and the
	 * dispatch-time resolved area id so collectors gate deterministically on their own area.
	 */
	val selectLinkedRequests: SharedFlow<SelectLinkedRequest>

	/**
	 * Requests a Select Linked (see [selectLinkedRequests]).
	 *
	 * @param Boolean fromSelection True to flood from the whole selection (Ctrl+L), false from the cursor (L).
	 * @param String? areaId        The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	fun requestSelectLinked(fromSelection: Boolean, areaId: String?)

	/**
	 * UV snap requests (Shift+S in the UV editor) for one UV editor overlay, carrying the operation
	 * and the dispatch-time resolved area id so collectors gate on their own area.
	 */
	val uvSnapRequests: SharedFlow<UvSnapRequest>

	/**
	 * Requests a UV snap (see [uvSnapRequests]).
	 *
	 * @param UvSnapRequest request The snap operation plus the executing overlay's area, resolved at
	 *                              command dispatch; a null area no-ops.
	 */
	fun requestUvSnap(request: UvSnapRequest)

	/**
	 * UV mirror requests (`uv.mirrorU` / `uv.mirrorV`) for one UV editor overlay, which knows whether
	 * it is showing an atlas page or a source layer and calls [EditorSession.mirrorSelectedUvs].
	 */
	val uvMirrorRequests: SharedFlow<UvMirrorRequest>

	/**
	 * Requests a mirror (see [uvMirrorRequests]).
	 *
	 * @param UvMirrorRequest request The mirror axis plus the executing overlay's area, resolved at
	 *                                command dispatch; a null area no-ops.
	 */
	fun requestUvMirror(request: UvMirrorRequest)

	/**
	 * UV page-switch requests (`uv.page.*`) for one UV editor area, which owns its page pin view state.
	 */
	val uvPageRequests: SharedFlow<UvPageRequest>

	/**
	 * Requests a page switch (see [uvPageRequests]).
	 *
	 * @param UvPageRequest request The page operation plus the executing area, resolved at command
	 *                              dispatch; a null area no-ops.
	 */
	fun requestUvPage(request: UvPageRequest)

	/**
	 * Requests to switch to the owner under the cursor (Alt+Q) in Edit or Pose mode.  The payload is
	 * the dispatch-time resolved area id so collectors gate on their own area.
	 */
	val switchObjectRequests: SharedFlow<String?>

	/**
	 * Requests an Alt+Q switch of the edited or posed owner (see [switchObjectRequests]).
	 *
	 * @param String? areaId The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	fun requestSwitchObjectUnderCursor(areaId: String?)

	/**
	 * Rip requests (V) for the Edit overlay, which holds the pointer position needed to pick which
	 * side of the fan follows the ripped copies.  The payload is the dispatch-time resolved area id.
	 */
	val ripRequests: SharedFlow<String?>

	/**
	 * Requests a rip at the pointer (see [ripRequests]).
	 *
	 * @param String? areaId The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	fun requestRip(areaId: String?)

	/**
	 * Requests confirmation of an in-flight modal mesh gesture (keyboard Enter path).  The working
	 * positions live in the overlay, so it commits on receipt.
	 */
	val meshConfirmRequests: SharedFlow<Unit>

	/** Requests that the gizmo overlay confirm the in-flight modal gesture (Enter). */
	fun requestMeshConfirm()

	/**
	 * Requests cancellation of an in-flight selection gesture (Escape) that owns no tool latch, such
	 * as a non-armed box drag.  Latched tools cancel through [SessionToolLatches.clearSelectTool].
	 */
	val meshGestureCancelRequests: SharedFlow<Unit>

	/** Requests that the gizmo overlay abandon any in-flight box or circle selection gesture (Escape). */
	fun requestMeshGestureCancel()
}