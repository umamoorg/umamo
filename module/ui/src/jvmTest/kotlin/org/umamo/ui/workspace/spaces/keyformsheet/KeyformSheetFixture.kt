package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.umamo.edit.ParameterSelection
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.kit.SCROLLBAR_THICKNESS
import org.umamo.ui.tracks.TRACK_MARK_RADIUS
import org.umamo.ui.tracks.TrackAxis
import org.umamo.ui.tracks.laneMarkOffsetX
import org.umamo.ui.workspace.spaces.parameters.ControlBox
import org.umamo.ui.workspace.spaces.parameters.PANEL_BODY_TAG
import org.umamo.ui.workspace.spaces.parameters.PANEL_HEIGHT_SCROLLING
import org.umamo.ui.workspace.spaces.parameters.PANEL_ROOT_TAG
import org.umamo.ui.workspace.spaces.parameters.PANEL_SHEET_TAG
import org.umamo.ui.workspace.spaces.parameters.PANEL_WIDTH
import org.umamo.ui.workspace.spaces.parameters.PanelIds
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.clickAt
import org.umamo.ui.workspace.spaces.parameters.mountParametersPanel
import org.umamo.ui.workspace.spaces.parameters.panelBoundsOf
import org.umamo.ui.workspace.spaces.parameters.panelFixtureModel
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/*
 * Shared fixture for keyform sheet composition tests: rig data, mount helper, and lane/ruler geometry derived
 * from reported bounds and the sheet's domain-to-pixel mapping.
 *
 * Fixture layout for Body X (-10 to 10):
 *   Head (part)        Opacity keyed at -8, 8
 *   a (drawable)       Geometry keyed at -5, 0, 5; Opacity keyed at 0, 5, 8
 *
 * Linked pad, Angle X over Angle Y (-30 to 30 each):
 *   b (drawable)       Geometry keyed on Angle X at -15, 15; Opacity keyed on Angle Y at -15, 15
 *
 * When folded, row a shows summary marks at -5, 0, 5, and 8.
 */

/** Tolerance for key values placed by pointer gestures. */
internal const val SHEET_KEY_TOLERANCE = 0.5f

/** Entity IDs added by the sheet fixture. */
internal object SheetIds {
	val part = PartId("head")
	val padDrawable = DrawableId("b")
}

/** Row keys used to locate lanes in the sheet fixture. */
internal object SheetRows {
	const val PART = "part:head"
	const val PART_OPACITY = "part:head/OPACITY"
	const val DRAWABLE = "drawable:a"
	const val GEOMETRY = "drawable:a/geometry"
	const val OPACITY = "drawable:a/OPACITY"
	const val PAD_GEOMETRY = "drawable:b/geometry"
	const val PAD_OPACITY = "drawable:b/OPACITY"
}

/**
 * Builds the sheet fixture model with densely keyed drawables and a keyed part.
 *
 * @return PuppetModel Fixture model.
 */
internal fun sheetFixtureModel(): PuppetModel {
	val base = panelFixtureModel()
	val keyedDrawable =
		base.drawables.single().copy(
			geometryGrid = geometryGridOn(PanelIds.bodyX, -5f, 0f, 5f),
			channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityGridOn(PanelIds.bodyX, 0f, 5f, 8f))),
		)
	val padDrawable =
		keyedDrawable.copy(
			id = SheetIds.padDrawable,
			name = "b",
			geometryGrid = geometryGridOn(PanelIds.angleX, -15f, 15f),
			channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityGridOn(PanelIds.angleY, -15f, 15f))),
		)
	val part =
		Part(
			id = SheetIds.part,
			name = "Head",
			children = emptyList(),
			channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityGridOn(PanelIds.bodyX, -8f, 8f))),
		)

	return base.copy(parts = listOf(part), drawables = listOf(keyedDrawable, padDrawable))
}

/**
 * A geometry grid over one parameter, with a flat form at every key.
 *
 * @param ParameterId parameterId The parameter it keys on.
 * @param FloatArray  keys        The key positions, ascending.
 * @return KeyformGrid The grid.
 */
