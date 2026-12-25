package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.render.pick.PickCandidate
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.StubPuppetViewportService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins the whole-object overlay's request routing ([collectObjectGizmoRequests]): a snap runs in the area it names,
 * in Object mode and while bones are posed, where it poses them; and Alt+Q runs in the area it names and only in Pose
 * mode, where it switches onto the lattice or bone under the pointer or asks for the picker over a stack.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObjectGizmoRequestsTest {
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val pointer = Offset(200f, 150f)

	/**
	 * What a case over [session] inspects once the collector runs in the left area.
	 *
	 * @property StubPuppetViewportService                            service               The stub the picks read.
	 * @property MutableList<Pair<Offset, List<ObjectPickCandidate>>> switchOverlapRequests The pickers Alt+Q asked for.
	 */
	private class Collecting(
		val service: StubPuppetViewportService,
		val switchOverlapRequests: MutableList<Pair<Offset, List<ObjectPickCandidate>>>,
	)

	/**
	 * Starts the collector for the left area over [session], with the pointer at the test's point.
	 *
	 * @param EditorSession session The session.
	 * @return Collecting What the case inspects.
	 */
	private fun TestScope.collectInLeftArea(session: EditorSession): Collecting {
		val collecting = Collecting(StubPuppetViewportService(), ArrayList())
		backgroundScope.launch {
			collectObjectGizmoRequests(LEFT_AREA_ID, session, collecting.service, overlays = null, areaPointer = mutableStateOf(pointer)) { anchor, candidates ->
				collecting.switchOverlapRequests.add(anchor to candidates)
			}
		}
		runCurrent()

		return collecting
	}

	/**
	 * The lattice rig with its bone selected, in Pose mode, where bones are posed and no lattice is.
	 *
	 * @return EditorSession The session.
	 */
	private fun bonePosingSession(): EditorSession {
		val session = latticeRigSession(listOf(turn))
		session.setMode(EditorMode.Pose)
		assertTrue(session.meshSelection.value.owners.isEmpty())

		return session
	}

	/** A snap naming this area moves the cursor onto the selected drawable's centroid. */
	@Test
	fun aSnapRunsInItsOwnArea() =
		runTest {
			val session = gizmoObjectSession()
			collectInLeftArea(session)

			session.requestSnap(SnapKind.CursorToSelected, "right")
			runCurrent()
			assertNull(session.cursor2d.value, "another area's request is not this one's")

			session.requestSnap(SnapKind.CursorToSelected, LEFT_AREA_ID)
			runCurrent()
			val cursor = assertNotNull(session.cursor2d.value)
			assertEquals(10f, cursor.worldX)
			assertEquals(-10f, cursor.worldZ)
		}

	/** Outside Object mode the collector leaves a snap to the Edit overlay. */
	@Test
	fun aSnapOutsideObjectModeIsNotThisCollectors() =
		runTest {
			val session = gizmoEditSession()
			assertEquals(EditorMode.Edit, session.mode.value)
			collectInLeftArea(session)

			session.requestSnap(SnapKind.CursorToSelected, LEFT_AREA_ID)
			runCurrent()

			assertNull(session.cursor2d.value)
		}

	/** While bones are posed a snap is this overlay's too, and it poses: the bone's head lands unkeyed, the model as it was. */
	@Test
	fun aSnapWhileBonesArePosedPosesTheBone() =
		runTest {
			val session = bonePosingSession()
			val modelBefore = session.model.value
			collectInLeftArea(session)
			session.setCursor2d(30f, -20f)

			session.requestSnap(SnapKind.SelectionToCursor, "right")
			runCurrent()
			assertTrue(session.pendingDeformerForms.value.isEmpty, "another area's request is not this one's")

			session.requestSnap(SnapKind.SelectionToCursor, LEFT_AREA_ID)
			runCurrent()

			val posed = assertNotNull(session.pendingDeformerForms.value.pivots[LATTICE_RIG_TURN], "the bone holds a pose")
			assertEquals(30f, posed.originX, 1e-3f)
			assertEquals(20f, posed.originY, 1e-3f)
			assertSame(modelBefore, session.model.value, "and no key moved")
		}

	/** Alt+Q over one lattice opens it, in the area the request names. */
	@Test
	fun altQWhileBonesArePosedOpensTheLatticeUnderThePointer() =
		runTest {
			val session = bonePosingSession()
			val collecting = collectInLeftArea(session)
			collecting.service.deformerStackByArea[LEFT_AREA_ID] = listOf(LATTICE_RIG_GUIDE)

			session.requestSwitchObjectUnderCursor("right")
			runCurrent()
			assertTrue(session.meshSelection.value.owners.isEmpty(), "another area's request is not this one's")

			session.requestSwitchObjectUnderCursor(LEFT_AREA_ID)
			runCurrent()
			assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(LATTICE_RIG_GUIDE)), session.meshSelection.value.owners)
			assertEquals(SelectionOps.replace(SelectionTarget.Deformer(LATTICE_RIG_GUIDE)), session.selection.value, "the object selection follows")
		}

	/** Alt+Q over two deformers asks for the picker, best first, and switches nothing yet. */
	@Test
	fun altQOverAStackAsksForThePicker() =
		runTest {
			val session = bonePosingSession()
			val collecting = collectInLeftArea(session)
			collecting.service.deformerStackByArea[LEFT_AREA_ID] = listOf(LATTICE_RIG_GUIDE, LATTICE_RIG_TURN)

			session.requestSwitchObjectUnderCursor(LEFT_AREA_ID)
			runCurrent()

			val (anchor, candidates) = collecting.switchOverlapRequests.single()
			assertEquals(pointer, anchor)
			assertEquals(listOf<SelectionTarget>(SelectionTarget.Deformer(LATTICE_RIG_GUIDE), turn), candidates.map { candidate -> candidate.target })
			assertTrue(session.meshSelection.value.owners.isEmpty())
			assertEquals(SelectionOps.replace(turn), session.selection.value)
		}

	/** Alt+Q over art no warp moves, with no deformer drawn there, switches nothing. */
	@Test
	fun altQOverArtNoWarpMovesSwitchesNothing() =
		runTest {
			val session = bonePosingSession()
			val collecting = collectInLeftArea(session)
			collecting.service.stackByArea[LEFT_AREA_ID] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))

			session.requestSwitchObjectUnderCursor(LEFT_AREA_ID)
			runCurrent()

			assertTrue(session.meshSelection.value.owners.isEmpty(), "the rig's art sits under no deformer, so there is nothing to open")
			assertTrue(collecting.switchOverlapRequests.isEmpty())
		}

	/**
	 * In Object mode there is no owner to switch, so the request is left alone: two meshes under the pointer, which
	 * Edit mode's Alt+Q would list, open no picker.
	 */
	@Test
	fun altQInObjectModeIsNotThisCollectors() =
		runTest {
			val session = gizmoObjectSession()
			val selectionBefore = session.selection.value
			val collecting = collectInLeftArea(session)
			collecting.service.stackByArea[LEFT_AREA_ID] = listOf(PickCandidate(RIG_QUAD, 0f, 0f), PickCandidate(RIG_OTHER, 0f, 0f))

			session.requestSwitchObjectUnderCursor(LEFT_AREA_ID)
			runCurrent()

			assertEquals(selectionBefore, session.selection.value)
			assertTrue(collecting.switchOverlapRequests.isEmpty(), "and no picker opens")
		}

	private companion object {
		const val LEFT_AREA_ID = "left"
	}
}