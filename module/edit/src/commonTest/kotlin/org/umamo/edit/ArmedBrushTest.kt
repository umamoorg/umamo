package org.umamo.edit

import org.umamo.edit.PoseLatticeTestRig.art
import org.umamo.edit.PoseLatticeTestRig.cage
import org.umamo.edit.PoseLatticeTestRig.turn
import org.umamo.edit.SessionTestModels.twoMeshModel
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.beginUvOperator
import org.umamo.edit.transform.brushArmedIn
import org.umamo.edit.transform.toggleBrush
import org.umamo.runtime.model.ElementOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Viewport where the brush is armed. */
private const val BRUSH_AREA = "area-brush"

/** Secondary viewport with no armed brush. */
private const val OTHER_AREA = "area-other"

/**
 * Tests armed brush lifetime across other tools, undo/redo, and target switches until disarmed, its viewport closes,
 * or the session leaves a brushable target.
 */
class ArmedBrushTest {
	private val grabBrush = ArmedBrush(BrushKind.Grab, BRUSH_AREA)

	/** The Grab brush as a UV editor arms it. */
	private val uvGrabBrush = ArmedBrush(BrushKind.Grab, BRUSH_AREA, editsUvs = true)

	/**
	 * Creates an Edit-mode session over the lattice rig with [target] active and all elements selected.
	 *
	 * @param SelectionTarget target The target to edit.
	 * @return EditorSession The configured session.
	 */
	private fun editing(target: SelectionTarget): EditorSession {
		val session = EditorSession(PoseLatticeTestRig.model())
		session.setSelection(Selection(setOf(target), target))
		session.setMode(EditorMode.Edit)
		assertEquals(EditorMode.Edit, session.mode.value, "precondition: the target can be edited")
		session.selectAllMeshElements()

		return session
	}

	/**
	 * Creates a session editing the rig's mesh with the Grab brush armed.
	 *
	 * @return EditorSession The configured session.
	 */
	private fun brushing(): EditorSession {
		val session = editing(SelectionTarget.Drawable(art))
		session.beginBrush(BrushKind.Grab, BRUSH_AREA)
		assertEquals(grabBrush, session.armedBrush.value, "precondition: the brush is armed")

		return session
	}