private fun geometryGridOn(parameterId: ParameterId, vararg keys: Float): KeyformGrid<MeshDeltaForm> =
	KeyformGrid(
		listOf(KeyformAxis(parameterId, keys)),
		keys.indices.map { keyIndex -> KeyformCell(intArrayOf(keyIndex), MeshDeltaForm(FloatArray(6))) },
	)

/**
 * An opacity grid over one parameter, fading out along the keys.
 *
 * @param ParameterId parameterId The parameter it keys on.
 * @param FloatArray  keys        The key positions, ascending.
 * @return KeyformGrid The grid.
 */
private fun opacityGridOn(parameterId: ParameterId, vararg keys: Float): KeyformGrid<ChannelValue> =
	KeyformGrid(
		listOf(KeyformAxis(parameterId, keys)),
		keys.indices.map { keyIndex -> KeyformCell<ChannelValue>(intArrayOf(keyIndex), ChannelValue.Scalar(1f - keyIndex * 0.25f)) },
	)

/**
 * Builds a copy of [sheetFixtureModel] where drawable `b`'s opacity is keyed on both pad axes.
 *
 * @return PuppetModel Fixture model.
 */
internal fun sharedTrackModel(): PuppetModel {
	val base = sheetFixtureModel()
	val keys = floatArrayOf(-15f, 15f)
	val bothAxes =
		KeyformGrid(
			listOf(KeyformAxis(PanelIds.angleX, keys), KeyformAxis(PanelIds.angleY, keys)),
			keys.indices.flatMap { indexX -> keys.indices.map { indexY -> KeyformCell<ChannelValue>(intArrayOf(indexX, indexY), ChannelValue.Scalar(1f)) } },
		)

	return base.copy(
		drawables =
			base.drawables.map { drawable ->
				if (drawable.id == SheetIds.padDrawable) drawable.copy(channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to bothAxes))) else drawable
			},
	)
}

/**
 * Mounts the Parameters panel and keyform sheet over [model] with [targets] selected.
 *
 * @param List<ParameterId>   targets Targeted parameters (first is active).
 * @param PuppetModel         model   Fixture model.
 * @param Map<String, String> chords  Command ids by the chord bound to each.
 * @return ParametersPanelHarness Mounted harness.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.mountSheet(
	targets: List<ParameterId>,
	model: PuppetModel = sheetFixtureModel(),
	chords: Map<String, String> = emptyMap(),
): ParametersPanelHarness {
	val harness = ParametersPanelHarness(showKeyformSheet = true, model = model, chords = chords)
	harness.panelSize = DpSize(PANEL_WIDTH, PANEL_HEIGHT_SCROLLING)
	mountParametersPanel(harness)
	runOnIdle { harness.session.setParameterSelection(ParameterSelection(targets.toSet(), targets.firstOrNull())) }
	waitForIdle()

	return harness
}

/** Shared [KeyformSheetViewState] instance read by the sheet body and header. */
internal val ParametersPanelHarness.sheetViewState: KeyformSheetViewState
	get() = sheetScope.spaceState(KEYFORM_SHEET_VIEW_STATE_KEY) { KeyformSheetViewState() }

/**
 * Returns the last reported window bounds for [rowKey], or null if not shown.
 *
 * @param String       rowKey      Row key.
 * @param ParameterId? parameterId Section parameter ID, or null if unambiguous.
 * @return Rect? Lane bounds, or null.
 */
internal fun ParametersPanelHarness.reportedLane(rowKey: String, parameterId: ParameterId? = null): Rect? {
	val sections = parameterId?.let { named -> setOf(named) } ?: session.parameterSelection.value.ids
	val lanes = sections.mapNotNull { section -> sheetViewState.laneBounds[SheetLane(section, rowKey)] }
	check(lanes.size <= 1) { "row $rowKey is in ${lanes.size} sections, so say which" }

	return lanes.singleOrNull()
}

