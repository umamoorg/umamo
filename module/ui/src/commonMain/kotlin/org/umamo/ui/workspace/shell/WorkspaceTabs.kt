package org.umamo.ui.workspace.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.rememberCommandMenu
import org.umamo.ui.kit.DoubleClickTracker
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.container.Tab
import org.umamo.ui.kit.menu.ContextMenuArea
import org.umamo.ui.kit.textentry.InlineRenameField
import org.umamo.ui.kit.textentry.LocalInlineEditController
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.drawIcon
import org.umamo.ui.workspace.layout.Workspace
import org.umamo.ui.workspace.rowdrag.LocalRowDragCancel

/**
 * Hold duration before a pointer drag begins reordering a tab, so quick clicks that nudge a few
 * pixels stay plain selections.
 */
private const val REORDER_HOLD_MILLIS = 100L

/** Duration of a tab's slide animation when a drag crosses its slot. */
private const val TAB_SLIDE_MILLIS = 120

/** Built-in workspace titles by id.  Built-ins have no stored name until renamed. */
private val BUILTIN_WORKSPACE_TITLES =
	mapOf(
		"modelling" to Res.string.workspace_modelling,
		"texture" to Res.string.workspace_texture,
		"physics" to Res.string.workspace_physics,
	)

/**
 * Predicted landing state for an in-flight tab drag.
 *
 * @property Int                      fromIndex    The dragged tab's index.
 * @property Int                      targetIndex  The predicted destination index, from [reorderTargetIndex].
 * @property Float                    draggedWidth The dragged tab's slot width in pixels, used as neighbor slide distance.
 * @property ClosedFloatingPointRange travel       Allowed horizontal offsets for the dragged tab, from [reorderDragRange].
 */
private data class TabReorderPreview(
	val fromIndex: Int,
	val targetIndex: Int,
	val draggedWidth: Float,
	val travel: ClosedFloatingPointRange<Float>,
)

/**
 * Builds the context menu rows for one workspace tab.
 *
 * @param String workspaceId The tab's workspace.
 * @return List<CommandMenuRow> The menu rows.
 */
private fun tabMenuRows(workspaceId: String): List<CommandMenuRow> =
	listOf(
		CommandMenuRow.Members(CommandSection.WorkspaceTab, argument = workspaceId),
		CommandMenuRow.Separator,
		CommandMenuRow.Members(CommandSection.WorkspaceSwitch),
	)

/**
 * Top workspace tab strip with selection, context menu, inline rename, and drag-to-reorder.
 * All workspace actions dispatch through the command registry; [renamingId] drives the inline editor.
 *
 * @param List     workspaces     The workspaces in tab order.
 * @param String   activeId       The currently active workspace id.
 * @param String?  renamingId     The workspace currently being renamed inline, or null.
 * @param Function onSelect       Reports the chosen workspace id.
 * @param Function onReorder      Requests moving the workspace at fromIndex to toIndex in tab order.
 * @param Function onRename       Requests setting the workspace id's display name.
 * @param Function onRenameCancel Reports that the inline edit was abandoned.
 * @param Modifier modifier       The layout modifier.
 */
