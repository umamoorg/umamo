package org.umamo.ui.workspace.area

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.UmamoCursor
import org.umamo.ui.theme.umamoPointerIcon
import org.umamo.ui.workspace.layout.AreaNode
import org.umamo.ui.workspace.layout.MIN_RATIO
import org.umamo.ui.workspace.layout.SplitNode
import org.umamo.ui.workspace.layout.SplitOrientation
import kotlin.math.max
import kotlin.math.min

/** The draggable thickness of a splitter bar. */
internal val SPLITTER_THICKNESS = 4.dp

/** The minimum on-axis size either child of a split may shrink to under a drag. */
internal val MIN_AREA_DP = 48.dp

/**
 * The cursor art for a splitter of the given orientation - the east-west arrows for a Horizontal split
 * (children side by side, dragged left/right) and the north-south arrows for a Vertical split.
 *
 * @param SplitOrientation orientation The split's orientation.
 * @return UmamoCursor The editor's own arrows for that drag axis.
 */
private fun splitterCursor(orientation: SplitOrientation): UmamoCursor =
	when (orientation) {
		SplitOrientation.Horizontal -> LocalUmamoCursors.ewScroll
		SplitOrientation.Vertical -> LocalUmamoCursors.nsScroll
	}

/**
 * Which end of a subtree touches the divider being dragged: the divider sits after a Trailing-edge
 * subtree (the dragged split's first child) and before a Leading-edge one (its second child).
 */
internal enum class SpineEdge {
	Trailing,
	Leading,
}

/**
 * Rewrites a split's subtree after dragging its divider so only the two adjacent panels resize.
 * The delta telescopes down each side's same-orientation spine to hold all other panel extents
 * constant, clamped first so ratios stay within [MIN_RATIO, 1 - MIN_RATIO] and adjacent panels stay
 * at least [minPx].
 *
 * @param SplitNode node       The split whose divider was dragged.
 * @param Float     dragPx     The drag delta along the split axis, in pixels (positive grows the first child).
 * @param Float     axisPx     The node's measured length along the split axis, in pixels.
 * @param Float     minPx      The minimum size the divider-adjacent panels may shrink to, in pixels.
 * @param Float     splitterPx The divider bar's own thickness, in pixels (a fixed sibling of the two
 *                             weighted children, so each split distributes axisPx minus splitterPx).
 * @return SplitNode The rewritten split, or the same instance when the drag is a no-op.
 */
fun dragSplitBoundary(node: SplitNode, dragPx: Float, axisPx: Float, minPx: Float, splitterPx: Float): SplitNode {
	val usablePx = axisPx - splitterPx

	if (axisPx <= 0f || usablePx <= 0f) {
		return node
	}

	val dragBounds = boundaryDragBounds(node, axisPx, minPx, splitterPx)

	if (dragBounds.isEmpty()) {
		return node
	}

	val clampedDragPx = dragPx.coerceIn(dragBounds.start, dragBounds.endInclusive)

	if (clampedDragPx == 0f) {
		return node
	}

	val clampedRatio = node.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
	val firstExtentPx = clampedRatio * usablePx
	val secondExtentPx = usablePx - firstExtentPx

	return node.copy(
		ratio = (firstExtentPx + clampedDragPx) / usablePx,
		first = resizeEdgePanel(node.first, node.orientation, firstExtentPx, clampedDragPx, splitterPx, SpineEdge.Trailing),
		second = resizeEdgePanel(node.second, node.orientation, secondExtentPx, -clampedDragPx, splitterPx, SpineEdge.Leading),
	)
}

/**
 * Pixel extent of the divider-adjacent terminal panel inside [node], walking the same-orientation
 * [edge] spine until a leaf or cross-orientation split.
 *
 * @param AreaNode         node        The subtree on one side of the dragged divider.
 * @param SplitOrientation orientation The dragged split's orientation (the drag axis).
 * @param Float            axisPx      The subtree's current extent along the drag axis, in pixels.
 * @param Float            splitterPx  The divider bar thickness, in pixels.
 * @param SpineEdge        edge        Which end of the subtree touches the dragged divider.
 * @return Float The adjacent terminal panel's extent along the drag axis, in pixels.
 */
