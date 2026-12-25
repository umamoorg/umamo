package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BoneBirth
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.BoneCreationParameterKeys
import org.umamo.edit.structure.boneBirth
import org.umamo.edit.withParameter
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.bonePoseAt
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Add Bone: the bone is born with one keyform under the selection's nearest common ancestor, named "Bone"
 * (suffixed when taken), with its head at the middle of what the selection carries or on the 2D cursor and its tail
 * straight above it at a tenth of the canvas's shorter side, whatever its parent turns or scales it by; the wrapped
 * items rest where they rested with their keyed motion; with nothing selected it is born on the cursor at the root;
 * the commit is one step that selects the bone, and the strip reruns it with the other head and with an angle
 * parameter, which the next bone is then born with; and only Object mode creates.
 */
class BoneCreationTest {
	private val parameterId = ParameterId("P")
	private val cageId = DeformerId("cage")
	private val armId = DeformerId("arm")
	private val spinId = DeformerId("spin")
	private val bodyId = PartId("body")
	private val headId = PartId("head")
	private val createdId = DeformerId("Bone")
	private val swung = mapOf(parameterId to 1f)

	/** The 2D cursor the cases place a bone on, in world space: x, then z (up). */
	private val cursor = floatArrayOf(640f, -90f)

	/** The length a bone is born with on the rig's 1000 x 800 canvas: a tenth of its shorter side. */
	private val bornLength = 80f

