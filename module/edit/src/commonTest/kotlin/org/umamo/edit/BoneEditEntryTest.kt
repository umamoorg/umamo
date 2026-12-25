package org.umamo.edit

import org.umamo.edit.PoseBoneTestRig.late
import org.umamo.edit.PoseBoneTestRig.spine
import org.umamo.edit.PoseBoneTestRig.tip
import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.commitBoneRest
import org.umamo.edit.mesh.connectSelectedVertices
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.edit.mesh.mergeSelectedVertices
import org.umamo.edit.transform.IndividualOriginScope
import org.umamo.edit.transform.ModalCaptureSource
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.resolvePivotGroups
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins how Edit mode opens on bones: Tab on an active bone edits the selected bones the default pose draws, each as
 * its head and its tail, in vertex select mode whatever mode the session had, which comes back when the session
 * leaves them; a bone with nothing to edit refuses
 * with its reason; the element kit selects its two points, and Alt+Q's switch moves between bones; the select modes,
 * proportional editing, Vertex Slide, and the topology commands are refused; a bone's own pivot is its head; and an
 * edit of its rest commits as one step that reports the children it could not keep in place.
 */
class BoneEditEntryTest {
	private val head: MeshElement = MeshElement.Vertex(BONE_HEAD_VERTEX)
	private val tail: MeshElement = MeshElement.Vertex(BONE_TAIL_VERTEX)

	/**
	 * A session over the bone rig with [selected] selected, the last active, after Tab.
	 *
	 * @param List<SelectionTarget> selected The object selection.
	 * @return EditorSession The session.
	 */
	private fun tabInto(selected: List<SelectionTarget>): EditorSession {
		val session = EditorSession(PoseBoneTestRig.model())
		session.setSelection(Selection(selected.toSet(), selected.lastOrNull()))
		session.setMode(EditorMode.Edit)

		return session
	}

	private fun bone(boneId: DeformerId): SelectionTarget = SelectionTarget.Deformer(boneId)

