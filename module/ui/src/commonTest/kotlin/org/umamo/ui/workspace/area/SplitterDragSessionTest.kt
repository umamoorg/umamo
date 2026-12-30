package org.umamo.ui.workspace.area

import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.layout.AreaNode
import org.umamo.ui.workspace.layout.LeafArea
import org.umamo.ui.workspace.layout.MIN_RATIO
import org.umamo.ui.workspace.layout.SplitNode
import org.umamo.ui.workspace.layout.SplitOrientation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests [SplitterDragSession] delta accumulation, clamp-overshoot retracing, cancel restoration,
 * and node-ownership tracking.
 */
class SplitterDragSessionTest {
	private val tolerance = 1e-3f

	/** A leaf hosting an arbitrary space; the id names the panel in assertions. */
	private fun leaf(id: String): LeafArea = LeafArea(id = id, space = SpaceKind.Outliner)

	/** A horizontal split (children side by side, the drag axis for every test tree). */
	private fun hsplit(ratio: Float, first: AreaNode, second: AreaNode): SplitNode =
		SplitNode(SplitOrientation.Horizontal, ratio, first, second)

	/**
	 * The pixel extent of the named leaf inside [node], resolving nested weights against [axisPx]
	 * exactly the way SplitContainer's weighted Row does.  Null when the leaf is not in the subtree.
	 *
	 * @param AreaNode node       The subtree to search.
	 * @param String   leafId     The leaf whose on-axis extent is wanted.
	 * @param Float    axisPx     The subtree's extent along the drag axis, in pixels.
	 * @param Float    splitterPx The divider bar thickness, in pixels.
	 * @return Float? The leaf's extent, or null when absent.
	 */
	private fun leafExtentPx(node: AreaNode, leafId: String, axisPx: Float, splitterPx: Float): Float? =
		when (node) {
			is LeafArea -> {
				if (node.id == leafId) axisPx else null
			}

			is SplitNode -> {
				val clampedRatio = node.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
				val usablePx = axisPx - splitterPx
				leafExtentPx(node.first, leafId, clampedRatio * usablePx, splitterPx)
					?: leafExtentPx(node.second, leafId, (1f - clampedRatio) * usablePx, splitterPx)
			}
		}

	/** Three accumulated deltas land on the same tree as one dragSplitBoundary call with their sum. */
	@Test
	fun accumulationMatchesSingleTotalDrag() {
		val start = hsplit(0.5f, leaf("a"), leaf("b"))
		val session = SplitterDragSession(start, axisPx = 1000f, minPx = 50f, splitterPx = 0f)
		session.accumulate(10f)
		session.accumulate(10f)
		val accumulated = session.accumulate(10f)
		val direct = dragSplitBoundary(start, dragPx = 30f, axisPx = 1000f, minPx = 50f, splitterPx = 0f)
		assertEquals(direct.ratio, accumulated.ratio, tolerance)
	}

	/**
	 * Dragging far past the min clamp and back restores the starting extents, because deltas
	 * accumulate against the drag-start snapshot.
	 */
	@Test
	fun overshootRetracesExactly() {
		val start = hsplit(0.5f, leaf("a"), leaf("b"))
		val session = SplitterDragSession(start, axisPx = 1000f, minPx = 100f, splitterPx = 0f)
		val overshot = session.accumulate(1000f)
		assertEquals(0.9f, overshot.ratio, tolerance)
		val retraced = session.accumulate(-1000f)
		assertEquals(start.ratio, retraced.ratio, tolerance)
		assertEquals(500f, leafExtentPx(retraced, "a", 1000f, 0f)!!, tolerance)
		assertEquals(500f, leafExtentPx(retraced, "b", 1000f, 0f)!!, tolerance)
	}

	/**
	 * The session recognizes the snapshot and every node it has published, so recomposition lagging
	 * behind the pointer still matches.
	 */
	@Test
	fun ownsNodeAcceptsSnapshotAndEveryPublish() {
		val start = hsplit(0.5f, leaf("a"), leaf("b"))
		val session = SplitterDragSession(start, axisPx = 1000f, minPx = 50f, splitterPx = 0f)
		val firstPublish = session.accumulate(10f)
		val secondPublish = session.accumulate(10f)
		assertTrue(session.ownsNode(start))
		assertTrue(session.ownsNode(firstPublish))
		assertTrue(session.ownsNode(secondPublish))
	}

	/**
	 * A structurally identical but distinct instance is not owned, signaling that something else
	 * rewrote the tree mid-drag and the caller must rebase.
	 */
	@Test
	fun ownsNodeRejectsForeignRewrite() {
		val start = hsplit(0.5f, leaf("a"), leaf("b"))
		val session = SplitterDragSession(start, axisPx = 1000f, minPx = 50f, splitterPx = 0f)
		session.accumulate(10f)
		val foreign = start.copy()
		assertFalse(session.ownsNode(foreign))
	}

	/** Cancelling rewinds to the drag-start snapshot exactly. */
	@Test
	fun cancelRestoresTheStartingSplitExactly() {
		val start = hsplit(0.5f, leaf("a"), leaf("b"))
		val session = SplitterDragSession(start, axisPx = 1000f, minPx = 100f, splitterPx = 0f)
		session.accumulate(200f)

		val restored = session.cancel()

		assertEquals(start.ratio, restored.ratio, tolerance)
		assertEquals(500f, leafExtentPx(restored, "a", 1000f, 0f)!!, tolerance)
		assertTrue(session.isCancelled)
	}

	/**
	 * The cancelled session still owns the restored snapshot so SplitContainer does not rebase and
	 * resume the drag while the pointer is still down.
	 */
	@Test
	fun aCancelledSessionStillOwnsTheRestoredNode() {
		val start = hsplit(0.5f, leaf("a"), leaf("b"))
		val session = SplitterDragSession(start, axisPx = 1000f, minPx = 100f, splitterPx = 0f)
		session.accumulate(200f)

		val restored = session.cancel()

		assertTrue(session.ownsNode(restored))
	}

	/** Accumulated deltas on (((a | b) | c) | d) keep far panels fixed and resize only the adjacent panel. */
	@Test
	fun deepSpineAccumulation() {
		val start = hsplit(0.5f, hsplit(0.5f, hsplit(0.5f, leaf("a"), leaf("b")), leaf("c")), leaf("d"))
		val session = SplitterDragSession(start, axisPx = 1000f, minPx = 48f, splitterPx = 0f)
		session.accumulate(40f)
		session.accumulate(35f)
		val accumulated = session.accumulate(25f)
		assertEquals(125f, leafExtentPx(accumulated, "a", 1000f, 0f)!!, tolerance)
		assertEquals(125f, leafExtentPx(accumulated, "b", 1000f, 0f)!!, tolerance)
		assertEquals(350f, leafExtentPx(accumulated, "c", 1000f, 0f)!!, tolerance)
		assertEquals(400f, leafExtentPx(accumulated, "d", 1000f, 0f)!!, tolerance)
	}
}