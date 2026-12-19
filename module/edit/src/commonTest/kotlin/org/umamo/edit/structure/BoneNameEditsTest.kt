package org.umamo.edit.structure

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins renaming bones by side in :edit: Flip Names swaps the side in each selected bone's name as one step, so a
 * selected pair trade names; a name with no side, an unselected bone, and a warp are left alone; ids never change;
 * with nothing to flip a notice says so and nothing is recorded; a posed bone keeps the pose it holds; and a set of
 * names is committed as one step that lists only the bones whose names changed.
 */
class BoneNameEditsTest {
	private val armLeft = DeformerId("armA")
	private val armRight = DeformerId("armB")
	private val spine = DeformerId("spine")
	private val cageLeft = DeformerId("cage")

	private fun bone(id: DeformerId, name: String): Deformer.Rotation =
		Deformer.Rotation(id, name, null, null, 0f, KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))), length = 10f)

	private fun session(selected: List<DeformerId>): EditorSession {
		val cage = Deformer.Warp(cageLeft, "cage.L", null, null, 1, 1, true, KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(FloatArray(8))))))
		val model =
			PuppetModel(
				parameters = emptyList(),
				parts = emptyList(),
				deformers = listOf(bone(armLeft, "arm.L"), cage, bone(spine, "spine"), bone(armRight, "arm.R")),
				drawables = emptyList(),
				rootChildren = emptyList(),
				rootPartId = null,
			)

		return EditorSession(model).apply { setSelection(Selection(selected.map { id -> SelectionTarget.Deformer(id) }.toSet(), selected.lastOrNull()?.let { id -> SelectionTarget.Deformer(id) })) }
	}

	private fun nameOf(session: EditorSession, id: DeformerId): String = session.model.value.deformers.single { deformer -> deformer.id == id }.name

	@Test
	fun aSelectedPairTradeNamesInOneStep() {
		val session = session(listOf(armRight, spine, cageLeft, armLeft))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertEquals(listOf(armLeft, spine, armRight), session.selectedBones().map { bone -> bone.id }, "the selected bones, in model order, and no warp")
		assertTrue(session.flipSelectedBoneNames())

		assertEquals("arm.R", nameOf(session, armLeft))
		assertEquals("arm.L", nameOf(session, armRight))
		assertEquals("spine", nameOf(session, spine), "a name with no side is left alone")
		assertEquals("cage.L", nameOf(session, cageLeft), "and so is a warp, selected or not")
		assertEquals(before.deformers.map { deformer -> deformer.id }, session.model.value.deformers.map { deformer -> deformer.id }, "no id changes")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.bone.flipNames", session.historyView.value.steps.last().labelKey)
		assertNull(session.notice.value)

		session.undo()
		assertSame(before, session.model.value)
	}

	@Test
	fun anUnselectedBoneKeepsItsName() {
		val session = session(listOf(armLeft))

		assertTrue(session.flipSelectedBoneNames())

		assertEquals("arm.R", nameOf(session, armLeft))
		assertEquals("arm.R", nameOf(session, armRight), "the unselected twin is not renamed, and two bones may share a name")
	}

	@Test
	fun withNoSideToFlipNothingIsRecordedAndANoticeSaysSo() {
		val session = session(listOf(spine))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertFalse(session.flipSelectedBoneNames())

		assertSame(before, session.model.value)
		assertEquals(stepsBefore, session.historyView.value.steps.size)
		assertEquals("notice.bone.noSideToFlip", session.notice.value?.messageKey)
	}

	/** A rename is the model's alone, so the bones the selection holds are renamed in whatever mode holds them. */
	@Test
	fun theSelectedBonesAreRenamedInPoseModeToo() {
		val session = session(listOf(armLeft))
		session.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, session.mode.value)
		assertEquals(listOf(armLeft), session.selectedBones().map { bone -> bone.id }, "the fixture must still hold the bone")

		assertTrue(session.flipSelectedBoneNames())
		assertEquals("arm.R", nameOf(session, armLeft))
	}

	/** A rename changes nothing a held pose was taken against, so a bone posed and not yet keyed keeps its pose. */
	@Test
	fun aRenamedBoneKeepsTheUnkeyedPoseItHolds() {
		val session = PoseBoneTestRig.posing(listOf(PoseBoneTestRig.spine))
		val held = RotationPivotForm(10f, 20f, 25f, 1f)
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(PoseBoneTestRig.spine), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = mapOf(PoseBoneTestRig.spine to held)))
		session.rename(SelectionTarget.Deformer(PoseBoneTestRig.spine), "spine.L")

		assertTrue(session.flipSelectedBoneNames())

		assertEquals("spine.R", nameOf(session, PoseBoneTestRig.spine))
		assertSame(held, session.pendingDeformerForms.value.pivots[PoseBoneTestRig.spine], "the pose it holds is still held")
	}

	@Test
	fun aSetOfNamesIsOneStepListingOnlyWhatChanged() {
		val session = session(emptyList())
		var listed: List<DeformerId>? = null

		val recorded =
			session.commitBoneNames(mapOf(armLeft to "arm.L", spine to "spine.L", armRight to "hand.R", cageLeft to "ignored", DeformerId("missing") to "x")) { ids ->
				listed = ids
				DeformerChange.AutoNameBoneSides(ids)
			}

		assertTrue(recorded)
		assertEquals(listOf(spine, armRight), listed, "the bones whose names changed, in model order, without the one that kept its name")
		assertEquals("cage.L", nameOf(session, cageLeft), "a warp is not a bone to rename")
		assertEquals("change.bone.autoNameSides", session.historyView.value.steps.last().labelKey)
		assertEquals("spine.L", nameOf(session, spine))
		assertEquals("hand.R", nameOf(session, armRight))
		assertFalse(session.commitBoneNames(mapOf(spine to "spine.L")) { ids -> DeformerChange.AutoNameBoneSides(ids) }, "names that are already the bones' own record nothing")
	}
}