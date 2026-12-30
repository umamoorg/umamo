package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.keyform.TrackKeyDragAnchor
import org.umamo.edit.keyform.moveTrackKeySelectingIt
import org.umamo.runtime.model.Parameter
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.rememberCommandMenu
import org.umamo.ui.action.rememberCommandMenuFor
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.button.DisclosureChevron
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoColors
import org.umamo.ui.theme.UmamoIcons
import org.umamo.ui.tracks.TrackAxis
import org.umamo.ui.tracks.TrackRow
import org.umamo.ui.tracks.TrackRowDecor
import org.umamo.ui.tracks.TrackSheet
import org.umamo.ui.tracks.TrackWindow
import org.umamo.ui.workspace.KeyformHover
import org.umamo.ui.workspace.LocalKeyableHover

/**
 * A parameter section's header showing its name and the chevron that folds the section away.
 *
 * @param String   name      The parameter's display name (user data - never translated).
 * @param Boolean  collapsed Whether the section is folded.
 * @param Function onToggle  Invoked when the header is clicked.
 */
@Composable
internal fun SectionHeader(name: String, collapsed: Boolean, onToggle: () -> Unit) {
	val colors = LocalUmamoColors.current
	Row(
		modifier =
			Modifier
				.fillMaxWidth()
				.background(colors.tabBackground)
				// Non-focusable so disposing this row cannot drop Compose's focus owner and break shortcuts.
				.focusProperties { canFocus = false }
				.clickable(onClick = onToggle)
				.padding(horizontal = 6.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		DisclosureChevron(expanded = !collapsed, tint = colors.textMuted, glyphSize = 14.dp)
		Spacer(modifier = Modifier.width(4.dp))
		Text(text = name, style = LocalUmamoTypography.current.labelMedium, color = colors.textMuted)
	}
}

/**
 * One parameter's ruler and tracks.  Shows the ruler alone when there are no tracks.
 *
 * @param Parameter              parameter             Section parameter.
 * @param KeyformSheetProjection projection            Section tracks and owner bindings.
 * @param KeyformSheetLabels     labels                Pre-resolved sheet labels.
 * @param Set<TrackKeyRef>       selectedKeys          Sheet-wide key selection.
 * @param TrackWindow            window                Shared visible range slice.
 * @param Dp                     labelColumnWidth      Shared label column width.
 * @param Set<String>            expandedKeys          Shared expanded group row keys.
 * @param Function               onToggleExpanded      Toggles a group row's expansion.
 * @param Function               onSelectedKeysChange  Replaces key selection as its own undo step.
 * @param Function               onStageSelectedKeys   Stages key selection without an undo step (see EditorSession.stageKeySelection).
 * @param Function               onDragSelectedKeys    Previews or commits a drag across the whole selection.
 * @param Boolean                keysEditable          Whether the active mode permits key edits.
 * @param Function               selectedMarkDragDelta In-flight group drag delta in this section's domain units.
 * @param Function               onLaneBounds          Reports lane window bounds for marquee hit-testing.
 * @param Modifier               modifier              Layout modifier.
 */
@Composable
internal fun KeyformSheetSection(
	parameter: Parameter,
	projection: KeyformSheetProjection,
	labels: KeyformSheetLabels,
	selectedKeys: Set<TrackKeyRef>,
	window: TrackWindow,
	labelColumnWidth: Dp,
	expandedKeys: Set<String>,
	onToggleExpanded: (TrackRow) -> Unit,
	onSelectedKeysChange: (Set<TrackKeyRef>) -> Unit,
	onStageSelectedKeys: (Set<TrackKeyRef>) -> Unit,
	onDragSelectedKeys: (Float, TrackKeyDragAnchor?, Boolean) -> Unit,
	keysEditable: Boolean,
	selectedMarkDragDelta: () -> Float?,
	onLaneBounds: (TrackRow, Rect) -> Unit,
	modifier: Modifier = Modifier,
) {
	val session = LocalEditorSession.current
	val liveParams = LocalLiveParams.current
	val keyableHover = LocalKeyableHover.current
	val commands = LocalCommands.current
	val colors = LocalUmamoColors.current
	val icons = LocalUmamoIcons
	val keymap = LocalKeymap.current
	val markClipboardMenu = rememberCommandMenuFor(MARK_CLIPBOARD_ROWS)
	val trackClipboardMenu = rememberCommandMenu(TRACK_CLIPBOARD_ROWS)
	// Track live scrub updates via snapshotFlow to avoid invalidating the whole sheet per pointer move.
	// When unposed (or in Edit mode), fall back to the model's current parameter default.
	var posedValue by remember(parameter.id) {
		mutableStateOf(Snapshot.withoutReadObservation { liveParams?.observedValues?.get(parameter.id) })
	}
	LaunchedEffect(liveParams, parameter.id) {
		snapshotFlow { liveParams?.observedValues?.get(parameter.id) }
			.collect { value -> posedValue = value }
	}
	val playhead = posedValue ?: parameter.default
	// Clamp to the parameter's authored range (minOf/maxOf tolerates reversed min > max imports).
	val scrubTo: (Float) -> Unit = { value ->
		liveParams?.preview(parameter.id, value.coerceIn(minOf(parameter.min, parameter.max), maxOf(parameter.min, parameter.max)))
	}
	val rows =
		remember(projection, selectedKeys, parameter.id) {
			projection.rows.map { row -> row.withSelection(parameter.id, selectedKeys) }
		}
	val (domainStart, domainEnd) = parameterDomain(parameter)
	// The section draws the VISIBLE slice of its parameter, which is what makes one normalized window
	// drive two axes with unrelated ranges at the same screen positions.
	val axis = window.axisOver(TrackAxis(domainStart, domainEnd))
	TrackSheet(
		rows = rows,
		axis = axis,
		// The playhead is the live scrub value, so the sheet reads as a view OF the current pose rather
		// than a static list beside it.
		playhead = playhead,
		modifier = modifier.fillMaxWidth(),
		labelColumnWidth = labelColumnWidth,
		expandedKeys = expandedKeys,
		onToggleExpanded = onToggleExpanded,
		decorFor = { row -> trackRowDecorOf(projection.ownerKindByRowKey[row.key], icons, colors) },
		// Plain click selects and scrubs; Shift+click toggles selection without moving the pose.
		onMarkClick = { row, mark, additive ->
			// A summary mark stands for every child key stacked at that value, so clicking it selects all
			// of them - which is what makes Delete and the arrow nudges work on a folded group too.
			val clicked = projection.keysOfMark(parameter.id, row.key, mark.keyIndex).toSet()

			if (additive) {
				// Nothing follows a shift-click, so it records a step of its own.
				onSelectedKeysChange(selectionAfterAdditiveClick(selectedKeys, clicked))
			} else if (session != null && liveParams != null) {
				// Record through the session so clicking an already-current key still creates a history entry.
				liveParams.preview(parameter.id, mark.position)
				session.selectKeysAtPose(clicked, session.pose.value + (parameter.id to mark.position))
			} else {
				onSelectedKeysChange(clicked)
			}
		},
		// Pressing or dragging empty track scrubs the parameter, so the whole track region works like the
		// ruler of a timeline rather than only the marks being live.  The press also drops the key
		// selection, matching every other list in the editor.
		onTrackScrub = { _, value, additive ->
			// A SHIFT press keeps the selection: shift-clicking is how a multi-key selection is built, and a
			// near-miss on a mark should not wipe the work rather than merely failing to add to it.
			if (!additive) {
				// Staged: onTrackScrubEnd commits the scrub, and the clear belongs to that same step.
				// It confirms the clear there too - the commit records nothing when the press lands on the
				// value the playhead already holds, and a selection lost that way has no undo.
				onStageSelectedKeys(emptySet())
			}

			scrubTo(value)
		},
		// One undo step per gesture, at its end - the same contract a slider drag has.
		onTrackScrubEnd = { _, _ ->
			liveParams?.commit(setOf(parameter.id))
			// Confirm the staged selection in case commit() skipped when the pose did not change.
			session?.setKeySelection(session.keySelection.value)
		},
		// The ruler moves the playhead and nothing else, so the selected keys can be looked at from another pose.
		onRulerScrub = scrubTo,
		onRulerScrubEnd = { liveParams?.commit(setOf(parameter.id)) },
		rulerSnapTargets = { scrubSnapTargets(projection.rows, projection.groupRowKeys) },
		// Dragging an unselected mark stages it as the selection so the drag and selection share one undo step.
		onMarkDrag =
			if (keysEditable) {
				{ row, mark, at ->
					val draggedKeys = projection.keysOfMark(parameter.id, row.key, mark.keyIndex)
					val selection = selectionDraggedWith(selectedKeys, draggedKeys)

					if (selection != selectedKeys) {
						onStageSelectedKeys(selection)
					}

					groupDragFraction(parameter, selection, draggedKeys, row.key in projection.groupRowKeys, mark, at)?.let { fraction ->
						onDragSelectedKeys(fraction, null, false)
					}
				}
			} else {
				null
			},
		selectedMarkDragDelta = selectedMarkDragDelta,
		onMarkDragEnd =
			if (keysEditable) {
				{ row, mark, releasedAt ->
					val draggedKeys = projection.keysOfMark(parameter.id, row.key, mark.keyIndex)
					val summary = row.key in projection.groupRowKeys
					val track = projection.tracksByRowKey[row.key]

					if (session != null) {
						val selection = selectionDraggedWith(selectedKeys, draggedKeys)
						val groupFraction = groupDragFraction(parameter, selection, draggedKeys, summary, mark, releasedAt)

						if (groupFraction != null) {
							// Commits the LIVE selection, which is the one the drag's start staged: the lane reports a
							// drag's first move before it can report its release.  The anchor lands the keys under the
							// hand exactly where they were let go, which the fraction alone rounds a few ULPs off.
							onDragSelectedKeys(groupFraction, TrackKeyDragAnchor(parameter.id, mark.position, releasedAt), true)
						} else if (!summary && track != null) {
							// The dragged key ends up selected at the ordinal it lands on.
							session.moveTrackKeySelectingIt(draggedKeys.single(), track, parameter, releasedAt, selection)
						} else {
							// Nothing moves (a parameter with no range), but the selection the drag's start staged
							// still has to be CONFIRMED, or it would reach no history at all.
							session.setKeySelection(session.keySelection.value)
						}
					}
				}
			} else {
				null
			},
		// Publish the hovered track for I / Alt+I shortcuts, carrying this section's parameter id.
		onLaneBounds = { row, bounds -> onLaneBounds(row, bounds) },
		onLaneHover = { row, hit ->
			projection.tracksByRowKey[row.key]?.let { track ->
				if (hit == null) {
					keyableHover?.exit(track)
				} else {
					keyableHover?.enter(KeyformHover(track, hit.value, hit.mark?.keyIndex, parameter.id, row.key))
				}
			}
		},
		// Ctrl latches a scrub onto the keys the section shows, and a key drag onto other rows' keys and the playhead.
		// Asked at the press, with the same selection the drag itself derives, so the targets leave out exactly
		// the keys that travel with the hand.
		snapTargets = { row, mark ->
			if (mark == null) {
				scrubSnapTargets(projection.rows, projection.groupRowKeys)
			} else {
				val draggedKeys = projection.keysOfMark(parameter.id, row.key, mark.keyIndex)
				markDragSnapTargets(
					rows = projection.rows,
					groupRowKeys = projection.groupRowKeys,
					parameterId = parameter.id,
					draggedKeys = draggedKeys,
					moving = selectionDraggedWith(selectedKeys, draggedKeys),
					startPosition = mark.position,
					playhead = playhead,
				)
			}
		},
		labelMenuItems = { row -> labelMenuItemsFor(row, projection, session, labels) },
		laneMenuItems = { hit -> laneMenuItemsFor(hit, parameter, projection, selectedKeys, session, keysEditable, keyableHover, commands, keymap, labels, markClipboardMenu, trackClipboardMenu) },
	)
}

/**
 * Returns the icon decor for a row; only group rows carry an owner icon.
 *
 * @param KeyformOwnerKind? ownerKind Owner kind for a group row, or null.
 * @param UmamoIcons        icons     Icon set.
 * @param UmamoColors       colors    Color palette.
 * @return TrackRowDecor Row decor.
 */
private fun trackRowDecorOf(ownerKind: KeyformOwnerKind?, icons: UmamoIcons, colors: UmamoColors): TrackRowDecor =
	when (ownerKind) {
		KeyformOwnerKind.Drawable -> TrackRowDecor(icons.mesh, colors.outlinerObjectTint)
		KeyformOwnerKind.Part -> TrackRowDecor(icons.part, colors.outlinerObjectTint)
		KeyformOwnerKind.WarpDeformer -> TrackRowDecor(icons.warpDeformer, colors.outlinerDeformTint)
		KeyformOwnerKind.RotationDeformer -> TrackRowDecor(icons.bone, colors.outlinerDeformTint)
		KeyformOwnerKind.Glue -> TrackRowDecor(icons.linked, colors.outlinerDeformTint)
		null -> TrackRowDecor()
	}

/**
 * The muted notice a section shows centered under its ruler when it has no tracks to draw.
 *
 * @param String message          The notice.
 * @param Dp     labelColumnWidth The label column's width, which the notice stays clear of.
 */
@Composable
internal fun EmptySectionNotice(message: String, labelColumnWidth: Dp) {
	Box(modifier = Modifier.fillMaxWidth().padding(start = labelColumnWidth).padding(12.dp), contentAlignment = Alignment.Center) {
		Text(
			text = message,
			style = LocalUmamoTypography.current.bodyMedium,
			color = LocalUmamoColors.current.textMuted,
		)
	}
}

/**
 * Returns the empty-section message, distinguishing rows a search or the filters left out from unkeyed parameters.
 *
 * @param KeyformSheetProjection projection The section's tracks, of which there are none.
 * @return String Localized notice.
 */
@Composable
internal fun emptySectionMessage(projection: KeyformSheetProjection): String =
	stringResource(
		when {
			projection.hiddenBySearch -> Res.string.keyform_sheet_no_matches
			projection.hiddenByFilter -> Res.string.keyform_sheet_all_filtered
			else -> Res.string.keyform_sheet_no_tracks
		},
	)