package org.umamo.edit

import org.umamo.edit.parameter.deleteParameter
import org.umamo.edit.parameter.setParameterLink
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the keyform-authoring target: which parameter an insert would write a key on.
 *
 * It lives on the session rather than a panel's view state because it is SHARED - a keyform sheet in one
 * area has to follow the parameter picked in a parameters panel in another - and it rides the undo stack
 * like the object and mesh selections, so undoing back across a keyform edit restores the target that edit
 * was made against.
 */
class ParameterSelectionTest {
	private val angleX = ParameterId("ParamAngleX")
	private val angleY = ParameterId("ParamAngleY")
	private val angleZ = ParameterId("ParamAngleZ")

	private fun parameter(id: ParameterId): Parameter = Parameter(id, id.raw, min = -1f, max = 1f, default = 0f)

	private fun session(ids: List<ParameterId>): EditorSession =
		EditorSession(
			PuppetModel(
				parameters = ids.map { id -> parameter(id) },
				parts = emptyList(),
				deformers = emptyList(),
				drawables = emptyList(),
				rootChildren = emptyList(),
				rootPartId = null,
			),
		)

	/** Nothing is targeted until the user picks something - a fresh document keys nowhere. */
	@Test
	fun startsEmpty() {
		assertTrue(session(listOf(angleX)).parameterSelection.value.isEmpty)
		assertNull(session(listOf(angleX)).parameterSelection.value.active)
	}

	/** Picking a parameter targets it, and the pick is its own undo step. */
	@Test
	fun selectingIsItsOwnUndoStep() {
		val editorSession = session(listOf(angleX, angleY))
		editorSession.setParameterSelection(ParameterSelection.of(angleX))
		assertEquals(angleX, editorSession.parameterSelection.value.active)

		editorSession.setParameterSelection(ParameterSelection.of(angleY))
		assertEquals(angleY, editorSession.parameterSelection.value.active)

		editorSession.undo()
		assertEquals(angleX, editorSession.parameterSelection.value.active, "undo restores the previous target")
		editorSession.redo()
		assertEquals(angleY, editorSession.parameterSelection.value.active)
	}

	/** Re-picking the same target records nothing, so repeated clicks do not pile up undo steps. */
	@Test
	fun reselectingTheSameTargetIsANoOp() {
		val editorSession = session(listOf(angleX))
		editorSession.setParameterSelection(ParameterSelection.of(angleX))
		val stepsAfterFirst = editorSession.historyView.value.steps.size
		editorSession.setParameterSelection(ParameterSelection.of(angleX))
		assertEquals(stepsAfterFirst, editorSession.historyView.value.steps.size)
	}

	/** Toggling extends and contracts the set, keeping the active member inside it. */
	@Test
	fun togglingExtendsAndContracts() {
		val both = ParameterSelection.of(angleX).toggled(angleY)
		assertEquals(setOf(angleX, angleY), both.ids)
		assertEquals(angleY, both.active, "the newly added member becomes active")

		val backToOne = both.toggled(angleY)
		assertEquals(setOf(angleX), backToOne.ids)
		assertEquals(angleX, backToOne.active, "the active target stays inside the set")
	}

	/**
	 * Deleting a parameter drops it from the target, so an insert can never aim at an id the model no
	 * longer has.  This is the one way the two could silently diverge - the target is session state, the
	 * parameter list is document state, and only the delete path touches both.
	 */
	@Test
	fun deletingAParameterPrunesTheTarget() {
		val editorSession = session(listOf(angleX, angleY))
		editorSession.setParameterSelection(ParameterSelection(setOf(angleX, angleY), angleY))

		editorSession.deleteParameter(angleY)

		val target = editorSession.parameterSelection.value
		assertFalse(angleY in target, "the deleted parameter is no longer targeted")
		assertEquals(setOf(angleX), target.ids)
		assertEquals(angleX, target.active, "the active target falls back to a surviving member")
	}

