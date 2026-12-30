package org.umamo.ui.workspace.area

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import org.umamo.ui.workspace.layout.AreaCommand
import org.umamo.ui.workspace.layout.AreaNode
import org.umamo.ui.workspace.layout.LeafArea
import org.umamo.ui.workspace.layout.MIN_RATIO
import org.umamo.ui.workspace.layout.SplitNode
import org.umamo.ui.workspace.layout.SplitOrientation

/*
 * The area tree on screen: the recursive renderer (this file), one leaf with its header (AreaLeaf.kt,
 * AreaHeader.kt), the draggable divider and its drag session (Splitter.kt, SplitterDragSession.kt,
 * SplitterDragCancel.kt), and the corner drag that joins, docks, and splits areas
 * (AreaDragController.kt, AreaDragOverlay.kt).  Everything here renders or gestures over the model in
 * org.umamo.ui.workspace.layout and hands its edits up - a structural edit as an AreaCommand, a ratio
 * drag as a rewritten subtree - for the layout controller to apply.
 */

/**
 * Renders an area tree recursively.  Leaves are keyed by [LeafArea.id] so state follows area identity
 * rather than tree position.
 *
 * @param AreaNode node                 The node to render.
 * @param Function onNodeChange         Receives a rewritten replacement for this node (ratio edits).
 * @param Function onCommand            Sink for structural edits from the areas.
 * @param Modifier modifier             The layout modifier.
 * @param Function onSplitterDragChange Receives true when a splitter drag begins anywhere in this
 *                                      subtree and false when it ends; the persistence layer paces layout saves on it.
 */
@Composable
fun AreaTree(
	node: AreaNode,
	onNodeChange: (AreaNode) -> Unit,
	onCommand: (AreaCommand) -> Unit,
	modifier: Modifier = Modifier,
	onSplitterDragChange: (Boolean) -> Unit = {},
) {
	when (node) {
		is LeafArea -> {
			key(node.id) {
				AreaLeaf(area = node, onCommand = onCommand, modifier = modifier)
			}
		}

		is SplitNode -> {
			SplitContainer(
				node = node,
				onNodeChange = onNodeChange,
				onCommand = onCommand,
				modifier = modifier,
				onSplitterDragChange = onSplitterDragChange,
			)
		}
	}
}

/**
 * Lays out a split's two children with a [Splitter] between them.  Divider drags accumulate through a
 * [SplitterDragSession] and rewrite this node's subtree via [onNodeChange].
 *
 * @param SplitNode node                 The split to lay out.
 * @param Function  onNodeChange         Receives the rewritten split.
 * @param Function  onCommand            Sink for structural edits.
 * @param Modifier  modifier             The layout modifier.
 * @param Function  onSplitterDragChange Receives this split's (and its children's) drag start/end.
 */
@Composable
private fun SplitContainer(
	node: SplitNode,
	onNodeChange: (AreaNode) -> Unit,
	onCommand: (AreaCommand) -> Unit,
	modifier: Modifier,
	onSplitterDragChange: (Boolean) -> Unit,
) {
	val ratio = node.ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO)
	var dragSession by remember { mutableStateOf<SplitterDragSession?>(null) }
	// Release the persistence hold if disposed mid-drag; onDragStopped is not guaranteed to fire on detach.
	val currentOnSplitterDragChange by rememberUpdatedState(onSplitterDragChange)
	DisposableEffect(Unit) {
		onDispose {
			if (dragSession != null) {
				currentOnSplitterDragChange(false)
			}
		}
	}
	// Expose cancel to the shell's Escape handler; clear by identity so sibling splits do not wipe it.
	val splitterDragCancel = LocalSplitterDragCancel.current
	val activeDragSession = dragSession
	DisposableEffect(activeDragSession, splitterDragCancel) {
		val cancelDrag: (() -> Unit)? =
			if (activeDragSession == null) {
				null
			} else {
				{
					onNodeChange(activeDragSession.cancel())
					currentOnSplitterDragChange(false)
				}
			}

		if (cancelDrag != null) {
			splitterDragCancel.cancel = cancelDrag
		}

		onDispose {
			if (cancelDrag != null && splitterDragCancel.cancel === cancelDrag) {
				splitterDragCancel.cancel = null
			}
		}
	}
	val first: @Composable () -> Unit = {
		AreaTree(
			node = node.first,
			onNodeChange = { rewritten -> onNodeChange(node.copy(first = rewritten)) },
			onCommand = onCommand,
			modifier = Modifier.fillMaxSize(),
			onSplitterDragChange = onSplitterDragChange,
		)
	}
	val second: @Composable () -> Unit = {
		AreaTree(
			node = node.second,
			onNodeChange = { rewritten -> onNodeChange(node.copy(second = rewritten)) },
			onCommand = onCommand,
			modifier = Modifier.fillMaxSize(),
			onSplitterDragChange = onSplitterDragChange,
		)
	}
	// BoxWithConstraints measures the parent so the splitter can convert a pixel drag into a ratio
	// against the actual on-axis length (recomputed live as the window resizes).
	BoxWithConstraints(modifier = modifier.fillMaxSize()) {
		val density = LocalDensity.current
		val axisPx =
			with(density) {
				when (node.orientation) {
					SplitOrientation.Horizontal -> maxWidth.toPx()
					SplitOrientation.Vertical -> maxHeight.toPx()
				}
			}
		val minPx = with(density) { MIN_AREA_DP.toPx() }
		val splitterPx = with(density) { SPLITTER_THICKNESS.toPx() }
		val onDragStart: () -> Unit = {
			dragSession = SplitterDragSession(node, axisPx, minPx, splitterPx)
			onSplitterDragChange(true)
		}
		val onDrag: (Float) -> Unit = { deltaPx ->
			val activeSession = dragSession

			// Ignore further deltas after Escape cancelled this drag so the held pointer cannot resume it.
			if (activeSession == null || !activeSession.isCancelled) {
				val session =
					if (activeSession != null && activeSession.ownsNode(node)) {
						activeSession
					} else {
						// Rebase when a structural edit replaced this node mid-drag or onDragStarted was missed.
						SplitterDragSession(node, axisPx, minPx, splitterPx).also { rebased -> dragSession = rebased }
					}
				onNodeChange(session.accumulate(deltaPx))
			}
		}
		val onDragEnd: () -> Unit = {
			dragSession = null
			onSplitterDragChange(false)
		}

		when (node.orientation) {
			SplitOrientation.Horizontal -> {
				Row(modifier = Modifier.fillMaxSize()) {
					Box(modifier = Modifier.weight(ratio).fillMaxHeight()) { first() }
					Splitter(
						orientation = SplitOrientation.Horizontal,
						onDragByPx = onDrag,
						onDragStarted = onDragStart,
						onDragStopped = onDragEnd,
					)
					Box(modifier = Modifier.weight(1f - ratio).fillMaxHeight()) { second() }
				}
			}

			SplitOrientation.Vertical -> {
				Column(modifier = Modifier.fillMaxSize()) {
					Box(modifier = Modifier.weight(ratio).fillMaxWidth()) { first() }
					Splitter(
						orientation = SplitOrientation.Vertical,
						onDragByPx = onDrag,
						onDragStarted = onDragStart,
						onDragStopped = onDragEnd,
					)
					Box(modifier = Modifier.weight(1f - ratio).fillMaxWidth()) { second() }
				}
			}
		}
	}
}