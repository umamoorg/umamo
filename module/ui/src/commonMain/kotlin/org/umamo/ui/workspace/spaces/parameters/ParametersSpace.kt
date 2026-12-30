package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.umamo.edit.ParameterControl
import org.umamo.edit.ParameterMoveSubject
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.kit.VerticalScrollbarOverlay
import org.umamo.ui.kit.menu.ContextMenuArea
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalSelection
import org.umamo.ui.rememberStringSetting
import org.umamo.ui.resources.*
import org.umamo.ui.settings.ParametersSettings
import org.umamo.ui.settings.RepeatControlSetting
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.rowdrag.RowDragController
import org.umamo.ui.workspace.rowdrag.RowDragLabel
import org.umamo.ui.workspace.rowdrag.parkCancelOnSeam

/*
 * The Parameters space.  This file is the panel body's entry point; the rest of the package, by role:
 *
 *   ParametersHeaderControls.kt   the area header's controls
 *   ParametersViewState.kt        the view state the header and the body share
 *   ParameterRowViews.kt          the frame every row shares, and one composable per row kind
 *   ParameterControls.kt          the island, the slider, the 2D pad, the value row, and the range fields
 *   ParameterGroupHeader.kt       the group rail and its rename field
 *   ParameterRowDrag.kt           the grip, the drop line, and the drop dispatch
 *   ParameterMenus.kt             the entries of every menu the panel and its header show
 *   ParameterLabels.kt            the localized chrome
 *   ParameterPoseState.kt         the displayed values and the effects that keep them on the pose
 *
 * and, free of Compose so commonTest pins them directly:
 *
 *   ParameterPose.kt              the pose writes and their Edit-mode lock, and the follow rule
 *   ParameterRows.kt              the row model and what the panel asks of it
 *   ParameterControlChoice.kt     which control a row shows: slider or dial, pad or dials
 *   ParametersDropRules.kt        where a dragged row may land
 *   ParameterObjectBinding.kt     which parameters drive a selection
 */

/**
 * Parameters panel body: renders collapsible parameter groups as sliders and linked 2D pads, with
 * undoable scrubbing through [LocalLiveParams] and drag-and-drop reordering.
 *
 * @param AreaScope scope    The hosting area's scope carrying the panel's view state.
 * @param Modifier  modifier The layout modifier.
 */
