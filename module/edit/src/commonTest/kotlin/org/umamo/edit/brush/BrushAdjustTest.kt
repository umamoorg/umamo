package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.withParameter
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests that a stroke's operator rows reflect its original parameters and round-trip identically until edited, and what
 * the Size row means for Grab and for the brushes that build up.
 */
class BrushAdjustTest {
	/** Non-round zoom factor used to catch floating-point drift on round-trip. */
	private val zoom = 3.7f

	/** Sample stroke starting at 40 px radius, held still for one dab, and ending at 56 px. */
	private val stroke =
		BrushStroke(
			samples = listOf(BrushSample(1f, 2f, 40f / zoom), BrushSample(5f, 2f, 40f / zoom, isHeld = true), BrushSample(5f, 9f, 56f / zoom)),
			strength = 0.7f,
			falloff = ProportionalFalloff.Sharp,
			connectedOnly = true,
		)

	private val rows = stroke.strokeRows(BrushKind.Grab, 56f, 5f..500f)

	/** Returns [rows] with the parameter at [key] updated by [change]. */
	private inline fun <reified Row : OperatorParameter> edited(key: String, change: (Row) -> Row): List<OperatorParameter> = rows.withParameter(key, change(rows.first { row -> row.key == key } as Row))

	@Test
	fun theRowsHoldWhatTheStrokeWasPaintedWith() {
		assertEquals(listOf(BrushParameterKeys.SIZE, BrushParameterKeys.STRENGTH, BrushParameterKeys.FALLOFF, BrushParameterKeys.CONNECTED_ONLY), rows.map { row -> row.key })
		assertEquals(listOf(56f, 5f, 500f), (rows[0] as OperatorParameter.FloatParameter).let { size -> listOf(size.value, size.min, size.max) })
		assertEquals(0.7f, (rows[1] as OperatorParameter.FloatParameter).value)
		assertEquals(ProportionalFalloff.Sharp.choiceKey, (rows[2] as OperatorParameter.ChoiceParameter).value)
		assertEquals(true, (rows[3] as OperatorParameter.BooleanParameter).value)
	}

	/** Lock Borders is a row of Relax's strokes, and no other brush shows it or loses anything for want of it. */
	@Test
	fun onlyRelaxHasALockBordersRow() {
		for (brush in BrushKind.entries) {
			for (lockBorders in listOf(false, true)) {
				val painted = stroke.copy(lockBorders = lockBorders)
				val shown = painted.strokeRows(brush, 40f, 5f..500f)
				val row = shown.firstOrNull { row -> row.key == BrushParameterKeys.LOCK_BORDERS } as OperatorParameter.BooleanParameter?

				assertEquals(if (brush == BrushKind.Relax) lockBorders else null, row?.value, "$brush")
				assertEquals(painted, painted.adjusted(brush, painted.strokeRows(brush, if (brush == BrushKind.Grab) 56f else 40f, 5f..500f), zoom), "$brush, unedited")

				if (row != null) {
					assertEquals(painted.copy(lockBorders = !lockBorders), painted.adjusted(brush, shown.withParameter(row.key, row.copy(value = !lockBorders)), zoom))
				}
			}
		}
	}

	/** Method is a row of Relax's strokes, and no other brush shows it or loses anything for want of it. */
	@Test
	fun onlyRelaxHasAMethodRow() {
		for (brush in BrushKind.entries) {
			for (method in RelaxMethod.entries) {
				val painted = stroke.copy(relaxMethod = method)
				val shown = painted.strokeRows(brush, if (brush == BrushKind.Grab) 56f else 40f, 5f..500f)
				val row = shown.firstOrNull { row -> row.key == BrushParameterKeys.RELAX_METHOD } as OperatorParameter.ChoiceParameter?

				assertEquals(if (brush == BrushKind.Relax) method.choiceKey else null, row?.value, "$brush")
				assertEquals(painted, painted.adjusted(brush, shown, zoom), "$brush, unedited")

				for (other in if (row == null) emptyList() else RelaxMethod.entries) {
					assertEquals(painted.copy(relaxMethod = other), painted.adjusted(brush, shown.withParameter(row!!.key, row.copy(value = other.choiceKey)), zoom))
				}
			}
		}
	}

	@Test
	fun aMethodIsFoundByItsKeyAlone() {
		assertEquals(listOf("laplacian", "hc", "geometry"), RelaxMethod.entries.map { method -> method.choiceKey })
		assertEquals(RelaxMethod.entries.toList(), RelaxMethod.entries.map { method -> relaxMethodOf(method.choiceKey) })
		assertEquals(null, relaxMethodOf("Laplacian"))
	}

	/** An inverted stroke stays one whichever row is changed, and no row says so. */
	@Test
	fun anInvertedStrokeStaysInverted() {
		val inverted = stroke.copy(isInverted = true)
		val shown = inverted.strokeRows(BrushKind.Pinch, 40f, 5f..500f)
		val strength = shown.first { row -> row.key == BrushParameterKeys.STRENGTH } as OperatorParameter.FloatParameter

		assertEquals(stroke.strokeRows(BrushKind.Pinch, 40f, 5f..500f), shown)
		assertEquals(inverted.copy(strength = 0.2f), inverted.adjusted(BrushKind.Pinch, shown.withParameter(strength.key, strength.copy(value = 0.2f)), zoom))
	}

