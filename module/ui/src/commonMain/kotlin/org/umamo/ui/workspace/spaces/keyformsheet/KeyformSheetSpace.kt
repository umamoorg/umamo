package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.MutableStateFlow
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ParameterSelection
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.editsKeys
import org.umamo.edit.keyform.TrackKeyDragAnchor
import org.umamo.edit.shownHeldTracks
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.kit.SCROLLBAR_THICKNESS
import org.umamo.ui.kit.VerticalScrollbarOverlay
import org.umamo.ui.kit.holdsHoverIcon
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.theme.LocalRestingPointerIcon
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.umamoPointerIcon
import org.umamo.ui.tracks.TRACK_MARK_RADIUS
import org.umamo.ui.tracks.TrackAxis
import org.umamo.ui.tracks.TrackRuler
import org.umamo.ui.tracks.TrackSheetBackdrop
import org.umamo.ui.tracks.TrackSheetMarqueeOverlay
import org.umamo.ui.tracks.TrackSheetSeparatorOverlay
import org.umamo.ui.tracks.TrackWindow
import org.umamo.ui.tracks.TrackWindowScrollbar
import org.umamo.ui.tracks.trackWindowGestures
import org.umamo.ui.workspace.AreaScope

/*
 * The keyform sheet space.  This file is the body's entry point; the rest of the package, by role:
 *
 *   KeyformSheetHeaderControls.kt   the area header's controls: the search field and the track-kind filter
 *   KeyformSheetViewState.kt        the view state the header and the body share
 *   KeyformSheetSection.kt          one parameter's section: its header, its ruler and tracks, and the empty notice
 *   KeyformSheetMenus.kt            the entries of the lane and row label context menus
 *   KeyformSheetReveal.kt           the scroll that shows given keys, opening what they are folded into
 *   KeyformSheetLabels.kt           the localized chrome
 *
 * and, free of Compose so commonTest pins them directly:
 *
 *   KeyformSheetRows.kt             the projection of a rig into sheet rows, the one place the sheet reads the model
 *   KeyformSheetSelection.kt        what a click does to the key selection, how its refs resolve, and the group drag
 *   KeyformSheetMarquee.kt          which keys a box-select band encloses
 *
 * The track widgets it draws with are org.umamo.ui.tracks, which knows nothing of parameters or keyforms;
 * everything that does know lives here.  What a key edit does to the key selection lives in :edit
 * (KeyformKeySelection.kt).
 */

/** The range the ruler shows while no parameter is targeted. */
private val UNTARGETED_AXIS = TrackAxis(-1f, 1f)

/** The fewest ticks that rule [UNTARGETED_AXIS] at -1, 0, and 1. */
private const val UNTARGETED_TICK_COUNT = 2

/**
 * Displays one section per targeted parameter, stacked in a shared scroll view.
 *
 * @param AreaScope scope Hosting area scope.
 */
