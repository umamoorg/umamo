package org.umamo.edit.mesh

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Extrude over a bone Edit session: a selected tail, or a whole bone, grows a child that starts on the tail; a
 * head selected alone grows a sibling that starts on the head, unless it shares its joint with a selected tail; the
 * new bone is named after its source, has one keyform and no length, joins the session with its tail alone selected,
 * and a Grab is latched to pull that tail out.  The extrude is one step, which the Grab's move lands on, and it is
 * taken back whole, with nothing kept to redo, when the Grab ends with no step recorded: cancelled, ended by an undo
 * or a mode switch, or replaced by another tool.  Only a Grab carries the pull on.  The strip adjusts that one step,
 * and a cancelled extrude gives the step before it its strip back.
 */
class BoneExtrudeTest {
	private val spine = PoseBoneTestRig.spine
	private val tip = PoseBoneTestRig.tip
	private val head = MeshElement.Vertex(BONE_HEAD_VERTEX)
	private val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
	private val area = "viewport"

	/**
	 * A session over the bone rig in Edit mode on [bones], the last active, with [points] selected on each.
	 *
	 * @param List<DeformerId>                   bones  The bones to edit.
	 * @param Map<DeformerId, List<MeshElement>> points The points to select, by bone.
	 * @param PuppetModel                        model  The rig.
	 * @return EditorSession The session.
	 */
	private fun editing(bones: List<DeformerId>, points: Map<DeformerId, List<MeshElement>>, model: PuppetModel = PoseBoneTestRig.model()): EditorSession {
		val session = EditorSession(model)
		val targets = bones.map { boneId -> SelectionTarget.Deformer(boneId) }
		session.setSelection(Selection(targets.toSet(), targets.last()))
		session.setMode(EditorMode.Edit)
		assertEquals(EditorMode.Edit, session.mode.value)
		assertEquals(bones.map { boneId -> ElementOwner.Bone(boneId) }, session.meshSelection.value.owners, "precondition: the session edits the bones")
		val lastPoint = points.entries.lastOrNull()
		session.setMeshSelection(
			session.meshSelection.value.copy(
				elementsByOwner = points.entries.associate { (boneId, elements) -> ElementOwner.Bone(boneId) to elements.toSet<MeshElement>() },
				activeElement = lastPoint?.let { (boneId, elements) -> ActiveMeshElement(ElementOwner.Bone(boneId), elements.last()) },
			),
		)

		return session
	}

	private fun boneOf(session: EditorSession, id: DeformerId): Deformer.Rotation = assertNotNull(session.model.value.deformerById[id] as? Deformer.Rotation, "the bone $id")

	private fun steps(session: EditorSession): Int = session.historyView.value.steps.size

	@Test
	fun aSelectedTailGrowsAChildThatStartsOnIt() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val before = session.model.value
		val stepsBefore = steps(session)

		assertTrue(session.extrudeBones(area))

		val newId = DeformerId("spine_001")
		val born = boneOf(session, newId)
		assertEquals(spine, born.parent, "a child of the bone it came from")
		assertEquals("spine.001", born.name)
		assertEquals(boneOf(session, spine).partId, born.partId)
		val grid = assertNotNull(born.geometryGrid)
		assertTrue(grid.axes.isEmpty() && grid.cells.size == 1, "one keyform, no parameter axes")
		val pivot = grid.cells.single().form
		assertEquals(listOf(0f, -40f, 0f, 1f), listOf(pivot.originX, pivot.originY, pivot.angle, pivot.scale), "its head on its parent's tail, a length of 40 along the parent's own axis")
		assertEquals(0f, born.length, "born with no length")
		assertEquals(0f, born.baseAngle)
		assertEquals(before.deformers.indexOfFirst { deformer -> deformer.id == spine } + 1, session.model.value.deformers.indexOf(born), "listed right after its parent")

