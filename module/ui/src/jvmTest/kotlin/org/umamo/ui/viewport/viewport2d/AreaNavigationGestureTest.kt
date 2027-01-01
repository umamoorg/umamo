package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.toggleBoxSelect
import org.umamo.edit.transform.toggleCircleSelect
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.captureArea
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.viewport.gizmo.shiftScrollIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import org.umamo.ui.workspace.PickKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Default Circle select radius in pixels. */
private const val STARTING_SIZE = 40f

/** Every input reaches the view. */
private val FREE_VIEW = ViewAnswer(panned = true, zoomed = true, zoomedCoarsely = true)

/** No input reaches the view. */
private val HELD_VIEW = ViewAnswer(panned = false, zoomed = false, zoomedCoarsely = false)

/**
 * Which navigation events reached the viewport service during a probe sequence.
 *
 * @property Boolean panned         Whether the middle drag panned.
 * @property Boolean zoomed         Whether the plain turn zoomed.
 * @property Boolean zoomedCoarsely Whether the turn with Shift zoomed, by the coarse step.
 */
private data class ViewAnswer(val panned: Boolean, val zoomed: Boolean, val zoomedCoarsely: Boolean)

/**
 * Tests viewport pan/zoom routing while overlay tools or gestures are active, plus Box and Circle select lifecycle.
 */
@OptIn(ExperimentalTestApi::class)
class AreaNavigationGestureTest {
	/** The center of the area, over the quad. */
	private val center = Offset(200f, 150f)

	/** A point slightly offset from [center]. */
	private val besideCenter = Offset(210f, 150f)

