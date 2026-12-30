package org.umamo.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Unit tests for [ViewportCamera]: fit framing, world-to-NDC projection, cursor-pinned zoom,
 * grab pan, actual-size reset, and zoom clamps.
 */
class ViewportCameraTest {
	private val tolerance = 1e-3f

	/** Maps a world point to a screen pixel (top-left origin) through a camera, for round-trip assertions. */
	private fun worldToScreen(camera: ViewportCamera, worldX: Float, worldZ: Float, width: Int, height: Int): Pair<Float, Float> {
		val ndc = camera.worldToNdc(width, height)
		val ndcX = worldX * ndc[0] + ndc[2]
		val ndcY = worldZ * ndc[1] + ndc[3]

		return Pair((ndcX + 1f) / 2f * width, (1f - ndcY) / 2f * height)
	}

	@Test
	fun fitCentersAndScalesContent() {
		val content = ContentBounds(minX = -100f, minY = -50f, width = 200f, height = 100f)
		val camera = ViewportCamera.fit(content, viewportWidth = 400, viewportHeight = 400)
		assertEquals(0f, camera.centerX, tolerance, "center X = content center")
		assertEquals(0f, camera.centerY, tolerance, "center Y = content center")
		// min(400/200, 400/100) = 2, times the 0.9 margin.
		assertEquals(0.9f * 2f, camera.zoom, tolerance, "fit zoom uses the tighter axis and the margin")
	}

	@Test
	fun worldToNdcMapsCenterToOriginAndOneUnitToZoomPixels() {
		val camera = ViewportCamera(centerX = 5f, centerY = -7f, zoom = 3f)
		val width = 200
		val height = 100
		val ndc = camera.worldToNdc(width, height)
		val centerX = camera.centerX * ndc[0] + ndc[2]
		val centerY = camera.centerY * ndc[1] + ndc[3]
		assertEquals(0f, centerX, tolerance, "camera center maps to NDC origin")
		assertEquals(0f, centerY, tolerance, "camera center maps to NDC origin")
		// One world unit right of center lands zoom pixels right of the viewport center.
		val (screenX, screenY) = worldToScreen(camera, camera.centerX + 1f, camera.centerY, width, height)
		assertEquals(width / 2f + camera.zoom, screenX, tolerance, "one world unit = zoom pixels")
		assertEquals(height / 2f, screenY, tolerance, "no vertical shift along a horizontal step")
	}

	@Test
	fun zoomAtCursorPinsTheWorldPointUnderTheCursor() {
		// Start on the grid (150%) so the 25% step lands cleanly at 175%, isolating the pin assertion.
		val camera = ViewportCamera(centerX = 10f, centerY = 20f, zoom = 1.5f)
		val width = 320
		val height = 240
		val cursorX = 250f
		val cursorY = 60f
		// The world point currently under the cursor (the camera's own inverse).
		val worldX = camera.centerX + (cursorX - width / 2f) / camera.zoom
		val worldZ = camera.centerY + (height / 2f - cursorY) / camera.zoom
		val zoomed = camera.zoomAtCursor(zoomIn = true, stepPercent = 25f, stepScales = false, cursorXpx = cursorX, cursorYpx = cursorY, viewportWidth = width, viewportHeight = height)
		assertEquals(1.75f, zoomed.zoom, tolerance, "150% + 25 points = 175%")
		val (screenX, screenY) = worldToScreen(zoomed, worldX, worldZ, width, height)
		assertEquals(cursorX, screenX, tolerance, "the pinned world point stays under the cursor X")
		assertEquals(cursorY, screenY, tolerance, "the pinned world point stays under the cursor Y")
	}

	@Test
	fun zoomSnapsOffGridFitToWholePercents() {
		// A fit ratio is arbitrary (41.3%); +1% steps must snap onto the integer-percent grid and reach 100.
		var camera = ViewportCamera(centerX = 0f, centerY = 0f, zoom = 0.413f)
		camera = camera.zoomCentered(zoomIn = true, stepPercent = 1f, stepScales = false)
		assertEquals(42f, camera.zoom * 100f, 0.5f, "first +1% step snaps onto the integer grid")
		// 58 more +1% steps reach exactly 100%.
		repeat(58) { camera = camera.zoomCentered(zoomIn = true, stepPercent = 1f, stepScales = false) }
		assertEquals(1f, camera.zoom, tolerance, "stepping reaches exactly 100%")
		// A +5% step from 100% snaps onto the 5-grid at 105%.
		val coarse = camera.zoomCentered(zoomIn = true, stepPercent = 5f, stepScales = false)
		assertEquals(1.05f, coarse.zoom, tolerance, "5% steps snap onto the 5-percent grid")
	}

