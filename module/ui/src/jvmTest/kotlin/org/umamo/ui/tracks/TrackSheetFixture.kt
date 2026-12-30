package org.umamo.ui.tracks

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.menu.MenuItem

/*
 * Track sheet test fixture: callback harness, fixed-size mount helper, and layout geometry derived from
 * public constants.  Density is 1 under the test runner, so 1 dp equals 1 px.
 */

/** Test tag for the box enclosing the sheet. */
internal const val SHEET_TAG = "sheet"

/** Mounted sheet dimensions. */
internal val SHEET_WIDTH: Dp = 600.dp
internal val SHEET_HEIGHT: Dp = 200.dp

/** Start x of the track region: label column width plus its 1 px divider. */
internal val LANE_LEFT: Float = TRACK_LABEL_COLUMN_DEFAULT_WIDTH.value + 1f

/** Center x of a depth-zero row chevron (4 dp start pad + half of the 16 dp slot). */
internal const val CHEVRON_X: Float = 4f + 8f

/** Records callbacks emitted by a mounted [TrackSheet] and holds its expanded row keys. */
internal class TrackSheetHarness {
	val markClicks = mutableListOf<Triple<TrackRow, TrackKeyMark, Boolean>>()
	val scrubs = mutableListOf<Triple<TrackRow, Float, Boolean>>()
	val scrubEnds = mutableListOf<Pair<TrackRow, Float>>()
	val markDrags = mutableListOf<Triple<TrackRow, TrackKeyMark, Float>>()
	val markDragEnds = mutableListOf<Triple<TrackRow, TrackKeyMark, Float>>()
	val hovers = mutableListOf<Pair<TrackRow, TrackLaneHit?>>()
	val toggles = mutableListOf<TrackRow>()
	val laneBounds = mutableMapOf<String, Rect>()
	val labelMenuRows = mutableListOf<TrackRow>()
	val laneMenuHits = mutableListOf<TrackLaneHit>()
	val snapRequests = mutableListOf<Pair<TrackRow, TrackKeyMark?>>()
	val rulerScrubs = mutableListOf<Float>()
	val rulerScrubEnds = mutableListOf<Float>()

	/** Number of times ruler dragging requested snap targets. */
	var rulerSnapRequestCount = 0

	/** Keys of expanded rows; tests mutate this inside runOnIdle. */
	var expandedKeys: Set<String> by mutableStateOf(setOf(FixtureRows.OWNER))
}

/** Row keys used by [trackSheetFixtureRows]. */
internal object FixtureRows {
	const val OWNER = "owner"
	const val OPACITY = "owner/opacity"
	const val ANGLE = "owner/angle"
}

/**
 * Fixture tree: one group containing Opacity (marks at -30, 0, 30) and Angle (marks at -10 selected, 20).
 *
 * @return List<TrackRow> Fixture rows.
 */
internal fun trackSheetFixtureRows(): List<TrackRow> =
	listOf(
		TrackRow(
			key = FixtureRows.OWNER,
			label = "Owner",
			tone = TrackRowTone.Group,
			children =
				listOf(
					TrackRow(
						key = FixtureRows.OPACITY,
						label = "Opacity",
						detail = "Opacity channel",
						marks = listOf(TrackKeyMark(0, -30f), TrackKeyMark(1, 0f), TrackKeyMark(2, 30f)),
					),
					TrackRow(
						key = FixtureRows.ANGLE,
						label = "Angle",
						marks = listOf(TrackKeyMark(0, -10f, selection = TrackMarkSelection.Selected), TrackKeyMark(1, 20f)),
					),
				),
		),
	)

