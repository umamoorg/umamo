package org.umamo.edit.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SessionTestModels.meshModel
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.mesh.extrudeBones
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.setMeshSelectMode
import org.umamo.runtime.model.DrawableId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for ToolArming.kt: the mode and selection guards between a command and a tool latch.
 */
class ToolArmingTest {
	private val envelopeKinds = listOf(MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff)

	/**
	 * A session over the bone rig with its spine selected.
	 *
	 * @return EditorSession The session, in Object mode.
	 */
	private fun spineSession(): EditorSession {
		val spine = SelectionTarget.Deformer(PoseBoneTestRig.spine)

		return EditorSession(PoseBoneTestRig.model()).apply { setSelection(Selection(setOf(spine), spine)) }
	}

	/** The scale of an envelope latches over a bone's selected points in Edit mode, and takes no axis and no halo. */
	@Test
	fun theScaleOfAnEnvelopeLatchesOverBonesAlone() {
		val session = spineSession()
		session.setProportionalEdit(ProportionalEditState(ProportionalFalloff.Smooth, 40f, connectedOnly = false))

		for (kind in envelopeKinds) {
			session.setMode(EditorMode.Edit)
			session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = emptyMap(), activeElement = null))
			session.beginMeshOperator(kind, "area-test")
			assertNull(session.activeMeshOperator.value, "$kind with no point selected")

			session.selectAllMeshElements()
			session.beginMeshOperator(kind, "area-test")
			assertEquals(kind, session.activeMeshOperator.value?.kind)
			assertFalse(session.meshOperatorTakesProportional(kind), "$kind takes no proportional weights")
			session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
			assertNull(session.axisConstraint.value, "$kind has no axis to lock")
			session.clearMeshOperator()

			session.beginUvOperator(kind, "area-test")
			assertNull(session.activeUvOperator.value, "$kind has no meaning over a UV editor")

			session.setMode(EditorMode.Pose)
			session.beginMeshOperator(kind, "area-test")
			assertNull(session.activeMeshOperator.value, "$kind in Pose mode")
			session.setMode(EditorMode.Object)
		}

		val overAMesh = EditorSession(meshModel())
		overAMesh.setMode(EditorMode.Edit)
		overAMesh.setMeshSelection(MeshSelectionOps.replace(overAMesh.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))

		for (kind in envelopeKinds) {
			overAMesh.beginMeshOperator(kind, "area-test")
			assertNull(overAMesh.activeMeshOperator.value, "$kind over a mesh")
			overAMesh.beginUvOperator(kind, "area-test")
			assertNull(overAMesh.activeUvOperator.value, "$kind over a mesh's UVs")
		}
	}

	/** An extruded bone still waiting on its move keeps the Grab that finishes it: its envelope has no length to follow. */
	@Test
	fun anExtrudeWaitingOnItsMoveKeepsItsGrab() {
		val session = spineSession()
		session.setMode(EditorMode.Edit)
		session.selectAllMeshElements()
		assertTrue(session.extrudeBones("area-test"), "precondition: the selected points extrude")

		for (kind in envelopeKinds) {
			session.beginMeshOperator(kind, "area-test")
			assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind, "$kind")
		}
	}

	/** Entering Edit auto-seeds the topmost editable drawable; a modal operator latches only with a non-empty selection. */
	@Test
	fun editModeSeedAndOperatorGuards() {
		val session = EditorSession(meshModel())

		// No active drawable and nothing remembered: Edit auto-selects the topmost editable drawable (d)
		// rather than opening an inert session, but the operator still no-ops with no elements selected.
		session.setMode(EditorMode.Edit)
		assertEquals(DrawableId("d"), session.meshSelection.value.activeDrawableId)
		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertNull(session.activeMeshOperator.value, "operator no-ops with an empty element selection")

		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))
		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind)
		session.clearMeshOperator()
		assertNull(session.activeMeshOperator.value)

		// An edge selection latches too - G / S / R moves the vertices the selected elements cover.
		session.setMeshSelectMode(MeshSelectMode.Edge)
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("d"), MeshElement.Edge.of(0, 1)))
		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind)
		session.clearMeshOperator()
	}

	/** Undo and Redo during a running transform cancel it and leave the history where it was. */
	@Test
	fun undoAndRedoDuringATransformCancelItAndWalkNothing() {
		val session = EditorSession(meshModel())
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)))
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(1)))
		val cursorBefore = session.historyView.value.cursor

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		session.undo()

		assertNull(session.activeMeshOperator.value, "the Grab is cancelled")
		assertEquals(cursorBefore, session.historyView.value.cursor, "and nothing is undone")

		session.undo()
		assertEquals(cursorBefore - 1, session.historyView.value.cursor, "with no transform running an undo is an undo")

		session.beginMeshOperator(MeshOperatorKind.Grab, "area-test")
		assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind, "precondition: the selection the undo left takes a Grab")
		session.redo()

		assertNull(session.activeMeshOperator.value, "a redo cancels it too")
		assertEquals(cursorBefore - 1, session.historyView.value.cursor, "and nothing is redone")
	}
}