/**
 * Returns the bounds of [rowKey]'s lane in panel-body pixels.
 *
 * @param ParametersPanelHarness harness     Mounted harness.
 * @param String                 rowKey      Row key.
 * @param ParameterId?           parameterId Section parameter ID, or null if unambiguous.
 * @return ControlBox Lane bounds.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.laneBox(harness: ParametersPanelHarness, rowKey: String, parameterId: ParameterId? = null): ControlBox {
	val lane = harness.reportedLane(rowKey, parameterId) ?: error("row $rowKey has no lane on screen")
	val body = onNodeWithTag(PANEL_BODY_TAG).getUnclippedBoundsInRoot()
	val originX = with(density) { body.left.toPx() }
	val originY = with(density) { body.top.toPx() }

	return ControlBox(lane.left - originX, lane.top - originY, lane.right - originX, lane.bottom - originY)
}

/**
 * Returns the center point on [rowKey]'s lane corresponding to [value] in panel-body pixels.
 *
 * @param ParametersPanelHarness harness     Mounted harness.
 * @param String                 rowKey      Row key.
 * @param ParameterId            parameterId Section parameter ID.
 * @param Float                  value       Domain value.
 * @return Offset Lane point.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.lanePoint(harness: ParametersPanelHarness, rowKey: String, parameterId: ParameterId, value: Float): Offset {
	val lane = laneBox(harness, rowKey, parameterId)
	val parameter = harness.session.model.value.parameters.first { candidate -> candidate.id == parameterId }
	val (domainStart, domainEnd) = parameterDomain(parameter)
	val axis = harness.sheetViewState.window.axisOver(TrackAxis(domainStart, domainEnd))
	val markRadiusPx = with(density) { TRACK_MARK_RADIUS.toPx() }

	return Offset(lane.left + laneMarkOffsetX(axis, value, lane.width, markRadiusPx), lane.center.y)
}

/**
 * Returns the point on [parameterId]'s ruler corresponding to [value], locating the row via [tickLabel].
 *
 * @param ParametersPanelHarness harness     Mounted harness.
 * @param ParameterId            parameterId Section parameter ID.
 * @param Float                  value       Domain value.
 * @param String                 tickLabel   Unique tick label on this ruler.
 * @return Offset Ruler point.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.rulerPoint(harness: ParametersPanelHarness, parameterId: ParameterId, value: Float, tickLabel: String): Offset {
	val (domainStart, domainEnd) = parameterDomain(harness.session.model.value.parameters.first { candidate -> candidate.id == parameterId })

	return rulerPoint(harness, TrackAxis(domainStart, domainEnd), value, tickLabel)
}

/**
 * Returns the point on a ruler over [domain] corresponding to [value], locating the row via [tickLabel].
 *
 * @param ParametersPanelHarness harness   Mounted harness.
 * @param TrackAxis              domain    Unzoomed axis domain.
 * @param Float                  value     Domain value.
 * @param String                 tickLabel Unique tick label on this ruler.
 * @return Offset Ruler point.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.rulerPoint(harness: ParametersPanelHarness, domain: TrackAxis, value: Float, tickLabel: String): Offset {
	val sheet = panelBoundsOf(onNodeWithTag(PANEL_SHEET_TAG))
	val rulerLeft = sheet.left + with(density) { (harness.sheetViewState.labelColumnWidth + 1.dp).toPx() }
	val rulerWidth = sheet.right - with(density) { SCROLLBAR_THICKNESS.toPx() } - rulerLeft
	val markRadiusPx = with(density) { TRACK_MARK_RADIUS.toPx() }

	return Offset(rulerLeft + laneMarkOffsetX(harness.sheetViewState.window.axisOver(domain), value, rulerWidth, markRadiusPx), sheetBoundsOfText(tickLabel).center.y)
}

/**
 * Returns the center of [rowKey]'s label cell in panel-body pixels.
 *
 * @param ParametersPanelHarness harness Mounted harness.
 * @param String                 rowKey  Row key.
 * @return Offset Label cell center.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.labelPoint(harness: ParametersPanelHarness, rowKey: String): Offset {
	val lane = laneBox(harness, rowKey)
	val cellRight = lane.left - with(density) { 1.dp.toPx() }
	val cellWidth = with(density) { harness.sheetViewState.labelColumnWidth.toPx() }

	return Offset(cellRight - cellWidth / 2f, lane.center.y)
}

/**
 * Returns the center of a depth-zero group row's chevron in panel-body pixels.
 *
 * @param ParametersPanelHarness harness Mounted harness.
 * @param String                 rowKey  Group row key.
 * @return Offset Chevron center.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.chevronPoint(harness: ParametersPanelHarness, rowKey: String): Offset {
	val lane = laneBox(harness, rowKey)
	val cellLeft = lane.left - with(density) { 1.dp.toPx() + harness.sheetViewState.labelColumnWidth.toPx() }

	return Offset(cellLeft + with(density) { 12.dp.toPx() }, lane.center.y)
}

/**
 * Returns the bounds of the sheet node matching [text] in panel-body pixels.
 *
 * @param String text Node text.
 * @return ControlBox Node bounds.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.sheetBoundsOfText(text: String): ControlBox =
	panelBoundsOf(onNode(hasText(text) and hasAnyAncestor(hasTestTag(PANEL_SHEET_TAG)), useUnmergedTree = true))

/**
 * How many of the sheet's nodes show exactly [text].
 *
 * @param String text The text.
 * @return Int The count.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.sheetCountOfText(text: String): Int =
	onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(PANEL_SHEET_TAG)), useUnmergedTree = true).fetchSemanticsNodes().size

/**
 * Whether any popup is open.
 *
 * @return Boolean True when one is.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.anyPopupOpen(): Boolean = onAllNodes(isPopup()).fetchSemanticsNodes().isNotEmpty()

/**
 * A click at [point] with Shift held, in the panel body's pixels.
 *
 * @param Offset point Where to click.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.shiftClickAt(point: Offset) {
	onNodeWithTag(PANEL_ROOT_TAG).performKeyInput { keyDown(Key.ShiftLeft) }
	clickAt(point)
	onNodeWithTag(PANEL_ROOT_TAG).performKeyInput { keyUp(Key.ShiftLeft) }
	waitForIdle()
}

/**
 * The key positions of a drawable's geometry grid on one parameter.
 *
 * @param ParametersPanelHarness harness     The mounted harness.
 * @param DrawableId             drawableId  The drawable.
 * @param ParameterId            parameterId The parameter.
 * @return List<Float> The positions, ascending.
 */
