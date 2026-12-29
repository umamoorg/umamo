package org.umamo.edit.structure

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SessionTestModels.deleteModel
import org.umamo.edit.SessionTestModels.model
import org.umamo.edit.subtreeTargets
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies session-level target toggles (rename, visibility, selectable) and their subtree
 * variants, ensuring each commits as one undo step over the outliner subtree.
 */
class SessionTargetEditsTest {
	/** Renaming a target commits as one undoable, dirtying step. */
	@Test
	fun renameTargetIsOneUndoStep() {
		val session = EditorSession(model())

		session.rename(SelectionTarget.Part(PartId("a")), "Head")
		session.rename(SelectionTarget.Drawable(DrawableId("d")), "Eye")
		session.rename(SelectionTarget.Deformer(DeformerId("w")), "JawWarp")

		assertEquals("Head", session.model.value.parts.first { it.id == PartId("a") }.name)
		assertEquals("Eye", session.model.value.drawables.first { it.id == DrawableId("d") }.name)
		assertEquals("JawWarp", session.model.value.deformers.first { it.id == DeformerId("w") }.name)
		assertTrue(session.dirty.value)

		session.undo()
		assertEquals("Warp", session.model.value.deformers.first { it.id == DeformerId("w") }.name)
	}

	/** Blank and no-op renames record no undo step. */
	@Test
	fun blankOrNoOpRenameRecordsNothing() {
		val session = EditorSession(model())

		session.rename(SelectionTarget.Part(PartId("a")), "   ")
		session.rename(SelectionTarget.Part(PartId("a")), "A")

		assertFalse(session.canUndo.value)
		assertEquals("A", session.model.value.parts.first { it.id == PartId("a") }.name)
	}

	/** toggleVisibility flips one target's visibility as a single undo step, including deformers. */
	@Test
	fun toggleVisibilityTargetFlipsOneEntity() {
		val session = EditorSession(model())

		session.toggleVisibility(SelectionTarget.Drawable(DrawableId("d")))
		assertFalse(session.model.value.drawables.first { it.id == DrawableId("d") }.isVisible)

		session.toggleVisibility(SelectionTarget.Deformer(DeformerId("w")))
		assertFalse(session.deformerVisible("w"))
		assertFalse(session.model.value.visibilityOf(SelectionTarget.Deformer(DeformerId("w"))))
		assertEquals("change.visibility.deformer", session.lastLabel())

		session.undo()
		assertTrue(session.deformerVisible("w"))
		session.undo()
		assertTrue(session.model.value.drawables.first { it.id == DrawableId("d") }.isVisible)
		assertFalse(session.canUndo.value)
	}

	/** Multi-target toggles apply the clicked target's new state uniformly as one step. */
	@Test
	fun togglingATargetWithOthersLeavesThemAlike() {
		val session = EditorSession(model().withDrawableVisibility(DrawableId("d"), false).withDrawableSelectable(DrawableId("d"), false))
		val part = SelectionTarget.Part(PartId("a"))
		val all = setOf(part, SelectionTarget.Drawable(DrawableId("d")), SelectionTarget.Deformer(DeformerId("w")))

		session.toggleVisibility(part, all)
		assertEquals(listOf(false, false, false), all.map { target -> session.model.value.visibilityOf(target) })
		session.toggleVisibility(part, all)
		assertEquals(listOf(true, true, true), all.map { target -> session.model.value.visibilityOf(target) })

		session.toggleSelectable(part, all)
		assertEquals(listOf(false, false, false), all.map { target -> session.model.value.selectableOf(target) })
		session.toggleSelectable(part, all)
		assertEquals(listOf(true, true, true), all.map { target -> session.model.value.selectableOf(target) })

		repeat(4) { session.undo() }
		assertFalse(session.canUndo.value, "each was one step")
	}