/**
 * Mounts a [TrackSheet] in a [SHEET_WIDTH] x [SHEET_HEIGHT] box with callbacks recorded to [harness].
 *
 * @param TrackSheetHarness harness        Callback recorder.
 * @param List<TrackRow>    rows           Rows to display.
 * @param TrackAxis         axis           Horizontal axis domain.
 * @param Float?            playhead       Playhead value, or null.
 * @param Function?         labelMenuItems Label context menu builder, or null.
 * @param Function?         laneMenuItems  Lane context menu builder, or null.
 * @param Function?         formatTick     Ruler tick formatter, or null for the default.
 * @param Function?         snapTargets    Ctrl-drag snap target provider, or null.
 * @param List<Float>       rulerTargets   Ctrl-drag snap targets for the ruler.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.mountTrackSheet(
	harness: TrackSheetHarness,
	rows: List<TrackRow> = trackSheetFixtureRows(),
	axis: TrackAxis = TrackAxis(-30f, 30f),
	playhead: Float? = null,
	labelMenuItems: ((TrackRow) -> List<MenuItem>)? = null,
	laneMenuItems: ((TrackLaneHit) -> List<MenuItem>)? = null,
	formatTick: ((Float) -> String)? = null,
	snapTargets: ((TrackRow, TrackKeyMark?) -> List<Float>)? = null,
	rulerTargets: List<Float> = emptyList(),
) {
	setContent {
		Box(modifier = Modifier.size(width = SHEET_WIDTH, height = SHEET_HEIGHT).testTag(SHEET_TAG)) {
			TrackSheet(
				rows = rows,
				axis = axis,
				playhead = playhead,
				modifier = Modifier.fillMaxSize(),
				expandedKeys = harness.expandedKeys,
				onToggleExpanded = { row -> harness.toggles += row },
				formatTick = formatTick ?: ::defaultTickLabel,
				onMarkClick = { row, mark, additive -> harness.markClicks += Triple(row, mark, additive) },
				onTrackScrub = { row, value, additive -> harness.scrubs += Triple(row, value, additive) },
				onTrackScrubEnd = { row, value -> harness.scrubEnds += row to value },
				onRulerScrub = { value -> harness.rulerScrubs += value },
				onRulerScrubEnd = { value -> harness.rulerScrubEnds += value },
				rulerSnapTargets = {
					harness.rulerSnapRequestCount++
					rulerTargets
				},
				onMarkDrag = { row, mark, value -> harness.markDrags += Triple(row, mark, value) },
				onMarkDragEnd = { row, mark, value -> harness.markDragEnds += Triple(row, mark, value) },
				laneMenuItems =
					laneMenuItems?.let { build ->
						{ hit ->
							harness.laneMenuHits += hit
							build(hit)
						}
					},
				labelMenuItems =
					labelMenuItems?.let { build ->
						{ row ->
							harness.labelMenuRows += row
							build(row)
						}
					},
				onLaneHover = { row, hit -> harness.hovers += row to hit },
				onLaneBounds = { row, bounds -> harness.laneBounds[row.key] = bounds },
				snapTargets =
					snapTargets?.let { targetsFor ->
						{ row, mark ->
							harness.snapRequests += row to mark
							targetsFor(row, mark)
						}
					},
			)
		}
	}
}

/**
 * Returns the center y of the ruler strip.
 *
 * @return Float Y coordinate in sheet pixels.
 */
internal fun rulerCenterY(): Float = TRACK_RULER_HEIGHT.value / 2f

/**
 * Returns the top y of the display row at [index].
 *
 * @param Int index Zero-based visible row index.
 * @return Float Y coordinate in sheet pixels.
 */
internal fun rowTop(index: Int): Float = TRACK_RULER_HEIGHT.value + index * (TRACK_ROW_HEIGHT.value + TRACK_ROW_GAP.value)

/**
 * Returns the center y of the display row at [index].
 *
 * @param Int index Zero-based visible row index.
 * @return Float Y coordinate in sheet pixels.
 */
internal fun rowCenterY(index: Int): Float = rowTop(index) + TRACK_ROW_HEIGHT.value / 2f

/**
 * Returns the lane width for a sheet of [sheetWidth].
 *
 * @param Float sheetWidth Sheet width in pixels.
 * @return Float Lane width in pixels.
 */
internal fun laneWidth(sheetWidth: Float = SHEET_WIDTH.value): Float = sheetWidth - LANE_LEFT

/**
 * Returns the x coordinate where a lane renders [value].
 *
 * @param TrackAxis axis  Horizontal axis domain.
 * @param Float     value Domain value.
 * @return Float X coordinate in sheet pixels.
 */
internal fun laneXOf(axis: TrackAxis, value: Float): Float =
	LANE_LEFT + laneMarkOffsetX(axis, value, laneWidth(), TRACK_MARK_RADIUS.value)