internal fun geometryKeysOf(harness: ParametersPanelHarness, drawableId: DrawableId, parameterId: ParameterId): List<Float> =
	harness.session.model.value.drawables
		.first { drawable -> drawable.id == drawableId }
		.geometryGrid!!
		.axes
		.first { axis -> axis.parameterId == parameterId }
		.keys
		.toList()

/**
 * The key positions of a drawable's opacity grid on one parameter.
 *
 * @param ParametersPanelHarness harness     The mounted harness.
 * @param DrawableId             drawableId  The drawable.
 * @param ParameterId            parameterId The parameter.
 * @return List<Float> The positions, ascending.
 */
internal fun opacityKeysOf(harness: ParametersPanelHarness, drawableId: DrawableId, parameterId: ParameterId): List<Float> =
	harness.session.model.value.drawables
		.first { drawable -> drawable.id == drawableId }
		.channelGrids
		.gridsByChannel
		.getValue(FormChannel.OPACITY)
		.axes
		.first { axis -> axis.parameterId == parameterId }
		.keys
		.toList()

/**
 * The key positions of the part's opacity grid on Body X.
 *
 * @param ParametersPanelHarness harness The mounted harness.
 * @return List<Float> The positions, ascending.
 */
internal fun partOpacityKeysOf(harness: ParametersPanelHarness): List<Float> =
	harness.session.model.value.parts
		.first { part -> part.id == SheetIds.part }
		.channelGrids
		.gridsByChannel
		.getValue(FormChannel.OPACITY)
		.axes
		.first { axis -> axis.parameterId == PanelIds.bodyX }
		.keys
		.toList()

/**
 * Asserts key positions a gesture produced, each to within what a pixel of pointer travel can resolve.
 *
 * @param List   expected The positions the gesture should have produced.
 * @param List   actual   The positions it produced.
 * @param String message  What the assertion is about.
 */
internal fun assertKeysNear(expected: List<Float>, actual: List<Float>, message: String) {
	assertEquals(expected.size, actual.size, "$message: expected keys $expected, got $actual")
	assertTrue(expected.zip(actual).all { (want, got) -> abs(want - got) <= SHEET_KEY_TOLERANCE }, "$message: expected keys $expected, got $actual")
}