internal fun edgePanelSizePx(node: AreaNode, orientation: SplitOrientation, axisPx: Float, splitterPx: Float, edge: SpineEdge): Float {
	if (node !is SplitNode || node.orientation != orientation) {
		return axisPx
	}

	val clampedRatio = node.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
	val usablePx = axisPx - splitterPx

	return when (edge) {
		SpineEdge.Trailing -> edgePanelSizePx(node.second, orientation, (1f - clampedRatio) * usablePx, splitterPx, edge)
		SpineEdge.Leading -> edgePanelSizePx(node.first, orientation, clampedRatio * usablePx, splitterPx, edge)
	}
}

/**
 * Inclusive drag bounds for [node]'s divider keeping adjacent panels at least [minPx] and every
 * modified ratio inside [MIN_RATIO, 1 - MIN_RATIO].  May be empty for degenerate geometry.
 *
 * @param SplitNode node       The split whose divider is being dragged.
 * @param Float     axisPx     The node's measured length along the split axis, in pixels.
 * @param Float     minPx      The minimum size the divider-adjacent panels may shrink to, in pixels.
 * @param Float     splitterPx The divider bar thickness, in pixels.
 * @return ClosedFloatingPointRange The inclusive drag bounds, in pixels.
 */
internal fun boundaryDragBounds(node: SplitNode, axisPx: Float, minPx: Float, splitterPx: Float): ClosedFloatingPointRange<Float> {
	val usablePx = axisPx - splitterPx
	val clampedRatio = node.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
	val firstExtentPx = clampedRatio * usablePx
	val secondExtentPx = usablePx - firstExtentPx
	// The dragged node's own new ratio (firstExtentPx + drag) / usablePx must stay in the band.
	var lowerBoundPx = MIN_RATIO * usablePx - firstExtentPx
	var upperBoundPx = (1f - MIN_RATIO) * usablePx - firstExtentPx
	// The divider-adjacent terminal panels must keep at least minPx.
	lowerBoundPx = max(lowerBoundPx, minPx - edgePanelSizePx(node.first, node.orientation, firstExtentPx, splitterPx, SpineEdge.Trailing))
	upperBoundPx = min(upperBoundPx, edgePanelSizePx(node.second, node.orientation, secondExtentPx, splitterPx, SpineEdge.Leading) - minPx)
	// First-side spine: each node's extent grows by the drag, its new ratio is s*u / (u + drag).
	var spineNode: AreaNode = node.first
	var spineExtentPx = firstExtentPx

	while (spineNode is SplitNode && spineNode.orientation == node.orientation) {
		val spineUsablePx = spineExtentPx - splitterPx
		val spineRatio = spineNode.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
		lowerBoundPx = max(lowerBoundPx, spineRatio * spineUsablePx / (1f - MIN_RATIO) - spineUsablePx)
		upperBoundPx = min(upperBoundPx, spineRatio * spineUsablePx / MIN_RATIO - spineUsablePx)
		spineExtentPx = (1f - spineRatio) * spineUsablePx
		spineNode = spineNode.second
	}

	// Second-side spine: each node's extent shrinks by the drag, its new ratio is
	// (s*u - drag) / (u - drag).
	spineNode = node.second
	spineExtentPx = secondExtentPx

	while (spineNode is SplitNode && spineNode.orientation == node.orientation) {
		val spineUsablePx = spineExtentPx - splitterPx
		val spineRatio = spineNode.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
		lowerBoundPx = max(lowerBoundPx, spineUsablePx * (spineRatio - (1f - MIN_RATIO)) / MIN_RATIO)
		upperBoundPx = min(upperBoundPx, spineUsablePx * (spineRatio - MIN_RATIO) / (1f - MIN_RATIO))
		spineExtentPx = spineRatio * spineUsablePx
		spineNode = spineNode.first
	}

	return lowerBoundPx..upperBoundPx
}