	/**
	 * Selects [elements] of [owner] in [session], the last active.
	 *
	 * @param EditorSession     session  The session.
	 * @param ElementOwner      owner    The bone.
	 * @param List<MeshElement> elements Its points to select.
	 */
	private fun select(session: EditorSession, owner: ElementOwner, elements: List<MeshElement>) {
		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to elements.toSet()), activeElement = elements.lastOrNull()?.let { element -> ActiveMeshElement(owner, element) }))
	}

	@Test
	fun aBoneIsTwoPointsAndTheEdgeBetweenThem() {
		val topology = assertNotNull(PoseBoneTestRig.model().editTopologyOf(ElementOwner.Bone(spine)))

		assertEquals(2, topology.vertexCount)
		assertEquals(0, topology.faceCount)
		assertEquals(listOf(MeshElement.Edge.of(BONE_HEAD_VERTEX, BONE_TAIL_VERTEX)), topology.edges, "one edge, on no face")
		assertEquals(listOf(BONE_TAIL_VERTEX), topology.adjacency[BONE_HEAD_VERTEX].toList(), "which joins the head to the tail")
		assertNull(PoseBoneTestRig.model().editTopologyOf(ElementOwner.Bone(PoseLatticeTestRig.cage)), "a warp is not a bone")
	}

	@Test
	fun tabOnAnActiveBoneEditsTheSelectedBonesByTheirPoints() {
		val session = EditorSession(PoseBoneTestRig.model())
		val warp = SelectionTarget.Deformer(PoseLatticeTestRig.cage)
		session.setSelection(Selection(setOf(warp), warp))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(MeshSelectMode.Face)
		session.setMode(EditorMode.Object)
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode, "precondition: the session carries Face mode from a lattice")
		val selected = listOf(warp, bone(late), bone(tip), bone(spine))
		session.setSelection(Selection(selected.toSet(), selected.last()))

		session.setMode(EditorMode.Edit)

		assertEquals(EditorMode.Edit, session.mode.value)
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(tip), ElementOwner.Bone(spine)), session.meshSelection.value.owners, "the selected bones the default pose draws, not the warp or the bone it hides")
		assertEquals(ElementOwner.Bone(spine), session.meshSelection.value.activeOwner)
		assertTrue(session.meshSelection.value.editsBones)
		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode, "a bone selects by its points")

		session.selectAllMeshElements()
		assertEquals(setOf(head, tail), session.meshSelection.value.elementsOf(ElementOwner.Bone(spine)), "its head and its tail")
	}

	@Test
	fun leavingBonesReturnsTheSelectModeTheSessionHad() {
		val session = EditorSession(PoseBoneTestRig.model())
		val warp = SelectionTarget.Deformer(PoseLatticeTestRig.cage)
		session.setSelection(Selection(setOf(warp), warp))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(MeshSelectMode.Face)
		session.setMode(EditorMode.Object)
		session.setSelection(Selection(setOf(bone(spine)), bone(spine)))
		session.setMode(EditorMode.Edit)
		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode, "precondition: over the bone the session selects by points")

		session.setMode(EditorMode.Object)
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode, "the mode chosen before the bone comes back with the empty session")

		session.setSelection(Selection(setOf(warp), warp))
		session.setMode(EditorMode.Edit)
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode, "and the next lattice is edited in it")

		session.switchOwnerTo(bone(spine))
		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode)
		session.switchOwnerTo(bone(tip))
		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode, "from bone to bone it stays on points")
		session.switchOwnerTo(warp)
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode, "and Alt+Q back onto the lattice returns it too")
	}

	@Test
	fun aBoneTheDefaultPoseHidesRefusesWithItsReason() {
		val session = tabInto(listOf(bone(late)))

		assertEquals(EditorMode.Object, session.mode.value, "it stays in Object mode")
		assertEquals("notice.edit.boneHiddenAtRest", session.notice.value?.messageKey)
		assertEquals(NoticePlacement.NearCursor, session.notice.value?.placement)

		val rig = PoseBoneTestRig.model()
		val unkeyed = EditorSession(rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == spine) (deformer as Deformer.Rotation).copy(geometryGrid = null) else deformer }))
		unkeyed.setSelection(Selection(setOf(bone(spine)), bone(spine)))
		unkeyed.setMode(EditorMode.Edit)

		assertEquals(EditorMode.Object, unkeyed.mode.value)
		assertEquals("notice.edit.boneHasNoPivot", unkeyed.notice.value?.messageKey)
	}

	@Test
	fun theSelectModesAreRefusedOverBones() {
		val session = tabInto(listOf(bone(spine)))
		select(session, ElementOwner.Bone(spine), listOf(head, tail))
		val stepsBefore = session.historyView.value.steps.size

		session.setMeshSelectMode(MeshSelectMode.Edge)
		session.setMeshSelectMode(MeshSelectMode.Face)

		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode)
		assertEquals(stepsBefore, session.historyView.value.steps.size, "and record nothing")
	}

	@Test
	fun altQSwitchesBetweenBonesAndReturnsToTheirPoints() {
		val session = tabInto(listOf(bone(spine)))
		select(session, ElementOwner.Bone(spine), listOf(tail))

		session.switchOwnerTo(bone(tip))

		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(tip)), session.meshSelection.value.owners)
		assertEquals(SelectionOps.replace(bone(tip)), session.selection.value, "the object selection follows")

		session.switchOwnerTo(bone(spine))
		assertEquals(setOf(tail), session.meshSelection.value.elementsOf(ElementOwner.Bone(spine)), "with the points it had")

		session.switchOwnerTo(bone(late))
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine)), session.meshSelection.value.owners, "a bone the default pose hides is not switched onto")
	}

	@Test
	fun reenteringWithNothingSelectedReturnsToTheBone() {
		val session = tabInto(listOf(bone(spine)))
		session.setMode(EditorMode.Object)
		session.setSelection(Selection(emptySet(), null))

		session.setMode(EditorMode.Edit)

		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine)), session.meshSelection.value.owners, "the remembered bone, not the topmost drawable")
		assertEquals(SelectionOps.replace(bone(spine)), session.selection.value)
	}

	@Test
	fun aGestureOverBonesTakesNoProportionalWeightsAndNoSlide() {
		val session = tabInto(listOf(bone(spine)))
		select(session, ElementOwner.Bone(spine), listOf(tail))
		session.setProportionalEdit(DEFAULT_PROPORTIONAL_EDIT_STATE)

		session.beginMeshOperator(MeshOperatorKind.Grab, "area")
		assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind, "a Grab latches")
		assertTrue(!session.meshOperatorTakesProportional(MeshOperatorKind.Grab), "with no halo")

		session.clearMeshOperator()
		session.beginMeshOperator(MeshOperatorKind.VertexSlide, "area")
		assertNull(session.activeMeshOperator.value, "a slide does not")
		assertNull(session.notice.value, "and says nothing: Vertex Slide is unavailable over bones")
	}

	/**
	 * A bone's two points cannot be merged or connected; it is added to by an extrude or a whole-bone duplicate.  The
	 * commands are unavailable there, so an edit run all the same says nothing.
	 */
	@Test
	fun topologyCommandsRefuseOnABone() {
		val session = tabInto(listOf(bone(spine)))
		session.selectAllMeshElements()
		val before = session.model.value
		val commands =
			listOf<(EditorSession) -> Unit>(
				{ edited -> edited.mergeSelectedVertices(MergeTarget.AtCenter) },
				{ edited -> edited.connectSelectedVertices() },
			)

		for (command in commands) {
			session.clearNotice(session.notice.value?.serial ?: 0L)
			command(session)

			assertSame(before, session.model.value, "the bone keeps its two points")
			assertNull(session.notice.value, "with no notice")
		}
	}

	/** Under Individual Origins a bone's points turn and scale about its head, whichever of them move. */
	@Test
	fun aBonesOwnPivotIsItsHead() {
		val positions = floatArrayOf(10f, -20f, 10f, 20f)
		val tailAlone = ModalCaptureSource(ElementOwner.Bone(spine), positions, ElementTopology.ofBone(), setOf(BONE_TAIL_VERTEX))

		val individual = assertNotNull(resolvePivotGroups(listOf(tailAlone), TransformPivotMode.IndividualOrigins, IndividualOriginScope.ConnectivityIsland, activeAnchor = null, cursorAnchor = null))
		val group = individual.groupsByOwner.getValue(ElementOwner.Bone(spine)).single()
		assertEquals(10f to -20f, group.pivotX to group.pivotY, "the head, though the tail alone moves")

		val median = assertNotNull(resolvePivotGroups(listOf(tailAlone), TransformPivotMode.MedianPoint, IndividualOriginScope.ConnectivityIsland, activeAnchor = null, cursorAnchor = null))
		val shared = median.groupsByOwner.getValue(ElementOwner.Bone(spine)).single()
		assertEquals(10f to 20f, shared.pivotX to shared.pivotY, "the Median Point is the moving points' own")
	}

	@Test
	fun anEditOfABonesRestIsOneStepThatReportsTheChildrenItMoved() {
		val session = tabInto(listOf(bone(spine)))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val edited = before.copy(deformers = before.deformers.map { deformer -> if (deformer.id == spine) (deformer as Deformer.Rotation).copy(length = 55f) else deformer })

		session.commitBoneRest(DeformerChange.ReshapeBone(listOf(spine), ElementEditKind.Scale), edited, unconvertedCount = 2)

		assertSame(edited, session.model.value)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.bone.scale", session.historyView.value.steps.last().labelKey)
		assertEquals("notice.edit.boneChildrenMoved", session.notice.value?.messageKey)
		assertEquals(listOf("2"), session.notice.value?.arguments)

		session.clearNotice(session.notice.value?.serial ?: 0L)
		session.commitBoneRest(DeformerChange.ReshapeBone(listOf(spine), ElementEditKind.Grab), edited, unconvertedCount = 2)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "an edit that changes nothing records nothing")
		assertNull(session.notice.value, "and reports nothing")
		assertEquals("change.bone.move", DeformerChange.ReshapeBone(listOf(spine), ElementEditKind.Grab).labelKey)
		assertEquals("change.bone.rotate", DeformerChange.ReshapeBone(listOf(spine), ElementEditKind.Rotate).labelKey)
		assertEquals(listOf(spine), session.meshSelection.value.boneIds)
		assertEquals(parameterP, session.model.value.parameters.first().id, "the rig is untouched otherwise")
	}
}