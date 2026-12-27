package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.Side
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Auto-Name Left/Right: each selected bone is named for the side of the world's X = 0 line it rests on, +X the
 * character's left, read off its head and off its tail when the head is on the line; a bone on the line, one the
 * default pose does not draw, and an unselected one keep their names; a name that already marks a side is kept or
 * flipped, not added to; the step is one; and with nothing to rename a notice says so.
 */
class BoneNamesTest {
	private val originX = 500f
	private val parameterId = ParameterId("P")

	/**
	 * A root bone with its head at an x measured from the world origin, pointing straight up unless turned.
	 *
	 * @param String id        The id.
	 * @param String name      The display name.
	 * @param Float  headX     The head's x from the world origin.
	 * @param Float  baseAngle The bone's turn, clockwise on screen.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: String, name: String, headX: Float, baseAngle: Float = 0f): Deformer.Rotation =
		Deformer.Rotation(DeformerId(id), name, null, null, baseAngle, KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(originX + headX, 300f, 0f, 1f)))), length = 80f)

	/** A bone keyed only away from the default pose, which therefore does not draw it there. */
	private val hiddenAtRest =
		Deformer.Rotation(DeformerId("hidden"), "hidden", null, null, 0f, KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(0.5f, 1f))), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(originX + 200f, 300f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(originX + 200f, 300f, 0f, 1f)))), length = 80f)

	private fun session(bones: List<Deformer.Rotation>, selected: List<String> = bones.map { bone -> bone.id.raw }): EditorSession {
		val model =
			PuppetModel(
				parameters = listOf(Parameter(parameterId, "P", 0f, 1f, 0f)),
				parts = emptyList(),
				deformers = bones,
				drawables = emptyList(),
				rootChildren = emptyList(),
				rootPartId = null,
				canvasWidth = 1000f,
				canvasHeight = 800f,
				worldOriginX = originX,
				worldOriginZ = -400f,
			)
		val targets = selected.map { id -> SelectionTarget.Deformer(DeformerId(id)) }

		return EditorSession(model).apply { setSelection(Selection(targets.toSet(), targets.lastOrNull())) }
	}

	private fun names(session: EditorSession): Map<String, String> = session.model.value.deformers.associate { deformer -> deformer.id.raw to deformer.name }

	@Test
	fun eachBoneIsNamedForTheSideItRestsOn() {
		val session =
			session(
				listOf(
					bone("plusX", "arm", headX = 120f),
					bone("minusX", "arm", headX = -120f),
					bone("onTheLine", "spine", headX = 0f),
					bone("tailToPlusX", "collar", headX = 0f, baseAngle = 90f),
					bone("tailToMinusX", "collar", headX = 0.3f, baseAngle = -90f),
					bone("numbered", "Bone.001", headX = 60f),
				),
			)
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val turned = assertNotNull(bonePoseAt(before, emptyMap(), DeformerId("tailToPlusX")))
		assertTrue(turned.tailWorldX - originX > 70f, "the fixture's turned bone must point to +X (its tail is ${turned.tailWorldX - originX} from the line)")

		assertTrue(session.autoNameSelectedBoneSides())

		assertEquals(
			mapOf("plusX" to "arm.L", "minusX" to "arm.R", "onTheLine" to "spine", "tailToPlusX" to "collar.L", "tailToMinusX" to "collar.R", "numbered" to "Bone.001.L"),
			names(session),
			"+X is the character's left; a head on the line, or within half a unit of it, leaves the side to the tail; a bone wholly on the line keeps its name",
		)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.bone.autoNameSides", session.historyView.value.steps.last().labelKey)
		assertNull(session.notice.value)

		session.undo()
		assertSame(before, session.model.value)
	}

	@Test
	fun aNameThatMarksASideIsKeptOrFlippedAndNeverAddedTo() {
		val session =
			session(
				listOf(
					bone("right", "arm.L", headX = 120f),
					bone("wrong", "arm.L", headX = -120f),
					bone("japanese", "右腕", headX = 90f),
					bone("word", "LeftLeg.002", headX = -90f),
					bone("centered", "tail.R", headX = 0f),
				),
			)

		assertTrue(session.autoNameSelectedBoneSides())

		assertEquals(mapOf("right" to "arm.L", "wrong" to "arm.R", "japanese" to "左腕", "word" to "RightLeg.002", "centered" to "tail.R"), names(session), "each mark is flipped in its own style, and a bone on the line keeps the side its name says")
	}

	@Test
	fun onlySelectedBonesTheDefaultPoseDrawsAreRenamed() {
		val session = session(listOf(bone("picked", "arm", headX = 120f), bone("left alone", "leg", headX = 120f), hiddenAtRest), selected = listOf("picked", "hidden"))
		assertNull(bonePoseAt(session.model.value, emptyMap(), DeformerId("hidden")), "the fixture's hidden bone must not be drawn at the default pose")

		assertTrue(session.autoNameSelectedBoneSides())

		assertEquals(mapOf("picked" to "arm.L", "left alone" to "leg", "hidden" to "hidden"), names(session))
	}

	@Test
	fun withNothingToRenameNothingIsRecordedAndANoticeSaysSo() {
		val session = session(listOf(bone("named", "arm.L", headX = 120f), bone("onTheLine", "spine", headX = 0f)))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertFalse(session.autoNameSelectedBoneSides())

		assertSame(before, session.model.value)
		assertEquals(stepsBefore, session.historyView.value.steps.size)
		assertEquals("notice.bone.sidesAlreadyNamed", session.notice.value?.messageKey)
	}

	@Test
	fun theSideIsReadOffTheHeadAndThenTheTail() {
		val session = session(listOf(bone("plusX", "a", headX = 0.6f), bone("minusX", "b", headX = -0.6f), bone("near", "c", headX = 0.5f)))
		val model = session.model.value
		val sideOf = { id: String -> boneSideOf(model, assertNotNull(bonePoseAt(model, emptyMap(), DeformerId(id)))) }

		assertEquals(Side.Left, sideOf("plusX"))
		assertEquals(Side.Right, sideOf("minusX"))
		assertNull(sideOf("near"), "half a unit from the line is on it, and so is the tail above it")
	}
}