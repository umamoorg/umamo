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
	/** What is selected of the quad after a press left of it and one move to its right, both out of the ring's reach. */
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

	/**
	 * The quad's points selected by a stroke of two moves along [screenY], with the wheel turned between them where the
	 * pointer is below the quad's middle.
	 */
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

	/** One move that jumps over points, edges, or faces selects them all, as many short ones would. */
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

	/** What the ring touches where the pointer stops is taken, though the stroke's last even step fell short of it. */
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

	/** The ring is drawn at the new size as the wheel turns, with the pointer resting. */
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

	/** The middle button takes away everything one move passes over in the same way. */
	@Test
	fun oneMoveErasesEverythingItPassesOver() {
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)), sweptIn(MeshSelectMode.Vertex, screenY = 190f, MouseButton.Tertiary))
		assertEquals(setOf<MeshElement>(MeshElement.Edge(0, 1)), sweptIn(MeshSelectMode.Edge, screenY = 190f, MouseButton.Tertiary))
		assertEquals(emptySet(), sweptIn(MeshSelectMode.Face, screenY = 150f, MouseButton.Tertiary))
	}

	/**
	 * A size changed during a stroke counts from where the pointer was, with Shift held or not: the stroke passes 50 px
	 * below the quad's corners, or 30, and only the second half has the new size.
	 */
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