		assertEquals(stepsBefore + 1, steps(session), "one undo step")
		assertEquals("change.bone.extrude", session.historyView.value.steps.last().labelKey)
		val meshSelection = session.meshSelection.value
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine), ElementOwner.Bone(newId)), meshSelection.owners, "the new bone joins the session")
		assertEquals(mapOf<ElementOwner, Set<MeshElement>>(ElementOwner.Bone(newId) to setOf(tail)), meshSelection.elementsByOwner, "with its tail alone selected")
		assertEquals(ActiveMeshElement(ElementOwner.Bone(newId), tail), meshSelection.activeElement)
		assertEquals(SelectionTarget.Deformer(newId), session.selection.value.active, "and is the active object")
		assertTrue(SelectionTarget.Deformer(spine) in session.selection.value.targets, "beside the bone it came from")
		assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind, "a Grab is latched to pull the tail out")
		assertEquals(area, session.activeMeshOperator.value?.areaId)
		assertFalse(session.meshOperatorTakesProportional(MeshOperatorKind.Grab), "with no proportional weights")
	}

	@Test
	fun aWholeBoneExtrudesFromItsTail() {
		val session = editing(listOf(spine), mapOf(spine to listOf(head, tail)))

		assertTrue(session.extrudeBones(area))

		assertEquals(spine, boneOf(session, DeformerId("spine_001")).parent)
	}

	@Test
	fun aHeadAloneGrowsASiblingThatStartsOnIt() {
		val session = editing(listOf(tip), mapOf(tip to listOf(head)))

		assertTrue(session.extrudeBones(area))

		val born = boneOf(session, DeformerId("tip_001"))
		assertEquals(spine, born.parent, "under the parent its source has")
		val pivot = assertNotNull(born.geometryGrid).cells.single().form
		assertEquals(listOf(10f, 20f), listOf(pivot.originX, pivot.originY), "starting on its source's head, in the parent they share")
		assertEquals(0f, born.length)
	}

	/** A head sitting on the selected tail of the bone it is on is the same joint: the joint grows one bone, the tail's. */
	@Test
	fun aJointSelectedAsATailAndAHeadGrowsOneBone() {
		val rig = PoseBoneTestRig.model()
		// The spine is 40 long, so its tail is (0, -40) in its own space: the tip's head is put exactly there.
		val joined =
			rig.copy(
				deformers =
					rig.deformers.map { deformer ->
						val bone = (deformer as? Deformer.Rotation)?.takeIf { candidate -> candidate.id == tip } ?: return@map deformer
						val grid = assertNotNull(bone.geometryGrid)
						bone.copy(geometryGrid = KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, RotationPivotForm(0f, -40f, 0f, 1f)) }))
					},
			)
		val session = editing(listOf(spine, tip), mapOf(spine to listOf(tail), tip to listOf(head)), joined)

		assertTrue(session.extrudeBones(area))

		assertEquals(listOf(DeformerId("spine_001")), session.meshSelection.value.owners.drop(2).map { owner -> (owner as ElementOwner.Bone).id }, "one new bone, from the tail")

		// Apart from the joint, the head grows its own.
		val apart = editing(listOf(spine, tip), mapOf(spine to listOf(tail), tip to listOf(head)))
		assertTrue(apart.extrudeBones(area))
		assertEquals(listOf(DeformerId("spine_001"), DeformerId("tip_001")), apart.meshSelection.value.owners.drop(2).map { owner -> (owner as ElementOwner.Bone).id })
		assertEquals(ElementOwner.Bone(DeformerId("tip_001")), apart.meshSelection.value.activeOwner, "the last one is active")
	}

	/** A chain extruded bone after bone counts up from the first bone's name, where suffixing each name would grow it. */
	@Test
	fun aChainCountsUpFromTheNameItStartedWith() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		assertTrue(session.extrudeBones(area))
		session.commitBoneRest(DeformerChange.ReshapeBone(listOf(DeformerId("spine_001")), ElementEditKind.Grab), session.model.value.copy(deformers = session.model.value.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == DeformerId("spine_001")) deformer.copy(length = 25f) else deformer }), 0)
		session.clearMeshOperator()

		assertTrue(session.extrudeBones(area), "the new tail is still selected")

		val second = boneOf(session, DeformerId("spine_002"))
		assertEquals(DeformerId("spine_001"), second.parent)
		assertEquals("spine.002", second.name)
		assertEquals(-25f, assertNotNull(second.geometryGrid).cells.single().form.originY, "on the tail of the bone before it, as long as that bone was dragged")
	}

	@Test
	fun withNoPointSelectedOrOutsideABoneSessionNothingIsExtruded() {
		val session = editing(listOf(spine), emptyMap())
		val model = session.model.value

		assertFalse(session.extrudeBones(area))
		assertSame(model, session.model.value)
		assertNull(session.activeMeshOperator.value, "and no Grab is latched")

		val inObjectMode = EditorSession(PoseBoneTestRig.model())
		inObjectMode.setSelection(Selection(setOf(SelectionTarget.Deformer(spine)), SelectionTarget.Deformer(spine)))
		assertFalse(inObjectMode.extrudeBones(area), "Object mode extrudes nothing")
	}

	/** A Grab that ends with nothing recorded takes the extrude back: the state before it, and nothing to redo. */
	@Test
	fun aCancelledMoveLeavesNoBoneAndNoStep() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val before = session.model.value
		val selectionBefore = session.meshSelection.value
		val stepsBefore = steps(session)
		assertTrue(session.extrudeBones(area))

		session.clearMeshOperator()

		assertSame(before, session.model.value, "no bone is left")
		assertEquals(selectionBefore, session.meshSelection.value, "the session is as it was, the tail it came from selected")
		assertEquals(stepsBefore, steps(session), "the step is gone")
		assertFalse(session.canRedo.value, "and there is nothing to redo")
		assertEquals(EditorMode.Edit, session.mode.value)
	}

	/** The move that lands the new tail is the extrude's own step, so no step ever holds a bone with no length. */
	@Test
	fun aLandedMoveIsTheExtrudesOwnStep() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val stepsBefore = steps(session)
		assertTrue(session.extrudeBones(area))
		val newId = DeformerId("spine_001")
		val extrudeLabel = session.historyView.value.steps.last().labelKey

		session.commitBoneRest(DeformerChange.ReshapeBone(listOf(newId), ElementEditKind.Grab), pulledTo(session.model.value, newId, 30f), 0)
		session.clearMeshOperator()

		assertEquals(30f, boneOf(session, newId).length)
		assertEquals(stepsBefore + 1, steps(session), "the extrude and its move are one step")
		assertEquals(extrudeLabel, session.historyView.value.steps.last().labelKey, "named for the extrude")
		session.undo()
		assertNull(session.model.value.deformerById[newId], "one undo takes the bone back")
		session.redo()
		assertEquals(30f, boneOf(session, newId).length, "and a redo brings it back at its length")
	}

	/** The strip registers on the extrude's step with the bone as it was born for its base, so a rerun pulls the tail out again. */
	@Test
	fun theStripAdjustsTheExtrudesOwnStepFromTheBoneAsBorn() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val stepsBefore = steps(session)
		assertTrue(session.extrudeBones(area))
		val newId = DeformerId("spine_001")
		session.commitBoneRest(DeformerChange.ReshapeBone(listOf(newId), ElementEditKind.Grab), pulledTo(session.model.value, newId, 30f), 0)

		val record = assertNotNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, area, emptyList()) { adjusted -> session.amendLastCommit(adjusted, pulledTo(adjusted.baseSnapshot.model, newId, 45f)) })
		assertEquals(0f, (record.baseSnapshot.model.deformerById[newId] as Deformer.Rotation).length, "a rerun starts from the bone as it was born")
		// The confirm registers the strip and then ends the gesture.
		session.clearMeshOperator()

		session.adjustLastOperation(emptyList())

		assertEquals(45f, boneOf(session, newId).length)
		assertEquals(stepsBefore + 1, steps(session), "still the one step")
		session.undo()
		assertNull(session.model.value.deformerById[newId], "which one undo takes back")
	}

	/** R and S are not taken during the pull: the new bone is one point, which neither would move.  A Grab pressed again carries it on. */
	@Test
	fun onlyAGrabCarriesThePullOn() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val before = session.model.value
		assertTrue(session.extrudeBones(area))

		for (kind in listOf(MeshOperatorKind.Rotate, MeshOperatorKind.Scale)) {
			session.beginMeshOperator(kind, area)
			assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind, "$kind is not taken")
		}

		session.beginMeshOperator(MeshOperatorKind.Grab, area)
		assertNotNull(session.model.value.deformerById[DeformerId("spine_001")], "the bone is still there")
		session.clearMeshOperator()
		assertSame(before, session.model.value, "and is taken back when the Grab ends with nothing recorded")
	}

	/** A cancelled extrude leaves the step before it the newest again, strip and all. */
	@Test
	fun aCancelledExtrudeGivesTheStepBeforeItItsStripBack() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		session.commitBoneRest(DeformerChange.ReshapeBone(listOf(spine), ElementEditKind.Grab), pulledTo(session.model.value, spine, boneOf(session, spine).length + 5f), 0)
		val record = assertNotNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, area, emptyList()) {})
		assertTrue(session.extrudeBones(area))
		assertNull(session.adjustableOperation.value, "the extrude's step takes the strip")

		session.clearMeshOperator()

		assertSame(record, session.adjustableOperation.value, "and gives it back when it is taken back")
	}

	@Test
	fun anUndoMidMoveTakesTheExtrudeBackWithNothingToRedo() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val before = session.model.value
		val stepsBefore = steps(session)
		assertTrue(session.extrudeBones(area))

		session.undo()

		assertSame(before, session.model.value)
		assertEquals(stepsBefore, steps(session), "the extrude is gone, and the step before it still stands")
		assertFalse(session.canRedo.value)
		assertNull(session.activeMeshOperator.value)
	}

	@Test
	fun leavingEditModeMidMoveLeavesNoBone() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val before = session.model.value
		val stepsBefore = steps(session)
		assertTrue(session.extrudeBones(area))

		session.setMode(EditorMode.Object)

		assertEquals(EditorMode.Object, session.mode.value)
		assertSame(before, session.model.value, "no bone is left behind")
		assertEquals(stepsBefore + 1, steps(session), "the mode switch is the one step recorded")
		assertFalse(session.canRedo.value)

		// The session is remembered as it stood before the extrude: back in Edit mode, the tail it came from is selected.
		session.setMode(EditorMode.Edit)
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine)), session.meshSelection.value.owners, "the session never held the bone")
		assertEquals(setOf<MeshElement>(tail), session.meshSelection.value.elementsOf(ElementOwner.Bone(spine)), "and the tail the extrude came from is selected again")
	}

	/** Another tool taking the pointer mid-move ends the gesture with nothing recorded, as a cancel does. */
	@Test
	fun armingAnotherToolMidMoveLeavesNoBone() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val before = session.model.value
		assertTrue(session.extrudeBones(area))

		session.beginBoxSelect(area)

		assertSame(before, session.model.value)
	}

	/**
	 * A step recorded mid-move with no command behind it, as a press in another area records one, makes the bone the
	 * history's: the gesture's end no longer takes it back.  A command ends the pull before it runs, which is the
	 * shell's to see to.
	 */
	@Test
	fun aStepRecordedMidMoveLeavesTheBoneToTheHistory() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		assertTrue(session.extrudeBones(area))
		val newId = DeformerId("spine_001")

		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Bone(newId) to setOf(head, tail))))
		session.clearMeshOperator()

		assertNotNull(session.model.value.deformerById[newId], "the gesture's end takes nothing back")

		// The step that was recorded is the one an undo takes back, as any other time: the extrude no longer waits.
		session.undo()
		assertEquals(setOf<MeshElement>(tail), session.meshSelection.value.elementsOf(ElementOwner.Bone(newId)), "the undo reaches the step recorded mid-move")
		assertNotNull(session.model.value.deformerById[newId], "and leaves the bone, which is the history's now")
		assertTrue(session.canRedo.value)
	}

	/**
	 * [model] with the bone [boneId] at [length], as a Grab of its tail along its own line leaves it.
	 *
	 * @param PuppetModel model  The model.
	 * @param DeformerId  boneId The bone.
	 * @param Float       length Its new length.
	 * @return PuppetModel The model with that bone lengthened.
	 */
	private fun pulledTo(model: PuppetModel, boneId: DeformerId, length: Float): PuppetModel =
		model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == boneId) deformer.copy(length = length) else deformer })
}