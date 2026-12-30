package org.umamo.ui.workspace.rowdrag

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates

/*
 * Row drag-and-drop, shared by every space that drags rows (the outliner, the parameters panel, the
 * Sources table): the transient drag state and hit-test here, the part a row plays in a drag in
 * RowDragRole.kt, the Escape seam in RowDragCancel.kt, the long-press pickup in RowDragGesture.kt, the
 * cursor chip in RowDragLabel.kt, and the drop-target ring in RowDropHighlight.kt.  What a drag MEANS -
 * which rows may take a drop, and what a release does - stays with each space and its :edit rules;
 * nothing here knows a payload's kind.
 *
 * The pointer moves on every frame of a drag, and what a move changes is small: the chip's place, and
 * at most the two rows the target passes between.  So nothing reads the pointer while composing.  The
 * chip reads it while it is laid out, and a row reads the part it plays, which changes only when the
 * row's own part does.
 */

/**
 * The row a drag would drop on, and how far down it the pointer sits.
 *
 * @property String key      The row's stable key.
 * @property Float  fraction The pointer's place within the row, 0 at its top edge and 1 at its bottom.
 */
@Immutable
data class RowDropTarget(val key: String, val fraction: Float)

/**
 * Per-panel row drag-and-drop state using window coordinates so hit-testing works after the pointer
 * leaves the dragged row.  Rows are keyed by stable string ids and carry a panel-specific [Payload].
 * Discarded when the panel leaves composition.
 */
class RowDragController<Payload : Any> {
	/** The row key currently being dragged, or null when no drag is in progress. */
	var draggingKey: String? by mutableStateOf(null)
		private set

	/** What the drag relocates (its kind decides the legal drop bands), or null when no drag is in progress. */
	var draggedPayload: Payload? by mutableStateOf(null)
		private set

	/** The drag pointer's current X in window coordinates (for the floating drag label that follows the cursor). */
	var dragWindowX: Float by mutableStateOf(0f)
		private set

	/** The drag pointer's current Y in window coordinates (meaningful only while [draggingKey] is set). */
	var dragWindowY: Float by mutableStateOf(0f)
		private set

	/**
	 * The drag pointer in window coordinates (meaningful only while [draggingKey] is set).  Changes on
	 * every move, so read it while laying out or drawing, never while composing.
	 */
	val pointerInWindow: Offset get() = Offset(dragWindowX, dragWindowY)

	// SnapshotStateMap so drop targets update when rows scroll under a stationary pointer.
	private val rowBounds = mutableStateMapOf<String, Rect>()

	/**
	 * Records a row's current window bounds (called from its onGloballyPositioned).
	 *
	 * @param String rowKey The row's stable key.
	 * @param Rect   bounds The row's bounds in window coordinates.
	 */
	fun reportBounds(rowKey: String, bounds: Rect) {
		rowBounds[rowKey] = bounds
	}

	/**
	 * Drops a row's bounds when it leaves composition (scrolled off), so the hit-test never targets a row
	 * that is no longer visible.
	 *
	 * @param String rowKey The row's stable key.
	 */
	fun clearBounds(rowKey: String) {
		rowBounds.remove(rowKey)
	}

	/**
	 * Begins dragging [rowKey], seeding the pointer at the press point so no stale drop target shows.
	 *
	 * @param String  rowKey  The row being picked up.
	 * @param Payload payload What the drag relocates.
	 * @param Float   windowX The press X in window coordinates.
	 * @param Float   windowY The press Y in window coordinates.
	 */
	fun start(rowKey: String, payload: Payload, windowX: Float, windowY: Float) {
		draggingKey = rowKey
		draggedPayload = payload
		dragWindowX = windowX
		dragWindowY = windowY
	}

	/**
	 * Updates the drag pointer's window position.
	 *
	 * @param Float windowX The pointer X in window coordinates.
	 * @param Float windowY The pointer Y in window coordinates.
	 */
	fun drag(windowX: Float, windowY: Float) {
		dragWindowX = windowX
		dragWindowY = windowY
	}

	/** Ends the current drag (clears the drag state); the caller reads the target / fraction first. */
	fun end() {
		draggingKey = null
		draggedPayload = null
	}

	/**
	 * Aborts the active drag.  Resets state since Compose drag gestures cannot be cancelled externally.
	 */
	fun cancel() {
		end()
	}

	/** True while a drag is in progress. */
	val isDragging: Boolean get() = draggingKey != null

	/**
	 * The hovered non-dragged row and vertical fraction within it, or null.  Uses a half-open band
	 * `[top, bottom)` so a shared edge belongs only to the lower row.  Derived so rows are searched
	 * once per move and layout updates do not invalidate idle readers.
	 */
	val dropTarget: RowDropTarget? by derivedStateOf {
		val dragged = draggingKey

		if (dragged == null) {
			null
		} else {
			val pointerY = dragWindowY
			rowBounds.entries
				.firstOrNull { (rowKey, bounds) -> rowKey != dragged && pointerY >= bounds.top && pointerY < bounds.bottom }
				?.let { (rowKey, bounds) ->
					val height = bounds.bottom - bounds.top
					RowDropTarget(rowKey, if (height <= 0f) 0.5f else ((pointerY - bounds.top) / height).coerceIn(0f, 1f))
				}
		}
	}

	/**
	 * The row key the drag pointer is currently over, or null: [dropTarget]'s key.
	 *
	 * @return String? The hovered row's key, or null.
	 */
	val dropTargetKey: String? get() = dropTarget?.key

	/**
	 * The pointer's vertical position within the drop-target row, 0 (top edge) .. 1 (bottom edge), or null
	 * when there is no target: [dropTarget]'s fraction.  The space reads this to decide before / into /
	 * after on release.
	 *
	 * @return Float? The 0..1 fraction down the target row, or null.
	 */
	val dropTargetFraction: Float? get() = dropTarget?.fraction

	/**
	 * The role [rowKey] plays in the current drag.  Returns [RowDragRole.Idle] when [bandFor] returns null.
	 *
	 * @param String   rowKey  The row's stable key.
	 * @param Function bandFor The space's drop rule for this row: the band a drop of the dragged payload
	 *                         would land in at the given fraction down the row, or null when the row takes no such drop.
	 * @return RowDragRole The row's part.
	 */
	fun <Band : Any> roleOf(rowKey: String, bandFor: (dragged: Payload, fraction: Float) -> Band?): RowDragRole<Band> {
		val dragged = draggingKey ?: return RowDragRole.Idle

		if (dragged == rowKey) {
			return RowDragRole.Dragged
		}

		val payload = draggedPayload ?: return RowDragRole.Idle
		val target = dropTarget ?: return RowDragRole.Idle

		if (target.key != rowKey) {
			return RowDragRole.Idle
		}

		val band = bandFor(payload, target.fraction) ?: return RowDragRole.Idle

		return RowDragRole.Target(band)
	}
}

/**
 * Non-snapshot holder for a row's latest [LayoutCoordinates], avoiding recomposition during scroll
 * layout passes.
 */
class RowCoordinatesHolder {
	/** The row's most recent layout coordinates, or null before the first layout pass. */
	var coordinates: LayoutCoordinates? = null
}