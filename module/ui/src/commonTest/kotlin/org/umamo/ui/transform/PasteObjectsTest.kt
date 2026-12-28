package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.CopiedFrom
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.transform.StructureTestRig.arm
import org.umamo.ui.transform.StructureTestRig.assertStayed
import org.umamo.ui.transform.StructureTestRig.cage
import org.umamo.ui.transform.StructureTestRig.cuff
import org.umamo.ui.transform.StructureTestRig.deformer
import org.umamo.ui.transform.StructureTestRig.drawable
import org.umamo.ui.transform.StructureTestRig.hand
import org.umamo.ui.transform.StructureTestRig.partId
import org.umamo.ui.transform.StructureTestRig.spin
import org.umamo.ui.transform.StructureTestRig.swung
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins a paste whose parent deformer was deleted since the copy: the objects go to the nearest parent left and stay
 * where they were drawn, and what cannot be kept there is named.
 */
class PasteObjectsTest {
	/** Copies [copied], deletes [deleted], and pastes. */
	private fun EditorSession.pasteAfterDeleting(copied: List<SelectionTarget>, deleted: List<SelectionTarget>) {
		val objects = assertNotNull(model.value.objectCopyOf(copied))
		setSelection(Selection(deleted.toSet(), deleted.last()))
		assertTrue(deleteSelectionKeepingRest(), "probe: they were deleted")
		commitPaste(preparedPaste(objects, emptyMap()))
	}

	private fun PuppetModel.drawableOf(id: String): Drawable = drawables.single { drawable -> drawable.id == DrawableId(id) }

	@Test
	fun artAndABoneWhoseWarpIsGoneStayInPlaceAtEveryPose() {
		val session = EditorSession(StructureTestRig.model())
		val before = session.model.value
		val copied = listOf(drawable("caged"), drawable("spun"), deformer(spin))
		session.pasteAfterDeleting(copied, copied + deformer(cage))

		val after = session.model.value
		assertNull(after.deformerById[cage], "the warp stays deleted")
		assertNull(after.deformerById.getValue(spin).parent)
		assertNull(after.drawableOf("caged").parentDeformerId)
		assertEquals(spin, after.drawableOf("spun").parentDeformerId, "a copied parent is still the parent")
		assertStayed(before, after, listOf("caged", "spun", "spin"))
		assertStayed(before, after, listOf("caged", "spun", "spin"), swung)
		assertEquals("notice.clipboard.pasted", session.notice.value?.messageKey)
	}

	@Test
	fun artTwoDeletedBonesDownStaysInPlace() {
		val session = EditorSession(StructureTestRig.model())
		val before = session.model.value
		session.pasteAfterDeleting(listOf(drawable("palm")), listOf(drawable("palm"), deformer(hand), deformer(arm)))

		assertNull(session.model.value.drawableOf("palm").parentDeformerId)
		assertStayed(before, session.model.value, listOf("palm"))
	}

	/** The original was kept in place by the delete, and its copy lands on it. */
	@Test
	fun aCopyOfArtThatWasLeftBehindLandsOnIt() {
		val session = EditorSession(StructureTestRig.model())
		session.pasteAfterDeleting(listOf(drawable("caged")), listOf(deformer(cage)))

		for (pose in listOf(emptyMap(), swung)) {
			assertDrawnAlike(session.model.value, "caged", "caged_001", pose)
		}
	}

	private fun assertDrawnAlike(model: PuppetModel, first: String, second: String, pose: Map<ParameterId, Float>) {
		val expected = assertNotNull(captureDrawableWorld(model, pose, DrawableId(first))).world
		val actual = assertNotNull(captureDrawableWorld(model, pose, DrawableId(second))).world

		expected.forEachIndexed { index, value -> assertTrue(abs(value - actual[index]) <= 0.01f, "component $index at $pose: $value and ${actual[index]}") }
	}

