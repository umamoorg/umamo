package org.umamo.edit

import org.umamo.edit.SessionTestModels.meshModel
import org.umamo.edit.SessionTestModels.model
import org.umamo.edit.SessionTestModels.twoMeshModel
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for SelectionEdits.kt: the select-mode switch, the hierarchy expansion of Select All, and the Alt+Q
 * switch of the edited mesh with its per-mesh element memory.
 */
class SelectionEditsTest {
	/**
	 * Alt+Q's switch moves the OBJECT selection with the edit session in ONE undo step, and the
	 * per-mesh element memory restores each mesh's selection when the session returns to it.
	 */
	@Test
	fun switchEditOwnerSyncsObjectSelectionAndRemembersElementsPerMesh() {
		val session = EditorSession(twoMeshModel())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("a"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("a"), MeshElement.Vertex(1)))

		val stepsBefore = session.historyView.value.steps.size
		session.switchEditOwner(ElementOwner.Drawable(DrawableId("b")))
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "the switch is one undo step")
		assertEquals(listOf(DrawableId("b")), session.meshSelection.value.drawableIds, "the edit session moved to b")
		assertEquals(
			SelectionTarget.Drawable(DrawableId("b")),
			session.selection.value.active,
			"the object selection follows the switch (tabbing out keeps b)",
		)

		// Switching back restores a's remembered element selection (the per-mesh memory).
		session.switchEditOwner(ElementOwner.Drawable(DrawableId("a")))
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(1)), session.meshSelection.value.elementsOf(DrawableId("a")), "a's elements return")

		// One undo rewinds the whole switch - BOTH selections together, never torn across two steps.
		session.undo()
		assertEquals(listOf(DrawableId("b")), session.meshSelection.value.drawableIds, "undo returns the session to b")
		assertEquals(SelectionTarget.Drawable(DrawableId("b")), session.selection.value.active, "undo returns the object selection with it")
	}

	/**
	 * In an Edit session over two meshes, a click on the other mesh makes it the object selection's active item in
	 * the click's own undo step, so the panels that show the active item show the mesh being worked on.  A click
	 * on the mesh that is active already changes the element selection alone, and the mesh last clicked is the one
	 * the next session falls back on.
	 */
	@Test
	fun aClickOnAnotherMeshOfTheSessionMakesItTheActiveItem() {
		val session = EditorSession(twoMeshModel())
		val first = SelectionTarget.Drawable(DrawableId("a"))
		val second = SelectionTarget.Drawable(DrawableId("b"))
		session.setSelection(Selection(setOf(first, second), first))
		session.setMode(EditorMode.Edit)

		assertEquals(DrawableId("a"), session.meshSelection.value.activeDrawableId, "the session opens on the active item")

		val stepsBefore = session.historyView.value.steps.size
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("b"), MeshElement.Vertex(0)))

		assertEquals(second, session.selection.value.active, "the clicked mesh is the active item")
		assertEquals(setOf<SelectionTarget>(first, second), session.selection.value.targets, "and both stay selected")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "in the click's own step")

		val followed = session.selection.value
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("b"), MeshElement.Vertex(1)))

		assertTrue(session.selection.value === followed, "a click on the active mesh leaves the object selection as it is")

		session.undo()
		session.undo()

		assertEquals(first, session.selection.value.active, "undoing the click takes the active item back with it")
		assertEquals(DrawableId("a"), session.meshSelection.value.activeDrawableId)

		// An item made active from outside the session gives way at the next gesture on the session's mesh.
		session.redo()
		session.setSelection(Selection(setOf(first, second), first))
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, DrawableId("b"), MeshElement.Vertex(2)))

		assertEquals(second, session.selection.value.active)

		// So does a selection that lost the mesh, as a click on another row of the Outliner leaves it.
		session.setSelection(SelectionOps.replace(first))
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("b"), MeshElement.Vertex(0)))

		assertEquals(Selection(setOf(first, second), second), session.selection.value, "the mesh is selected again, and active")

		// Leaving the mode keeps the mesh last clicked as the active item, and with nothing selected the next session
		// opens on it.
		session.toggleEditMode()

		assertEquals(EditorMode.Object, session.mode.value)
		assertEquals(second, session.selection.value.active)

		session.setSelection(SelectionOps.clear())
		session.setMode(EditorMode.Edit)

		assertEquals(DrawableId("b"), session.meshSelection.value.activeDrawableId)
	}

	/**
	 * An item made active from outside the viewport, as a click on its Outliner row makes it, becomes the session's
	 * active mesh in the same undo step when the session holds it.  One the session does not hold changes what is
	 * selected and nothing of the session.
	 */
	@Test
	fun anItemMadeActiveOutsideTheViewportBecomesTheSessionsActiveMesh() {
		val session = EditorSession(twoMeshModel())
		val first = SelectionTarget.Drawable(DrawableId("a"))
		val second = SelectionTarget.Drawable(DrawableId("b"))
		session.setSelection(Selection(setOf(first, second), first))
		session.setMode(EditorMode.Edit)
		val stepsBefore = session.historyView.value.steps.size

		session.setSelection(SelectionOps.replace(second))

		assertEquals(DrawableId("b"), session.meshSelection.value.activeDrawableId, "the session works on the row that was clicked")
		assertEquals(listOf(DrawableId("a"), DrawableId("b")), session.meshSelection.value.drawableIds, "and still holds both meshes")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "in the click's own step")

		session.undo()

		assertEquals(DrawableId("a"), session.meshSelection.value.activeDrawableId, "undo takes the session's active mesh back with the selection")
		assertEquals(first, session.selection.value.active)

		val alone = EditorSession(twoMeshModel())
		alone.setSelection(SelectionOps.replace(first))
		alone.setMode(EditorMode.Edit)
		alone.setSelection(SelectionOps.replace(second))

		assertEquals(second, alone.selection.value.active)
		assertEquals(DrawableId("a"), alone.meshSelection.value.activeDrawableId, "a mesh the session does not hold is not its active one")
		assertEquals(listOf(DrawableId("a")), alone.meshSelection.value.drawableIds)
	}

	/**
	 * A select-mode switch converts the selection (Blender's derive-up / flush-down), is one undo step
	 * labeled "change.mesh.selectMode", and no-ops outside Edit mode or when already in the requested mode.
	 */
	@Test
	fun selectModeSwitchConvertsAndIsUndoable() {
		val session = EditorSession(meshModel())
		session.setMeshSelectMode(MeshSelectMode.Edge)
		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode, "no-op outside Edit mode")

		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(
			MeshSelectionOps.add(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)), DrawableId("d"), MeshElement.Vertex(1)),
		)

		val stepsBefore = session.historyView.value.steps.size
		session.setMeshSelectMode(MeshSelectMode.Edge)
		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Edge(0, 1)), session.meshSelection.value.elementsOf(DrawableId("d")), "both-endpoint edge derives")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "the switch is exactly one undo step")
		assertEquals("change.mesh.selectMode", session.historyView.value.steps.last().labelKey)
		assertFalse(session.dirty.value, "a select-mode switch never dirties the document")

		session.setMeshSelectMode(MeshSelectMode.Edge)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "a same-mode switch records nothing")

		session.undo()
		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)), session.meshSelection.value.elementsOf(DrawableId("d")))

		session.redo()
		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Edge(0, 1)), session.meshSelection.value.elementsOf(DrawableId("d")))
	}

	/**
	 * The select mode is session-wide: a Tab out to Object mode and back keeps it with nothing selected, and undoing
	 * the switch to Object mode returns to Edit mode in it.
	 */
	@Test
	fun selectModeSurvivesARoundTripThroughObjectMode() {
		val session = EditorSession(twoMeshModel())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("a"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(MeshSelectMode.Edge)

		session.toggleEditMode()
		assertEquals(EditorMode.Object, session.mode.value)
		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode, "Object mode's empty session holds it")

		session.toggleEditMode()
		assertEquals(EditorMode.Edit, session.mode.value)
		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode, "re-entering Edit selects in it")

		session.undo()
		session.undo()
		assertEquals(EditorMode.Edit, session.mode.value)
		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode, "undoing the switch to Object keeps it")
	}

	/** Alt+Q onto a mesh that has never been edited keeps the select mode rather than falling back to vertices. */
	@Test
	fun switchEditOwnerKeepsTheSelectModeOnAnUnvisitedMesh() {
		val session = EditorSession(twoMeshModel())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("a"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(MeshSelectMode.Face)

		session.switchEditOwner(ElementOwner.Drawable(DrawableId("b")))

		assertEquals(listOf(DrawableId("b")), session.meshSelection.value.drawableIds)
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode)
	}

	/**
	 * A mesh's remembered elements return in the select mode current at the switch, converted from the mode they were
	 * stashed in, so the selection never mixes domains.
	 */
	@Test
	fun switchEditOwnerConvertsRememberedElementsIntoTheCurrentMode() {
		val session = EditorSession(twoMeshModel())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("a"))))
		session.setMode(EditorMode.Edit)
		var selected = session.meshSelection.value

		for (vertexIndex in 0..2) {
			selected = MeshSelectionOps.add(selected, DrawableId("a"), MeshElement.Vertex(vertexIndex))
		}

		session.setMeshSelection(selected)
		session.switchEditOwner(ElementOwner.Drawable(DrawableId("b")))
		session.setMeshSelectMode(MeshSelectMode.Face)

		session.switchEditOwner(ElementOwner.Drawable(DrawableId("a")))

		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Face(0)), session.meshSelection.value.elementsOf(DrawableId("a")), "the vertices derive their face")
	}

	/** switchEditOwner re-seeds the Edit session onto one mesh as an undoable selection step. */
	@Test
	fun switchEditOwnerReseedsTheSession() {
		val model =
			meshModel().let { base ->
				base.copy(drawables = base.drawables + base.drawables.first().copy(id = DrawableId("d2"), name = "d2"))
			}
		val session = EditorSession(model)
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))
		session.setMode(EditorMode.Edit)
		assertEquals(listOf(DrawableId("d")), session.meshSelection.value.drawableIds)

		session.switchEditOwner(ElementOwner.Drawable(DrawableId("d2")))
		assertEquals(listOf(DrawableId("d2")), session.meshSelection.value.drawableIds, "the session re-seeds onto the target")
		assertEquals(DrawableId("d2"), session.meshSelection.value.activeDrawableId)

		session.undo()
		assertEquals(listOf(DrawableId("d")), session.meshSelection.value.drawableIds, "the switch is one undoable step")

		// A mesh-less or unknown drawable refuses the switch.
		session.switchEditOwner(ElementOwner.Drawable(DrawableId("missing")))
		assertEquals(listOf(DrawableId("d")), session.meshSelection.value.drawableIds)
	}

	/**
	 * selectHierarchy expands a part to its outliner subtree (descendant parts + their drawables) and
	 * leaves a drawable-only selection unchanged (a leaf's subtree is itself).
	 */
	@Test
	fun selectHierarchyExpandsPartSubtrees() {
		val fixture = model() // part a holds drawable d; part b is empty.
		val partTarget = SelectionTarget.Part(PartId("a"))
		val expanded = SelectionOps.selectHierarchy(Selection(setOf(partTarget), partTarget), fixture)
		assertEquals(
			setOf<SelectionTarget>(partTarget, SelectionTarget.Drawable(DrawableId("d"))),
			expanded.targets,
			"the part's subtree (itself + its drawable) is selected",
		)
		assertEquals(partTarget, expanded.active, "the original active target is kept")

		val leaf = SelectionTarget.Drawable(DrawableId("d"))
		val unchanged = SelectionOps.selectHierarchy(Selection(setOf(leaf), leaf), fixture)
		assertEquals(setOf<SelectionTarget>(leaf), unchanged.targets, "a drawable expands to just itself")

		assertTrue(SelectionOps.selectHierarchy(Selection(), fixture).isEmpty, "an empty selection stays empty")
	}
}