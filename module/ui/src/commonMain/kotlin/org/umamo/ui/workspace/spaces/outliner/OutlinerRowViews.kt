package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.RowDropBand
import org.umamo.edit.structure.outlinerDropBandFor
import org.umamo.edit.structure.rename
import org.umamo.edit.structure.toggleSelectable
import org.umamo.edit.structure.toggleSelectableSubtree
import org.umamo.edit.structure.toggleVisibility
import org.umamo.edit.structure.toggleVisibilitySubtree
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.menu.ContextMenuArea
import org.umamo.ui.kit.singleOrDoubleClick
import org.umamo.ui.kit.textentry.InlineRenameField
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.transform.deleteTargetsKeepingRest
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.rowdrag.RowCoordinatesHolder
import org.umamo.ui.workspace.rowdrag.RowDragController
import org.umamo.ui.workspace.rowdrag.RowDragRole
import org.umamo.ui.workspace.rowdrag.dragRowOnLongPress
import org.umamo.ui.workspace.rowdrag.rememberRowDragRole
import org.umamo.ui.workspace.rowdrag.rowDropHighlight
import org.umamo.ui.workspace.spaces.ReportRowHover
import org.umamo.ui.workspace.spaces.RowHoverPreviewState

/**
 * Renders an outliner tree row with its context menu, which on a synthetic row only folds.
 *
 * @param OutlinerRow                        row                  Row node and depth.
 * @param Function                           rowIndex             Visible row index, read during draw for guide dash phase.
 * @param Dp                                 rowWidth             Shared fixed row width.
 * @param Boolean                            selected             Whether the node is selected.
 * @param Boolean                            ancestorOfSelection  Whether this part contains a selected descendant.
 * @param Boolean                            matched              Whether the node matches the active search query.
 * @param Boolean                            expanded             Whether the node is expanded.
 * @param Boolean                            renaming             Whether inline rename is active on this row.
 * @param Boolean                            showSelectableColumn Whether the selectability column is visible.
 * @param Boolean                            showVisibilityColumn Whether the visibility column is visible.
 * @param OutlinerLabels                     labels               Pre-resolved outliner labels.
 * @param OutlinerCommandMenus               commandMenus         Builders of the menu entries read from the command registry.
 * @param String                             areaId               The hosting area, which the menu's fold entries act in.
 * @param OutlinerViewState                  viewState            Area view state.
 * @param EditorSession?                     session              Editing session, or null.
 * @param Function                           onSelect             Selection click callback.
 * @param Function                           onStartRename        Opens inline rename.
 * @param Function                           onRenameEnd          Closes inline rename.
 * @param RowDragController<SelectionTarget> dragController       Shared drag state.
 * @param Function                           onDrop               Drop commit callback.
 * @param Boolean                            hoverPreviewsEnabled Whether hover thumbnail previews are enabled.
 * @param RowHoverPreviewState               hoverPreview         Hover preview state.
 */