	/**
	 * A drawable over [canvas] with base [local] (the same array when [local] is omitted).
	 *
	 * @param String      id     The id.
	 * @param DeformerId? parent The parent deformer.
	 * @param FloatArray  canvas The canvas mesh.
	 * @param FloatArray  local  The base.
	 * @param Float       sweep  The delta its keyform at P = 1 moves every coordinate by; 0 for an unkeyed drawable.
	 * @return Drawable The drawable.
	 */
	private fun drawable(id: String, parent: DeformerId?, canvas: FloatArray, local: FloatArray = canvas, sweep: Float = 0f): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh(positions = canvas, localPositions = local, uvs = FloatArray(canvas.size), indices = intArrayOf(0, 1, 2)),
			geometryGrid =
				if (sweep != 0f) {
					KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(canvas.size))), KeyformCell(intArrayOf(1), MeshDeltaForm(FloatArray(canvas.size) { sweep }))))
				} else {
					null
				},
		)

	/**
	 * Two root drawables in the body part, one keyed; a root warp over canvas pixels 300..500 holding a keyed drawable
	 * and a keyed bone; and a root bone turned 30 degrees and scaled by half again, holding a drawable.  All but the two
	 * root drawables are in the head part.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel {
		val corners = floatArrayOf(300f, 300f, 500f, 300f, 300f, 500f, 500f, 500f)
		val cage =
			Deformer.Warp(
				id = cageId,
				name = "cage",
				parent = null,
				partId = headId,
				rows = 1,
				columns = 1,
				isQuadTransform = true,
				geometryGrid = KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(-1f, 1f))), listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(corners)), KeyformCell(intArrayOf(1), WarpLatticeForm(corners)))),
			)
		val spin = Deformer.Rotation(spinId, "spin", cageId, headId, 0f, KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0.3f, 0.7f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(0.35f, 0.7f, 20f, 1f)))), length = 30f)
		val arm = Deformer.Rotation(armId, "arm", null, headId, 30f, KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(700f, 200f, 0f, 1.5f)))), length = 50f)

		return PuppetModel(
			parameters = listOf(Parameter(parameterId, "P", -1f, 1f, 0f)),
			parts =
				listOf(
					Part(bodyId, "body", children = listOf(OrgChild.Drawable(DrawableId("left")), OrgChild.Drawable(DrawableId("right")))),
					Part(headId, "head", children = listOf(OrgChild.Drawable(DrawableId("caged")), OrgChild.Drawable(DrawableId("sleeve")))),
				),
			deformers = listOf(cage, spin, arm),
			drawables =
				listOf(
					drawable("left", null, floatArrayOf(100f, 100f, 140f, 100f, 140f, 140f)),
					drawable("right", null, floatArrayOf(200f, 120f, 260f, 120f, 260f, 180f), sweep = 5f),
					drawable("caged", cageId, floatArrayOf(340f, 340f, 380f, 340f, 380f, 380f), floatArrayOf(0.2f, 0.2f, 0.4f, 0.2f, 0.4f, 0.4f), sweep = 0.05f),
					drawable("sleeve", armId, floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f), floatArrayOf(-10f, -40f, 10f, -40f, 0f, -10f)),
				),
			rootChildren = listOf(OrgChild.Part(bodyId), OrgChild.Part(headId)),
			rootPartId = null,
			canvasWidth = 1000f,
			canvasHeight = 800f,
		)
	}

	private fun worldAt(model: PuppetModel, id: String, pose: Map<ParameterId, Float> = emptyMap()): FloatArray = assertNotNull(captureDrawableWorld(model, pose, DrawableId(id))).world

	/** How the session's next bone is born. */
	private fun EditorSession.nextBoneBirth(): BoneBirth = adjustedRows(AdjustableOperationKind.AddBone).boneBirth(BoneBirth())

	private fun boneAt(model: PuppetModel, id: DeformerId = createdId, pose: Map<ParameterId, Float> = emptyMap()): BonePose = assertNotNull(bonePoseAt(model, pose, id), "the bone $id is drawn")

	private fun boneOf(model: PuppetModel, id: DeformerId = createdId): Deformer.Rotation = assertNotNull(model.deformerById[id] as? Deformer.Rotation, "the bone $id")

	private fun parentOf(model: PuppetModel, id: String): DeformerId? = model.drawables.first { drawable -> drawable.id == DrawableId(id) }.parentDeformerId

	/**
	 * The middle of the world box around [shapes], as x then z.
	 *
	 * @param List<FloatArray> shapes The world shapes, interleaved x, z.
	 * @return FloatArray The middle.
	 */
	private fun middleOf(shapes: List<FloatArray>): FloatArray {
		val xs = shapes.flatMap { shape -> shape.filterIndexed { index, _ -> index % 2 == 0 } }
		val zs = shapes.flatMap { shape -> shape.filterIndexed { index, _ -> index % 2 == 1 } }

		return floatArrayOf((xs.min() + xs.max()) / 2f, (zs.min() + zs.max()) / 2f)
	}

	private fun assertSamePlace(expected: FloatArray, actual: FloatArray, label: String) {
		assertEquals(expected.size, actual.size, label)

		for (componentIndex in expected.indices) {
			assertTrue(abs(expected[componentIndex] - actual[componentIndex]) <= 0.01f, "$label: component $componentIndex moved from ${expected[componentIndex]} to ${actual[componentIndex]}")
		}
	}

	/**
	 * Asserts a bone rests with its head on [head] and its tail [bornLength] straight above it on screen.
	 *
	 * @param FloatArray head  Where the head should be, in world space.
	 * @param BonePose   pose  The bone at rest.
	 * @param String     label The case.
	 */
	private fun assertStandsOn(head: FloatArray, pose: BonePose, label: String) {
		assertSamePlace(head, floatArrayOf(pose.headWorldX, pose.headWorldZ), "$label: the head")
		assertSamePlace(floatArrayOf(head[0], head[1] + bornLength), floatArrayOf(pose.tailWorldX, pose.tailWorldZ), "$label: the tail, straight above the head")
	}

	private fun sessionSelecting(model: PuppetModel, vararg targets: SelectionTarget): EditorSession =
		EditorSession(model).apply {
			setSelection(Selection(targets.toSet(), targets.lastOrNull()))
		}

	@Test
	fun aBoneIsBornAtTheMiddleOfTheSelectionStandingStraightUpWithOneKeyform() {
		val before = model()
		val picked = setOf(SelectionTarget.Drawable(DrawableId("left")), SelectionTarget.Drawable(DrawableId("right")))

		val creation = assertNotNull(boneCreationOf(before, picked, SelectionTarget.Drawable(DrawableId("left")), cursor, BoneBirth()))

		val bone = boneOf(creation.model)
		assertEquals(createdId, creation.boneId)
		assertEquals("Bone", bone.name)
		assertNull(bone.parent, "two root drawables share only the root")
		assertEquals(bodyId, bone.partId, "it joins the active item's part")
		val grid = assertNotNull(bone.geometryGrid)
		assertTrue(grid.axes.isEmpty() && grid.cells.size == 1, "born with one keyform and no parameter axes")
		assertEquals(1f, grid.cells.single().form.scale)
		assertEquals(bornLength, bone.length, 1e-3f, "a tenth of the canvas's shorter side")
		assertNull(creation.parameterId, "and no parameter unless asked for one")
		assertStandsOn(middleOf(listOf(worldAt(before, "left"), worldAt(before, "right"))), boneAt(creation.model), "at the root")
		assertEquals(listOf(createdId, createdId), listOf(parentOf(creation.model, "left"), parentOf(creation.model, "right")), "the selection goes under it")
		assertSamePlace(worldAt(before, "left"), worldAt(creation.model, "left"), "left at rest")
		assertSamePlace(worldAt(before, "right", swung), worldAt(creation.model, "right", swung), "right with its keyed motion")
		assertEquals(createdId, creation.model.deformers.last().id, "wrapping no deformer, it is listed last")
	}

	@Test
	fun insideAWarpItStillStandsStraightUp() {
		val before = model()

		val creation = assertNotNull(boneCreationOf(before, setOf(SelectionTarget.Drawable(DrawableId("caged"))), null, cursor, BoneBirth()))

		assertEquals(cageId, boneOf(creation.model).parent, "under the warp its art was in")
		assertEquals(headId, boneOf(creation.model).partId, "with no active item it joins the wrapped art's part")
		assertStandsOn(middleOf(listOf(worldAt(before, "caged"))), boneAt(creation.model), "inside a warp")
		assertSamePlace(worldAt(before, "caged"), worldAt(creation.model, "caged"), "caged at rest")
		assertSamePlace(worldAt(before, "caged", swung), worldAt(creation.model, "caged", swung), "caged with its keyed motion")
	}

	@Test
	fun onATurnedAndScaledBoneItStillStandsStraightUpAtTheSameLengthOnScreen() {
		val before = model()

		val creation = assertNotNull(boneCreationOf(before, setOf(SelectionTarget.Drawable(DrawableId("sleeve"))), null, cursor, BoneBirth()))

		val bone = boneOf(creation.model)
		assertEquals(armId, bone.parent)
		assertStandsOn(middleOf(listOf(worldAt(before, "sleeve"))), boneAt(creation.model), "on a turned, scaled bone")
		assertEquals(bornLength / 1.5f, bone.length, 1e-2f, "its own length is the drawn one over the scale it inherits")
		assertEquals(-30f, bone.baseAngle, 1e-2f, "and its base angle takes off the turn it inherits")
		assertSamePlace(worldAt(before, "sleeve"), worldAt(creation.model, "sleeve"), "the art it wraps")
	}

	@Test
	fun aWrappedWarpCarriesWhatItHoldsAndABoneKeepsItsTurn() {
		val before = model()
		val picked = setOf(SelectionTarget.Deformer(cageId), SelectionTarget.Drawable(DrawableId("caged")), SelectionTarget.Deformer(armId))

		assertEquals(emptyList<DrawableId>() to listOf(cageId, armId), wrappableTargets(before, picked), "the cage carries its art")
		val creation = assertNotNull(boneCreationOf(before, picked, null, cursor, BoneBirth()))

		assertEquals(listOf(createdId, cageId), creation.model.deformers.take(2).map { deformer -> deformer.id }, "the bone is listed before the first deformer it wraps")
		assertEquals(listOf<DeformerId?>(createdId, createdId), listOf(creation.model.deformerById[cageId]?.parent, creation.model.deformerById[armId]?.parent))
		assertEquals(cageId, creation.model.deformerById[spinId]?.parent, "what a wrapped deformer holds stays in it")
		assertSamePlace(assertNotNull(warpLatticeAt(before, emptyMap(), cageId)).world, assertNotNull(warpLatticeAt(creation.model, emptyMap(), cageId)).world, "the cage")
		assertSamePlace(worldAt(before, "caged", swung), worldAt(creation.model, "caged", swung), "its art, swung")
		assertSamePlace(worldAt(before, "sleeve"), worldAt(creation.model, "sleeve"), "the arm's art")
		val armBefore = boneAt(before, armId)
		val armAfter = boneAt(creation.model, armId)
		assertSamePlace(floatArrayOf(armBefore.headWorldX, armBefore.headWorldZ, armBefore.tailWorldX, armBefore.tailWorldZ), floatArrayOf(armAfter.headWorldX, armAfter.headWorldZ, armAfter.tailWorldX, armAfter.tailWorldZ), "the arm itself")
		val spinBefore = boneAt(before, spinId, swung)
		val spinAfter = boneAt(creation.model, spinId, swung)
		assertSamePlace(floatArrayOf(spinBefore.tailWorldX, spinBefore.tailWorldZ), floatArrayOf(spinAfter.tailWorldX, spinAfter.tailWorldZ), "the bone in the cage, swung")
	}

	@Test
	fun withNothingSelectedItIsBornOnTheCursorAtTheRoot() {
		val creation = assertNotNull(boneCreationOf(model(), emptySet(), null, cursor, BoneBirth()))

		val bone = boneOf(creation.model)
		assertNull(bone.parent)
		assertNull(bone.partId)
		assertTrue(creation.wrappedDrawables.isEmpty() && creation.wrappedDeformers.isEmpty())
		assertStandsOn(cursor, boneAt(creation.model), "on the cursor")
	}

	@Test
	fun theCursorChoicePutsTheHeadOnTheCursorAndStillWrapsTheSelection() {
		val before = model()

		val creation = assertNotNull(boneCreationOf(before, setOf(SelectionTarget.Drawable(DrawableId("left"))), null, cursor, BoneBirth(headAt = BoneHeadAt.Cursor)))

		assertStandsOn(cursor, boneAt(creation.model), "on the cursor")
		assertEquals(createdId, parentOf(creation.model, "left"))
		assertSamePlace(worldAt(before, "left"), worldAt(creation.model, "left"), "left at rest")
	}

	@Test
	fun aTakenNameIsSuffixed() {
		val first = assertNotNull(boneCreationOf(model(), setOf(SelectionTarget.Drawable(DrawableId("left"))), null, cursor, BoneBirth()))
		val second = assertNotNull(boneCreationOf(first.model, setOf(SelectionTarget.Drawable(DrawableId("right"))), null, cursor, BoneBirth()))

		assertEquals(DeformerId("Bone_001"), second.boneId)
		assertEquals("Bone.001", boneOf(second.model, second.boneId).name)
	}

	@Test
	fun onACanvasWithNoSizeTheBoneStillHasALength() {
		val sizeless = model().copy(canvasWidth = 0f, canvasHeight = 0f)

		val creation = assertNotNull(boneCreationOf(sizeless, emptySet(), null, cursor, BoneBirth()))

		assertEquals(100f, boneOf(creation.model).length, 1e-3f)
	}

	/** With the parameter asked for, the bone is keyed on it, and a positive value turns it clockwise on screen. */
	@Test
	fun bornWithItsAngleParameterTheBoneTurnsWithIt() {
		val before = model()

		val creation = assertNotNull(boneCreationOf(before, setOf(SelectionTarget.Drawable(DrawableId("left"))), null, cursor, BoneBirth(createParameter = true)))

		val angleId = assertNotNull(creation.parameterId)
		assertEquals(ParameterId("ParamAngleBone"), angleId)
		assertEquals(listOf(angleId), assertNotNull(boneOf(creation.model).geometryGrid).axes.map { axis -> axis.parameterId })
		val rest = boneAt(creation.model)
		assertStandsOn(middleOf(listOf(worldAt(before, "left"))), rest, "at the parameter's default")
		val turned = boneAt(creation.model, pose = mapOf(angleId to 45f))
		val reach = bornLength / sqrt(2f)
		assertSamePlace(floatArrayOf(rest.headWorldX + reach, rest.headWorldZ + reach), floatArrayOf(turned.tailWorldX, turned.tailWorldZ), "at 45 the tail swings to the right of straight up")
		assertSamePlace(worldAt(before, "left"), worldAt(creation.model, "left"), "the art rests where it did")
	}

	@Test
	fun creatingIsOneStepThatSelectsTheBoneAndTheStripReruns() {
		val before = model()
		val session = sessionSelecting(before, SelectionTarget.Drawable(DrawableId("left")), SelectionTarget.Drawable(DrawableId("right")))
		session.setCursor2d(cursor[0], cursor[1])
		val stepsBefore = session.historyView.value.steps.size

		session.createBoneAdjustable("area")

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("change.deformer.addBone", session.historyView.value.steps.last().labelKey)
		assertEquals(Selection(setOf(SelectionTarget.Deformer(createdId)), SelectionTarget.Deformer(createdId)), session.selection.value, "the new bone alone is selected")
		val record = assertNotNull(session.adjustableOperation.value)
		assertEquals("area", record.areaId)
		assertEquals(listOf(BoneCreationParameterKeys.HEAD_AT, BoneCreationParameterKeys.ADD_PARAMETER), record.parameters.map { parameter -> parameter.key })
		val headAt = record.parameters.first { parameter -> parameter.key == BoneCreationParameterKeys.HEAD_AT } as OperatorParameter.ChoiceParameter
		assertEquals(BoneHeadAt.SelectionCenter.choiceKey, headAt.value, "a session's first bone is born at the selection's center")
		assertEquals(listOf(BoneHeadAt.SelectionCenter.choiceKey, BoneHeadAt.Cursor.choiceKey), headAt.choices.map { choice -> choice.key })

		// The cursor moves after the bone is made: a rerun still reads it where it stood then.
		session.setCursor2d(0f, 0f)
		session.adjustLastOperation(record.parameters.withParameter(headAt.key, headAt.copy(value = BoneHeadAt.Cursor.choiceKey)), adjustedKey = headAt.key)

		assertStandsOn(cursor, boneAt(session.model.value), "the rerun puts the head on the cursor as it stood")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "the rerun replaces the step")
		assertEquals(SelectionTarget.Deformer(createdId), session.selection.value.active, "and the same bone stays selected")
		assertEquals(BoneBirth(BoneHeadAt.Cursor), session.nextBoneBirth(), "the row is how the next bone is born")
		val headed = assertNotNull(session.adjustableOperation.value)
		val withParameter = headed.parameters.first { parameter -> parameter.key == BoneCreationParameterKeys.ADD_PARAMETER } as OperatorParameter.BooleanParameter

		session.adjustLastOperation(headed.parameters.withParameter(withParameter.key, withParameter.copy(value = true)), adjustedKey = withParameter.key)

		val angleId = ParameterId("ParamAngleBone")
		assertTrue(session.model.value.parameters.any { parameter -> parameter.id == angleId }, "the rerun makes the angle parameter")
		assertEquals(listOf(angleId), assertNotNull(boneOf(session.model.value).geometryGrid).axes.map { axis -> axis.parameterId })
		assertStandsOn(cursor, boneAt(session.model.value), "an earlier adjustment holds")
		assertSamePlace(worldAt(before, "right", swung), worldAt(session.model.value, "right", swung), "every rerun keeps the art in place")
		assertEquals(BoneBirth(BoneHeadAt.Cursor, createParameter = true), session.nextBoneBirth())

		// The next bone is born as the last one was set.
		session.setSelection(Selection(emptySet(), null))
		session.setCursor2d(50f, -60f)
		session.createBoneAdjustable("area")

		val nextId = DeformerId("Bone_001")
		assertStandsOn(floatArrayOf(50f, -60f), boneAt(session.model.value, nextId), "the next bone, on the cursor")
		assertTrue(session.model.value.parameters.any { parameter -> parameter.id == ParameterId("ParamAngleBone001") }, "with a parameter of its own")

		session.undo()
		assertNull(session.model.value.deformerById[nextId], "one undo removes the second bone and its parameter")
		assertTrue(session.model.value.parameters.none { parameter -> parameter.id == ParameterId("ParamAngleBone001") })
		// The cleared selection between the two bones is a step of its own.
		session.undo()
		session.undo()
		assertSame(before, session.model.value, "and one more removes the first, its parameter, and its wrapping")
	}

	@Test
	fun onlyObjectModeCreates() {
		val session = sessionSelecting(model(), SelectionTarget.Drawable(DrawableId("left")))

		session.setMode(EditorMode.Edit)
		assertEquals(EditorMode.Edit, session.mode.value)
		val inEdit = session.model.value
		session.createBoneAdjustable("area")
		assertSame(inEdit, session.model.value, "Edit mode creates nothing")

		session.setMode(EditorMode.Object)
		session.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, session.mode.value)
		session.createBoneAdjustable("area")
		assertSame(inEdit, session.model.value, "Pose mode creates nothing")

		session.setMode(EditorMode.Object)
		session.createBoneAdjustable("area")
		assertNotNull(session.model.value.deformerById[createdId], "Object mode does")
	}
}