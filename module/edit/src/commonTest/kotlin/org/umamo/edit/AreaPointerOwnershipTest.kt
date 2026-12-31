package org.umamo.edit

import org.umamo.edit.SessionTestModels.meshModel
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.runtime.model.DrawableId
import kotlin.test.Test
import kotlin.test.assertEquals

/** Area where a gesture runs or a tool is armed. */
private const val LEFT_AREA = "area-left"

/** Secondary area with no active gesture or tool. */
private const val RIGHT_AREA = "area-right"

/**
 * Tests for AreaPointerOwnership.kt: verifies middle-drag, wheel, and chrome pointer routing in the active area and
 * confirms other areas stay unaffected.
 */
class AreaPointerOwnershipTest {
	/**
	 * Creates a session editing the fixture mesh with one vertex selected so every tool can be armed.
	 *
	 * @return EditorSession The configured session.
	 */
	private fun editing(): EditorSession {
		val session = EditorSession(meshModel())
		val target = SelectionTarget.Drawable(DrawableId("d"))
		session.setSelection(Selection(setOf(target), target))
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))

		return session
	}

	/**
	 * Asserts the expected [AreaPointerUse] for [areaId].
	 *
	 * @param EditorSession  session  The session under test.
	 * @param String         areaId   The area identifier to query.
	 * @param AreaPointerUse expected The expected pointer routing mode.
	 * @param String         state    Description of the session state for the failure message.
	 */
	private fun assertPointerUse(session: EditorSession, areaId: String, expected: AreaPointerUse, state: String) {
		assertEquals(expected, session.areaPointerUse(areaId), "$state, asked from $areaId")
	}

	@Test
	fun eachUseGivesTheViewAndTheChromeTheirShare() {
		/**
		 * Returns the four routing flags for [use] in order: middle drag, wheel, Shift+Wheel, chrome.
		 *
		 * @param AreaPointerUse use The pointer use mode.
		 * @return List<Boolean> The four flag values.
		 */
		fun answersOf(use: AreaPointerUse): List<Boolean> = listOf(use.middleDragPans, use.wheelZooms, use.shiftWheelZooms, use.chromeTakesPointer)

		assertEquals(listOf(true, true, true, true), answersOf(AreaPointerUse.Free))
		assertEquals(listOf(true, false, true, true), answersOf(AreaPointerUse.BrushArmed), "the wheel is the brush's")
		assertEquals(listOf(false, false, true, true), answersOf(AreaPointerUse.SelectToolArmed), "a middle drag erases with the circle")
		assertEquals(listOf(false, false, false, false), answersOf(AreaPointerUse.GestureRunning))
	}

	@Test
	fun anIdleSessionLeavesThePointerFree() {
		val session = editing()

		assertPointerUse(session, LEFT_AREA, AreaPointerUse.Free, "nothing armed")
	}

	@Test
	fun anArmedBrushTakesTheWheelOfItsOwnArea() {
		val session = editing()
		session.beginBrush(BrushKind.Grab, LEFT_AREA)

		assertPointerUse(session, LEFT_AREA, AreaPointerUse.BrushArmed, "a brush armed")
		assertPointerUse(session, RIGHT_AREA, AreaPointerUse.Free, "a brush armed")

		session.clearBrush()
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.Free, "the brush put down")
	}

	@Test
	fun anArmedSelectToolHoldsItsOwnAreasMiddleDragAndWheel() {
		for (arm in listOf<(EditorSession) -> Unit>({ session -> session.beginBoxSelect(LEFT_AREA) }, { session -> session.beginCircleSelect(LEFT_AREA) })) {
			val session = editing()
			arm(session)
			val tool = session.activeSelectTool.value.toString()

			assertPointerUse(session, LEFT_AREA, AreaPointerUse.SelectToolArmed, tool)
			assertPointerUse(session, RIGHT_AREA, AreaPointerUse.Free, tool)

			session.clearSelectTool()
			assertPointerUse(session, LEFT_AREA, AreaPointerUse.Free, "$tool put down")
		}
	}

	@Test
	fun aRunningTransformHoldsAllOfItsOwnArea() {
		val session = editing()
		session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)

		assertPointerUse(session, LEFT_AREA, AreaPointerUse.GestureRunning, "a grab")
		assertPointerUse(session, RIGHT_AREA, AreaPointerUse.Free, "a grab")

		session.clearMeshOperator()
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.Free, "the grab ended")
	}

	@Test
	fun anArmedZoomRegionHoldsAllOfItsOwnArea() {
		val session = editing()
		session.armZoomRegion(LEFT_AREA)

		assertPointerUse(session, LEFT_AREA, AreaPointerUse.GestureRunning, "Zoom Region armed")
		assertPointerUse(session, RIGHT_AREA, AreaPointerUse.Free, "Zoom Region armed")
	}

	/** A held drag is not scoped to an area, so it captures every area's pointer regardless of the active tool. */
	@Test
	fun aHeldDragHoldsEveryArea() {
		val tools = listOf<Pair<String, (EditorSession) -> Unit>>("no tool" to {}, "a circle" to { session -> session.beginCircleSelect(LEFT_AREA) }, "a brush" to { session -> session.beginBrush(BrushKind.Grab, LEFT_AREA) })

		for ((name, arm) in tools) {
			val session = editing()
			arm(session)
			session.setViewportGestureActive(true)

			assertPointerUse(session, LEFT_AREA, AreaPointerUse.GestureRunning, "$name with a drag held")
			assertPointerUse(session, RIGHT_AREA, AreaPointerUse.GestureRunning, "$name with a drag held")
		}
	}

	/** A tool active over an armed brush overrides the brush's pointer rules until dismissed. */
	@Test
	fun aToolOverAnArmedBrushGoesFirst() {
		val session = editing()
		session.beginBrush(BrushKind.Grab, LEFT_AREA)

		session.beginBoxSelect(LEFT_AREA)
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.SelectToolArmed, "a box over a brush")

		session.armZoomRegion(LEFT_AREA)
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.GestureRunning, "Zoom Region over a brush")

		session.disarmZoomRegion()
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.BrushArmed, "the brush again")
	}

	/** While a tool or transform is active in another area, the armed brush yields the wheel so its area zooms normally. */
	@Test
	fun aToolInAnotherAreaFreesTheBrushsWheel() {
		val session = editing()
		session.beginBrush(BrushKind.Grab, LEFT_AREA)

		session.beginCircleSelect(RIGHT_AREA)
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.Free, "a circle in the other area")

		session.beginMeshOperator(MeshOperatorKind.Grab, RIGHT_AREA)
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.Free, "a grab in the other area")

		session.clearMeshOperator()
		assertPointerUse(session, LEFT_AREA, AreaPointerUse.BrushArmed, "the brush again")
	}
}