	/** toggleSelectable flips selectability for any target kind as one undo step. */
	@Test
	fun toggleSelectableFlipsAnyTargetKind() {
		val session = EditorSession(model())

		session.toggleSelectable(SelectionTarget.Part(PartId("a")))
		session.toggleSelectable(SelectionTarget.Drawable(DrawableId("d")))
		session.toggleSelectable(SelectionTarget.Deformer(DeformerId("w")))

		assertFalse(session.model.value.parts.first { it.id == PartId("a") }.isSelectable)
		assertFalse(session.model.value.drawables.first { it.id == DrawableId("d") }.isSelectable)
		assertFalse(session.model.value.deformers.first { it.id == DeformerId("w") }.isSelectable)
		assertFalse(session.model.value.selectableOf(SelectionTarget.Deformer(DeformerId("w"))))

		session.undo()
		assertTrue(session.model.value.deformers.first { it.id == DeformerId("w") }.isSelectable)
	}

	/** subtreeTargets follows the outliner hierarchy and terminates cleanly on parent cycles. */
	@Test
	fun subtreeTargetsEnumeratesWhatTheOutlinerShows() {
		val fixture = deleteModel()

		val partSubtree = fixture.subtreeTargets(SelectionTarget.Part(PartId("A")))
		assertEquals(SelectionTarget.Part(PartId("A")), partSubtree.first(), "the clicked target leads the list")
		assertEquals(
			setOf<SelectionTarget>(
				SelectionTarget.Part(PartId("A")),
				SelectionTarget.Part(PartId("B")),
				SelectionTarget.Drawable(DrawableId("d1")),
				SelectionTarget.Drawable(DrawableId("d2")),
			),
			partSubtree.toSet(),
			"a part subtree is its descendant parts plus their drawables",
		)

		assertEquals(
			setOf<SelectionTarget>(SelectionTarget.Deformer(DeformerId("w")), SelectionTarget.Deformer(DeformerId("w2"))),
			fixture.subtreeTargets(SelectionTarget.Deformer(DeformerId("w"))).toSet(),
			"a deformer subtree is nested deformers only, never the drawables bound to them",
		)

		assertEquals(
			listOf<SelectionTarget>(SelectionTarget.Drawable(DrawableId("d3"))),
			fixture.subtreeTargets(SelectionTarget.Drawable(DrawableId("d3"))),
			"a drawable is a leaf",
		)

		// A malformed w <-> w2 parent cycle must terminate and yield each deformer once.
		val cyclic =
			fixture.copy(
				deformers =
					fixture.deformers.map { deformer ->
						if (deformer is Deformer.Warp && deformer.id == DeformerId("w")) {
							deformer.copy(parent = DeformerId("w2"))
						} else {
							deformer
						}
					},
			)
		assertEquals(
			setOf<SelectionTarget>(SelectionTarget.Deformer(DeformerId("w")), SelectionTarget.Deformer(DeformerId("w2"))),
			cyclic.subtreeTargets(SelectionTarget.Deformer(DeformerId("w"))).toSet(),
			"a parent cycle terminates",
		)
	}

	/** Shift+Click subtree selectable toggle updates the part subtree as one undo step. */
	@Test
	fun toggleSelectableSubtreeIsOneUndoStepOverThePartSubtree() {
		val session = EditorSession(deleteModel())

		session.toggleSelectableSubtree(SelectionTarget.Part(PartId("A")))

		val after = session.model.value
		assertFalse(after.parts.first { it.id == PartId("A") }.isSelectable)
		assertFalse(after.parts.first { it.id == PartId("B") }.isSelectable)
		assertFalse(after.drawables.first { it.id == DrawableId("d1") }.isSelectable)
		assertFalse(after.drawables.first { it.id == DrawableId("d2") }.isSelectable)
		assertTrue(after.parts.first { it.id == PartId("R") }.isSelectable, "the parent is outside the subtree")
		assertTrue(after.parts.first { it.id == PartId("T") }.isSelectable)
		assertTrue(after.drawables.first { it.id == DrawableId("d3") }.isSelectable)
		assertTrue(after.deformers.all { it.isSelectable }, "deformers are not part-subtree children")
		assertTrue(session.dirty.value)

		session.undo()
		val restored = session.model.value
		assertTrue(restored.parts.first { it.id == PartId("A") }.isSelectable)
		assertTrue(restored.parts.first { it.id == PartId("B") }.isSelectable)
		assertTrue(restored.drawables.first { it.id == DrawableId("d1") }.isSelectable)
		assertTrue(restored.drawables.first { it.id == DrawableId("d2") }.isSelectable)
		assertFalse(session.canUndo.value, "the whole cascade was one step")
	}