@Composable
fun WorkspaceTabs(
	workspaces: List<Workspace>,
	activeId: String,
	renamingId: String?,
	onSelect: (String) -> Unit,
	onReorder: (fromIndex: Int, toIndex: Int) -> Unit,
	onRename: (workspaceId: String, newName: String) -> Unit,
	onRenameCancel: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val typography = LocalUmamoTypography.current
	val commands = LocalCommands.current
	val activeIndex = workspaces.indexOfFirst { workspace -> workspace.id == activeId }.coerceAtLeast(0)

	// Drag-to-reorder state.
	var draggingIndex by remember { mutableStateOf<Int?>(null) }
	var dragDeltaX by remember { mutableStateOf(0f) }
	val tabCenters = remember { mutableStateMapOf<Int, Float>() }
	val tabWidths = remember { mutableStateMapOf<Int, Float>() }
	val workspaceCount = workspaces.size
	// Derived so recomposition happens only when the predicted destination changes.
	val reorderPreview by remember(workspaceCount) {
		derivedStateOf {
			val fromIndex = draggingIndex ?: return@derivedStateOf null
			val centers = (0 until workspaceCount).map { tabIndex -> tabCenters[tabIndex] }
			val widths = (0 until workspaceCount).map { tabIndex -> tabWidths[tabIndex] }
			val draggedWidth = widths.getOrNull(fromIndex) ?: return@derivedStateOf null
			val travel = reorderDragRange(fromIndex, centers, widths) ?: return@derivedStateOf null

			// Use the unclamped pointer delta so a wide tab clamped at the strip edge can still reach the end slot.
			TabReorderPreview(fromIndex, reorderTargetIndex(fromIndex, dragDeltaX, centers), draggedWidth, travel)
		}
	}
	// Register on the drag-cancel seam so Escape cancels the drag ahead of clearing selection.
	val dragCancelSeam = LocalRowDragCancel.current
	val dragInFlight = draggingIndex != null
	DisposableEffect(dragCancelSeam, dragInFlight) {
		val cancelDrag: () -> Unit = {
			draggingIndex = null
			dragDeltaX = 0f
		}

		if (dragInFlight) {
			dragCancelSeam.cancel = cancelDrag
		}

		onDispose {
			if (dragCancelSeam.cancel === cancelDrag) {
				dragCancelSeam.cancel = null
			}
		}
	}
	// Bumped after a drag to rebuild hover interaction sources, clearing stale hover after slots shift under the pointer.
	var reorderGeneration by remember { mutableStateOf(0) }

	// IntrinsicSize.Min matches the strip height to a Tab's font metrics so fillMaxHeight children align exactly.
	Row(modifier = modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
		workspaces.forEachIndexed { index, workspace ->
			// Named workspaces show verbatim user data; unnamed built-ins resolve through localized strings.
			val title = workspace.name ?: workspaceTitle(workspace.id)

			if (renamingId == workspace.id) {
				// The tab turns into an inline editor in place of its label.
				WorkspaceTabEditor(
					initialName = title,
					onCommit = { newName -> onRename(workspace.id, newName) },
					onCancel = onRenameCancel,
				)
			} else {
				val isDragging = draggingIndex == index
				// Read from the registry as the menu opens, so Delete is grayed on the last workspace by its own command.
				val tabMenu = rememberCommandMenu(remember(workspace.id) { tabMenuRows(workspace.id) })
				Box(
					modifier =
						Modifier
							// Measured on the static slot (the Box).
							.onGloballyPositioned { coordinates ->
								val parent = coordinates.parentLayoutCoordinates

								if (parent != null) {
									tabCenters[index] =
										parent.localPositionOf(coordinates, Offset(coordinates.size.width / 2f, 0f)).x
									tabWidths[index] = coordinates.size.width.toFloat()
								}
							}
							// Raise the dragged tab above its neighbors so it draws (and is hit-tested) on top.
							.then(if (isDragging) Modifier.zIndex(1f) else Modifier)
							// Keyed on the workspace as well as the slot: the gesture reads workspace.id, and a reorder
							// can hand a slot a different workspace without changing its index or the tab count.
							.pointerInput(workspace.id, index, workspaces.size) {
								// One tracker per tab, so a press on one tab never pairs with a press on another.
								val clickTracker = DoubleClickTracker()
								awaitEachGesture {
									val down = awaitFirstDown(requireUnconsumed = false)

									// Leave secondary and tertiary presses for ContextMenuArea.
									if (currentEvent.buttons.isSecondaryPressed || currentEvent.buttons.isTertiaryPressed) {
										return@awaitEachGesture
									}

									// Detect double-click on press because the child clickable consumes release events.
									if (clickTracker.registerPress(down.uptimeMillis)) {
										commands.invoke("workspace.rename", workspace.id)

										return@awaitEachGesture
									}

									// Watch raw pressed state so the clickable's consumption does not defeat the hold gate.
									val liftedWithinWindow =
										withTimeoutOrNull(REORDER_HOLD_MILLIS) {
											var pointerUp = false

											while (!pointerUp) {
												val event = awaitPointerEvent()
												val change =
													event.changes.firstOrNull { pointer -> pointer.id == down.id }

												if (change == null || !change.pressed) {
													pointerUp = true
												}
											}

											true
										}

									if (liftedWithinWindow != null) {
										return@awaitEachGesture
									}

									// Once held past the window, arm the reorder so it engages when the pointer actually moves.
									var engaged = false

									try {
										while (true) {
											val event = awaitPointerEvent()
											val change =
												event.changes.firstOrNull { pointer -> pointer.id == down.id } ?: break

											if (!change.pressed) {
												break
											}

											if (!engaged && change.positionChange().getDistanceSquared() > 0f) {
												engaged = true
												draggingIndex = index
												dragDeltaX = 0f
											}

											// A drag cancelled by Escape leaves the drag index null.
											if (engaged && draggingIndex == index) {
												dragDeltaX += change.positionChange().x
											}

											if (engaged) {
												change.consume()
											}
										}

										val preview = reorderPreview

										if (engaged && preview != null && preview.targetIndex != preview.fromIndex) {
											onReorder(preview.fromIndex, preview.targetIndex)
										}
									} finally {
										// Runs for a release and for a gesture cancelled under the drag (its slot's keys
										// changed), so no tab is left displaced.
										if (engaged) {
											draggingIndex = null
											dragDeltaX = 0f
											// A drag's press must not pair with a later click as a double-click.
											clickTracker.reset()
											// Rebuild the tab visuals so no tab keeps a hover left stale by the layout shift.
											reorderGeneration++
										}
									}
								}
							},
				) {
					// Rebuild each tab and its slide animator after a reorder to clear stale hover and offsets.
					key(reorderGeneration) {
						val slideOffset by animateFloatAsState(
							targetValue =
								reorderPreview?.let { preview ->
									reorderSlideOffset(index, preview.fromIndex, preview.targetIndex, preview.draggedWidth)
								} ?: 0f,
							animationSpec = tween(TAB_SLIDE_MILLIS),
						)
						ContextMenuArea(itemsOnOpen = tabMenu) {
							Tab(
								selected = index == activeIndex,
								onClick = { onSelect(workspace.id) },
								modifier =
									Modifier.graphicsLayer {
										// The held tab stops at the strip's ends, however far the pointer goes.
										translationX =
											if (isDragging) {
												reorderPreview?.let { preview -> dragDeltaX.coerceIn(preview.travel) } ?: dragDeltaX
											} else {
												slideOffset
											}
										alpha = if (isDragging) 0.85f else 1f
									},
								label = { Text(title, style = typography.labelMedium) },
							)
						}
					}
				}
			}
		}
		NewWorkspaceButton(contentDescription = stringResource(Res.string.workspace_new), onClick = { commands.invoke("workspace.new") })
	}
}

