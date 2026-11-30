package org.umamo.ui.workspace.spaces

import org.umamo.edit.EditorMode
import org.umamo.edit.SelectionTarget
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HEAD
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where a header shows its element controls (the select-mode buttons, proportional editing): wherever the session
 * selects elements, so not in Object mode and not while bones are posed whole.
 */
class ElementControlsRuleTest {
	@Test
	fun objectModeShowsNone() {
		val session = latticeRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART)))

		assertFalse(showsElementControls(session.mode.value, session.meshSelection.value))
	}

	@Test
	fun editModeShowsThem() {
		val session = latticeRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART)))
		session.toggleEditMode()

		assertEquals(EditorMode.Edit, session.mode.value)
		assertTrue(showsElementControls(session.mode.value, session.meshSelection.value))
	}

	@Test
	fun aPosedLatticeShowsThem() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_HEAD)))
		session.togglePoseMode()

		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(showsElementControls(session.mode.value, session.meshSelection.value))
	}

	@Test
	fun bonesPosedWholeShowNone() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_TURN)))
		session.togglePoseMode()

		assertEquals(EditorMode.Pose, session.mode.value)
		assertFalse(showsElementControls(session.mode.value, session.meshSelection.value))
	}
}