@Composable
internal fun OutlinerRowView(
	row: OutlinerRow,
	rowIndex: () -> Int,
	rowWidth: Dp,
	selected: Boolean,
	ancestorOfSelection: Boolean,
	matched: Boolean,
	expanded: Boolean,
	renaming: Boolean,
	showSelectableColumn: Boolean,
	showVisibilityColumn: Boolean,
	labels: OutlinerLabels,
	commandMenus: OutlinerCommandMenus,
	areaId: String,
	viewState: OutlinerViewState,
	session: EditorSession?,
	onSelect: (toggle: Boolean, extend: Boolean) -> Unit,
	onStartRename: () -> Unit,
	onRenameEnd: () -> Unit,
	dragController: RowDragController<SelectionTarget>,
	onDrop: () -> Unit,
	hoverPreviewsEnabled: Boolean,
	hoverPreview: RowHoverPreviewState<SelectionTarget>,
) {
	val node = row.node
	val target = node.target
	val onToggle = { viewState.toggleFold(node.id) }
	// Blender parity: Shift sets the clicked node and its whole subtree to one uniform value.
	val onToggleVisibility: (shiftHeld: Boolean) -> Unit = { shiftHeld ->
		if (target != null) {
			if (shiftHeld) {
				session?.toggleVisibilitySubtree(target)
			} else {
				session?.toggleVisibility(target)
			}
		}
	}
	val onToggleSelectable: (shiftHeld: Boolean) -> Unit = { shiftHeld ->
		if (target != null) {
			if (shiftHeld) {
				session?.toggleSelectableSubtree(target)
			} else {
				session?.toggleSelectable(target)
			}
		}
	}
	// Only real rows rename; the editor needs a session to commit through.
	val startRename = {
		if (target != null && session != null) {
			onStartRename()
		}
	}
	val onCommitRename: (String) -> Unit = { newName ->
		if (target != null) {
			session?.rename(target, newName)
		}

		onRenameEnd()
	}
	var menuOpen by remember { mutableStateOf(false) }
	val body =
		@Composable {
			OutlinerRowBody(
				row = row,
				rowIndex = rowIndex,
				rowWidth = rowWidth,
				selected = selected,
				ancestorOfSelection = ancestorOfSelection,
				matched = matched,
				menuOpen = menuOpen,
				expanded = expanded,
				labels = labels,
				onToggle = onToggle,
				onSelect = onSelect,
				renaming = renaming,
				onStartRename = startRename,
				onCommitRename = onCommitRename,
				onCancelRename = onRenameEnd,
				onToggleVisibility = onToggleVisibility,
				onToggleSelectable = onToggleSelectable,
				showSelectableColumn = showSelectableColumn,
				showVisibilityColumn = showVisibilityColumn,
				dragController = dragController,
				onDrop = onDrop,
				hoverPreviewsEnabled = hoverPreviewsEnabled,
				hoverPreview = hoverPreview,
			)
		}

	if (target == null) {
		ContextMenuArea(
			itemsOnOpen = { commandMenus.folds(OutlinerFoldRequest(areaId, setOf(node.id))) },
			onOpenChange = { open -> menuOpen = open },
			content = body,
		)
	} else {
		// Select Hierarchy dispatches through the registry with what the menu acts on as the argument, so the
		// palette and a future binding share it.
		val commands = LocalCommands.current
		// Built on open so mode, availability, and selection reflect live state.
		ContextMenuArea(
			itemsOnOpen = {
				val selection = session?.selection?.value ?: Selection()
				val objects = outlinerMenuObjects(target, selection)

				outlinerRowMenuItems(
					objects,
					selection,
					areaId,
					labels,
					commands,
					commandMenus,
					inObjectMode = session?.mode?.value == EditorMode.Object,
					// A menu action has no Shift context, so what is under the objects keeps its own state.
					onToggleVisibility = { session?.toggleVisibility(target, objects.targets) },
					onToggleSelectable = { session?.toggleSelectable(target, objects.targets) },
					onStartRename = startRename,
					// Undo handles accidental deletes, so delete applies without a confirmation dialog.
					onRequestDelete = { cascade -> session?.deleteTargetsKeepingRest(objects.targets, cascade) },
				)
			},
			onOpenChange = { open -> menuOpen = open },
			content = body,
		)
	}
}

/**
 * Renders the inner layout of an outliner tree row: indent, chevron, icon, label (or inline editor),
 * and trailing restriction toggles.
 *
 * @param OutlinerRow                        row                  Row node and depth.
 * @param Function                           rowIndex             Visible row index, read during draw for guide dash phase.
 * @param Dp                                 rowWidth             Shared fixed row width.
 * @param Boolean                            selected             Whether the node is selected.
 * @param Boolean                            ancestorOfSelection  Whether this part contains a selected descendant.
 * @param Boolean                            matched              Whether the node matches the active search query.
 * @param Boolean                            menuOpen             Whether the row's context menu is open.
 * @param Boolean                            expanded             Whether the node is expanded.
 * @param OutlinerLabels                     labels               Pre-resolved outliner labels.
 * @param Function                           onToggle             Toggles expand state.
 * @param Function                           onSelect             Selection click callback.
 * @param Boolean                            renaming             Whether inline rename is active.
 * @param Function                           onStartRename        Opens inline rename.
 * @param Function                           onCommitRename       Commits inline rename.
 * @param Function                           onCancelRename       Cancels inline rename.
 * @param Function                           onToggleVisibility   Toggles visibility (Shift applies to subtree).
 * @param Function                           onToggleSelectable   Toggles selectability (Shift applies to subtree).
 * @param Boolean                            showSelectableColumn Whether the selectability column is visible.
 * @param Boolean                            showVisibilityColumn Whether the visibility column is visible.
 * @param RowDragController<SelectionTarget> dragController       Shared drag state.
 * @param Function                           onDrop               Drop commit callback.
 * @param Boolean                            hoverPreviewsEnabled Whether hover thumbnail previews are enabled.
 * @param RowHoverPreviewState               hoverPreview         Hover preview state.
 */
