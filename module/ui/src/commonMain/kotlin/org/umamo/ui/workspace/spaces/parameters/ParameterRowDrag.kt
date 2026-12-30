package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.umamo.edit.EditorSession
import org.umamo.edit.ParameterMoveSubject
import org.umamo.edit.parameter.moveParameterRow
import org.umamo.edit.structure.RowDropBand
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.drawIcon
import org.umamo.ui.workspace.rowdrag.RowCoordinatesHolder
import org.umamo.ui.workspace.rowdrag.RowDragController

/**
 * Leading drag handle for a parameter row (slider, pad, or group header).  Uses raw pointerInput so
 * it never steals keyboard focus from the shell root.
 *
 * @param String                                  gripLabel      The localized accessible label.
 * @param ParameterMoveSubject                    subject        What a drag of this row relocates.
 * @param String                                  rowKey         The row's stable drag/drop key.
 * @param RowDragController<ParameterMoveSubject> dragController The shared drag state.
 * @param Function                                onDrop         Invoked on release to apply the move.
 * @param Function                                onSelect       Invoked when clicked without dragging.
 */
@Composable
internal fun ParameterGripHandle(
	gripLabel: String,
	subject: ParameterMoveSubject,
	rowKey: String,
	dragController: RowDragController<ParameterMoveSubject>,
	onDrop: () -> Unit,
	onSelect: () -> Unit,
) {
	val colors = LocalUmamoColors.current
	val gripCoordinates = remember { RowCoordinatesHolder() }
	val touchSlop = LocalViewConfiguration.current.touchSlop
	// Keep latest callbacks via state so upstream recompositions do not cancel an active drag.
	val latestSelect by rememberUpdatedState(onSelect)
	val latestDrop by rememberUpdatedState(onDrop)
	// Wrapper leaves onGloballyPositioned on the fixed-size Box so grip coordinates stay unchanged.
	Tooltip(text = gripLabel) {
		Box(
			modifier =
				Modifier
					.size(width = 18.dp, height = 24.dp)
					// A hand cursor on hover signals the row is grabbable here (desktop only; touch has no hover).
					.pointerHoverIcon(PointerIcon.Hand)
					.onGloballyPositioned { coordinates -> gripCoordinates.coordinates = coordinates }
					// Handle tap and drag in one stream so drag detection cannot swallow taps.
					.pointerInput(rowKey) {
						awaitEachGesture {
							val down = awaitFirstDown(requireUnconsumed = false)
							val origin = gripCoordinates.coordinates?.boundsInWindow()
							var dragging = false
							// Only a real release commits or selects; cancellations and lost pointers end cleanly.
							var released = false

							try {
								while (true) {
									val event = awaitPointerEvent()
									val change = event.changes.firstOrNull { candidate -> candidate.id == down.id } ?: break

									if (change.isConsumed) {
										break
									}

									if (!change.pressed) {
										released = true

										break
									}

									if (!dragging && (change.position - down.position).getDistance() > touchSlop) {
										dragging = true
										dragController.start(
											rowKey,
											subject,
											(origin?.left ?: 0f) + down.position.x,
											(origin?.top ?: 0f) + down.position.y,
										)
									}

									if (dragging) {
										dragController.drag(
											(origin?.left ?: 0f) + change.position.x,
											(origin?.top ?: 0f) + change.position.y,
										)
										change.consume()
									}
								}
							} finally {
								when {
									dragging && released -> latestDrop()

									dragging -> dragController.end()

									released -> latestSelect()

									// A lost pointer id or a consumed press ends the gesture with no action.
									else -> Unit
								}
							}
						}
					}
					.semantics { contentDescription = gripLabel },
			contentAlignment = Alignment.Center,
		) {
			Canvas(modifier = Modifier.size(14.dp)) {
				drawIcon(LocalUmamoIcons.gripVertical, colors.textMuted)
			}
		}
	}
}

/**
 * Draws the Before / After insertion line over a drop-target row.  Drawn over content so the opaque
 * ParameterIsland fill does not hide it.
 *
 * @param RowDropBand band        The row's current drop band, or null.
 * @param Color       accentColor The insertion-line color.
 * @return Modifier The modifier drawing the line over the row.
 */
internal fun Modifier.parameterDropLine(band: RowDropBand?, accentColor: Color): Modifier =
	this.drawWithContent {
		drawContent()

		if (band == RowDropBand.Before || band == RowDropBand.After) {
			val strokeWidth = 2.5.dp.toPx()
			val lineY =
				if (band == RowDropBand.Before) {
					strokeWidth / 2f
				} else {
					size.height - strokeWidth / 2f
				}
			drawLine(accentColor, Offset(0f, lineY), Offset(size.width, lineY), strokeWidth)
		}
	}

/**
 * Applies a parameter-row drag drop by resolving the target row and band, then dispatching the tree move.
 * Ends the controller first (after capturing its state), so a no-op / illegal drop simply clears the
 * drag.  An Into drop expands the destination group.
 *
 * @param RowDragController<ParameterMoveSubject> dragController The drag state (read then cleared).
 * @param List                                    rows           The current render rows.
 * @param PuppetModel                             puppet         The open model (its tree resolves the drop anchor).
 * @param EditorSession?                          session        The session the move dispatches through.
 * @param Function                                onExpandGroup  Expands a group id (for an Into drop).
 */
internal fun performParameterDrop(
	dragController: RowDragController<ParameterMoveSubject>,
	rows: List<ParameterRow>,
	puppet: PuppetModel,
	session: EditorSession?,
	onExpandGroup: (ParameterGroupId) -> Unit,
) {
	val targetKey = dragController.dropTargetKey
	val subject = dragController.draggedPayload
	val fraction = dragController.dropTargetFraction ?: 0.5f
	dragController.end()

	if (targetKey == null || subject == null || session == null) {
		return
	}

	val drop = resolveParameterDrop(puppet, rows, subject, targetKey, fraction) ?: return
	session.moveParameterRow(subject, drop.newParentGroupId, drop.before)

	if (drop.expandsGroupId != null) {
		onExpandGroup(drop.expandsGroupId)
	}
}