	/**
	 * The zoom percentages of one step after another from [fromPercent] until [untilPercent] is reached or passed.
	 *
	 * @param Float   fromPercent  Where to start.
	 * @param Float   untilPercent Where to stop, above the start to zoom in and below it to zoom out.
	 * @param Float   stepPercent  The step setting.
	 * @param Boolean stepScales   Whether the step grows with the zoom.
	 * @return List<Float> Every percentage landed on, the start left out.
	 */
	private fun percentsStepped(fromPercent: Float, untilPercent: Float, stepPercent: Float = 1f, stepScales: Boolean = true): List<Float> {
		val zoomIn = untilPercent > fromPercent
		var camera = ViewportCamera(0f, 0f, fromPercent / 100f)
		val percents = ArrayList<Float>()

		while (if (zoomIn) camera.zoom * 100f < untilPercent else camera.zoom * 100f > untilPercent) {
			val stepped = camera.zoomCentered(zoomIn, stepPercent, stepScales)
			assertTrue(if (zoomIn) stepped.zoom > camera.zoom else stepped.zoom < camera.zoom, "a step from ${camera.zoom} moves")
			camera = stepped
			percents.add(camera.zoom * 100f)
		}

		return percents
	}

	/** Asserts [actual] is [expected] within float rounding, percentage by percentage. */
	private fun assertPercents(expected: List<Float>, actual: List<Float>, message: String) {
		assertEquals(expected.size, actual.size, "$message: $actual")
		expected.zip(actual).forEach { (wanted, got) -> assertEquals(wanted, got, 0.01f, message) }
	}

	@Test
	fun aScalingStepDoublesWithEachDoublingOfTheZoom() {
		assertPercents(listOf(11f, 12f), percentsStepped(10f, 12f), "1 under 25%")
		assertPercents(listOf(49f, 50f), percentsStepped(48f, 50f), "still 1 under 50%")
		assertPercents(listOf(52f, 54f), percentsStepped(50f, 54f), "2 from 50%")
		assertPercents(listOf(104f, 108f), percentsStepped(100f, 108f), "4 from 100%")
		assertPercents(listOf(208f, 216f), percentsStepped(200f, 216f), "8 from 200%")
		assertPercents(listOf(416f, 432f), percentsStepped(400f, 432f), "16 from 400%")
		assertPercents(listOf(98f, 96f), percentsStepped(100f, 96f), "out of 100% by the step that led up to it")
		assertPercents(listOf(49f, 48f), percentsStepped(50f, 48f), "and out of 50% the same")
		assertPercents(listOf(60f, 70f, 80f, 90f, 100f, 120f, 140f), percentsStepped(50f, 140f, stepPercent = 5f), "the Shift step scales the same")
		assertEquals(50, percentsStepped(25f, 100f).size, "25% to 100%")
		assertEquals(75, percentsStepped(100f, 800f).size, "100% to 800%")
	}

	@Test
	fun aScalingStepLandsOnEveryDoublingFromBothSides() {
		val landings = listOf(25f, 50f, 100f, 200f, 400f, 800f, 1600f, 3200f)

		// 3, 7, and 0.7 divide no band evenly, 41.3 is an arbitrary fit, and 100 is the largest step the setting takes.
		for (stepPercent in listOf(1f, 5f, 3f, 7f, 0.7f, 100f)) {
			val inward = percentsStepped(2f, 6400f, stepPercent)
			val outward = percentsStepped(6400f, 2f, stepPercent)

			for (landing in landings) {
				assertTrue(landing in inward, "in by $stepPercent lands on $landing")
				assertTrue(landing in outward, "out by $stepPercent lands on $landing")
			}
		}

		assertTrue(landings.drop(1).all { landing -> landing in percentsStepped(41.3f, 6400f) }, "from an arbitrary fit")
	}

	@Test
	fun aZoomARoundingErrorShortOfAnEdgeTakesAWholeStep() {
		assertPercents(listOf(104f), percentsStepped(99.9999f, 101f), "in, over 100%")
		assertPercents(listOf(98f), percentsStepped(100.0001f, 99f), "out, under 100%")
	}

