package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.geometry.Rect
import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.tracks.TrackWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies box-select marquee resolution against the visible zoom window and collapsed row state.
 */
class KeyformSheetMarqueeTest {
	private val angleX = ParameterId("ParamAngleX")
	private val parameter = Parameter(angleX, "ParamAngleX", min = -10f, max = 10f, default = 0f)

	/** Plain string labels for Compose-free projection tests. */
	private fun labels(): KeyformTrackLabels =
		KeyformTrackLabels(
			channelName = { channel -> channel.name },
			geometry = "Geometry",
			blendShape = "Blend Shape",
			ownerKindName = { kind -> kind.name },
		)

	/** Glue with one intensity track keyed at -10, 0, and 10 on [keyedOn]. */
	private fun model(keyedOn: ParameterId = angleX): PuppetModel =
		PuppetModel(
			parameters = listOf(parameter),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
			glues =
				listOf(
					Glue(
						DrawableId("a"),
						DrawableId("b"),
						emptyList(),
						ChannelGrids(
							mapOf(
								FormChannel.GLUE_INTENSITY to
									KeyformGrid(
										listOf(KeyformAxis(keyedOn, floatArrayOf(-10f, 0f, 10f))),
										listOf<KeyformCell<ChannelValue>>(
											KeyformCell(intArrayOf(0), ChannelValue.Scalar(0f)),
											KeyformCell(intArrayOf(1), ChannelValue.Scalar(0.5f)),
											KeyformCell(intArrayOf(2), ChannelValue.Scalar(1f)),
										),
									),
							),
						),
					),
				),
		)

	/**
	 * Grid keyed on [angleX] at [keys], with every cell set to 0.
	 *
	 * @param FloatArray keys The key positions.
	 * @return KeyformGrid The grid.
	 */
	private fun scalarGrid(vararg keys: Float): KeyformGrid<ChannelValue> =
		KeyformGrid(
			listOf(KeyformAxis(angleX, keys)),
			keys.indices.map { keyIndex -> KeyformCell<ChannelValue>(intArrayOf(keyIndex), ChannelValue.Scalar(0f)) },
		)

	/** Part keying opacity at -10, 0, and 10 and draw order at 0 and 10. */
	private fun twoTrackModel(): PuppetModel =
		PuppetModel(
			parameters = listOf(parameter),
			parts =
				listOf(
					Part(
						PartId("p"),
						"Part",
						emptyList(),
						channelGrids =
							ChannelGrids(
								mapOf(
									FormChannel.OPACITY to scalarGrid(-10f, 0f, 10f),
									FormChannel.DRAW_ORDER to scalarGrid(0f, 10f),
								),
							),
					),
				),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
		)

	private val trackRowKey = "glue:a:b/GLUE_INTENSITY"
	private val groupRowKey = "glue:a:b"
	private val partRowKey = "part:p"

	/** 100 px-wide lane at the window origin. */
	private val laneRect = Rect(0f, 0f, 100f, 20f)

	/** Zoomed sheets resolve marks against the visible [TrackWindow] rather than the full parameter range. */
	@Test
	fun aZoomedSheetResolvesAgainstTheVisibleWindow() {
		val projection = keyformSheetRows(model(), angleX, labels())
		val bounds = mapOf(SheetLane(angleX, trackRowKey) to laneRect)
		// Right half of -10..10: visible domain is 0..10, so the key at 0 sits at the left edge.
		val zoomed = TrackWindow(start = 0.5f, end = 1f)
		val leftEdge = Rect(0f, 0f, 20f, 20f)

		val enclosed =
			keysWithin(leftEdge, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = zoomed, expandedKeys = setOf(groupRowKey), collapsedParameters = emptySet())
		assertEquals(setOf(TrackKeyRef(angleX, trackRowKey, 1)), enclosed, "the key at 0 is what the left edge shows when zoomed right")

		val unzoomed =
			keysWithin(leftEdge, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = setOf(groupRowKey), collapsedParameters = emptySet())
		assertEquals(setOf(TrackKeyRef(angleX, trackRowKey, 0)), unzoomed, "unzoomed the same band shows the key at -10")
	}

