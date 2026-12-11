package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.structure.toggleSelectable
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.render.pick.PickCandidate
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins how the 2D viewport selects bones.  In Object mode a bone under the pointer wins over the art as a lattice
 * does, a locked one passes the click through, an Alt click lists it with the lattices before the art, a box takes
 * it by its center, and the free pointer lights it.  In Pose mode with a bone active the same gestures take bones
 * alone - a lattice and the art are passed over - and Alt+Q switches to a lattice or another bone, from either
 * gizmo.  The stub answers the deformer pick and the art pick from each area's stacks, whatever the point, and the
 * region from the centers each case places.
 */
@OptIn(ExperimentalTestApi::class)
class BoneSelectionGestureTest {
	private val hipId = DeformerId("hip")
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val hip = SelectionTarget.Deformer(hipId)
	private val head = SelectionTarget.Deformer(LATTICE_RIG_HEAD)
	private val guide = SelectionTarget.Deformer(LATTICE_RIG_GUIDE)
	private val art = SelectionTarget.Drawable(LATTICE_RIG_ART)

	/** Where every click lands; the stubs answer from their stacks wherever it is. */
	private val clickPoint = rigScreenOf(10f, -10f)

	/** A box around world (10, -10) only. */
	private val aroundCenter = Offset(180f, 130f) to Offset(220f, 170f)

	/**
	 * A session over the lattice rig with a second bone beside its own, and the given targets selected, the last
	 * active.
	 *
	 * @param List<SelectionTarget> selected The targets to select.
	 * @return EditorSession The session, in Object mode.
	 */
	private fun boneRigSession(selected: List<SelectionTarget> = emptyList()): EditorSession {
		val rig = latticeRigModel()
		val second = (rig.deformers.first { deformer -> deformer.id == LATTICE_RIG_TURN } as Deformer.Rotation).copy(id = hipId, name = "hip")
		val session = EditorSession(rig.copy(deformers = rig.deformers + second))
		session.setSelection(Selection(selected.toSet(), selected.lastOrNull()))

		return session
	}

	/**
	 * [boneRigSession] in Pose mode with a bone active, so bones are posed and no lattice is.
	 *
	 * @param List<SelectionTarget> selected The targets to select, the last a bone.
	 * @return EditorSession The session.
	 */
	private fun bonePosingSession(selected: List<SelectionTarget> = listOf(turn)): EditorSession {
		val session = boneRigSession(selected)
		session.togglePoseMode()
		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(session.meshSelection.value.owners.isEmpty(), "a bone active poses bones, with no lattice in the session")

		return session
	}