	/** Subtree toggle applies the clicked node's flipped state uniformly rather than inverting each child. */
	@Test
	fun toggleSelectableSubtreeUnifiesMixedInitialStates() {
		val session = EditorSession(deleteModel().withDrawableSelectable(DrawableId("d2"), false))

		session.toggleSelectableSubtree(SelectionTarget.Part(PartId("A")))
		val allOff = session.model.value
		assertFalse(allOff.parts.first { it.id == PartId("A") }.isSelectable)
		assertFalse(allOff.parts.first { it.id == PartId("B") }.isSelectable)
		assertFalse(allOff.drawables.first { it.id == DrawableId("d1") }.isSelectable)
		assertFalse(allOff.drawables.first { it.id == DrawableId("d2") }.isSelectable, "already-off d2 is not flipped back on")

		session.toggleSelectableSubtree(SelectionTarget.Part(PartId("A")))
		val allOn = session.model.value
		assertTrue(allOn.parts.first { it.id == PartId("A") }.isSelectable)
		assertTrue(allOn.parts.first { it.id == PartId("B") }.isSelectable)
		assertTrue(allOn.drawables.first { it.id == DrawableId("d1") }.isSelectable)
		assertTrue(allOn.drawables.first { it.id == DrawableId("d2") }.isSelectable)
	}

	/** Deformer subtree toggle covers nested deformers only, leaving bound drawables untouched. */
	@Test
	fun toggleSelectableSubtreeOnDeformerCoversNestedDeformersOnly() {
		val session = EditorSession(deleteModel())

		session.toggleSelectableSubtree(SelectionTarget.Deformer(DeformerId("w")))

		val after = session.model.value
		assertFalse(after.deformers.first { it.id == DeformerId("w") }.isSelectable)
		assertFalse(after.deformers.first { it.id == DeformerId("w2") }.isSelectable)
		assertTrue(after.drawables.first { it.id == DrawableId("d1") }.isSelectable, "bound drawables are not tree children")
		assertTrue(after.drawables.first { it.id == DrawableId("d2") }.isSelectable)

		session.undo()
		assertTrue(session.model.value.deformers.all { it.isSelectable })
		assertFalse(session.canUndo.value)
	}

	/** Visibility subtree toggle updates the outliner subtree as one undo step. */
	@Test
	fun toggleVisibilitySubtreeHidesTheOutlinerSubtree() {
		val session = EditorSession(deleteModel())

		session.toggleVisibilitySubtree(SelectionTarget.Part(PartId("A")))

		val after = session.model.value
		assertFalse(after.parts.first { it.id == PartId("A") }.isVisible)
		assertFalse(after.parts.first { it.id == PartId("B") }.isVisible)
		assertFalse(after.drawables.first { it.id == DrawableId("d1") }.isVisible)
		assertFalse(after.drawables.first { it.id == DrawableId("d2") }.isVisible)
		assertTrue(after.parts.first { it.id == PartId("T") }.isVisible)
		assertTrue(after.drawables.first { it.id == DrawableId("d3") }.isVisible)
		assertTrue(after.deformers.all { it.isVisible }, "deformers are not part-subtree children")

		session.undo()
		assertTrue(session.model.value.parts.first { it.id == PartId("A") }.isVisible)
		assertTrue(session.model.value.drawables.first { it.id == DrawableId("d2") }.isVisible)
		assertFalse(session.canUndo.value, "the whole cascade was one step")

		session.toggleVisibilitySubtree(SelectionTarget.Deformer(DeformerId("w")))
		assertFalse(session.deformerVisible("w") || session.deformerVisible("w2"))
		assertTrue(session.drawableVisible("d1") && session.drawableVisible("d2"), "bound drawables are not tree children")
		assertEquals("change.visibility.deformer", session.lastLabel())

		session.undo()
		assertTrue(session.deformerVisible("w") && session.deformerVisible("w2"))
		assertFalse(session.canUndo.value, "the deformer subtree was one step")
	}