	@Test
	fun aStepThatDoesNotScaleIsTheSameAtEveryZoom() {
		assertPercents(listOf(51f, 52f), percentsStepped(50f, 52f, stepScales = false), "at 50%")
		assertPercents(listOf(1601f, 1602f), percentsStepped(1600f, 1602f, stepScales = false), "at 1600%")
		assertPercents(listOf(1595f, 1590f), percentsStepped(1600f, 1590f, stepPercent = 5f, stepScales = false), "and out")
	}

	@Test
	fun panByScreenMovesCenterByDeltaOverZoom() {
		val camera = ViewportCamera(centerX = 0f, centerY = 0f, zoom = 2f)
		val panned = camera.panByScreen(deltaXpx = 10f, deltaYpx = 6f)
		assertEquals(-5f, panned.centerX, tolerance, "center X shifts opposite the drag, scaled by 1/zoom")
		assertEquals(3f, panned.centerY, tolerance, "center Y carries the screen-down vs world-up flip")
	}

	@Test
	fun actualSizeSetsUnitZoomKeepingCenter() {
		val camera = ViewportCamera(centerX = 42f, centerY = -9f, zoom = 7f)
		val actual = camera.withActualSize()
		assertEquals(1f, actual.zoom, tolerance, "actual size is true 1:1")
		assertEquals(camera.centerX, actual.centerX, tolerance, "center is unchanged")
		assertEquals(camera.centerY, actual.centerY, tolerance, "center is unchanged")
	}

	@Test
	fun framingScreenRectCentersAndFillsTheBox() {
		val camera = ViewportCamera(centerX = 10f, centerY = 20f, zoom = 2f)
		val width = 400
		val height = 300
		// A 100x60 box; corners passed reversed to prove the two corners may be given in any order.
		val left = 50f
		val top = 40f
		val right = 150f
		val bottom = 100f
		val framed = camera.framingScreenRect(right, bottom, left, top, viewportWidth = width, viewportHeight = height)
		// min(400/100, 300/60) = min(4, 5) = 4, so the looser (vertical) axis letterboxes.
		assertEquals(camera.zoom * 4f, framed.zoom, tolerance, "the box fills the tighter axis")
		// The world point under the box center (via the old camera inverse) maps to the viewport center
		// under the new camera.
		val worldX = camera.centerX + ((left + right) / 2f - width / 2f) / camera.zoom
		val worldZ = camera.centerY + (height / 2f - (top + bottom) / 2f) / camera.zoom
		val (screenX, screenY) = worldToScreen(framed, worldX, worldZ, width, height)
		assertEquals(width / 2f, screenX, tolerance, "box center X frames to viewport center")
		assertEquals(height / 2f, screenY, tolerance, "box center Y frames to viewport center")
	}

	@Test
	fun framingTinyRectClampsToMaxZoom() {
		val camera = ViewportCamera(centerX = 0f, centerY = 0f, zoom = 1f)
		val framed = camera.framingScreenRect(100f, 100f, 100.5f, 100.5f, viewportWidth = 800, viewportHeight = 800)
		assertEquals(ViewportCamera.MAX_ZOOM, framed.zoom, tolerance, "a sub-pixel box cannot exceed the ceiling")
	}

	@Test
	fun framingDegenerateRectIsGuarded() {
		val camera = ViewportCamera(centerX = 3f, centerY = -4f, zoom = 2f)
		// Zero-area (a click, not a drag): the 1px floor keeps the zoom finite and clamped.
		val framed = camera.framingScreenRect(200f, 150f, 200f, 150f, viewportWidth = 400, viewportHeight = 300)
		assertTrue(framed.zoom in ViewportCamera.MIN_ZOOM..ViewportCamera.MAX_ZOOM, "zoom stays within the clamps")
	}

	@Test
	fun zoomClampsAtTheLimits() {
		for (stepScales in listOf(true, false)) {
			val far = ViewportCamera(0f, 0f, ViewportCamera.MAX_ZOOM).zoomCentered(zoomIn = true, stepPercent = 5f, stepScales = stepScales)
			assertEquals(ViewportCamera.MAX_ZOOM, far.zoom, tolerance, "cannot exceed the ceiling")
			val near = ViewportCamera(0f, 0f, ViewportCamera.MIN_ZOOM).zoomCentered(zoomIn = false, stepPercent = 5f, stepScales = stepScales)
			assertEquals(ViewportCamera.MIN_ZOOM, near.zoom, tolerance, "cannot drop below the floor")
		}

		assertTrue(ViewportCamera.MIN_ZOOM < ViewportCamera.MAX_ZOOM, "floor below ceiling")
	}
}