	/**
	 * Pastes [copied] of the rig into a document that has a bone of its own, a parameter P up to 2, and its world origin
	 * 60 to the right of the rig's and 30 above it.
	 */
	private fun pastedElsewhere(vararg copied: SelectionTarget): PuppetModel {
		val there = StructureTestRig.model().copy(worldOriginX = 500f, worldOriginZ = -400f)
		val bone = there.deformerById.getValue(arm) as Deformer.Rotation
		val session =
			EditorSession(
				there.copy(
					parameters = there.parameters.map { parameter -> parameter.copy(max = 2f) },
					parts = emptyList(),
					deformers = listOf(bone.copy(id = DeformerId("own"), partId = null)),
					drawables = emptyList(),
					rootChildren = emptyList(),
					worldOriginX = 560f,
					worldOriginZ = -370f,
				),
			)
		val objects = assertNotNull(there.objectCopyOf(copied.toList()))
		session.commitPaste(session.preparedPaste(objects, emptyMap(), from = CopiedFrom.AnotherDocument(session.baselineModel)))

		return session.model.value
	}

	/** Asserts [names] are drawn at P = [value] 60 to the right of where the rig has them at P = [originalValue], and 30 up. */
	private fun assertDrawnBesideTheOriginals(pasted: PuppetModel, names: List<String>, value: Float, originalValue: Float = value) {
		val originals = StructureTestRig.placesAt(StructureTestRig.model(), mapOf(StructureTestRig.parameterId to originalValue))
		val places = StructureTestRig.placesAt(pasted, mapOf(StructureTestRig.parameterId to value))

		for (name in names) {
			val expected = originals[name]
			val actual = places[name]
			assertEquals(expected == null, actual == null, "$name is drawn at $value exactly when the original is")
			expected?.forEachIndexed { index, component ->
				assertTrue(abs(component + (if (index % 2 == 0) 60f else 30f) - assertNotNull(actual)[index]) <= 0.02f, "$name at $value: component $index is at ${actual[index]}, the original at $component")
			}
		}
	}

	@Test
	fun objectsOfAnotherDocumentKeepTheirDistanceFromTheOriginAtEveryPose() {
		val everything = StructureTestRig.drawableIds + StructureTestRig.boneIds.map { id -> id.raw } + StructureTestRig.warpIds.map { id -> id.raw }
		val whole = pastedElsewhere(SelectionTarget.Part(partId), *(StructureTestRig.boneIds + StructureTestRig.warpIds).map(::deformer).toTypedArray())
		val withoutParents = pastedElsewhere(drawable("caged"), drawable("palm"), deformer(spin), deformer(cuff))
		assertTrue(withoutParents.drawables.all { drawable -> drawable.parentDeformerId == null }, "probe: what was not copied is not there to be a parent")

		for (value in listOf(-1f, 0f, 0.5f, 1f)) {
			assertDrawnBesideTheOriginals(whole, everything, value)
			assertDrawnBesideTheOriginals(withoutParents, listOf("caged", "palm", "spin", "cuff"), value)
		}

		// This document's P goes further, and there the objects hold the shape they had at the end of theirs.
		assertDrawnBesideTheOriginals(whole, everything, value = 2f, originalValue = 1f)
	}

	/** Nothing can be placed in a warp whose points are all one point, so the paste says whose art moved. */
	@Test
	fun artThatCannotBeKeptIsNamed() {
		val flat = DeformerId("flat")
		val rig = StructureTestRig.model()
		val lattice = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(FloatArray(8) { 400f }))))
		val insideFlat = rig.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == cage) deformer.copy(parent = flat) else deformer }
		val session = EditorSession(rig.copy(deformers = listOf(Deformer.Warp(flat, "flat", null, partId, 1, 1, true, lattice)) + insideFlat))
		session.pasteAfterDeleting(listOf(drawable("caged")), listOf(drawable("caged"), deformer(cage)))

		assertEquals(flat, session.model.value.drawableOf("caged").parentDeformerId)
		assertEquals("notice.reparent.placeNotKept" to listOf("caged"), session.notice.value?.let { notice -> notice.messageKey to notice.arguments })
	}
}