@Composable
internal fun KeyformSheetSpace(scope: AreaScope) {
	val colors = LocalUmamoColors.current
	val puppet = LocalPuppet.current
	val session = LocalEditorSession.current
	val viewState = scope.spaceState(KEYFORM_SHEET_VIEW_STATE_KEY) { KeyformSheetViewState() }

	val parameterSelection by remember(session) {
		session?.parameterSelection ?: MutableStateFlow(ParameterSelection())
	}.collectAsState()

	// Key selection lives on the session so undo can restore it; open sheets share one selection.
	val selectedKeys by remember(session) {
		session?.keySelection ?: MutableStateFlow(emptySet())
	}.collectAsState()
	// The tracks holding an edit not yet keyed (a typed value, a Pose-mode lattice) as the viewport shows them: their
	// rows ring the pose, where a key on that row stores the edit wherever the pointer is on the lane.
	val heldTracks by remember(session) {
		session?.shownHeldTracks ?: MutableStateFlow(emptySet())
	}.collectAsState(emptySet())
	val sessionPose by remember(session) {
		session?.pose ?: MutableStateFlow(emptyMap())
	}.collectAsState()
	val mode by remember(session) {
		session?.mode ?: MutableStateFlow(EditorMode.Object)
	}.collectAsState()
	val keysEditable = session != null && mode.editsKeys

	// Clear any in-flight group drag preview if Edit mode interrupts the drag before release.
	LaunchedEffect(keysEditable) {
		if (!keysEditable) {
			viewState.dragPreviewFraction = null
		}
	}

	// Recording a selection as its own undo step, versus folding it into the step a following commit is
	// about to record.  See EditorSession.stageKeySelection for which is correct where.
	val setSelectedKeys: (Set<TrackKeyRef>) -> Unit = { keys -> session?.setKeySelection(keys) }
	val stageSelectedKeys: (Set<TrackKeyRef>) -> Unit = { keys -> session?.stageKeySelection(keys) }

	// Channel and track labels are Umamo chrome, so they resolve from resources here and are injected into
	// the Compose-free projection.  Item names are the user's own data and are never translated.
	val sheetLabels = keyformSheetLabels()
	val labels = rememberKeyformTrackLabels(sheetLabels)

	// Show all targeted parameters (in model order) so both axes of a linked pad remain visible.
	val targetedParameters =
		remember(puppet, parameterSelection) {
			puppet?.parameters?.filter { parameter -> parameter.id in parameterSelection.ids }.orEmpty()
		}
	// Held on a persistent node so the resize cursor stays active throughout horizontal drags.
	var panningTracks by remember { mutableStateOf(false) }
	var resizingColumn by remember { mutableStateOf(false) }
	val horizontalDrag = panningTracks || resizingColumn
	// Column layout keeps the window scrollbar clear of the last row's clickable marks.
	val scrollState = rememberScrollState()
	val markRadiusPx = with(LocalDensity.current) { TRACK_MARK_RADIUS.toPx() }
	Column(
		modifier =
			Modifier
				.fillMaxSize()
				.background(colors.panelBackground)
				.tracksHeldPointer(viewState)
				// Only while a drag is live: otherwise the label column's own hover cursors, and the separator band's,
				// keep winning over this.
				.holdsHoverIcon(umamoPointerIcon(LocalUmamoCursors.ewScroll), held = horizontalDrag, resting = LocalRestingPointerIcon.current)
				.trackWindowGestures(
					window = viewState.window,
					onWindowChange = { window -> viewState.window = window },
					labelColumnWidth = viewState.labelColumnWidth,
					onPanningChange = { panning -> panningTracks = panning },
				),
	) {
		// The window indicator is composed AFTER this box, so it needs the weight; the box takes the rest.
		Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
			// The track region stops short of the vertical bar, so a mark at the domain maximum is never
			// underneath it.  The backdrop is inset to match, or the two columns would stop lining up.
			TrackSheetBackdrop(
				labelColumnWidth = viewState.labelColumnWidth,
				modifier = Modifier.padding(end = SCROLLBAR_THICKNESS),
			)

			// The filter is a projection INPUT, not a draw-time skip: a filtered-out track has to be absent
			// from the row tree so an owner left with nothing loses its group row too, and so a summary mark
			// never stands for a key the sheet is not showing.
			val filter =
				remember(viewState.showGeometry, viewState.showChannels, viewState.showBlendShapes, viewState.query) {
					KeyformTrackFilter(viewState.showGeometry, viewState.showChannels, viewState.showBlendShapes, viewState.query)
				}
			val projections =
				remember(puppet, targetedParameters, labels, filter, heldTracks, sessionPose) {
					puppet
						?.let { model ->
							targetedParameters.map { parameter ->
								parameter to keyformSheetRows(model, parameter.id, labels, filter, heldTracks, sessionPose[parameter.id] ?: parameter.default)
							}
						}.orEmpty()
				}

			// Not before a parameter is targeted: with no sections there are no groups, and a seed of none would leave
			// every group folded once there are.  Nor during a search, which lists only the groups it matches.
			if (!viewState.seeded && !viewState.searching && projections.isNotEmpty()) {
				// Seed inside SideEffect so abandoned compositions do not set seeded=true without expanding rows.
				val seedKeys = projections.flatMap { (_, projection) -> projection.groupRowKeys }.toSet()
				SideEffect {
					if (!viewState.seeded) {
						viewState.seeded = true
						viewState.expandedKeys = seedKeys
					}
				}
			}

			// A group that comes to hold an edit opens so its row's ring shows (a group row carries none).  Only a
			// newly held group opens: one the rigger folds while it holds stays folded.  A search is waited out, since a
			// group it stops hiding is not newly held.
			val heldGroupKeys = projections.flatMap { (_, projection) -> projection.heldGroupRowKeys }.toSet()
			var openedHeldGroups by remember(viewState) { mutableStateOf(emptySet<String>()) }
			LaunchedEffect(heldGroupKeys, viewState.searching) {
				if (viewState.searching) {
					return@LaunchedEffect
				}

				val newlyHeld = heldGroupKeys - openedHeldGroups
				openedHeldGroups = heldGroupKeys

				if (newlyHeld.isNotEmpty()) {
					viewState.expandedKeys += newlyHeld
				}
			}

			val openGroupKeys =
				remember(projections, viewState.searching, viewState.expandedKeys) {
					viewState.openGroupsIn(projections.map { (_, projection) -> projection })
				}

			// Dragging one mark of a multi-key selection drags the whole selection, which means resolving refs
			// from EVERY section.  The section that owns the gesture sees only its own projection, so the drag
			// runs here and is handed down as an action.  The projections are read through state as the drag
			// runs: an action holding the list itself would be a new action after every edit, for every section.
			val currentProjections = rememberUpdatedState(projections)
			val dragSelectedKeys: (Float, TrackKeyDragAnchor?, Boolean) -> Unit = { fraction, anchor, commit ->
				viewState.dragKeySelection(session, currentProjections.value, fraction, anchor, commit)
			}
			val sectionTracks = remember { HashMap<ParameterId, BringIntoViewRequester>() }
			val revealKeys = rememberKeyReveal(session, viewState, projections, scrollState, sectionTracks)
			KeyformSheetSurfaceEffect(scope.areaId, session, viewState, projections, dragSelectedKeys, revealKeys)
			// ONE outer scroll over all the sections; each TrackSheet lays its rows out eagerly for exactly this
			// reason (a lazy list nested in a scroll fights it for the gesture).
			Column(
				modifier =
					Modifier
						.fillMaxSize()
						.padding(end = SCROLLBAR_THICKNESS)
						.verticalScroll(scrollState),
			) {
				if (projections.isEmpty()) {
					TrackRuler(
						axis = viewState.window.axisOver(UNTARGETED_AXIS),
						playhead = null,
						labelColumnWidth = viewState.labelColumnWidth,
						minimumTickCount = UNTARGETED_TICK_COUNT,
					)
				}

				for ((parameter, projection) in projections) {
					key(parameter.id) {
						val collapsed = parameter.id in viewState.foldedSections
						// The section header names which parameter the ruler below belongs to, and folds it
						// away.  Shown even for a single section: without it the sheet is a set of numbers with
						// no stated domain.
						SectionHeader(
							name = parameter.name,
							collapsed = collapsed,
							onToggle = { viewState.toggleSection(parameter.id) },
						)

						// Folded, the header stands alone, so a linked pad's other axis is one click away.
						if (!collapsed) {
							KeyformSheetSection(
								parameter = parameter,
								projection = projection,
								labels = sheetLabels,
								selectedKeys = selectedKeys,
								window = viewState.window,
								labelColumnWidth = viewState.labelColumnWidth,
								expandedKeys = openGroupKeys,
								onToggleExpanded = { row -> viewState.toggleGroup(row.key) },
								onSelectedKeysChange = setSelectedKeys,
								onStageSelectedKeys = stageSelectedKeys,
								onDragSelectedKeys = dragSelectedKeys,
								keysEditable = keysEditable,
								// The preview fraction is of the parameter's RANGE; a lane draws in its own domain units, so
								// each section converts with its own span - which is what keeps a linked pad's two axes moving
								// together on screen despite unrelated ranges.
								selectedMarkDragDelta = {
									viewState.dragPreviewFraction?.times(
										maxOf(parameter.max, parameter.min) - minOf(parameter.max, parameter.min),
									)
								},
								onLaneBounds = { row, bounds -> viewState.laneBounds[SheetLane(parameter.id, row.key)] = bounds },
								modifier = Modifier.bringIntoViewRequester(sectionTracks.getOrPut(parameter.id) { BringIntoViewRequester() }),
							)

							if (projection.rows.isEmpty()) {
								EmptySectionNotice(emptySectionMessage(projection), viewState.labelColumnWidth)
							}
						}
					}
				}
			}
			TrackSheetSeparatorOverlay(
				labelColumnWidth = viewState.labelColumnWidth,
				onLabelColumnWidthChange = { width -> viewState.labelColumnWidth = width },
				onDraggingChange = { dragging -> resizingColumn = dragging },
			)
			// Above the separator, so while armed the marquee takes the drag rather than the column resize.
			TrackSheetMarqueeOverlay(
				armed = viewState.boxSelectArmed,
				onSelect = { region, additive ->
					val enclosed =
						keysWithin(
							region,
							projections,
							viewState.laneBounds,
							markRadiusPx,
							viewState.window,
							openGroupKeys,
							viewState.foldedSections,
						)
					setSelectedKeys(if (additive) selectedKeys + enclosed else enclosed)
				},
				onDismiss = { viewState.boxSelectArmed = false },
			)
			VerticalScrollbarOverlay(scrollState)
		}
		// Beneath the scroll region rather than over it: it describes the HORIZONTAL view, and it hides
		// itself entirely when the whole domain is framed.
		TrackWindowScrollbar(
			window = viewState.window,
			onWindowChange = { window -> viewState.window = window },
			labelColumnWidth = viewState.labelColumnWidth,
			modifier = Modifier.padding(end = SCROLLBAR_THICKNESS),
		)
	}
}

