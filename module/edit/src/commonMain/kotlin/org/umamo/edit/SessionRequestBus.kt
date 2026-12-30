package org.umamo.edit

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Fire-and-forget request buses from command handlers to the area overlay that executes them
 * (viewports and UV editors).  [EditorSession] delegates [SessionRequests] to this instance.
 */
internal class SessionRequestBus : SessionRequests {
	private val mutableSnapRequests = MutableSharedFlow<SnapRequest>(extraBufferCapacity = 4)

	/** The geometry-dependent snap requests (see [SessionRequests.snapRequests]). */
	override val snapRequests: SharedFlow<SnapRequest> = mutableSnapRequests.asSharedFlow()

	private val mutableToShapeRequests = MutableSharedFlow<ToShapeRequest>(extraBufferCapacity = 4)

	/** The To Shape requests (see [SessionRequests.toShapeRequests]). */
	override val toShapeRequests: SharedFlow<ToShapeRequest> = mutableToShapeRequests.asSharedFlow()

	private val mutableSelectLinkedRequests = MutableSharedFlow<SelectLinkedRequest>(extraBufferCapacity = 4)

	/** The Select Linked requests (see [SessionRequests.selectLinkedRequests]). */
	override val selectLinkedRequests: SharedFlow<SelectLinkedRequest> = mutableSelectLinkedRequests.asSharedFlow()

	private val mutableUvSnapRequests = MutableSharedFlow<UvSnapRequest>(extraBufferCapacity = 4)

	/** The UV editor snap requests (see [SessionRequests.uvSnapRequests]). */
	override val uvSnapRequests: SharedFlow<UvSnapRequest> = mutableUvSnapRequests.asSharedFlow()

	private val mutableUvMirrorRequests = MutableSharedFlow<UvMirrorRequest>(extraBufferCapacity = 4)

	/** The UV editor mirror requests (see [SessionRequests.uvMirrorRequests]). */
	override val uvMirrorRequests: SharedFlow<UvMirrorRequest> = mutableUvMirrorRequests.asSharedFlow()

	private val mutableUvPageRequests = MutableSharedFlow<UvPageRequest>(extraBufferCapacity = 4)

	/** The UV editor page-switch requests (see [SessionRequests.uvPageRequests]). */
	override val uvPageRequests: SharedFlow<UvPageRequest> = mutableUvPageRequests.asSharedFlow()

	private val mutableSwitchObjectRequests = MutableSharedFlow<String?>(extraBufferCapacity = 1)

	/** The Alt+Q edited-mesh switch requests, each carrying its executing area (see [SessionRequests.switchObjectRequests]). */
	override val switchObjectRequests: SharedFlow<String?> = mutableSwitchObjectRequests.asSharedFlow()

	private val mutableRipRequests = MutableSharedFlow<String?>(extraBufferCapacity = 1)

	/** The rip-at-pointer requests, each carrying its executing area (see [SessionRequests.ripRequests]). */
	override val ripRequests: SharedFlow<String?> = mutableRipRequests.asSharedFlow()

	private val mutableMeshConfirm = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

	/** The modal-gesture confirm requests (see [SessionRequests.meshConfirmRequests]). */
	override val meshConfirmRequests: SharedFlow<Unit> = mutableMeshConfirm.asSharedFlow()

	private val mutableMeshGestureCancel = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

	/** The selection-gesture cancel requests (see [SessionRequests.meshGestureCancelRequests]). */
	override val meshGestureCancelRequests: SharedFlow<Unit> = mutableMeshGestureCancel.asSharedFlow()

	/**
	 * Requests a geometry-dependent snap (see [SessionRequests.requestSnap]).
	 *
	 * @param SnapKind kind   The snap to perform.
	 * @param String?  areaId The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	override fun requestSnap(kind: SnapKind, areaId: String?) {
		mutableSnapRequests.tryEmit(SnapRequest(kind, areaId))
	}

	/**
	 * Requests a To Shape (see [SessionRequests.requestToShape]).
	 *
	 * @param TargetShape shape  The surface to wrap the selected points onto.
	 * @param String?     areaId The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	override fun requestToShape(shape: TargetShape, areaId: String?) {
		mutableToShapeRequests.tryEmit(ToShapeRequest(shape, areaId))
	}

	/**
	 * Requests a Select Linked for one area's overlay to execute (see [SessionRequests.requestSelectLinked]).
	 *
	 * @param Boolean fromSelection True to flood from the whole selection (Ctrl+L), false from the cursor (L).
	 * @param String? areaId        The executing overlay's area, resolved at command dispatch; null no-ops.
	 */
	override fun requestSelectLinked(fromSelection: Boolean, areaId: String?) {
		mutableSelectLinkedRequests.tryEmit(SelectLinkedRequest(fromSelection, areaId))
	}

	/**
	 * Requests a UV snap for one UV editor area's overlay to execute.
	 *
	 * @param UvSnapRequest request The snap operation plus the dispatch-time resolved area.
	 */
	override fun requestUvSnap(request: UvSnapRequest) {
		mutableUvSnapRequests.tryEmit(request)
	}

	/**
	 * Requests a mirror for one UV editor area's overlay to execute.
	 *
	 * @param UvMirrorRequest request The mirror axis plus the dispatch-time resolved area.
	 */
	override fun requestUvMirror(request: UvMirrorRequest) {
		mutableUvMirrorRequests.tryEmit(request)
	}