	/**
	 * A session editing the quad with one vertex selected, which every tool can be armed over.
	 *
	 * @return EditorSession The session.
	 */
	private fun editSession(): EditorSession = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)))

	/**
	 * Scrolls the wheel in the left area without and with Shift at the current pointer position.
	 *
	 * @param GizmoOverlayFixture fixture The mounted overlays.
	 * @return Pair<Boolean, Boolean> Whether the plain turn zoomed, and whether the one with Shift zoomed coarsely.
	 */
	private fun ComposeUiTest.turnTheWheel(fixture: GizmoOverlayFixture): Pair<Boolean, Boolean> {
		val service = fixture.service
		service.zoomRequests.clear()
		service.coarseZoomRequests.clear()
		scrollIn(LEFT_AREA, 1f)
		val zoomed = service.zoomRequests.isNotEmpty()
		assertTrue(service.coarseZoomRequests.isEmpty(), "a plain turn is never the coarse step")
		shiftScrollIn(LEFT_AREA, 1f)

		return zoomed to service.coarseZoomRequests.isNotEmpty()
	}

	/**
	 * Sends the left area a middle drag and both wheel turns.
	 *
	 * @param GizmoOverlayFixture fixture The mounted overlays.
	 * @return ViewAnswer What the view did with them.
	 */
	private fun ComposeUiTest.answerOf(fixture: GizmoOverlayFixture): ViewAnswer {
		fixture.service.panRequests.clear()
		pressIn(LEFT_AREA, center, MouseButton.Tertiary)
		moveIn(LEFT_AREA, listOf(besideCenter))
		releaseIn(LEFT_AREA, MouseButton.Tertiary)
		val panned = fixture.service.panRequests.isNotEmpty()
		val (zoomed, zoomedCoarsely) = turnTheWheel(fixture)

		return ViewAnswer(panned, zoomed, zoomedCoarsely)
	}

	@Test
	fun withNothingArmedTheViewGetsEverything() =
		runComposeUiTest {
			assertEquals(FREE_VIEW, answerOf(mountGizmoOverlays(editSession())))
		}

	@Test
	fun anArmedBrushLeavesPanningAndTheCoarseZoom() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(editSession())
			fixture.session.beginBrush(BrushKind.Grab, LEFT_AREA)

			assertEquals(ViewAnswer(panned = true, zoomed = false, zoomedCoarsely = true), answerOf(fixture))
		}

	/** In both Edit and Object modes, plain wheel resizes the idle circle while Shift+wheel zooms. */
	@Test
	fun anArmedCircleLeavesTheCoarseZoom() {
		for (openSession in listOf(::editSession, { gizmoObjectSession() })) {
			runComposeUiTest {
				val fixture = mountGizmoOverlays(openSession())
				fixture.session.beginCircleSelect(LEFT_AREA)
				waitForIdle()

				assertEquals(ViewAnswer(panned = false, zoomed = false, zoomedCoarsely = true), answerOf(fixture), "in ${fixture.session.mode.value} mode")
				assertEquals(STARTING_SIZE - ViewportSettings.BRUSH_SIZE_STEP, fixture.brushSettings.circleSelectSize, "the plain turn alone resized it")
			}
		}
	}

	@Test
	fun aCircleStrokeTakesTheWheelWhateverKeyIsHeld() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(editSession())
			fixture.session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, center)

			assertEquals(false to false, turnTheWheel(fixture), "the view stays put under a stroke")
			assertEquals(STARTING_SIZE - 2 * ViewportSettings.BRUSH_SIZE_STEP, fixture.brushSettings.circleSelectSize, "both turns resized it")

			releaseIn(LEFT_AREA)
			shiftScrollIn(LEFT_AREA, -1f)
			assertEquals(listOf(LEFT_AREA), fixture.service.coarseZoomRequests, "after the release Shift+Wheel zooms again")
		}

	@Test
	fun anArmedBoxLeavesTheCoarseZoomUntilItIsDragged() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(editSession())
			fixture.session.beginBoxSelect(LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(center))

			assertEquals(false to true, turnTheWheel(fixture), "armed with no drag")

			pressIn(LEFT_AREA, center)
			moveIn(LEFT_AREA, listOf(besideCenter))
			assertEquals(false to false, turnTheWheel(fixture), "with a box dragged")
		}

	@Test
	fun aGrabHoldsTheView() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(editSession())
			moveIn(LEFT_AREA, listOf(center))
			fixture.session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()

			assertEquals(HELD_VIEW, answerOf(fixture))
			assertTrue(fixture.session.activeMeshOperator.value != null, "precondition: the grab ran throughout")
		}

	@Test
	fun anArmedZoomRegionHoldsTheView() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(editSession())
			fixture.session.armZoomRegion(LEFT_AREA)
			waitForIdle()

			assertEquals(HELD_VIEW, answerOf(fixture))
			assertEquals(LEFT_AREA, fixture.session.zoomRegionArmedArea.value, "precondition: it stayed armed throughout")
		}

	@Test
	fun aToolInTheOtherAreaLeavesThisViewFree() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(editSession())
			fixture.session.beginBrush(BrushKind.Grab, LEFT_AREA)
			fixture.session.beginCircleSelect(RIGHT_AREA)
			waitForIdle()

			assertEquals(FREE_VIEW, answerOf(fixture), "even with a brush armed here")
			assertEquals(STARTING_SIZE, fixture.brushSettings.circleSelectSize, "and the other area's circle keeps its size")
		}

	/** An armed eyedropper takes the pointer ahead of an armed tool, so the view moves freely until the pick ends. */
	@Test
	fun anEyedropperOverAnArmedToolFreesTheView() {
		val tools =
			listOf<Pair<String, (EditorSession) -> Unit>>(
				"a brush" to { session -> session.beginBrush(BrushKind.Grab, LEFT_AREA) },
				"Circle Select" to { session -> session.beginCircleSelect(LEFT_AREA) },
				"Box Select" to { session -> session.beginBoxSelect(LEFT_AREA) },
			)

		for ((name, arm) in tools) {
			runComposeUiTest {
				val fixture = mountGizmoOverlays(editSession())
				arm(fixture.session)
				runOnIdle { fixture.relationPick.arm(setOf(PickKind.Deformer)) {} }
				waitForIdle()
				assertEquals(FREE_VIEW, answerOf(fixture), "over $name")

				runOnIdle { fixture.relationPick.cancel() }
				waitForIdle()
				assertEquals(false to true, turnTheWheel(fixture), "$name has the wheel again")
			}
		}
	}

	/** Arming a tool cancels an active pan; disarming before release starts a fresh pan from the current pointer position. */
	@Test
	fun aToolArmedDuringAPanEndsIt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(editSession())
			pressIn(LEFT_AREA, center, MouseButton.Tertiary)
			fixture.session.beginBoxSelect(LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(besideCenter))
			assertTrue(fixture.service.panRequests.isEmpty(), "the held drag no longer moves the view")

			// Once disarmed while the button is still held, panning restarts from the current pointer position.
			fixture.session.clearSelectTool()
			waitForIdle()
			moveIn(LEFT_AREA, listOf(Offset(230f, 150f)))
			assertTrue(fixture.service.panRequests.isEmpty(), "the view does not jump by what was dragged meanwhile")

			moveIn(LEFT_AREA, listOf(center))
			assertEquals(listOf(LEFT_AREA), fixture.service.panRequests.toList(), "and the next move pans")
			releaseIn(LEFT_AREA, MouseButton.Tertiary)
		}

	/** Disarming Circle select mid-stroke commits its painted selection and ignores the subsequent release. */
	@Test
	fun puttingCircleDownDuringAStrokeKeepsItsPaint() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(gizmoEditSession())
			val session = fixture.session
			session.toggleCircleSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, rigScreenOf(20f, -20f))

			session.toggleCircleSelect(LEFT_AREA)
			waitForIdle()
			assertNull(session.activeSelectTool.value)
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(2)), session.meshSelection.value.elementsOf(RIG_QUAD), "the paint is kept")
			val steps = session.historyView.value.steps.size

			releaseIn(LEFT_AREA)
			assertEquals(steps, session.historyView.value.steps.size, "the release records nothing more")
			assertTrue(session.isQuiescent)
		}

	/** Disarming Box select mid-drag cancels the box without modifying selection or history. */
	@Test
	fun puttingBoxDownDuringItsDragAbandonsIt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(gizmoEditSession())
			val session = fixture.session
			val steps = session.historyView.value.steps.size
			session.toggleBoxSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, Offset(20f, 20f))
			moveIn(LEFT_AREA, listOf(Offset(380f, 280f)))

			session.toggleBoxSelect(LEFT_AREA)
			waitForIdle()
			releaseIn(LEFT_AREA)

			assertNull(session.activeSelectTool.value)
			assertTrue(session.meshSelection.value.isEmpty, "nothing was selected")
			assertEquals(steps, session.historyView.value.steps.size, "and nothing recorded")
			assertTrue(session.isQuiescent)
		}

	/** Tool cursor overlays show only while the pointer is inside the area or a drag is held. */
	@Test
	fun theToolsRingGoesWithThePointer() {
		for (openSession in listOf(::editSession, { gizmoObjectSession() })) {
			for (arm in listOf<(EditorSession) -> Unit>({ session -> session.beginCircleSelect(LEFT_AREA) }, { session -> session.beginBoxSelect(LEFT_AREA) })) {
				runComposeUiTest {
					val fixture = mountGizmoOverlays(openSession())
					moveIn(RIGHT_AREA, listOf(center))
					val untouched = captureArea(LEFT_AREA)
					arm(fixture.session)
					waitForIdle()
					val state = "${fixture.session.activeSelectTool.value} in ${fixture.session.mode.value} mode"
					assertContentEquals(untouched, captureArea(LEFT_AREA), "$state: nothing shows before the pointer comes in")

					moveIn(LEFT_AREA, listOf(center))
					assertFalse(untouched.contentEquals(captureArea(LEFT_AREA)), "$state: it shows under the pointer")

					moveIn(RIGHT_AREA, listOf(center))
					assertContentEquals(untouched, captureArea(LEFT_AREA), "$state: it goes as the pointer leaves")

					pressIn(LEFT_AREA, center)
					moveIn(LEFT_AREA, listOf(Offset(RIG_AREA_WIDTH - 40f, 190f), Offset(RIG_AREA_WIDTH + 5f, 195f), Offset(RIG_AREA_WIDTH + 10f, 200f)))
					assertFalse(untouched.contentEquals(captureArea(LEFT_AREA)), "$state: a held drag keeps it from outside")
				}
			}
		}
	}
}