	/** Collapsed group children are excluded from marquee selection even with stale bounds in `laneBounds`. */
	@Test
	fun collapsedRowsAreNotSelectable() {
		val projection = keyformSheetRows(model(), angleX, labels())
		val bounds = mapOf(SheetLane(angleX, trackRowKey) to laneRect)
		val wholeLane = Rect(0f, 0f, 100f, 20f)

		val expanded =
			keysWithin(wholeLane, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = setOf(groupRowKey), collapsedParameters = emptySet())
		assertTrue(expanded.isNotEmpty(), "expanded, the track's keys are in reach")

		val collapsed =
			keysWithin(wholeLane, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = emptySet(), collapsedParameters = emptySet())
		assertTrue(collapsed.isEmpty(), "collapsed, its stale lane bounds must not put hidden keys in the selection")

		val foldedSection =
			keysWithin(wholeLane, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = setOf(groupRowKey), collapsedParameters = setOf(angleX))
		assertTrue(foldedSection.isEmpty(), "a folded section is not on screen at all")
	}

	/** Tracks appearing in multiple parameter sections resolve only within the section enclosing the marquee. */
	@Test
	fun aTrackInTwoSectionsIsSelectedInTheOneTheBoxIsOver() {
		val angleY = ParameterId("AngleY")
		val sections = listOf(parameter to keyformSheetRows(model(), angleX, labels()), parameter.copy(id = angleY) to keyformSheetRows(model(keyedOn = angleY), angleY, labels()))
		val lowerLane = laneRect.translate(0f, 100f)
		val bounds = mapOf(SheetLane(angleX, trackRowKey) to laneRect, SheetLane(angleY, trackRowKey) to lowerLane)

		for ((lane, parameterId) in listOf(laneRect to angleX, lowerLane to angleY)) {
			assertEquals(
				setOf(0, 1, 2).map { keyIndex -> TrackKeyRef(parameterId, trackRowKey, keyIndex) }.toSet(),
				keysWithin(lane, sections, bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = setOf(groupRowKey), collapsedParameters = emptySet()),
			)
		}
	}

	/** Selecting a collapsed group's summary mark includes every underlying key in its stack. */
	@Test
	fun aCollapsedGroupsSummarySelectsItsWholeStack() {
		val projection = keyformSheetRows(twoTrackModel(), angleX, labels())
		val bounds = mapOf(SheetLane(angleX, partRowKey) to laneRect)
		// Center of the lane, where the summary mark at 0 is drawn.
		val middle = Rect(40f, 0f, 60f, 20f)

		val enclosed =
			keysWithin(middle, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = emptySet(), collapsedParameters = emptySet())
		assertEquals(
			setOf(TrackKeyRef(angleX, "$partRowKey/OPACITY", 1), TrackKeyRef(angleX, "$partRowKey/DRAW_ORDER", 0)),
			enclosed,
			"the summary at 0 stands for the opacity and draw order keys there",
		)
		assertEquals(
			projection.keysOfMark(angleX, partRowKey, 1).toSet(),
			enclosed,
			"the box selects what a click on the same summary mark does",
		)

		val wholeLane =
			keysWithin(laneRect, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = emptySet(), collapsedParameters = emptySet())
		assertEquals(5, wholeLane.size, "every summary across the lane, each with its whole stack")
	}

	/** Expanded group rows have no summary marks to select; their keys live on child lanes. */
	@Test
	fun anExpandedGroupRowHasNoSummaryToSelect() {
		val projection = keyformSheetRows(twoTrackModel(), angleX, labels())
		val bounds = mapOf(SheetLane(angleX, partRowKey) to laneRect)

		val enclosed =
			keysWithin(laneRect, listOf(parameter to projection), bounds, markRadiusPx = 4f, window = TrackWindow.Full, expandedKeys = setOf(partRowKey), collapsedParameters = emptySet())
		assertTrue(enclosed.isEmpty(), "the open group row shows no marks of its own")
	}
}