	/** Subtree toggles on a drawable leaf act as plain single-target toggles. */
	@Test
	fun toggleSubtreeOnDrawableIsAPlainSingleToggle() {
		val session = EditorSession(deleteModel())

		session.toggleVisibilitySubtree(SelectionTarget.Drawable(DrawableId("d3")))
		val afterVisibility = session.model.value
		assertFalse(afterVisibility.drawables.first { it.id == DrawableId("d3") }.isVisible)
		assertTrue(afterVisibility.drawables.first { it.id == DrawableId("d1") }.isVisible)
		assertTrue(afterVisibility.parts.first { it.id == PartId("T") }.isVisible, "the owning part is not the leaf's subtree")

		session.toggleSelectableSubtree(SelectionTarget.Drawable(DrawableId("d3")))
		assertFalse(session.model.value.drawables.first { it.id == DrawableId("d3") }.isSelectable)
		assertTrue(session.model.value.drawables.first { it.id == DrawableId("d1") }.isSelectable)

		session.undo()
		session.undo()
		assertTrue(session.model.value.drawables.first { it.id == DrawableId("d3") }.isVisible)
		assertTrue(session.model.value.drawables.first { it.id == DrawableId("d3") }.isSelectable)
		assertFalse(session.canUndo.value, "each leaf toggle was exactly one step")
	}

	/** Hide Unselected hides each topmost unselected branch and partless deformer in one step. */
	@Test
	fun hideUnselectedHidesTheTopmostUnselectedBranches() {
		val model = deleteModel()
		val selected = SelectionTarget.Drawable(DrawableId("d1"))
		assertEquals(
			listOf(SelectionTarget.Part(PartId("B")), SelectionTarget.Part(PartId("T")), SelectionTarget.Deformer(DeformerId("w")), SelectionTarget.Deformer(DeformerId("w2"))),
			model.unselectedBranches(setOf(selected)),
		)

		val session = EditorSession(model)
		session.setSelection(Selection(setOf(selected), selected))
		session.hideUnselected()

		assertEquals("change.visibility.hideUnselected", session.lastLabel())
		assertFalse(session.partVisible("B") || session.partVisible("T"))
		assertTrue(session.partVisible("R") && session.partVisible("A") && session.drawableVisible("d1"))
		assertTrue(session.drawableVisible("d2") && session.drawableVisible("d3"), "contents keep their own eyes")
		assertFalse(session.deformerVisible("w") || session.deformerVisible("w2"))

		session.undo()
		assertTrue(session.partVisible("B") && session.partVisible("T"), "one undo step restores both branches")
		assertTrue(session.deformerVisible("w") && session.deformerVisible("w2"))
	}

	/** A selected part preserves its subtree visibility flags as-is. */
	@Test
	fun hideUnselectedLeavesASelectedPartsContentsAlone() {
		val model = deleteModel().withDrawableVisibility(DrawableId("d2"), false)

		assertEquals(listOf(SelectionTarget.Part(PartId("T")), SelectionTarget.Deformer(DeformerId("w")), SelectionTarget.Deformer(DeformerId("w2"))), model.unselectedBranches(setOf(SelectionTarget.Part(PartId("A")))))
	}

	/** A selected deformer keeps its owning part chain visible while hiding unselected siblings and children. */
	@Test
	fun hideUnselectedKeepsASelectedDeformersPartShown() {
		val base = deleteModel()
		val model =
			base.copy(
				deformers =
					base.deformers.map { deformer ->
						if (deformer.id == DeformerId("w") && deformer is Deformer.Warp) deformer.copy(partId = PartId("A")) else deformer
					},
			)

		assertEquals(
			listOf(SelectionTarget.Part(PartId("B")), SelectionTarget.Drawable(DrawableId("d1")), SelectionTarget.Part(PartId("T")), SelectionTarget.Deformer(DeformerId("w2"))),
			model.unselectedBranches(setOf(SelectionTarget.Deformer(DeformerId("w")))),
		)
	}

	/** Already-hidden branches are skipped without modifying their children. */
	@Test
	fun hideUnselectedSkipsAnAlreadyHiddenBranch() {
		val model = deleteModel().withPartVisibility(PartId("T"), false)

		assertEquals(listOf(SelectionTarget.Part(PartId("B")), SelectionTarget.Deformer(DeformerId("w")), SelectionTarget.Deformer(DeformerId("w2"))), model.unselectedBranches(setOf(SelectionTarget.Drawable(DrawableId("d1")))))
	}