@Composable
private fun OutlinerRowBody(
	row: OutlinerRow,
	rowIndex: () -> Int,
	rowWidth: Dp,
	selected: Boolean,
	ancestorOfSelection: Boolean,
	matched: Boolean,
	menuOpen: Boolean,
	expanded: Boolean,
	labels: OutlinerLabels,
	onToggle: () -> Unit,
	onSelect: (toggle: Boolean, extend: Boolean) -> Unit,
	renaming: Boolean,
	onStartRename: () -> Unit,
	onCommitRename: (String) -> Unit,
	onCancelRename: () -> Unit,
	onToggleVisibility: (shiftHeld: Boolean) -> Unit,
	onToggleSelectable: (shiftHeld: Boolean) -> Unit,
	showSelectableColumn: Boolean,
	showVisibilityColumn: Boolean,
	dragController: RowDragController<SelectionTarget>,
	onDrop: () -> Unit,
	hoverPreviewsEnabled: Boolean,
	hoverPreview: RowHoverPreviewState<SelectionTarget>,
) {
	val node = row.node
	// Keep the long-lived pointerInput gesture pointing at the latest drop callback.
	val currentOnDrop by rememberUpdatedState(onDrop)
	// Resolve this row's drag role via the shared band rules so the indicator matches drop dispatch.
	val rowTarget = node.target
	val dragRole by dragController.rememberRowDragRole(node.id) { dragged, fraction ->
		rowTarget?.let { target -> outlinerDropBandFor(dragged, target, fraction) }
	}
	val isDragged = dragRole == RowDragRole.Dragged
	val dropBand = dragRole.bandOrNull
	val isIntoTarget = dropBand == RowDropBand.Into
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val interaction = remember { MutableInteractionSource() }
	val hovered by interaction.collectIsHoveredAsState()
	// Non-snapshot bounds holder so layout updates avoid recomposing the row.
	val boundsHolder = remember { RowCoordinatesHolder() }
	val relationPick = LocalRelationPick.current

	LaunchedEffect(hovered, node.target) {
		val target = node.target ?: return@LaunchedEffect

		if (hovered) {
			relationPick.hover(target)
		} else {
			relationPick.unhover(target)
		}
	}

	// Report this row's hover so the space can pop (after its rest delay) an art preview beside it.
	val hoverTarget = node.target

	if (hoverTarget != null) {
		ReportRowHover(
			state = hoverPreview,
			key = hoverTarget,
			name = node.label,
			hovered = hovered,
			enabled = hoverPreviewsEnabled && (hoverTarget is SelectionTarget.Drawable || hoverTarget is SelectionTarget.Part),
			boundsHolder = boundsHolder,
		)
	}

	// Drop this row's drag-hit-test bounds when it scrolls off, so a drop never targets an off-screen row.
	DisposableEffect(node.id) {
		onDispose { dragController.clearBounds(node.id) }
	}
	// A "nest inside" drop draws the shared drop ring over whatever fill the row has; before / after draw
	// an edge line instead (outlinerDropLine).
	val background =
		when {
			selected -> colors.selection.copy(alpha = 0.75f)
			hovered || menuOpen -> colors.rowHover
			ancestorOfSelection -> colors.selectionAncestorBackground
			matched -> colors.searchMatchBackground
			else -> Color.Transparent
		}
	val borderColor =
		when {
			// The outline alone, without the fill, tells the row a menu is open on from the ones that are selected.
			selected || menuOpen -> colors.selection

			hovered -> colors.rowHover

			ancestorOfSelection -> colors.accent

			matched -> colors.accent

			else -> Color.Transparent
		}
	val labelColor =
		when {
			selected -> colors.selectionText
			node.dimmed -> colors.textMuted
			else -> colors.text
		}
	val hasChildren = node.children.isNotEmpty()
	Row(
		modifier =
			Modifier.width(rowWidth)
				.height(OUTLINER_ROW_HEIGHT)
				// The dragged row fades while it is in flight - the whole row, fill and ring included, so the
				// alpha layer wraps everything painted below it.
				.alpha(if (isDragged) 0.4f else 1f)
				.hoverable(interaction)
				.onGloballyPositioned { coordinates ->
					boundsHolder.coordinates = coordinates
					// Publish the window bounds so a drag can hit-test the drop target against every visible row.
					dragController.reportBounds(node.id, coordinates.boundsInWindow())
				}
				// Long-press then drag to reparent, distinct from the tap-to-select gesture below so a press still
				// selects first, then a hold begins the drag.  Only real rows (a target) pick up; the drop is
				// applied on release by the space, which reads the controller's target.
				.dragRowOnLongPress(dragController, node.id, node.target, boundsHolder) { currentOnDrop() }
				// Selection covers the whole row (indent, icon, label, blank space) so clicking anywhere but the
				// chevron or eye selects; those consume their own press, which the gesture skips.  A right press
				// falls through to the wrapping ContextMenuArea.  A double click on a real node opens the inline
				// rename; a synthetic node toggles on every press.  While renaming the editor owns the row, so
				// the gesture stands down.
				.singleOrDoubleClick(
					enabled = !renaming,
					onSingle = { modifiers ->
						if (node.target == null) {
							onToggle()
						} else {
							onSelect(modifiers.isCtrlPressed || modifiers.isMetaPressed, modifiers.isShiftPressed)
						}
					},
					onDouble = {
						if (node.target == null) {
							onToggle()
						} else {
							onStartRename()
						}
					},
				)
				// The fill, border, and ring sit inside the band inset, after the pointer input so the gap between
				// two bands still belongs to a row.
				.padding(OUTLINER_ROW_BAND_INSET)
				.background(background, shape = shapes.medium)
				.border(BorderStroke(1.dp, borderColor), shapes.medium)
				.rowDropHighlight(isIntoTarget, shapes.medium, colors)
				// Painted over the fill but behind the content, in this order: the guides, then the drop line
				// over them.
				.outlinerAncestryGuides(row.depth, rowIndex, colors.treeGuideLine)
				.outlinerDropLine(dropBand, row.depth, colors.accent)
				.padding(
					horizontal = OUTLINER_ROW_PADDING_HORIZONTAL - OUTLINER_ROW_BAND_INSET,
					vertical = OUTLINER_ROW_PADDING_VERTICAL - OUTLINER_ROW_BAND_INSET,
				),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Spacer(modifier = Modifier.width(OUTLINER_INDENT_BASE + OUTLINER_INDENT_PER_DEPTH * row.depth))
		ChevronSlot(visible = hasChildren, expanded = expanded, labels = labels, onToggle = onToggle, tint = colors.textMuted)
		OutlinerIconSlot(icon = node.icon, dimmed = node.dimmed)
		Spacer(modifier = Modifier.width(OUTLINER_ICON_LABEL_GAP))
		val labelStyle =
			if (node.target is SelectionTarget.Drawable) LocalUmamoTypography.current.labelSmall else LocalUmamoTypography.current.bodySmall
		Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
			if (renaming) {
				InlineRenameField(
					initialName = node.label,
					textStyle = labelStyle.copy(color = colors.text),
					cursorColor = colors.text,
					onCommit = onCommitRename,
					onCancel = onCancelRename,
					modifier = Modifier.fillMaxWidth(),
				)
			} else {
				Text(
					text = node.label,
					style = labelStyle,
					color = labelColor,
					maxLines = 1,
					overflow = TextOverflow.Clip,
				)
			}
		}

		// Selectability and visibility apply to any real entity (deformers included), so both columns cover
		// every real row.  The filter dropdown's restriction toggles gate each column wholesale - a hidden
		// column composes nothing, so its slot vanishes and a click there selects the row like any other blank
		// space (outlinerContentWidth mirrors this same math).
		if (showSelectableColumn && node.target != null) {
			SelectableIndicator(
				selectable = node.selectable,
				label = labels.selectable,
				tint = colors.textMuted,
				onToggle = onToggleSelectable,
			)
		}

		if (showVisibilityColumn && node.target != null) {
			VisibilityIndicator(
				hidden = node.dimmed,
				label = labels.visibility,
				tint = colors.textMuted,
				onToggle = onToggleVisibility,
			)
		}

		if (node.target != null) {
			Spacer(modifier = Modifier.width(OUTLINER_TRAILING_GAP))
		}
	}
}