	/**
	 * The prune rides INSIDE the delete's history entry: redo (or a History jump to the entry) restores
	 * the pruned target, never the dangling id the panel recorded before the delete.
	 */
	@Test
	fun redoOfADeleteRestoresThePrunedTarget() {
		val editorSession = session(listOf(angleX, angleY))
		editorSession.setParameterSelection(ParameterSelection(setOf(angleX, angleY), angleY))

		editorSession.deleteParameter(angleY)
		editorSession.undo()
		assertTrue(editorSession.model.value.parameters.any { it.id == angleY }, "undo restores the parameter")
		editorSession.redo()

		val target = editorSession.parameterSelection.value
		assertFalse(angleY in target, "redo restores the pruned target, not the dangling id")
		assertEquals(angleX, target.active)
	}

	/**
	 * Linking a targeted parameter targets the pad it joins, as a click on the pad would, so an insert asks
	 * which axis to key.  The selected member stays active, and the widening rides the link's history entry.
	 */
	@Test
	fun linkingASelectedMemberTargetsThePad() {
		val editorSession = session(listOf(angleX, angleY))
		editorSession.setParameterSelection(ParameterSelection.of(angleY))

		editorSession.setParameterLink(angleX, angleY, true)
		assertEquals(ParameterSelection(setOf(angleX, angleY), angleY), editorSession.parameterSelection.value)

		editorSession.undo()
		assertEquals(ParameterSelection.of(angleY), editorSession.parameterSelection.value, "undo restores the slider's target")

		editorSession.redo()
		assertEquals(ParameterSelection(setOf(angleX, angleY), angleY), editorSession.parameterSelection.value, "redo restores the pad's target")
	}

	/** A link between two parameters the user is not targeting leaves the target where it was. */
	@Test
	fun linkingLeavesAnUnrelatedTargetAlone() {
		val editorSession = session(listOf(angleX, angleY, angleZ))
		editorSession.setParameterSelection(ParameterSelection.of(angleZ))

		editorSession.setParameterLink(angleX, angleY, true)

		assertEquals(ParameterSelection.of(angleZ), editorSession.parameterSelection.value)
	}

	/** A link with a flat member is a pad like any other, so the target widens to it as well. */
	@Test
	fun linkingAFlatMemberTargetsThePad() {
		val editorSession =
			EditorSession(
				PuppetModel(
					parameters = listOf(parameter(angleX), Parameter(angleY, angleY.raw, min = 0f, max = 0f, default = 0f)),
					parts = emptyList(),
					deformers = emptyList(),
					drawables = emptyList(),
					rootChildren = emptyList(),
					rootPartId = null,
				),
			)
		editorSession.setParameterSelection(ParameterSelection.of(angleX))

		editorSession.setParameterLink(angleX, angleY, true)

		assertEquals(ParameterSelection(setOf(angleX, angleY), angleX), editorSession.parameterSelection.value)
	}

	/** A link and its unlink give back the slider the user had targeted, the lower one included. */
	@Test
	fun linkThenUnlinkGivesBackTheSelectedSlider() {
		val editorSession = session(listOf(angleX, angleY))
		editorSession.setParameterSelection(ParameterSelection.of(angleY))

		editorSession.setParameterLink(angleX, angleY, true)
		editorSession.setParameterLink(angleX, angleY, false)

		assertEquals(ParameterSelection.of(angleY), editorSession.parameterSelection.value)
	}

	/** The unlink's narrowing rides its history entry the same way, so redo cannot restore the pad target. */
	@Test
	fun redoOfAnUnlinkRestoresTheNarrowedTarget() {
		val editorSession = session(listOf(angleX, angleY))
		editorSession.setParameterLink(angleX, angleY, true)
		editorSession.setParameterSelection(ParameterSelection(setOf(angleX, angleY), angleX))

		editorSession.setParameterLink(angleX, angleY, false)
		assertEquals(setOf(angleX), editorSession.parameterSelection.value.ids, "the target narrows on unlink")

		editorSession.undo()
		editorSession.redo()
		assertEquals(setOf(angleX), editorSession.parameterSelection.value.ids, "redo restores the narrowed target")
		assertEquals(angleX, editorSession.parameterSelection.value.active)
	}
}