@Composable
fun ParametersSpace(scope: AreaScope, modifier: Modifier = Modifier) {
	val puppet = LocalPuppet.current
	val liveParams = LocalLiveParams.current
	val session = LocalEditorSession.current

	if (puppet == null) {
		// No document: the bare panel fill is the empty state (no load hint).
		return
	}

	val viewState = scope.spaceState(PARAMETERS_VIEW_STATE_KEY) { ParametersViewState() }
	val pose = rememberParameterPoseState(puppet, liveParams, session)

	// Parked on viewState so folds survive model edits that mint new PuppetModel instances.
	val expandedGroups = viewState.expandedGroups

	val linkInfo = remember(puppet) { buildLinkInfo(puppet) }
	val parameterById = remember(puppet) { puppet.parameters.associateBy { it.id } }
	val keyMarksByParameter = remember(puppet) { puppet.parameterKeyMarks() }
	// Read once here so individual rows do not each subscribe to the setting.
	val repeatControlKey by rememberStringSetting(ParametersSettings.REPEAT_CONTROL_KEY, ParametersSettings.REPEAT_CONTROL_DEFAULT.key)
	val repeatControl = RepeatControlSetting.fromKey(repeatControlKey)
	// Kept as State so each row subscribes only to its own entry.
	val parameterControls = remember(session) { session?.parameterControls ?: MutableStateFlow(emptyMap<ParameterId, ParameterControl>()) }.collectAsState()

	val selection = LocalSelection.current?.selection ?: Selection()
	val parameterSelection by remember(session) { session?.parameterSelection ?: MutableStateFlow(ParameterSelection()) }.collectAsState()
	val searchQuery = viewState.query.trim()
	val visibleParamIds =
		remember(puppet, selection, viewState.showOnlySelected, searchQuery, viewState.renamingParameterId) {
			visibleParameterIds(puppet, selection, viewState.showOnlySelected, searchQuery, viewState.renamingParameterId)
		}

	// Rebuilt each composition so group toggles apply immediately; searching forces all groups open.
	val rows =
		buildParameterRows(
			puppet,
			linkInfo,
			parameterById,
			expandedGroups,
			visibleParamIds,
			forceExpanded = viewState.searching,
			namingGroupId = viewState.renamingGroupId,
		)
	val labels = parameterLabels()
	val listState = rememberLazyListState()
	HoldListTopEffect(listState, firstRowKey = rows.firstOrNull()?.let { row -> rowKey(row) })

	// Await the row via snapshotFlow because the new model can arrive a recomposition after the rename id.
	val currentRows = rememberUpdatedState(rows)
	LaunchedEffect(viewState.renamingGroupId, viewState.renamingParameterId) {
		val renamingGroupId = viewState.renamingGroupId
		val renamingParameterId = viewState.renamingParameterId

		if (renamingGroupId == null && renamingParameterId == null) {
			return@LaunchedEffect
		}

		val index =
			snapshotFlow { indexOfRenamedRow(currentRows.value, renamingGroupId, renamingParameterId) }
				.first { candidate -> candidate >= 0 }

		if (listState.layoutInfo.visibleItemsInfo.none { visible -> visible.index == index }) {
			listState.animateScrollToItem(index)
		}
	}

	// Register Escape cancellation on the shell seam because grips are non-focusable pointerInput nodes.
	val dragController = remember { RowDragController<ParameterMoveSubject>() }
	dragController.parkCancelOnSeam()

	// The entries every parameter menu ends with, and the whole of the panel background's menu, so the
	// first parameter or group can be made with no row to right-click.
	val createMenuItems =
		createParameterMenuItems(labels, puppet.runtimeTarget, session, viewState) + newParameterGroupMenuItem(labels, session, viewState)
	// What a row's menu reads from the command registry, resolved here once: every row's is the same but for the
	// parameter it runs with.
	val rowMenus = rememberParameterRowMenus()
	// One release handler for every row's grip: a drag reads the panel's drag state, not the row it began on.
	// The rows and the model are read through state at the release, so the handler stays one object while
	// the panel builds new rows and an edit publishes a new model, and no grip runs again for it.
	val currentPuppet = rememberUpdatedState(puppet)
	val onDrop = {
		performParameterDrop(dragController, currentRows.value, currentPuppet.value, session) { groupId ->
			expandedGroups[groupId] = true
		}
	}

	// A right-click anywhere on the panel body (empty space or a row) offers Add Parameter / New Group, so
	// the first parameter or group can be made without a row to right-click; ContextMenuArea supplies the
	// body Box.
	ContextMenuArea(
		items = createMenuItems,
		modifier = modifier.fillMaxSize(),
	) {
		Column(modifier = Modifier.fillMaxSize()) {
			// The list scrolls under an overlay scrollbar; the Box carries the column weight so the bar
			// spans the scrolling region.  Reset All lives in the area header (parametersHeaderControls).
			Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
				LazyColumn(
					state = listState,
					modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
					// The gap between islands is the row separation (no dividers).
					verticalArrangement = Arrangement.spacedBy(6.dp),
				) {
					// Stable per-row keys: expanding/collapsing a group mutates the row list, so without keys
					// Compose would reuse slots by position and a row's remembered state (a slider's gesture
					// detector, a field's text/focus) would bind to the wrong parameter.
					items(rows, key = { row -> rowKey(row) }, contentType = { row -> row::class }) { row ->
						ParameterRowView(
							row = row,
							keyMarksByParameter = keyMarksByParameter,
							repeatControl = repeatControl,
							parameterControls = parameterControls,
							parameterSelection = parameterSelection,
							labels = labels,
							pose = pose,
							viewState = viewState,
							session = session,
							createMenuItems = createMenuItems,
							rowMenus = rowMenus,
							dragController = dragController,
							onDrop = onDrop,
						)
					}
				}
				VerticalScrollbarOverlay(listState)
			}
		}
		// The floating drag ghost follows the cursor over everything.  What is read here is which row is in
		// hand, which a drag changes as it starts and as it ends; where the pointer is, the ghost asks for
		// itself.
		val draggingKey = dragController.draggingKey

		if (draggingKey != null) {
			RowDragLabel(label = draggedRowLabel(rows, draggingKey), pointerInWindow = { dragController.pointerInWindow })
		}
	}
}

/** The first row a list was last seen to hold, by its key. */
private class FirstRowMemo(var key: String?)

/**
 * Keeps a list scrolled to the top pinned there when a new row is inserted above the first item.
 *
 * Runs as a [SideEffect] after composition and before measurement so the scroll offset read is still
 * the pre-insertion position.
 *
 * @param LazyListState listState   The list's state.
 * @param String?       firstRowKey The key of the current first row, or null for an empty list.
 */
@Composable
private fun HoldListTopEffect(listState: LazyListState, firstRowKey: String?) {
	val lastSeen = remember { FirstRowMemo(firstRowKey) }
	SideEffect {
		if (lastSeen.key != firstRowKey) {
			lastSeen.key = firstRowKey

			if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
				listState.requestScrollToItem(0)
			}
		}
	}
}