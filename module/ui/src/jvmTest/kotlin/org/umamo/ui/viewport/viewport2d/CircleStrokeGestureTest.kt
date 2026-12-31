package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.captureArea
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.viewport.gizmo.shiftScrollIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Circle select's stroke over mesh elements: everything the ring passes over is painted, however far one move goes. */
@OptIn(ExperimentalTestApi::class)
class CircleStrokeGestureTest {
	/** Returns quad elements selected by a single horizontal sweep from left to right of the quad. */
	private fun sweptIn(mode: MeshSelectMode, screenY: Float, button: MouseButton = MouseButton.Primary): Set<MeshElement> {
		var swept: Set<MeshElement> = emptySet()
		runComposeUiTest {
			val session: EditorSession = mountGizmoOverlays(gizmoEditSession()).session
			session.setMeshSelectMode(mode)

			if (button == MouseButton.Tertiary) {
				session.selectAllMeshElements()
			}

			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, Offset(60f, screenY), button)
			moveIn(LEFT_AREA, listOf(Offset(340f, screenY)))
			releaseIn(LEFT_AREA, button)
			swept = session.meshSelection.value.elementsOf(RIG_QUAD)
		}

		return swept
	}

	/** Returns quad vertices selected by a two-segment horizontal stroke with a wheel resize at the midpoint. */
	private fun strokeResizedHalfway(screenY: Float, turnTheWheel: ComposeUiTest.() -> Unit): Set<MeshElement> {
		var painted: Set<MeshElement> = emptySet()
		runComposeUiTest {
			val session = mountGizmoOverlays(gizmoEditSession()).session
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, Offset(60f, screenY))
			moveIn(LEFT_AREA, listOf(Offset(200f, screenY)))
			turnTheWheel()
			moveIn(LEFT_AREA, listOf(Offset(340f, screenY)))
			releaseIn(LEFT_AREA)
			painted = session.meshSelection.value.elementsOf(RIG_QUAD)
		}

		return painted
	}

	/** A single move sweeping over vertices, edges, or faces selects them all. */
	@Test
	fun oneMoveSelectsEverythingItPassesOver() {
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(2), MeshElement.Vertex(3)), sweptIn(MeshSelectMode.Vertex, screenY = 190f))
		assertEquals(
			setOf<MeshElement>(MeshElement.Edge(1, 2), MeshElement.Edge(2, 3), MeshElement.Edge(0, 3), MeshElement.Edge(0, 2)),
			sweptIn(MeshSelectMode.Edge, screenY = 190f),
			"every edge but the top one",
		)
		assertEquals(setOf<MeshElement>(MeshElement.Face(0), MeshElement.Face(1)), sweptIn(MeshSelectMode.Face, screenY = 150f))
	}

	/** Elements under the ring at the final pointer position are selected even past the last dab interval. */
	@Test
	fun theRingTakesWhatItStopsOver() =
		runComposeUiTest {
			val session = mountGizmoOverlays(gizmoEditSession()).session
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			pressIn(LEFT_AREA, Offset(100f, 190f))
			moveIn(LEFT_AREA, listOf(Offset(121f, 190f)))
			releaseIn(LEFT_AREA)

			assertEquals(setOf<MeshElement>(MeshElement.Vertex(3)), session.meshSelection.value.elementsOf(RIG_QUAD))
		}

	/** The ring updates immediately when resized by the wheel while the pointer is stationary. */
	@Test
	fun theRingFollowsItsSize() =
		runComposeUiTest {
			mountGizmoOverlays(gizmoEditSession()).session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(Offset(200f, 150f)))
			val before = captureArea(LEFT_AREA)

			scrollIn(LEFT_AREA, -1f)
			assertFalse(before.contentEquals(captureArea(LEFT_AREA)), "larger")

			scrollIn(LEFT_AREA, 1f)
			assertContentEquals(before, captureArea(LEFT_AREA), "and back")
		}

	/** Middle-button sweeping erases all vertices, edges, or faces it crosses. */
	@Test
	fun oneMoveErasesEverythingItPassesOver() {
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)), sweptIn(MeshSelectMode.Vertex, screenY = 190f, MouseButton.Tertiary))
		assertEquals(setOf<MeshElement>(MeshElement.Edge(0, 1)), sweptIn(MeshSelectMode.Edge, screenY = 190f, MouseButton.Tertiary))
		assertEquals(emptySet(), sweptIn(MeshSelectMode.Face, screenY = 150f, MouseButton.Tertiary))
	}

	/** Resizing mid-stroke applies from the resize point onward, with or without Shift. */
	@Test
	fun aNewSizeCountsFromWhereItWasMade() {
		val turns = listOf<Pair<String, ComposeUiTest.(Float) -> Unit>>("plain" to { steps -> scrollIn(LEFT_AREA, steps) }, "with Shift" to { steps -> shiftScrollIn(LEFT_AREA, steps) })

		for ((name, turn) in turns) {
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(2)), strokeResizedHalfway(screenY = 240f) { turn(-2f) }, "$name: 56 px reaches the corner still ahead, not the one behind")
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(3)), strokeResizedHalfway(screenY = 220f) { turn(2f) }, "$name: 24 px does not reach the corner still ahead")
		}
	}

	/** A second button pressed with Shift held erases where it is and keeps the rest of the stroke, all in one undo step. */
	@Test
	fun aSecondButtonGoesOnWithTheStroke() =
		runComposeUiTest {
			val session = mountGizmoOverlays(gizmoEditSession()).session
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()
			val stepsBefore = session.historyView.value.steps.size
			pressIn(LEFT_AREA, Offset(160f, 190f))
			moveIn(LEFT_AREA, listOf(Offset(240f, 190f)))
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(2), MeshElement.Vertex(3)), session.meshPreviewSelection.value?.elementsOf(RIG_QUAD), "fixture: both corners are painted")
			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { pressIn(LEFT_AREA, Offset(240f, 190f), MouseButton.Tertiary) }
			releaseIn(LEFT_AREA, MouseButton.Tertiary)
			releaseIn(LEFT_AREA)

			assertEquals(setOf<MeshElement>(MeshElement.Vertex(3)), session.meshSelection.value.elementsOf(RIG_QUAD))
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		}
}