/**
 * Registers this sheet area's command surface with [LocalKeyformSheetViews] while composed.
 *
 * @param String                areaId           Hosting area id.
 * @param EditorSession?        session          Editing session, or null.
 * @param KeyformSheetViewState viewState        Area view state.
 * @param List                  projections      Targeted parameters and their projections.
 * @param Function              dragSelectedKeys Previews or commits a selection drag.
 * @param Function              revealKeys       Scrolls the sheet to reveal given keys.
 */
@Composable
private fun KeyformSheetSurfaceEffect(
	areaId: String,
	session: EditorSession?,
	viewState: KeyformSheetViewState,
	projections: List<Pair<Parameter, KeyformSheetProjection>>,
	dragSelectedKeys: (Float, TrackKeyDragAnchor?, Boolean) -> Unit,
	revealKeys: (Set<TrackKeyRef>) -> Unit,
) {
	val keyformSheetViews = LocalKeyformSheetViews.current
	val currentProjections = rememberUpdatedState(projections)
	val currentDragSelectedKeys = rememberUpdatedState(dragSelectedKeys)
	val currentRevealKeys = rememberUpdatedState(revealKeys)
	DisposableEffect(keyformSheetViews, areaId) {
		if (keyformSheetViews == null) {
			onDispose {}
		} else {
			/**
			 * The keys the session's key selection resolves to in the sheet's current rows.
			 *
			 * @return List<Triple<KeyformTrackRef, Parameter, Int>> Each selected key as its track, its parameter, and its key index.
			 */
			fun selectedTracks(): List<Triple<KeyformTrackRef, Parameter, Int>> =
				resolveTrackKeys(session?.keySelection?.value.orEmpty(), currentProjections.value).map { (_, key) -> key }

			val surface =
				KeyformSheetSurface(
					selectedTracks = ::selectedTracks,
					hasSelection = { selectedTracks().isNotEmpty() },
					frameAll = { viewState.window = TrackWindow.Full },
					armBoxSelect = { viewState.boxSelectArmed = true },
					boxSelectArmed = { viewState.boxSelectArmed },
					disarmBoxSelect = { viewState.boxSelectArmed = false },
					// The same path a mark drag commits through, so a nudge and a drag cannot disagree about
					// clamping or about where the selection points afterwards.
					nudgeSelection = { fraction -> currentDragSelectedKeys.value(fraction, null, true) },
					pointerHeld = { viewState.pointerHeld },
					reveal = { keys -> currentRevealKeys.value(keys) },
				)
			keyformSheetViews.register(areaId, surface)
			onDispose { keyformSheetViews.unregister(areaId, surface) }
		}
	}
}

/**
 * Tracks [KeyformSheetViewState.pointerHeld] passively without consuming pointer events.
 * Secondary-only presses are ignored because context menus capture the pointer release.
 *
 * @param KeyformSheetViewState viewState Area view state.
 * @return Modifier Modifier with pointer tracking.
 */
private fun Modifier.tracksHeldPointer(viewState: KeyformSheetViewState): Modifier =
	pointerInput(viewState) {
		awaitPointerEventScope {
			while (true) {
				val event = awaitPointerEvent(PointerEventPass.Initial)
				val rightButtonAlone = event.buttons.isSecondaryPressed && !event.buttons.isPrimaryPressed && !event.buttons.isTertiaryPressed
				viewState.pointerHeld = !rightButtonAlone && event.changes.any { change -> change.pressed }
			}
		}
	}