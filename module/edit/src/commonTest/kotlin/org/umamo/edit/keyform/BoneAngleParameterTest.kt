package org.umamo.edit.keyform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.PoseLatticeTestRig
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.materializedParameterTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A bone's angle parameter: a new parameter running 45 degrees to either side of 0, with the bone's angle keyed at
 * its two ends and its default, so the slider turns the bone.  The stored angle rises with the parameter: a positive
 * value raises the angle the bone's rows show.  The bone's shape at the default pose and every key it already had
 * stay as they were.
 */
class BoneAngleParameterTest {
	private val born = DeformerId("Bone.001")

	/**
	 * The bone rig with one more bone as Create Bone bears it: one keyform, no parameter axes.
	 *
	 * @return PuppetModel The model.
	 */
	private fun rig(): PuppetModel {
		val base = PoseBoneTestRig.model()
		val bone =
			Deformer.Rotation(
				id = born,
				name = "Tail",
				parent = null,
				partId = null,
				baseAngle = 12f,
				geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(5f, 6f, 3f, 1f)))),
				length = 40f,
			)

		return base.copy(deformers = base.deformers + bone)
	}

	private fun boneOf(model: PuppetModel, id: DeformerId): Deformer.Rotation = model.deformers.single { deformer -> deformer.id == id } as Deformer.Rotation

	@Test
	fun aBoneBornUnkeyedIsKeyedAtBothEndsAndTheDefault() {
		val (edited, parameterId) = assertNotNull(rig().withBoneAngleParameter(born))

		assertEquals(ParameterId("ParamAngleBone001"), parameterId, "named for the bone, with only its id's letters and digits")
		val parameter = edited.parameters.single { candidate -> candidate.id == parameterId }
		assertEquals("Tail", parameter.name, "shown under the bone's own name")
		assertEquals(listOf(-45f, 0f, 45f), listOf(parameter.min, parameter.default, parameter.max))
		assertEquals(ParameterNode.Param(parameterId), edited.materializedParameterTree().last(), "at the end of the parameter list")

		val grid = assertNotNull(boneOf(edited, born).geometryGrid)
		assertEquals(listOf(parameterId), grid.axes.map { axis -> axis.parameterId })
		assertEquals(listOf(-45f, 0f, 45f), grid.axes.single().keys.toList())
		val angleByKey = grid.cells.associate { cell -> grid.axes.single().keys[cell.coordinate.single()] to cell.form.angle }
		assertEquals(mapOf(-45f to -42f, 0f to 3f, 45f to 48f), angleByKey, "the stored angle rises with the parameter, from the angle the bone had")
		assertTrue(grid.cells.all { cell -> cell.form.originX == 5f && cell.form.originY == 6f && cell.form.scale == 1f }, "the pivot stays where it was")
		assertEquals(12f, boneOf(edited, born).baseAngle, "and the base angle is left alone")
	}

	@Test
	fun aBoneKeyedOnAnotherParameterKeepsEveryKeyItHad() {
		val model = rig()
		val before = assertNotNull(boneOf(model, PoseBoneTestRig.spine).geometryGrid)

		val (edited, parameterId) = assertNotNull(model.withBoneAngleParameter(PoseBoneTestRig.spine))

		val grid = assertNotNull(boneOf(edited, PoseBoneTestRig.spine).geometryGrid)
		assertEquals(before.axes.map { axis -> axis.parameterId } + parameterId, grid.axes.map { axis -> axis.parameterId }, "the new axis is added after the bone's own")
		assertEquals(before.cells.size * 3, grid.cells.size)
		val newAxis = grid.axes.lastIndex

		for (cell in grid.cells) {
			val had = before.cells.single { candidate -> candidate.coordinate.toList() == cell.coordinate.dropLast(1) }.form
			val key = grid.axes[newAxis].keys[cell.coordinate[newAxis]]
			assertEquals(had.angle + key, cell.form.angle, "the key at ${cell.coordinate.toList()} turns by its place on the new axis")
			assertEquals(listOf(had.originX, had.originY, had.scale), listOf(cell.form.originX, cell.form.originY, cell.form.scale))

			if (key == 0f) {
				assertSame(had, cell.form, "a key at the new parameter's default is the form the bone already held")
			}
		}
	}

	@Test
	fun aBoneWithNoPivotIsLeftAlone() {
		val model = rig()
		val bare = model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == born) deformer.copy(geometryGrid = null) else deformer })

		assertNull(bare.withBoneAngleParameter(born))
		assertNull(bare.withBoneAngleParameter(DeformerId("missing")))
	}

	@Test
	fun aSecondParameterForTheSameBoneTakesTheNextId() {
		val (once, first) = assertNotNull(rig().withBoneAngleParameter(born))
		val (_, second) = assertNotNull(once.withBoneAngleParameter(born))
		val (_, claimed) = assertNotNull(rig().withBoneAngleParameter(born, claimed = setOf(first)))

		assertEquals(ParameterId("ParamAngleBone0012"), second)
		assertEquals(second, claimed, "an id still spoken for is passed over, as a new parameter's is")
	}

	@Test
	fun theSessionAddsOnePerBoneInOrderAsOneStep() {
		val session = EditorSession(rig())
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val bare = DeformerId("bare")

		val created = session.addBoneAngleParameters(listOf(PoseBoneTestRig.tip, bare, born))

		assertEquals(listOf(ParameterId("ParamAngletip"), ParameterId("ParamAngleBone001")), created, "a bone the model does not hold is skipped")
		assertEquals("notice.bone.angleParameterSkipped", session.notice.value?.messageKey, "and the rigger is told")
		assertEquals(listOf("1"), session.notice.value?.arguments, "how many")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.parameter.createBoneAngle", session.historyView.value.steps.last().labelKey)
		assertEquals(created.map { id -> ParameterNode.Param(id) }, session.model.value.materializedParameterTree().takeLast(2), "listed in the bones' order")
		assertEquals(0f, session.pose.value[created.first()] ?: 0f, "the pose rests at the new parameter's default")

		session.undo()
		assertSame(before, session.model.value, "undo removes the parameters and the keys")
	}

	@Test
	fun theCommandActsOnTheSelectedBonesInObjectModeAlone() {
		val session = EditorSession(rig())
		val picked = listOf(SelectionTarget.Deformer(born), SelectionTarget.Deformer(PoseBoneTestRig.spine), SelectionTarget.Deformer(PoseLatticeTestRig.cage))
		session.setSelection(Selection(picked.toSet(), picked.last()))

		assertEquals(listOf(PoseBoneTestRig.spine, born), session.angleParameterBones(), "the bones of the selection, in model order, and no warp")
		session.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, session.mode.value)
		assertEquals(emptyList(), session.angleParameterBones(), "none while a pose may be held over the grid")
	}

	@Test
	fun withNoBoneToKeyTheSessionRecordsNothing() {
		val session = EditorSession(rig())
		val stepsBefore = session.historyView.value.steps.size

		assertEquals(emptyList(), session.addBoneAngleParameters(listOf(DeformerId("missing"))))
		assertEquals(stepsBefore, session.historyView.value.steps.size)
	}
}