/**
 * Draws dashed vertical ancestry guides behind a row, aligned continuously via [rowIndex].
 *
 * @param Int      depth    Row depth (number of guide columns).
 * @param Function rowIndex Visible row index for dash phase alignment.
 * @param Color    color    Guide line color.
 * @return Modifier Modifier drawing the guides.
 */
private fun Modifier.outlinerAncestryGuides(depth: Int, rowIndex: () -> Int, color: Color): Modifier =
	this.drawBehind {
		if (depth == 0) {
			return@drawBehind
		}

		// Drawn inside the row's band inset, so widen back out to the row's own frame: the guides run its full
		// height and join the next row's.
		inset(-OUTLINER_ROW_BAND_INSET.toPx()) {
			val leftEdgePx = OUTLINER_CONTENT_START.toPx()
			val indentPx = OUTLINER_INDENT_PER_DEPTH.toPx()
			val chevronHalfPx = OUTLINER_CHEVRON_WIDTH.toPx() / 2f
			val dashOnPx = 2.dp.toPx()
			val dashOffPx = 3.dp.toPx()
			val dashPeriodPx = dashOnPx + dashOffPx
			val dashEffect =
				PathEffect.dashPathEffect(
					floatArrayOf(dashOnPx, dashOffPx),
					(rowIndex() * size.height) % dashPeriodPx,
				)
			var ancestorLevel = 0

			while (ancestorLevel < depth) {
				val lineX = leftEdgePx + indentPx * ancestorLevel + chevronHalfPx
				drawLine(
					color = color,
					start = Offset(lineX, 0f),
					end = Offset(lineX, size.height),
					strokeWidth = 1.dp.toPx(),
					pathEffect = dashEffect,
				)
				ancestorLevel += 1
			}
		}
	}