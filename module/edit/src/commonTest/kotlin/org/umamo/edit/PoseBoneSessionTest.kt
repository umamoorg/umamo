package org.umamo.edit

import org.umamo.edit.PoseLatticeTestRig.art
import org.umamo.edit.PoseLatticeTestRig.cage
import org.umamo.edit.PoseLatticeTestRig.offRest
import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.edit.PoseLatticeTestRig.posing
import org.umamo.edit.PoseLatticeTestRig.turn
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins Pose mode following the active item's kind: a bone active, or bones selected with no warp the pose draws,
 * opens no lattice and keeps the selection, so whole bones are what Select All, Invert, and the by-kind pair take;
 * a warp active opens its lattice as before, where the object commands stay mute; and Alt+Q's switch leaves a
 * lattice for a bone as one undo step that keeps the lattice's points for the way back.
 */
class PoseBoneSessionTest {
	private val hip = DeformerId("hip")
	private val locked = DeformerId("locked")
	private val lateBone = DeformerId("lateBone")
	private val turnTarget = SelectionTarget.Deformer(turn)
	private val hipTarget = SelectionTarget.Deformer(hip)
	private val cageTarget = SelectionTarget.Deformer(cage)
	private val artTarget = SelectionTarget.Drawable(art)

	private fun bone(id: DeformerId, keys: FloatArray, isSelectable: Boolean = true): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = null,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(parameterP, keys)), keys.indices.map { keyIndex -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(0f, 0f, 0f, 1f)) }),
			isSelectable = isSelectable,
		)

	/**
	 * The Pose rig with three more bones beside its own: one keyed across the range, one that cannot be selected,
	 * and one keyed only above the default, which the rest pose hides.
	 */
	private fun rig(): PuppetModel {
		val base = PoseLatticeTestRig.model()

		return base.copy(deformers = base.deformers + bone(hip, floatArrayOf(-1f, 1f)) + bone(locked, floatArrayOf(-1f, 1f), isSelectable = false) + bone(lateBone, floatArrayOf(0.5f, 1f)))
	}

	@Test
	fun theRulesSayWhereWholeObjectsAreSelected() {
		val empty = MeshSelection()
		val posingALattice = MeshSelection.editing(listOf(ElementOwner.Deformer(cage)))

		assertTrue(EditorMode.Object.selectsObjects(empty))
		assertFalse(EditorMode.Edit.selectsObjects(empty), "Edit mode never does, whatever its session holds")
		assertTrue(EditorMode.Pose.selectsObjects(empty), "Pose mode with no lattice being posed")
		assertFalse(EditorMode.Pose.selectsObjects(posingALattice), "and not while one is")

		assertNull(EditorMode.Object.onlyObjectKind)
		assertEquals(SelectableKind.RotationDeformer, EditorMode.Pose.onlyObjectKind)

		for (kind in SelectableKind.entries) {
			assertTrue(EditorMode.Object.selectsObjectsOf(kind, empty), "Object mode selects every kind: $kind")
			assertFalse(EditorMode.Edit.selectsObjectsOf(kind, empty))
			assertEquals(kind == SelectableKind.RotationDeformer, EditorMode.Pose.selectsObjectsOf(kind, empty), "Pose mode selects bones alone: $kind")
			assertFalse(EditorMode.Pose.selectsObjectsOf(kind, posingALattice))
		}
	}

	@Test
	fun aBoneActiveOpensNoLatticeAndKeepsTheSelection() {
		val session = posing(listOf(cageTarget, artTarget, turnTarget), rig = rig())

		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(session.meshSelection.value.owners.isEmpty(), "the selected warp does not open: the active item is a bone")
		assertEquals(Selection(setOf(cageTarget, artTarget, turnTarget), turnTarget), session.selection.value, "and nothing is deselected")
		assertTrue(session.selectsObjects)
	}

	@Test
	fun aWarpActiveOpensItsLatticeWhateverElseIsSelected() {
		val session = posing(listOf(turnTarget, cageTarget), rig = rig())

		assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(cage)), session.meshSelection.value.owners)
		assertEquals(Selection(setOf(turnTarget, cageTarget), cageTarget), session.selection.value)
		assertFalse(session.selectsObjects)
	}

	@Test
	fun bonesWithNoDrawnWarpAmongThemOpenNoLattice() {
		val underArt = posing(listOf(turnTarget, artTarget), rig = rig())
		assertTrue(underArt.meshSelection.value.owners.isEmpty(), "no fallback warp is opened over a selected bone")
		assertEquals(Selection(setOf(turnTarget, artTarget), artTarget), underArt.selection.value, "and the selection stands")

		val withAHiddenWarp = posing(listOf(turnTarget, SelectionTarget.Deformer(offRest)), rig = rig())
		assertTrue(withAHiddenWarp.meshSelection.value.owners.isEmpty(), "a warp the pose hides is no lattice to open")
		assertEquals(SelectionTarget.Deformer(offRest), withAHiddenWarp.selection.value.active)

		val raised = posing(listOf(turnTarget, SelectionTarget.Deformer(offRest)), mapOf(parameterP to 0.75f), rig())
		assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(offRest)), raised.meshSelection.value.owners, "drawn at the pose, the active warp opens")
	}

	@Test
	fun aBoneThePoseHidesStillKeepsPoseOnBones() {
		val session = posing(listOf(SelectionTarget.Deformer(lateBone)), rig = rig())

		assertTrue(session.meshSelection.value.owners.isEmpty())
		assertEquals(SelectionOps.replace(SelectionTarget.Deformer(lateBone)), session.selection.value)
	}

	@Test
	fun aSavedPoseOnABoneReopensOnIt() {
		val saved = SessionViewState(selection = Selection(setOf(cageTarget, turnTarget), turnTarget), mode = EditorMode.Pose)

		val session = EditorSession(rig(), initialViewState = saved)

		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(session.meshSelection.value.owners.isEmpty())
		assertEquals(saved.selection, session.selection.value)
	}

	@Test
	fun leavingAndReturningKeepsTheBonesAndUndoWalksItBack() {
		val session = posing(listOf(turnTarget, hipTarget), rig = rig())
		val posed = session.selection.value

		session.setMode(EditorMode.Object)
		assertEquals(posed, session.selection.value)

		session.setMode(EditorMode.Pose)
		assertTrue(session.meshSelection.value.owners.isEmpty())
		assertEquals(posed, session.selection.value)

		session.undo()
		assertEquals(EditorMode.Object, session.mode.value)
		session.undo()
		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(session.selectsObjects)
	}

	@Test
	fun selectAllAndInvertTakeBonesAloneWhileBonesArePosed() {
		val session = posing(listOf(artTarget, turnTarget), rig = rig())

		session.invertObjectSelection()
		assertEquals(setOf(artTarget, hipTarget, SelectionTarget.Deformer(lateBone)), session.selection.value.targets, "the bones flip, the art stays, and a bone that cannot be selected stays out")
		assertNull(session.selection.value.active, "the active bone was deselected")

		session.selectAllObjects()
		assertEquals(setOf<SelectionTarget>(turnTarget, hipTarget, SelectionTarget.Deformer(lateBone)), session.selection.value.targets, "every bone that can be selected, and nothing else")
		assertTrue(session.meshSelection.value.owners.isEmpty(), "still no lattice")

		session.undo()
		assertEquals(setOf(artTarget, hipTarget, SelectionTarget.Deformer(lateBone)), session.selection.value.targets, "each is its own undo step")
	}

	@Test
	fun onlyTheBonesPairOfTheByKindCommandsRunsWhileBonesArePosed() {
		val session = posing(listOf(turnTarget), rig = rig())
		val before = session.selection.value

		for (kind in listOf(SelectableKind.Part, SelectableKind.Drawable, SelectableKind.WarpDeformer)) {
			session.selectAllObjectsOfKind(kind)
			session.invertObjectSelectionOfKind(kind)
		}

		assertEquals(before, session.selection.value, "the kinds Pose mode does not select whole are mute")

		session.invertObjectSelectionOfKind(SelectableKind.RotationDeformer)
		assertEquals(setOf<SelectionTarget>(hipTarget, SelectionTarget.Deformer(lateBone)), session.selection.value.targets)

		session.selectAllObjectsOfKind(SelectableKind.RotationDeformer)
		assertEquals(setOf<SelectionTarget>(turnTarget, hipTarget, SelectionTarget.Deformer(lateBone)), session.selection.value.targets)
	}

	@Test
	fun theSwitchLeavesTheLatticeForTheBoneAsOneStep() {
		val session = posing(listOf(cageTarget), rig = rig())
		session.selectAllMeshElements()
		val pointsSelected = session.meshSelection.value
		val stepsBefore = session.historyView.value.steps.size

		session.switchPoseToBone(turn)

		assertEquals(SelectionOps.replace(turnTarget), session.selection.value, "the bone alone is selected")
		assertTrue(session.meshSelection.value.owners.isEmpty(), "and no lattice is posed")
		assertEquals(pointsSelected.selectMode, session.meshSelection.value.selectMode, "the select mode rides along")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "both selections in one step")
		assertTrue(session.selectsObjects)

		session.undo()
		assertEquals(SelectionOps.replace(cageTarget), session.selection.value)
		assertEquals(pointsSelected, session.meshSelection.value, "undo returns the lattice with its points")
	}

	@Test
	fun switchingBackToTheLatticeFindsItsPoints() {
		val session = posing(listOf(cageTarget), rig = rig())
		session.selectAllMeshElements()
		val selectedPoints = session.meshSelection.value.elementsOf(ElementOwner.Deformer(cage))

		session.switchPoseToBone(turn)
		session.switchEditOwner(ElementOwner.Deformer(cage))

		assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(cage)), session.meshSelection.value.owners)
		assertEquals(selectedPoints, session.meshSelection.value.elementsOf(ElementOwner.Deformer(cage)), "the points it held when it was left")
		assertEquals(SelectionOps.replace(cageTarget), session.selection.value)
	}

	@Test
	fun theSwitchMovesBetweenBonesWhileBonesArePosed() {
		val session = posing(listOf(turnTarget, hipTarget), rig = rig())

		session.switchPoseToBone(turn)

		assertEquals(SelectionOps.replace(turnTarget), session.selection.value, "the bone under the pointer, alone")
		assertTrue(session.meshSelection.value.owners.isEmpty())
	}

	@Test
	fun theSwitchRefusesOutsidePoseAndForWhatIsNotABoneThePoseDraws() {
		val inObjectMode = EditorSession(rig())
		inObjectMode.setSelection(SelectionOps.replace(cageTarget))
		inObjectMode.switchPoseToBone(turn)
		assertEquals(SelectionOps.replace(cageTarget), inObjectMode.selection.value, "Object mode selects a bone by a click, not by this")

		val session = posing(listOf(cageTarget), rig = rig())
		val selectionBefore = session.selection.value
		val elementsBefore = session.meshSelection.value
		val stepsBefore = session.historyView.value.steps.size

		session.switchPoseToBone(lateBone)
		session.switchPoseToBone(cage)
		session.switchPoseToBone(DeformerId("gone"))

		assertEquals(selectionBefore, session.selection.value, "a bone the pose hides, a warp, and a deformer the rig lacks")
		assertEquals(elementsBefore, session.meshSelection.value)
		assertEquals(stepsBefore, session.historyView.value.steps.size, "record nothing")
	}

	@Test
	fun aPickKeepsOnlyWhatTheSessionSelectsWhole() {
		val inObjectMode = EditorSession(rig())
		assertTrue(listOf(turnTarget, cageTarget, artTarget).all { target -> inObjectMode.selectsWhole(target) }, "Object mode takes every kind")
		assertFalse(inObjectMode.selectsWhole(SelectionTarget.Deformer(DeformerId("gone"))), "but not what the rig lacks")

		val posingBones = posing(listOf(turnTarget), rig = rig())
		assertTrue(posingBones.selectsWhole(hipTarget))
		assertFalse(posingBones.selectsWhole(cageTarget), "a warp is posed by its points, never picked whole")
		assertFalse(posingBones.selectsWhole(artTarget))

		val posingALattice = posing(listOf(cageTarget), rig = rig())
		assertFalse(posingALattice.selectsWhole(hipTarget), "while a lattice is posed a click takes its points")
	}

	@Test
	fun theSwitchOntoATargetGoesByItsKind() {
		val session = posing(listOf(cageTarget), rig = rig())

		session.switchOwnerTo(turnTarget)
		assertEquals(SelectionOps.replace(turnTarget), session.selection.value, "a bone is posed whole")
		assertTrue(session.meshSelection.value.owners.isEmpty())

		session.switchOwnerTo(cageTarget)
		assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(cage)), session.meshSelection.value.owners, "a warp opens its lattice")
		assertEquals(SelectionOps.replace(cageTarget), session.selection.value)

		val before = session.meshSelection.value
		session.switchOwnerTo(artTarget)
		assertEquals(before, session.meshSelection.value, "art is not posed")
	}

	@Test
	fun theSelectToolsArmWhileBonesArePosed() {
		val session = posing(listOf(turnTarget), rig = rig())

		session.beginBoxSelect("area")
		assertTrue(session.activeSelectTool.value is ActiveSelectTool.BoxArmed, "a box takes bones whole, so it has something to select")

		session.clearSelectTool()
		session.beginCircleSelect("area")
		assertTrue(session.activeSelectTool.value is ActiveSelectTool.Circle)
	}

	@Test
	fun theSwitchOntoTheOnlyPosedBoneRecordsNothing() {
		val session = posing(listOf(turnTarget), rig = rig())
		val stepsBefore = session.historyView.value.steps.size

		session.switchPoseToBone(turn)

		assertEquals(stepsBefore, session.historyView.value.steps.size)
	}
}