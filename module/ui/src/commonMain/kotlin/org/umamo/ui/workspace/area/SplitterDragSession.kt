package org.umamo.ui.workspace.area

import org.umamo.ui.workspace.layout.AreaNode
import org.umamo.ui.workspace.layout.SplitNode

/**
 * Accumulates one splitter drag against its start-of-drag snapshot.  Rewriting from snapshot plus
 * total delta prevents lost deltas when pointer events outpace recomposition and keeps clamping
 * reversible.  Geometry inputs are frozen at drag start.
 *
 * @property SplitNode startNode  The dragged split as it was when the drag began.
 * @property Float     axisPx     The split's measured length along the drag axis, in pixels.
 * @property Float     minPx      The minimum size the divider-adjacent panels may shrink to, in pixels.
 * @property Float     splitterPx The divider bar's own thickness, in pixels.
 */
internal class SplitterDragSession(
	private val startNode: SplitNode,
	private val axisPx: Float,
	private val minPx: Float,
	private val splitterPx: Float,
) {
	private var totalDragPx: Float = 0f

	/**
	 * True once Escape cancelled this drag.  The session stays inert rather than being cleared so
	 * deltas from the still-held pointer cannot rebase and resume it.
	 */
	var isCancelled: Boolean = false
		private set

	// All nodes this session published, since recomposition may lag behind the pointer.
	private val publishedNodes = ArrayList<SplitNode>()

	/**
	 * Adds [deltaPx] to the running total and rewrites the snapshot, recording the published node.
	 *
	 * @param Float deltaPx The pointer delta along the split axis, in pixels.
	 * @return SplitNode The snapshot rewritten by the accumulated drag.
	 */
	fun accumulate(deltaPx: Float): SplitNode {
		totalDragPx += deltaPx
		val rewritten = dragSplitBoundary(startNode, totalDragPx, axisPx, minPx, splitterPx)
		publishedNodes.add(rewritten)

		return rewritten
	}

	/**
	 * Cancels the drag, marks [isCancelled], and returns [startNode] to restore.
	 *
	 * @return SplitNode The drag-start snapshot to restore.
	 */
	fun cancel(): SplitNode {
		isCancelled = true
		totalDragPx = 0f
		// The restored snapshot is a publish like any other, so ownsNode keeps recognizing this split
		// as ours while the pointer is still down.
		publishedNodes.add(startNode)

		return startNode
	}

	/**
	 * Whether [composedNode] is [startNode] or an instance published by this session (by identity).
	 * Prunes older publishes on a match.  False means an external edit requires rebasing.
	 *
	 * @param AreaNode composedNode The node the composition currently holds for this split.
	 * @return Boolean True when the composed node originated from this session.
	 */
	fun ownsNode(composedNode: AreaNode): Boolean {
		if (composedNode === startNode) {
			return true
		}

		val matchIndex = publishedNodes.indexOfFirst { published -> published === composedNode }

		if (matchIndex < 0) {
			return false
		}

		if (matchIndex > 0) {
			publishedNodes.subList(0, matchIndex).clear()
		}

		return true
	}
}