	/** Deformers inside an already-hidden part branch keep their own visibility flags. */
	@Test
	fun hideUnselectedLeavesADeformerItsHiddenPartAlreadyHides() {
		val base = deleteModel()
		val model =
			base.copy(
				deformers =
					base.deformers.map { deformer ->
						if (deformer.id == DeformerId("w2") && deformer is Deformer.Warp) deformer.copy(partId = PartId("T")) else deformer
					},
			)

		assertEquals(
			listOf(SelectionTarget.Part(PartId("B")), SelectionTarget.Part(PartId("T")), SelectionTarget.Deformer(DeformerId("w"))),
			model.unselectedBranches(setOf(SelectionTarget.Drawable(DrawableId("d1")))),
		)
	}

	/** Already-hidden deformers are not listed again. */
	@Test
	fun hideUnselectedSkipsAnAlreadyHiddenDeformer() {
		val model = deleteModel().withDeformerVisibility(DeformerId("w"), false)

		assertEquals(
			listOf(SelectionTarget.Part(PartId("B")), SelectionTarget.Part(PartId("T")), SelectionTarget.Deformer(DeformerId("w2"))),
			model.unselectedBranches(setOf(SelectionTarget.Drawable(DrawableId("d1")))),
		)
	}

	/** Empty or stale selections hide nothing and record no undo step. */
	@Test
	fun hideUnselectedWithNothingToKeepRecordsNothing() {
		val session = EditorSession(deleteModel())

		session.hideUnselected()
		assertFalse(session.canUndo.value)

		val gone = SelectionTarget.Drawable(DrawableId("gone"))
		session.setSelection(Selection(setOf(gone), gone))
		val stepsBefore = session.historyView.value.steps.size
		session.hideUnselected()

		assertEquals(stepsBefore, session.historyView.value.steps.size)
		assertTrue(session.partVisible("R") && session.partVisible("T"))
	}

	/** Unhide All restores every target's visibility in one step without changing selection. */
	@Test
	fun unhideAllShowsEverythingAsOneStep() {
		val hidden =
			deleteModel()
				.withPartVisibility(PartId("B"), false)
				.withDrawableVisibility(DrawableId("d2"), false)
				.withDrawableVisibility(DrawableId("d3"), false)
				.withDeformerVisibility(DeformerId("w2"), false)
		assertEquals(
			listOf(SelectionTarget.Part(PartId("B")), SelectionTarget.Drawable(DrawableId("d2")), SelectionTarget.Drawable(DrawableId("d3")), SelectionTarget.Deformer(DeformerId("w2"))),
			hidden.hiddenTargets(),
		)

		val session = EditorSession(hidden)
		val selected = SelectionTarget.Drawable(DrawableId("d1"))
		session.setSelection(Selection(setOf(selected), selected))
		session.unhideAll()

		assertEquals("change.visibility.unhideAll", session.lastLabel())
		assertTrue(session.partVisible("B") && session.drawableVisible("d2") && session.drawableVisible("d3") && session.deformerVisible("w2"))
		assertEquals(Selection(setOf(selected), selected), session.selection.value)

		val stepsAfter = session.historyView.value.steps.size
		session.unhideAll()
		assertEquals(stepsAfter, session.historyView.value.steps.size, "nothing hidden records nothing")

		session.undo()
		assertFalse(session.partVisible("B") || session.drawableVisible("d2") || session.drawableVisible("d3") || session.deformerVisible("w2"))
	}

	/** Whether part [rawId] is visible. */
	private fun EditorSession.partVisible(rawId: String): Boolean = model.value.parts.first { part -> part.id == PartId(rawId) }.isVisible

	/** Whether drawable [rawId] is visible. */
	private fun EditorSession.drawableVisible(rawId: String): Boolean =
		model.value.drawables.first { drawable -> drawable.id == DrawableId(rawId) }.isVisible

	/** Whether deformer [rawId] is visible. */
	private fun EditorSession.deformerVisible(rawId: String): Boolean =
		model.value.deformers.first { deformer -> deformer.id == DeformerId(rawId) }.isVisible

	/** The label key of the step the history cursor sits on. */
	private fun EditorSession.lastLabel(): String? = historyView.value.let { view -> view.steps[view.cursor].labelKey }
}