	@Test
	fun aBoneUnderThePointerWinsOverTheArt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession())
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_TURN)
			fixture.service.stackByArea[LEFT_AREA] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))

			clickIn(LEFT_AREA, clickPoint)

			assertEquals(Selection(setOf(turn), turn), fixture.session.selection.value)
		}

	@Test
	fun aLockedBonePassesTheClickThrough() =
		runComposeUiTest {
			val session = boneRigSession()
			session.toggleSelectable(turn)
			val fixture = mountGizmoOverlays(session)
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_TURN)
			fixture.service.stackByArea[LEFT_AREA] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))

			clickIn(LEFT_AREA, clickPoint)

			assertEquals(setOf<SelectionTarget>(art), fixture.session.selection.value.targets)
		}

	@Test
	fun anAltClickListsBonesAndLatticesBeforeTheArt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession())
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_TURN, LATTICE_RIG_HEAD)
			fixture.service.stackByArea[LEFT_AREA] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))

			withKeyHeld(LEFT_AREA, Key.AltLeft) { clickIn(LEFT_AREA, clickPoint) }

			assertEquals(listOf(turn, head, art), fixture.overlapRequests.single().third.map { candidate -> candidate.target })
			assertTrue(fixture.switchOverlapRequests.isEmpty(), "an Alt click's row selects; it is not Alt+Q's picker")
			assertTrue(fixture.session.selection.value.isEmpty, "the picker decides, not the click")
		}

	@Test
	fun aBoxEnclosesABoneByItsCenter() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession())
			fixture.service.deformerCentersByArea[LEFT_AREA] = mapOf(LATTICE_RIG_TURN to floatArrayOf(12f, -12f), hipId to floatArrayOf(100f, 100f))
			fixture.service.centroids[LATTICE_RIG_ART] = floatArrayOf(10f, -10f)

			dragIn(LEFT_AREA, aroundCenter.first, listOf(aroundCenter.second))

			assertEquals(setOf(turn, art), fixture.session.selection.value.targets, "the bone whose center is boxed, and the art")
		}

	@Test
	fun theFreePointerLightsTheBoneAClickWouldTake() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession())
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_TURN)

			moveIn(LEFT_AREA, listOf(clickPoint))

			assertEquals(listOf<Pair<String, DeformerId?>>(LEFT_AREA to LATTICE_RIG_TURN), fixture.service.pushedDeformerHovers)
		}

	@Test
	fun whileBonesArePosedAClickSelectsABoneAndShiftAddsOne() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			val session = fixture.session
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(hipId)

			clickIn(LEFT_AREA, clickPoint)
			assertEquals(SelectionOps.replace(hip), session.selection.value, "a plain click replaces")

			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_TURN)
			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, clickPoint) }
			assertEquals(Selection(setOf(hip, turn), turn), session.selection.value, "Shift adds")

			assertEquals(EditorMode.Pose, session.mode.value)
			assertTrue(session.meshSelection.value.owners.isEmpty(), "and selecting bones opens no lattice")
		}

	@Test
	fun whileBonesArePosedALatticeAndTheArtArePassedOver() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			val session = fixture.session
			fixture.service.stackByArea[LEFT_AREA] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))

			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_HEAD, hipId)
			clickIn(LEFT_AREA, clickPoint)
			assertEquals(SelectionOps.replace(hip), session.selection.value, "the bone under the lattice")

			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_HEAD)
			clickIn(LEFT_AREA, clickPoint)
			assertTrue(session.selection.value.isEmpty, "a lattice over art, with no bone there, is an empty click")
			assertTrue(session.meshSelection.value.owners.isEmpty(), "which still opens nothing")
		}

	@Test
	fun whileBonesArePosedAnAltClickListsBonesAlone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_HEAD, LATTICE_RIG_TURN, hipId)
			fixture.service.stackByArea[LEFT_AREA] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))

			withKeyHeld(LEFT_AREA, Key.AltLeft) { clickIn(LEFT_AREA, clickPoint) }

			assertEquals(listOf(turn, hip), fixture.overlapRequests.single().third.map { candidate -> candidate.target })
		}

	/** A circle stroke shows a bone as the brush paints it: the stroke's preview holds it while the selection does not yet. */
	@Test
	fun aCircleStrokeShowsTheBoneItPaintsBeforeItCommits() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession())
			val session = fixture.session
			fixture.service.deformerCentersByArea[LEFT_AREA] = mapOf(LATTICE_RIG_TURN to floatArrayOf(12f, -12f), hipId to floatArrayOf(100f, 100f))
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()

			pressIn(LEFT_AREA, rigScreenOf(12f, -12f))

			assertEquals(setOf<SelectionTarget>(turn), session.previewSelection.value?.targets, "the stroke shows the bone it painted")
			assertTrue(session.selection.value.isEmpty, "and commits nothing yet")

			releaseIn(LEFT_AREA)

			assertEquals(setOf<SelectionTarget>(turn), session.selection.value.targets, "the release commits it")
			assertNull(session.previewSelection.value)
		}

	/** While bones are posed, where the art's tint is off, the stroke's preview is the only thing the brush lights. */
	@Test
	fun whileBonesArePosedACircleStrokeShowsTheBonesItPaints() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			val session = fixture.session
			fixture.service.deformerCentersByArea[LEFT_AREA] = mapOf(hipId to floatArrayOf(12f, -12f), LATTICE_RIG_HEAD to floatArrayOf(11f, -11f), LATTICE_RIG_TURN to floatArrayOf(100f, 100f))
			session.beginCircleSelect(LEFT_AREA)
			waitForIdle()

			pressIn(LEFT_AREA, rigScreenOf(12f, -12f))

			assertEquals(setOf<SelectionTarget>(turn, hip), session.previewSelection.value?.targets, "the bone under the brush joins the posed one, and the lattice beside it does not")
			assertEquals(setOf<SelectionTarget>(turn), session.selection.value.targets, "with nothing committed yet")

			releaseIn(LEFT_AREA)

			assertEquals(setOf<SelectionTarget>(turn, hip), session.selection.value.targets)
			assertNull(session.previewSelection.value)
		}

	@Test
	fun whileBonesArePosedABoxTakesBonesAlone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			fixture.service.deformerCentersByArea[LEFT_AREA] = mapOf(hipId to floatArrayOf(12f, -12f), LATTICE_RIG_HEAD to floatArrayOf(11f, -11f), LATTICE_RIG_TURN to floatArrayOf(100f, 100f))
			fixture.service.centroids[LATTICE_RIG_ART] = floatArrayOf(10f, -10f)

			dragIn(LEFT_AREA, aroundCenter.first, listOf(aroundCenter.second))
			assertEquals(SelectionOps.replace(hip), fixture.session.selection.value, "the boxed bone, and neither the boxed lattice nor the art")

			fixture.session.beginBoxSelect(LEFT_AREA)
			waitForIdle()
			fixture.service.deformerCentersByArea[LEFT_AREA] = mapOf(LATTICE_RIG_TURN to floatArrayOf(12f, -12f))
			dragIn(LEFT_AREA, aroundCenter.first, listOf(aroundCenter.second))
			assertEquals(SelectionOps.replace(turn), fixture.session.selection.value, "the armed box selects bones the same way")
		}

	@Test
	fun whileBonesArePosedThePointerLightsBonesAlone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_HEAD, hipId)

			moveIn(LEFT_AREA, listOf(clickPoint))

			assertEquals(LEFT_AREA to hipId, fixture.service.pushedDeformerHovers.last(), "the bone a click takes, not the lattice above it")
			assertTrue(fixture.service.pushedDeformerHovers.none { (areaId, _) -> areaId == RIGHT_AREA }, "in the pointer's area alone")
		}

	@Test
	fun altQWhileBonesArePosedOpensTheLatticeUnderThePointer() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(clickPoint))
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_GUIDE)

			session.requestSwitchObjectUnderCursor(LEFT_AREA)
			waitForIdle()

			assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(LATTICE_RIG_GUIDE)), session.meshSelection.value.owners)
			assertEquals(SelectionOps.replace(guide), session.selection.value)
		}

	@Test
	fun altQOverABoneAndALatticeAsksForTheSwitchPicker() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession())
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(clickPoint))
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(hipId, LATTICE_RIG_GUIDE)

			session.requestSwitchObjectUnderCursor(LEFT_AREA)
			waitForIdle()

			val (areaId, _, candidates) = fixture.switchOverlapRequests.single()
			assertEquals(LEFT_AREA, areaId)
			assertEquals(listOf(hip, guide), candidates.map { candidate -> candidate.target })
			assertTrue(fixture.overlapRequests.isEmpty(), "it is the switch's picker, not a click's")
			assertEquals(SelectionOps.replace(turn), session.selection.value, "and nothing switches until a row is picked")
		}

	@Test
	fun altQOverAPosedLatticeGoesToTheBoneUnderThePointer() =
		runComposeUiTest {
			val session = boneRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
			session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + mapOf(LATTICE_RIG_PARAMETER to 0.5f))
			session.togglePoseMode()
			assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(LATTICE_RIG_BODY)), session.meshSelection.value.owners)
			val fixture = mountGizmoOverlays(session)
			moveIn(LEFT_AREA, listOf(clickPoint))
			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_TURN)

			session.requestSwitchObjectUnderCursor(LEFT_AREA)
			waitForIdle()

			assertTrue(session.meshSelection.value.owners.isEmpty(), "the lattice is left")
			assertEquals(SelectionOps.replace(turn), session.selection.value, "for the bone, posed whole")

			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(hipId)
			clickIn(LEFT_AREA, clickPoint)
			assertEquals(SelectionOps.replace(hip), session.selection.value, "and from there a click takes a bone")
		}
}