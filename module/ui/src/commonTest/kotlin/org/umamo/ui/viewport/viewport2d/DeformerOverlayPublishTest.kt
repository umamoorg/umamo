package org.umamo.ui.viewport.viewport2d

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.relation.RelationSlot
import org.umamo.edit.structure.rename
import org.umamo.edit.structure.toggleVisibility
import org.umamo.edit.structure.withDeformerVisibility
import org.umamo.render.puppet.DeformerOverlay
import org.umamo.render.puppet.DeformerRole
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.visibleDeformerIds
import org.umamo.ui.viewport.StubPuppetViewportService
import org.umamo.ui.workspace.PickKind
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.RelationPickRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Pins which deformers the 2D viewport is told to draw, a warp as its lattice and a rotation as a bone, and in which
 * role: every shown one in Object and Pose mode, the active one active and the other selected ones selected, none
 * in Edit mode, nothing for a hidden deformer or one in a hidden part, a posed warp left to the session's cage, and
 * none an armed deformer pick would refuse unless it is selected; and a publish only when that answer changes, so an
 * edit that leaves the roles as they were publishes nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeformerOverlayPublishTest {
	private val sizes = MeshOverlaySizes(2.5f, 1f, 0f)

	@Test
	fun everyShownDeformerTakesItsRoleInObjectAndPoseMode() {
		val model = latticeRigModel()
		val selection = Selection(setOf(SelectionTarget.Deformer(LATTICE_RIG_HEAD), SelectionTarget.Deformer(LATTICE_RIG_BODY)), SelectionTarget.Deformer(LATTICE_RIG_BODY))

		for (mode in listOf(EditorMode.Object, EditorMode.Pose)) {
			val overlay = assertNotNull(deformerOverlayOf(mode, selection, model, model.visibleDeformerIds(), sizes))

			assertEquals(
				mapOf(LATTICE_RIG_TURN to DeformerRole.Idle, LATTICE_RIG_BODY to DeformerRole.Active, LATTICE_RIG_HEAD to DeformerRole.Selected, LATTICE_RIG_GUIDE to DeformerRole.Idle),
				overlay.roles,
				"$mode: every warp and the bone",
			)
			assertEquals(listOf(LATTICE_RIG_TURN, LATTICE_RIG_BODY, LATTICE_RIG_HEAD, LATTICE_RIG_GUIDE), overlay.roles.keys.toList(), "in the model's order")
			assertEquals(sizes, overlay.sizes)
		}
	}

	@Test
	fun aBoneTakesItsRoleFromTheSelectionAsAWarpDoes() {
		val model = latticeRigModel()
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val head = SelectionTarget.Deformer(LATTICE_RIG_HEAD)

		val active = assertNotNull(deformerOverlayOf(EditorMode.Object, Selection(setOf(head, turn), turn), model, model.visibleDeformerIds(), sizes))
		assertEquals(DeformerRole.Active, active.roles[LATTICE_RIG_TURN])

		val selected = assertNotNull(deformerOverlayOf(EditorMode.Pose, Selection(setOf(turn, head), head), model, model.visibleDeformerIds(), sizes))
		assertEquals(DeformerRole.Selected, selected.roles[LATTICE_RIG_TURN])
	}

	@Test
	fun aPosedWarpIsLeftToTheCageAndABoneNeverIs() {
		val model = latticeRigModel()
		val posed = setOf(LATTICE_RIG_BODY, LATTICE_RIG_TURN)

		val inPose = assertNotNull(deformerOverlayOf(EditorMode.Pose, Selection(), model, model.visibleDeformerIds(), sizes, posedIds = posed, pendingIds = posed))
		assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_HEAD, LATTICE_RIG_GUIDE), inPose.roles.keys, "the cage draws the posed warp's points; a bone has no cage")
		assertEquals(setOf(LATTICE_RIG_TURN), inPose.pendingIds, "a pending mark stays with what is listed")

		val inObject = assertNotNull(deformerOverlayOf(EditorMode.Object, Selection(), model, model.visibleDeformerIds(), sizes, posedIds = posed))
		assertEquals(4, inObject.roles.size, "Object mode has no cage, so nothing is left to one")
	}

	@Test
	fun editModeDrawsNoDeformer() {
		val model = latticeRigModel()
		val selection = Selection(setOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)), SelectionTarget.Deformer(LATTICE_RIG_BODY))

		assertNull(deformerOverlayOf(EditorMode.Edit, selection, model, model.visibleDeformerIds(), sizes))
	}

	@Test
	fun aWarpInAHiddenPartIsLeftOut() {
		val model = latticeRigModel()
		val shownDeformers = model.visibleDeformerIds() - LATTICE_RIG_GUIDE

		val overlay = assertNotNull(deformerOverlayOf(EditorMode.Object, Selection(), model, shownDeformers, sizes))

		assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_BODY, LATTICE_RIG_HEAD), overlay.roles.keys)
		assertNull(deformerOverlayOf(EditorMode.Object, Selection(), model, emptySet(), sizes), "no shown deformer, no overlay")
	}

	@Test
	fun aHiddenWarpIsLeftOutEvenActiveWhileTheWarpsNestedInItStay() {
		val model = latticeRigModel().withDeformerVisibility(LATTICE_RIG_BODY, false)
		val selection = Selection(setOf(SelectionTarget.Deformer(LATTICE_RIG_BODY), SelectionTarget.Deformer(LATTICE_RIG_HEAD)), SelectionTarget.Deformer(LATTICE_RIG_BODY))

		val overlay = assertNotNull(deformerOverlayOf(EditorMode.Object, selection, model, model.visibleDeformerIds(), sizes))

		assertEquals(mapOf(LATTICE_RIG_TURN to DeformerRole.Idle, LATTICE_RIG_HEAD to DeformerRole.Selected, LATTICE_RIG_GUIDE to DeformerRole.Idle), overlay.roles, "body's own eye hides body alone")
	}

	@Test
	fun aHiddenBoneIsLeftOut() {
		val model = latticeRigModel().withDeformerVisibility(LATTICE_RIG_TURN, false)
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)

		val overlay = assertNotNull(deformerOverlayOf(EditorMode.Object, Selection(setOf(turn), turn), model, model.visibleDeformerIds(), sizes))

		assertEquals(setOf(LATTICE_RIG_BODY, LATTICE_RIG_HEAD, LATTICE_RIG_GUIDE), overlay.roles.keys, "its eye hides it even while it is the active item")
	}

	@Test
	fun aPublishFollowsTheRolesAndNothingElse() =
		runTest {
			val session = latticeRigSession()
			val service = publishing(session)
			assertEquals(1, service.pushedDeformerOverlays.size, "the first value publishes")
			assertEquals(setOf(DeformerRole.Idle), assertNotNull(service.pushedDeformerOverlays.last()).roles.values.toSet(), "nothing selected: every deformer idle")

			session.setSelection(Selection(setOf(SelectionTarget.Deformer(LATTICE_RIG_HEAD)), SelectionTarget.Deformer(LATTICE_RIG_HEAD)))
			runCurrent()
			assertEquals(2, service.pushedDeformerOverlays.size, "a selection change publishes")
			assertEquals(DeformerRole.Active, assertNotNull(service.pushedDeformerOverlays.last()).roles[LATTICE_RIG_HEAD])

			session.rename(SelectionTarget.Drawable(LATTICE_RIG_ART), "renamed art")
			runCurrent()
			assertEquals(2, service.pushedDeformerOverlays.size, "an edit that leaves every role as it was publishes nothing")

			session.toggleVisibility(SelectionTarget.Part(LATTICE_RIG_GUIDE_PART))
			runCurrent()
			assertEquals(3, service.pushedDeformerOverlays.size, "hiding a warp's part publishes")
			assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_BODY, LATTICE_RIG_HEAD), assertNotNull(service.pushedDeformerOverlays.last()).roles.keys)

			session.toggleVisibility(SelectionTarget.Deformer(LATTICE_RIG_HEAD))
			runCurrent()
			assertEquals(4, service.pushedDeformerOverlays.size, "hiding a warp's own eye publishes")
			assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_BODY), assertNotNull(service.pushedDeformerOverlays.last()).roles.keys)

			session.setSelection(Selection(setOf(SelectionTarget.Deformer(LATTICE_RIG_TURN)), SelectionTarget.Deformer(LATTICE_RIG_TURN)))
			runCurrent()
			assertEquals(5, service.pushedDeformerOverlays.size, "selecting a bone publishes")
			assertEquals(DeformerRole.Active, assertNotNull(service.pushedDeformerOverlays.last()).roles[LATTICE_RIG_TURN])

			session.setMode(EditorMode.Pose)
			runCurrent()
			assertEquals(5, service.pushedDeformerOverlays.size, "entering Pose mode on the bone leaves every role as it was")

			session.setMode(EditorMode.Object)
			session.setSelection(Selection(setOf(SelectionTarget.Drawable(LATTICE_RIG_ART)), SelectionTarget.Drawable(LATTICE_RIG_ART)))
			session.setMode(EditorMode.Edit)
			runCurrent()
			assertNull(service.pushedDeformerOverlays.last(), "entering Edit mode takes every deformer down")
		}

	@Test
	fun aSizeChangeRepublishes() =
		runTest {
			val session = latticeRigSession()
			val sizeFlow = MutableStateFlow(sizes)
			val service = StubPuppetViewportService()
			backgroundScope.launch { publishDeformerOverlay(service, session, sizeFlow, MutableStateFlow(null)) }
			runCurrent()

			sizeFlow.value = sizes.copy(vertexDotRadiusPx = 5f)
			runCurrent()

			assertEquals(listOf(2.5f, 5f), service.pushedDeformerOverlays.map { overlay: DeformerOverlay? -> assertNotNull(overlay).sizes.vertexDotRadiusPx })
		}

	@Test
	fun anArmedDeformerPickListsOnlyTheIdleDeformersItWouldBind() {
		val session = latticeRigSession()
		val body = SelectionTarget.Deformer(LATTICE_RIG_BODY)
		val selection = Selection(setOf(body), body)
		val picker = RelationPickController()
		picker.armFor(RelationSlot.ParentDeformer(body), session) { null }

		val overlay = assertNotNull(deformerOverlayOf(EditorMode.Object, selection, session.model.value, session.model.value.visibleDeformerIds(), sizes, pick = picker.request))

		assertEquals(
			mapOf(LATTICE_RIG_TURN to DeformerRole.Idle, LATTICE_RIG_BODY to DeformerRole.Active, LATTICE_RIG_GUIDE to DeformerRole.Idle),
			overlay.roles,
			"the body's own child is refused and left out; the body itself keeps its role, and the bone is a choice",
		)
	}

	@Test
	fun aPickThatTakesNoDeformerLeavesEveryDeformer() {
		val model = latticeRigModel()
		val drawablePick = RelationPickRequest(setOf(PickKind.Drawable), owner = null, admits = { false }, onPicked = {})

		val overlay = assertNotNull(deformerOverlayOf(EditorMode.Object, Selection(), model, model.visibleDeformerIds(), sizes, pick = drawablePick))

		assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_BODY, LATTICE_RIG_HEAD, LATTICE_RIG_GUIDE), overlay.roles.keys)
	}

	@Test
	fun armingAndEndingAPickRepublishes() =
		runTest {
			val session = latticeRigSession()
			val picks = MutableStateFlow<RelationPickRequest?>(null)
			val service = StubPuppetViewportService()
			backgroundScope.launch { publishDeformerOverlay(service, session, MutableStateFlow(sizes), picks) }
			runCurrent()
			val head = SelectionTarget.Deformer(LATTICE_RIG_HEAD)
			picks.value = RelationPickRequest(setOf(PickKind.Deformer), owner = null, admits = { target -> target != head }, onPicked = {})
			runCurrent()

			assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_BODY, LATTICE_RIG_GUIDE), assertNotNull(service.pushedDeformerOverlays.last()).roles.keys, "the refused lattice goes")

			picks.value = null
			runCurrent()

			assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_BODY, LATTICE_RIG_HEAD, LATTICE_RIG_GUIDE), assertNotNull(service.pushedDeformerOverlays.last()).roles.keys, "it returns as the pick ends")
		}

	@Test
	fun aBonePosedAndNotKeyedIsPublishedAsPending() =
		runTest {
			val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_TURN)))
			val service = publishing(session)
			assertEquals(emptySet(), assertNotNull(service.pushedDeformerOverlays.last()).pendingIds, "nothing is held yet")

			session.commitPendingDeformerForms(
				DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab),
				DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(3f, 4f, 5f, 1f))),
			)
			runCurrent()

			assertEquals(setOf(LATTICE_RIG_TURN), assertNotNull(service.pushedDeformerOverlays.last()).pendingIds, "the bone holding a pose is marked")

			session.clearPoseEdits()
			runCurrent()
			assertEquals(emptySet(), assertNotNull(service.pushedDeformerOverlays.last()).pendingIds, "and unmarked when the pose is cleared")
		}

	/**
	 * A live circle stroke stands in for the selection: the lattices and bones it has painted light as selected, none
	 * of them active, until the stroke ends.
	 */
	@Test
	fun aLiveCircleStrokeLightsTheLatticesAndBonesItPaints() =
		runTest {
			val session = latticeRigSession()
			val service = publishing(session)
			val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
			val head = SelectionTarget.Deformer(LATTICE_RIG_HEAD)

			session.setPreviewSelection(Selection(setOf(turn, head), head))
			runCurrent()

			val painted = assertNotNull(service.pushedDeformerOverlays.last())
			assertEquals(DeformerRole.Selected, painted.roles[LATTICE_RIG_TURN], "a painted bone")
			assertEquals(DeformerRole.Selected, painted.roles[LATTICE_RIG_HEAD], "a painted lattice, selected and not active though the brush touched it last")
			assertEquals(DeformerRole.Idle, painted.roles[LATTICE_RIG_BODY], "what the brush has not reached")

			session.setPreviewSelection(null)
			runCurrent()

			assertEquals(DeformerRole.Idle, assertNotNull(service.pushedDeformerOverlays.last()).roles[LATTICE_RIG_TURN], "the committed selection again once the stroke ends")
		}

	/**
	 * A stub service with the deformer publish running over [session] at the test's sizes, with no pick armed.
	 *
	 * @param EditorSession session The session.
	 * @return StubPuppetViewportService The service it publishes to.
	 */
	private fun TestScope.publishing(session: EditorSession): StubPuppetViewportService {
		val service = StubPuppetViewportService()
		backgroundScope.launch { publishDeformerOverlay(service, session, MutableStateFlow(sizes), MutableStateFlow(null)) }
		runCurrent()

		return service
	}
}