/**
 * In-place rename editor shown over a tab's slot, styled to match a selected [Tab].
 *
 * @param String   initialName The current title, pre-selected for replacement.
 * @param Function onCommit    Called with the trimmed new name when confirmed.
 * @param Function onCancel    Called when the edit is abandoned.
 */
@Composable
private fun WorkspaceTabEditor(initialName: String, onCommit: (String) -> Unit, onCancel: () -> Unit) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val typography = LocalUmamoTypography.current
	Box(
		modifier =
			Modifier
				.padding(horizontal = 2.dp)
				.background(colors.headerBackground, shape = shapes.medium)
				.padding(horizontal = 10.dp, vertical = 4.dp),
		contentAlignment = Alignment.Center,
	) {
		InlineRenameField(
			initialName = initialName,
			textStyle = typography.labelMedium.copy(color = colors.text),
			cursorColor = colors.text,
			onCommit = onCommit,
			onCancel = onCancel,
			modifier = Modifier.widthIn(min = 48.dp),
		)
	}
}

/**
 * Trailing "+" button that creates a new workspace.
 *
 * @param String   contentDescription The accessible label and tooltip text.
 * @param Function onClick            Invoked to create a new workspace.
 */
@Composable
private fun NewWorkspaceButton(contentDescription: String, onClick: () -> Unit) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val interaction = remember { MutableInteractionSource() }
	val hovered by interaction.collectIsHoveredAsState()
	// Carry fillMaxHeight on the Tooltip wrapper so the button matches the strip's IntrinsicSize.Min height.
	Tooltip(text = contentDescription, modifier = Modifier.fillMaxHeight()) {
		Box(
			modifier =
				Modifier
					.padding(horizontal = 2.dp)
					.fillMaxHeight()
					.clip(shapes.medium)
					.clickable(interactionSource = interaction, indication = null, onClick = onClick)
					.background(if (hovered) colors.rowHover else Color.Transparent, shape = shapes.medium)
					.semantics { this.contentDescription = contentDescription }
					.padding(horizontal = 3.dp),
			contentAlignment = Alignment.Center,
		) {
			Canvas(modifier = Modifier.size(16.dp)) {
				drawIcon(LocalUmamoIcons.plus, colors.textMuted)
			}
		}
	}
}