	@Test
	fun aBrushIsArmedOnlyWhereItHasSomethingToEdit() {
		val inObjectMode = EditorSession(PoseLatticeTestRig.model())
		inObjectMode.beginBrush(BrushKind.Grab, BRUSH_AREA)
		assertNull(inObjectMode.armedBrush.value, "Object mode has no points to brush")

		val onBones = editing(SelectionTarget.Deformer(turn))
		assertTrue(onBones.meshSelection.value.editsBones, "precondition: a bone session")
		onBones.beginBrush(BrushKind.Grab, BRUSH_AREA)
		assertNull(onBones.armedBrush.value, "nor has a bone")

		val posingBones = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(turn)))
		posingBones.beginBrush(BrushKind.Grab, BRUSH_AREA)
		assertNull(posingBones.armedBrush.value, "nor a pose of whole bones")

		for (session in listOf(editing(SelectionTarget.Drawable(art)), editing(SelectionTarget.Deformer(cage)), PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(cage))))) {
			session.beginBrush(BrushKind.Grab, BRUSH_AREA)
			assertEquals(grabBrush, session.armedBrush.value, "${session.mode.value} mode over ${session.meshSelection.value.owners}")
		}
	}

	@Test
	fun aBrushOverUvsIsArmedOnlyWhileMeshesAreEdited() {
		val inObjectMode = EditorSession(PoseLatticeTestRig.model())
		val onLattice = editing(SelectionTarget.Deformer(cage))
		val onBone = editing(SelectionTarget.Deformer(turn))
		val posing = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(cage)))

		for ((name, session) in listOf("Object mode" to inObjectMode, "a lattice" to onLattice, "a bone" to onBone, "a posed lattice" to posing)) {
			session.beginBrush(BrushKind.Grab, BRUSH_AREA, editsUvs = true)
			assertNull(session.armedBrush.value, "$name has no UVs to brush")
		}

		val onMesh = editing(SelectionTarget.Drawable(art))
		onMesh.beginBrush(BrushKind.Grab, BRUSH_AREA, editsUvs = true)
		assertEquals(uvGrabBrush, onMesh.armedBrush.value)
		onMesh.toggleBrush(BrushKind.Grab, BRUSH_AREA, editsUvs = true)
		assertNull(onMesh.armedBrush.value)
	}

	@Test
	fun leavingTheMeshPutsABrushOverUvsDown() {
		val leaveMesh =
			listOf<Pair<String, (EditorSession) -> Unit>>(
				"Object mode" to { session -> session.toggleEditMode() },
				"a lattice" to { session -> session.switchEditOwner(ElementOwner.Deformer(cage)) },
				"a bone" to { session -> session.switchEditOwner(ElementOwner.Bone(turn)) },
				"Pose mode" to { session -> session.setMode(EditorMode.Pose) },
			)

		for ((name, leave) in leaveMesh) {
			val session = editing(SelectionTarget.Drawable(art))
			session.beginBrush(BrushKind.Grab, BRUSH_AREA, editsUvs = true)
			assertEquals(uvGrabBrush, session.armedBrush.value, "precondition: the brush is armed before $name")
			val before = session.mode.value to session.meshSelection.value.owners

			leave(session)

			assertNotEquals(before, session.mode.value to session.meshSelection.value.owners, "precondition: the session is on $name")
			assertNull(session.armedBrush.value, name)
		}
	}

	@Test
	fun anUndoOntoALatticePutsDownABrushOverUvsAlone() {
		for (editsUvs in listOf(false, true)) {
			val session = editing(SelectionTarget.Deformer(cage))
			session.switchEditOwner(ElementOwner.Drawable(art))
			session.beginBrush(BrushKind.Grab, BRUSH_AREA, editsUvs)
			assertNotNull(session.armedBrush.value, "precondition: the brush is armed over the mesh")

			session.undo()

			assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(cage)), session.meshSelection.value.owners, "precondition: the undo is back on the lattice")
			assertEquals(if (editsUvs) null else grabBrush, session.armedBrush.value)
		}
	}

	@Test
	fun aBrushOverUvsIsStillArmedAfterSwitchingToAnotherMeshAndAfterAnUndo() {
		val session = EditorSession(twoMeshModel())
		val (first, second) = session.model.value.drawables.map { drawable -> drawable.id }
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(first)), SelectionTarget.Drawable(first)))
		session.setMode(EditorMode.Edit)
		session.beginBrush(BrushKind.Grab, BRUSH_AREA, editsUvs = true)

		session.switchEditOwner(ElementOwner.Drawable(second))
		assertEquals(uvGrabBrush, session.armedBrush.value)

		session.undo()
		assertEquals(listOf<ElementOwner>(ElementOwner.Drawable(first)), session.meshSelection.value.owners, "precondition: the undo is back on the first mesh")
		assertEquals(uvGrabBrush, session.armedBrush.value)
	}

	@Test
	fun armingABrushReplacesTheOneArmedAndEndsTheRunningTool() {
		val session = brushing()

		session.beginBrush(BrushKind.Relax, OTHER_AREA)
		assertEquals(ArmedBrush(BrushKind.Relax, OTHER_AREA), session.armedBrush.value)
		assertFalse(session.brushArmedIn(BRUSH_AREA))
		assertTrue(session.brushArmedIn(OTHER_AREA))

		session.beginCircleSelect(OTHER_AREA)
		session.beginBrush(BrushKind.Grab, BRUSH_AREA)
		assertNull(session.activeSelectTool.value)

		session.armZoomRegion(BRUSH_AREA)
		session.beginBrush(BrushKind.Push, BRUSH_AREA)
		assertNull(session.zoomRegionArmedArea.value)
	}

	@Test
	fun aBrushArmedAgainIsPutDownWhereItIsArmed() {
		val session = editing(SelectionTarget.Drawable(art))

		session.toggleBrush(BrushKind.Grab, BRUSH_AREA)
		assertEquals(grabBrush, session.armedBrush.value)

		session.toggleBrush(BrushKind.Grab, OTHER_AREA)
		assertEquals(ArmedBrush(BrushKind.Grab, OTHER_AREA), session.armedBrush.value, "over another viewport it moves there")

		session.toggleBrush(BrushKind.Push, OTHER_AREA)
		assertEquals(ArmedBrush(BrushKind.Push, OTHER_AREA), session.armedBrush.value, "another brush takes its place")

		session.toggleBrush(BrushKind.Push, OTHER_AREA)
		assertNull(session.armedBrush.value)
	}

	@Test
	fun aBrushUnderAnotherToolIsTakenUpAgainBeforeItIsPutDown() {
		val otherTools =
			listOf<Pair<String, (EditorSession) -> Unit>>(
				"Circle Select" to { session -> session.beginCircleSelect(BRUSH_AREA) },
				"Box Select" to { session -> session.beginBoxSelect(BRUSH_AREA) },
				"Circle Select in another viewport" to { session -> session.beginCircleSelect(OTHER_AREA) },
				"Zoom Region" to { session -> session.armZoomRegion(BRUSH_AREA) },
			)

		for ((name, arm) in otherTools) {
			val session = brushing()
			arm(session)
			assertTrue(session.activeSelectTool.value != null || session.zoomRegionArmedArea.value != null, "precondition: $name is up")

			session.toggleBrush(BrushKind.Grab, BRUSH_AREA)
			assertEquals(grabBrush, session.armedBrush.value, name)
			assertNull(session.activeSelectTool.value, name)
			assertNull(session.zoomRegionArmedArea.value, name)

			session.toggleBrush(BrushKind.Grab, BRUSH_AREA)
			assertNull(session.armedBrush.value, name)
		}
	}

	@Test
	fun aHeldStrokeIsAViewportGesture() {
		val session = brushing()

		session.setBrushStrokeRunning(true)
		assertTrue(session.brushStrokeRunning.value)
		assertTrue(session.viewportGestureActive.value)
		assertFalse(session.isQuiescent)

		session.setBrushStrokeRunning(false)
		assertFalse(session.brushStrokeRunning.value)
		assertFalse(session.viewportGestureActive.value)

		session.setBrushStrokeRunning(true)
		session.toggleEditMode()
		assertEquals(EditorMode.Object, session.mode.value)
		assertFalse(session.brushStrokeRunning.value, "leaving the mode ends the stroke")
		assertFalse(session.viewportGestureActive.value)
	}

	@Test
	fun aBrushIsStillArmedAfterOtherToolsRunOverIt() {
		val session = brushing()

		session.beginBoxSelect(BRUSH_AREA)
		assertNotNull(session.activeSelectTool.value, "a box is allowed over a brush")
		assertEquals(grabBrush, session.armedBrush.value)
		session.clearSelectTool()

		session.armZoomRegion(BRUSH_AREA)
		assertEquals(BRUSH_AREA, session.zoomRegionArmedArea.value, "and so is Zoom Region")
		session.disarmZoomRegion()

		session.beginMeshOperator(MeshOperatorKind.Grab, OTHER_AREA)
		assertEquals(OTHER_AREA, session.activeMeshOperator.value?.areaId, "and a transform in another viewport")
		session.clearMeshOperator()

		assertEquals(grabBrush, session.armedBrush.value)
	}

	@Test
	fun aBrushIsStillArmedAfterAnUndoAndARedo() {
		val session = brushing()
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, art, MeshElement.Vertex(0)))

		session.undo()
		assertEquals(EditorMode.Edit, session.mode.value, "precondition: the undo stays in Edit mode")
		assertEquals(grabBrush, session.armedBrush.value)

		session.redo()
		assertEquals(grabBrush, session.armedBrush.value)
	}

	@Test
	fun aBrushIsStillArmedAfterSwitchingToAnotherMesh() {
		val session = EditorSession(twoMeshModel())
		val (first, second) = session.model.value.drawables.map { drawable -> drawable.id }
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(first)), SelectionTarget.Drawable(first)))
		session.setMode(EditorMode.Edit)
		session.beginBrush(BrushKind.Grab, BRUSH_AREA)

		session.switchEditOwner(ElementOwner.Drawable(second))

		assertEquals(listOf<ElementOwner>(ElementOwner.Drawable(second)), session.meshSelection.value.owners)
		assertEquals(grabBrush, session.armedBrush.value)
	}

	@Test
	fun aBrushIsStillArmedWhenALatticeGoesFromEditToPose() {
		val session = editing(SelectionTarget.Deformer(cage))
		session.beginBrush(BrushKind.Grab, BRUSH_AREA)

		session.setMode(EditorMode.Pose)

		assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(cage)), session.meshSelection.value.owners, "precondition: the lattice is being posed")
		assertEquals(grabBrush, session.armedBrush.value)
	}

	@Test
	fun leavingForObjectModePutsTheBrushDown() {
		val session = brushing()

		session.toggleEditMode()

		assertEquals(EditorMode.Object, session.mode.value)
		assertNull(session.armedBrush.value)
	}

	@Test
	fun anUndoIntoObjectModePutsTheBrushDown() {
		val session = EditorSession(PoseLatticeTestRig.model())
		val target = SelectionTarget.Drawable(art)
		session.setSelection(Selection(setOf(target), target))
		session.setMode(EditorMode.Edit)
		session.beginBrush(BrushKind.Grab, BRUSH_AREA)

		session.undo()

		assertEquals(EditorMode.Object, session.mode.value, "precondition: the undo leaves Edit mode")
		assertNull(session.armedBrush.value)
	}

	@Test
	fun anUndoOntoBonesPutsTheBrushDown() {
		val session = editing(SelectionTarget.Deformer(turn))
		session.switchEditOwner(ElementOwner.Drawable(art))
		assertFalse(session.meshSelection.value.editsBones, "precondition: the switch left the bone")
		session.beginBrush(BrushKind.Grab, BRUSH_AREA)
		assertEquals(grabBrush, session.armedBrush.value)

		session.undo()

		assertEquals(EditorMode.Edit, session.mode.value)
		assertTrue(session.meshSelection.value.editsBones, "precondition: the undo is back on the bone")
		assertNull(session.armedBrush.value)
	}

	@Test
	fun switchingAPoseToABonePutsTheBrushDown() {
		val session = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(cage)))
		session.beginBrush(BrushKind.Grab, BRUSH_AREA)

		session.switchPoseToBone(turn)

		assertTrue(session.meshSelection.value.owners.isEmpty(), "precondition: bones are posed whole")
		assertNull(session.armedBrush.value)
	}

	@Test
	fun closingItsViewportPutsTheBrushDownAndClosingAnotherDoesNot() {
		val session = brushing()

		assertFalse(session.releaseArea(OTHER_AREA))
		assertEquals(grabBrush, session.armedBrush.value)

		assertFalse(session.releaseArea(BRUSH_AREA), "a brush is not a running operator")
		assertNull(session.armedBrush.value)
	}

	@Test
	fun aTransformIsHeldBackInTheBrushsViewportAlone() {
		val session = brushing()
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, art, MeshElement.Vertex(0)))
		val stepCount = session.historyView.value.steps.size

		for (kind in listOf(MeshOperatorKind.Grab, MeshOperatorKind.Scale, MeshOperatorKind.Rotate, MeshOperatorKind.VertexSlide)) {
			session.beginMeshOperator(kind, BRUSH_AREA)
			assertNull(session.activeMeshOperator.value, "$kind under the brush")
			assertNull(session.notice.value, "$kind says nothing")

			session.beginMeshOperator(kind, OTHER_AREA)
			assertEquals(ActiveOperator(kind, OTHER_AREA), session.activeMeshOperator.value, "$kind in another viewport")
			session.clearMeshOperator()
			assertEquals(grabBrush, session.armedBrush.value, "the brush after $kind in another viewport")
		}

		assertEquals(stepCount, session.historyView.value.steps.size, "no step was recorded")
		session.clearBrush()
		session.beginMeshOperator(MeshOperatorKind.Grab, BRUSH_AREA)
		assertNotNull(session.activeMeshOperator.value, "with the brush down the transform runs again")
	}

	@Test
	fun aUvTransformIsHeldBackInTheBrushsEditorAlone() {
		val session = editing(SelectionTarget.Drawable(art))
		session.beginBrush(BrushKind.Grab, BRUSH_AREA, editsUvs = true)
		val stepCount = session.historyView.value.steps.size

		for (kind in listOf(MeshOperatorKind.Grab, MeshOperatorKind.Scale, MeshOperatorKind.Rotate)) {
			session.beginUvOperator(kind, BRUSH_AREA)
			assertNull(session.activeUvOperator.value, "$kind under the brush")
			assertNull(session.notice.value, "$kind says nothing")

			session.beginUvOperator(kind, OTHER_AREA)
			assertEquals(ActiveOperator(kind, OTHER_AREA), session.activeUvOperator.value, "$kind in another UV editor")
			session.clearUvOperator()

			session.beginMeshOperator(kind, OTHER_AREA)
			assertEquals(ActiveOperator(kind, OTHER_AREA), session.activeMeshOperator.value, "$kind in a viewport")
			session.clearMeshOperator()
			assertEquals(uvGrabBrush, session.armedBrush.value, "the brush after $kind elsewhere")
		}

		assertEquals(stepCount, session.historyView.value.steps.size, "no step was recorded")
		session.clearBrush()
		session.beginUvOperator(MeshOperatorKind.Grab, BRUSH_AREA)
		assertNotNull(session.activeUvOperator.value, "with the brush down the transform runs again")
	}

	@Test
	fun anArmedBrushLeavesTheSessionIdle() {
		val session = brushing()

		assertTrue(session.isQuiescent, "a watched file still reloads while a brush is armed")
	}

	@Test
	fun armingABrushRecordsNoStep() {
		val session = editing(SelectionTarget.Drawable(art))
		val before = session.historyView.value

		session.beginBrush(BrushKind.Grab, BRUSH_AREA)
		session.clearBrush()

		assertSame(before, session.historyView.value)
		assertNull(session.armedBrush.value)
	}
}