	/**
	 * Requests a page switch for one UV editor area to execute.
	 *
	 * @param UvPageRequest request The page operation plus the dispatch-time resolved area.
	 */
	override fun requestUvPage(request: UvPageRequest) {
		mutableUvPageRequests.tryEmit(request)
	}

	/**
	 * Requests an Alt+Q edited-mesh switch for one area's overlay to execute.
	 *
	 * @param String? areaId The dispatch-time resolved viewport area, or null when the pointer is elsewhere.
	 */
	override fun requestSwitchObjectUnderCursor(areaId: String?) {
		mutableSwitchObjectRequests.tryEmit(areaId)
	}

	/**
	 * Requests a rip at the pointer for one area's overlay to execute.
	 *
	 * @param String? areaId The dispatch-time resolved viewport area, or null when the pointer is elsewhere.
	 */
	override fun requestRip(areaId: String?) {
		mutableRipRequests.tryEmit(areaId)
	}

	/** Requests that the gizmo overlay confirm the in-flight modal gesture. */
	override fun requestMeshConfirm() {
		mutableMeshConfirm.tryEmit(Unit)
	}

	/** Requests that the gizmo overlay abandon any in-flight box / circle selection gesture. */
	override fun requestMeshGestureCancel() {
		mutableMeshGestureCancel.tryEmit(Unit)
	}
}

/**
 * Select Linked request carrying the executing [areaId], resolved once at command dispatch so
 * multiple collectors never double- or zero-execute.
 *
 * @property Boolean fromSelection True to flood from the whole selection (Ctrl+L), false from the cursor (L).
 * @property String? areaId        The executing area, or null if none (clean no-op).
 */
data class SelectLinkedRequest(val fromSelection: Boolean, val areaId: String?)

/**
 * UV snap request carrying the executing UV editor's [areaId], resolved once at command dispatch.
 *
 * @property UvSnapKind kind   The snap operation to perform.
 * @property String?    areaId The executing UV editor area, or null if none (clean no-op).
 */
data class UvSnapRequest(val kind: UvSnapKind, val areaId: String?)

/**
 * UV mirror request carrying the executing UV editor's [areaId], resolved once at command dispatch
 * so the overlay supplies the reflection frame.
 *
 * @property Boolean mirrorU True to mirror horizontally, false vertically.
 * @property String? areaId  The executing UV editor area, or null if none (clean no-op).
 */
data class UvMirrorRequest(val mirrorU: Boolean, val areaId: String?)

/**
 * Per-area UV editor atlas-page view operations (view state only, never recorded as a Change).
 */
enum class UvPageKind {
	NextPage,
	PreviousPage,
	FollowSelection,
}

/**
 * UV page-switch request carrying the executing UV editor's [areaId], resolved once at command dispatch.
 *
 * @property UvPageKind kind   The page operation to perform.
 * @property String?    areaId The executing UV editor area, or null if none (clean no-op).
 */
data class UvPageRequest(val kind: UvPageKind, val areaId: String?)

/**
 * World-space snap request carrying the executing viewport's [areaId], resolved once at command
 * dispatch to elect exactly one collector.
 *
 * @property SnapKind kind   The snap operation to perform.
 * @property String?  areaId The executing viewport area, or null if none (clean no-op).
 */
data class SnapRequest(val kind: SnapKind, val areaId: String?)

/**
 * To Shape request carrying the executing viewport's [areaId], resolved once at command dispatch.
 *
 * @property TargetShape shape  The surface the selected points wrap onto first.
 * @property String?     areaId The executing viewport area, or null if none (clean no-op).
 */
data class ToShapeRequest(val shape: TargetShape, val areaId: String?)

/**
 * The geometry-dependent snap operations (Blender's Shift+S) the viewport overlay executes: the
 * cursor-to-geometry moves need the posed world projection and the selection-to-target moves edit the
 * model through the deformer-chain inverse, both of which live with the overlay - so the session
 * carries the request and the active mode's overlay performs it.  The purely arithmetical snaps
 * (cursor to world origin / to grid) are handled directly by their command handlers and never appear
 * here.
 */
enum class SnapKind {
	CursorToSelected,
	CursorToActive,
	SelectionToCursor,
	SelectionToCursorOffset,
	SelectionToGrid,
	SelectionToActive,
}

/**
 * The UV editor's snap operations (its own Shift+S pie), the texture-space sibling of [SnapKind], executed
 * by the UV overlay that owns the shown page's dimensions and display geometry.  The op set differs from the
 * world snaps by design: UV has pixel-corner snaps (a texel boundary is a natural target for artwork-edge
 * accuracy) and no Active-element snaps, and its grid is the UV grid over the atlas page.
 *
 * Each runs in both modes, read in each mode's unit of motion: Edit mode snaps the selected vertices' texture
 * coordinates, Object mode the selected placed art tiles on the shown page (each moved by its origin, its
 * footprint's center).
 */
enum class UvSnapKind {
	SelectionToPixels,
	SelectionToCursor,
	SelectionToCursorOffset,
	SelectionToGrid,
	CursorToPixels,
	CursorToSelected,
	CursorToGrid,
}