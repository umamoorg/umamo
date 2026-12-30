package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.EditorMode
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tests per-mode viewport tinting: Object mode tints selected drawables; Edit and Pose modes tint nothing. */
class SelectionTintTest {
	private val first = DrawableId("first")
	private val second = DrawableId("second")
	private val selection =
		Selection(
			setOf(SelectionTarget.Drawable(first), SelectionTarget.Drawable(second), SelectionTarget.Deformer(DeformerId("w"))),
			SelectionTarget.Drawable(second),
		)

	/** Object mode tints selected drawables (distinguishing the active one) and ignores selected deformers. */
	@Test
	fun objectModeTintsTheSelectedDrawables() {
		assertEquals(setOf(first, second) to second, selectionTintOf(selection, EditorMode.Object, previewSelection = null))
	}

	/** A circle stroke preview tints painted drawables without marking one active, ignoring deformers. */
	@Test
	fun aCircleStrokeTintsWhatItPainted() {
		val stroke = Selection(setOf(SelectionTarget.Drawable(first), SelectionTarget.Deformer(DeformerId("w"))), SelectionTarget.Drawable(first))

		assertEquals(setOf(first) to null, selectionTintOf(selection, EditorMode.Object, previewSelection = stroke))
	}

	/** Edit and Pose modes never tint drawables. */
	@Test
	fun editAndPoseModeTintNothing() {
		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			assertEquals(emptySet<DrawableId>() to null, selectionTintOf(selection, mode, previewSelection = Selection(setOf(SelectionTarget.Drawable(first)))), "$mode")
		}
	}
}