	/** Round-trip must be bit-exact so vertices on the brush boundary do not flicker when another row is edited. */
	@Test
	fun uneditedRowsGiveTheSameStroke() {
		assertEquals(stroke, stroke.adjusted(BrushKind.Grab, rows, zoom))
	}

	@Test
	fun eachRowChangesItsOwnPartOfTheStroke() {
		assertEquals(
			stroke.copy(samples = stroke.samples.dropLast(1) + BrushSample(5f, 9f, 100f / zoom)),
			stroke.adjusted(BrushKind.Grab, edited<OperatorParameter.FloatParameter>(BrushParameterKeys.SIZE) { row -> row.copy(value = 100f) }, zoom),
		)
		assertEquals(stroke.copy(strength = 0.2f), stroke.adjusted(BrushKind.Grab, edited<OperatorParameter.FloatParameter>(BrushParameterKeys.STRENGTH) { row -> row.copy(value = 0.2f) }, zoom))
		assertEquals(
			stroke.copy(falloff = ProportionalFalloff.Constant),
			stroke.adjusted(BrushKind.Grab, edited<OperatorParameter.ChoiceParameter>(BrushParameterKeys.FALLOFF) { row -> row.copy(value = ProportionalFalloff.Constant.choiceKey) }, zoom),
		)
		assertEquals(stroke.copy(connectedOnly = false), stroke.adjusted(BrushKind.Grab, edited<OperatorParameter.BooleanParameter>(BrushParameterKeys.CONNECTED_ONLY) { row -> row.copy(value = false) }, zoom))
	}

	/** The rows of [stroke] as Push shows them: with the size at the press. */
	private val pushRows = stroke.strokeRows(BrushKind.Push, 40f, 5f..500f)

	/** [stroke] as Push reruns it with the Size row at [size], measured at [pixelsPerUnit]. */
	private fun BrushStroke.pushedAtSize(size: Float, pixelsPerUnit: Float = zoom): BrushStroke {
		val row = pushRows.first { row -> row.key == BrushParameterKeys.SIZE } as OperatorParameter.FloatParameter

		return adjusted(BrushKind.Push, pushRows.withParameter(BrushParameterKeys.SIZE, row.copy(value = size)), pixelsPerUnit)
	}

	/** The sizes in pixels of a stroke's samples. */
	private fun BrushStroke.sizes(pixelsPerUnit: Float = zoom): List<Float> = samples.map { sample -> sample.radius * pixelsPerUnit }

	private fun assertSizes(expected: List<Float>, actual: List<Float>) {
		assertEquals(expected.size, actual.size)

		for ((sampleIndex, size) in expected.withIndex()) {
			assertEquals(size, actual[sampleIndex], 1e-3f, "sample $sampleIndex")
		}
	}

	@Test
	fun uneditedPushRowsGiveTheSameStroke() {
		assertEquals(stroke, stroke.adjusted(BrushKind.Push, pushRows, zoom))
	}

	@Test
	fun aPushSizeScalesEverySampleByTheSameFactor() {
		val doubled = stroke.pushedAtSize(80f)

		assertSizes(listOf(80f, 80f, 112f), doubled.sizes())
		assertEquals(stroke, doubled.copy(samples = doubled.samples.mapIndexed { sampleIndex, sample -> sample.copy(radius = stroke.samples[sampleIndex].radius) }), "nothing else changes")
	}

	@Test
	fun aPushSizeStopsAtTheSmallestAndLargestBrush() {
		assertSizes(listOf(400f, 400f, 500f), stroke.pushedAtSize(400f).sizes())
		// At 5 px the last sample would be 7 px, and the first two are at the end of the range.
		assertSizes(listOf(5f, 5f, 7f), stroke.pushedAtSize(5f).sizes())

		val shrinking = stroke.copy(samples = stroke.samples + BrushSample(9f, 9f, 10f / zoom))
		assertSizes(listOf(10f, 10f, 14f, 5f), shrinking.pushedAtSize(10f).sizes())
	}

	/** After a zoom partway, a sample can be larger than the range measured at the press; it must not jump at the first edit. */
	@Test
	fun aSampleOutsideTheRangeIsNotPulledIntoIt() {
		val zoomedOut = stroke.copy(samples = stroke.samples + BrushSample(9f, 9f, 900f / zoom))

		assertEquals(zoomedOut, zoomedOut.pushedAtSize(40f))
		assertSizes(listOf(44f, 44f, 61.6f, 900f), zoomedOut.pushedAtSize(44f).sizes())
		assertSizes(listOf(20f, 20f, 28f, 450f), zoomedOut.pushedAtSize(20f).sizes())
	}
}