/**
 * Computes the destination index for a dragged tab by counting other tabs left of its projected center.
 *
 * @param Int   fromIndex  The dragged tab's current index.
 * @param Float dragDeltaX The accumulated horizontal drag in pixels.
 * @param List  centers    Per-index measured tab centers (null where not yet measured).
 * @return Int The destination index.
 */
internal fun reorderTargetIndex(fromIndex: Int, dragDeltaX: Float, centers: List<Float?>): Int {
	val fromCenter = centers.getOrNull(fromIndex) ?: return fromIndex
	val projectedCenter = fromCenter + dragDeltaX
	var targetIndex = 0
	centers.forEachIndexed { otherIndex, center ->
		if (otherIndex != fromIndex && center != null && center < projectedCenter) {
			targetIndex++
		}
	}

	return targetIndex
}

/**
 * Computes the horizontal offset a tab slides while another is dragged past its slot.
 *
 * @param Int   slotIndex    The sliding tab's index.
 * @param Int   fromIndex    The dragged tab's index.
 * @param Int   targetIndex  The dragged tab's predicted destination index.
 * @param Float draggedWidth The dragged tab's slot width in pixels.
 * @return Float The horizontal offset in pixels.
 */
internal fun reorderSlideOffset(slotIndex: Int, fromIndex: Int, targetIndex: Int, draggedWidth: Float): Float =
	when {
		targetIndex > fromIndex && slotIndex in (fromIndex + 1)..targetIndex -> -draggedWidth
		targetIndex < fromIndex && slotIndex in targetIndex until fromIndex -> draggedWidth
		else -> 0f
	}

/**
 * Returns the horizontal offset range that keeps a dragged tab inside the strip bounds.
 *
 * @param Int  fromIndex The dragged tab's index.
 * @param List centers   Per-index measured slot centers (null where not yet measured).
 * @param List widths    Per-index measured slot widths (null where not yet measured).
 * @return ClosedFloatingPointRange? Allowed horizontal offsets in pixels, or null when measurements are missing or inconsistent.
 */
internal fun reorderDragRange(fromIndex: Int, centers: List<Float?>, widths: List<Float?>): ClosedFloatingPointRange<Float>? {
	val heldCenter = centers.getOrNull(fromIndex) ?: return null
	val heldWidth = widths.getOrNull(fromIndex) ?: return null
	val firstCenter = centers.firstOrNull() ?: return null
	val firstWidth = widths.firstOrNull() ?: return null
	val lastCenter = centers.lastOrNull() ?: return null
	val lastWidth = widths.lastOrNull() ?: return null
	val heldLeft = heldCenter - heldWidth / 2f
	val leftmost = firstCenter - firstWidth / 2f - heldLeft
	val rightmost = lastCenter + lastWidth / 2f - heldLeft - heldWidth

	// Slots measured in different passes (one mid-relayout) can cross; an empty range would throw in coerceIn.
	return if (leftmost <= rightmost) leftmost..rightmost else null
}

/**
 * Resolves a workspace id to its display title; built-in ids are localized and other ids show verbatim.
 *
 * @param String workspaceId The workspace id.
 * @return String The localized or literal title.
 */
@Composable
fun workspaceTitle(workspaceId: String): String = BUILTIN_WORKSPACE_TITLES[workspaceId]?.let { title -> stringResource(title) } ?: workspaceId

/**
 * Built-in workspace titles in the current locale, keyed by id.
 *
 * @return Map<String, String> The titles.
 */
@Composable
internal fun builtinWorkspaceTitles(): Map<String, String> = BUILTIN_WORKSPACE_TITLES.mapValues { (_, title) -> stringResource(title) }