/**
 * Rewrites ratios along [node]'s same-orientation [edge] spine so only the divider-adjacent
 * terminal panel absorbs [deltaPx].
 *
 * @param AreaNode         node        The subtree on one side of the dragged divider.
 * @param SplitOrientation orientation The dragged split's orientation (the drag axis).
 * @param Float            axisPx      The subtree's current extent along the drag axis, in pixels.
 * @param Float            deltaPx     This subtree's own extent change, in pixels (the clamped drag, sign-adjusted
 *                                     by the caller: positive on the growing side, negative on the shrinking side).
 * @param Float            splitterPx  The divider bar thickness, in pixels.
 * @param SpineEdge        edge        Which end of the subtree touches the dragged divider.
 * @return AreaNode The rewritten subtree, or the same instance when nothing inside changes.
 */
private fun resizeEdgePanel(node: AreaNode, orientation: SplitOrientation, axisPx: Float, deltaPx: Float, splitterPx: Float, edge: SpineEdge): AreaNode {
	if (node !is SplitNode || node.orientation != orientation) {
		return node
	}

	val usablePx = axisPx - splitterPx
	val newUsablePx = usablePx + deltaPx
	val clampedRatio = node.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
	val firstExtentPx = clampedRatio * usablePx

	return when (edge) {
		SpineEdge.Trailing -> {
			node.copy(
				ratio = firstExtentPx / newUsablePx,
				second = resizeEdgePanel(node.second, orientation, usablePx - firstExtentPx, deltaPx, splitterPx, edge),
			)
		}

		SpineEdge.Leading -> {
			node.copy(
				ratio = (firstExtentPx + deltaPx) / newUsablePx,
				first = resizeEdgePanel(node.first, orientation, firstExtentPx, deltaPx, splitterPx, edge),
			)
		}
	}
}

/**
 * Draggable divider between a split's two children, reporting pixel deltas along the split axis.
 * Callbacks are wrapped in `rememberUpdatedState` because the `DraggableState` is remembered once.
 *
 * @param SplitOrientation orientation   The parent split's orientation.
 * @param Function         onDragByPx    Receives the drag delta in pixels along the split axis.
 * @param Modifier         modifier      The layout modifier.
 * @param Function         onDragStarted Called when a drag gesture begins, before the first delta.
 * @param Function         onDragStopped Called when the drag gesture ends or is cancelled.
 */
@Composable
fun Splitter(
	orientation: SplitOrientation,
	onDragByPx: (Float) -> Unit,
	modifier: Modifier = Modifier,
	onDragStarted: () -> Unit = {},
	onDragStopped: () -> Unit = {},
) {
	val latestOnDrag by rememberUpdatedState(onDragByPx)
	val latestOnDragStarted by rememberUpdatedState(onDragStarted)
	val latestOnDragStopped by rememberUpdatedState(onDragStopped)
	val dragState = remember { DraggableState { deltaPx -> latestOnDrag(deltaPx) } }
	val colors = LocalUmamoColors.current
	val bar =
		when (orientation) {
			SplitOrientation.Horizontal -> Modifier.width(SPLITTER_THICKNESS).fillMaxHeight()
			SplitOrientation.Vertical -> Modifier.height(SPLITTER_THICKNESS).fillMaxWidth()
		}
	val dragOrientation =
		when (orientation) {
			SplitOrientation.Horizontal -> Orientation.Horizontal
			SplitOrientation.Vertical -> Orientation.Vertical
		}
	Box(
		modifier =
			modifier
				.then(bar)
				.pointerHoverIcon(umamoPointerIcon(splitterCursor(orientation)))
				.draggable(
					state = dragState,
					orientation = dragOrientation,
					onDragStarted = { latestOnDragStarted() },
					onDragStopped = { latestOnDragStopped() },
				)
				.background(colors.divider),
	)
}