package org.umamo.edit.structure

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.parameter.parameterDeletionOf
import org.umamo.edit.parameter.withParameterDeleted
import org.umamo.edit.property.withDrawableParentDeformer
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.skinProblems
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what the structural edits do to a skin: deleting a deformer drops its influence, so its weight goes back
 * to the parent, and so does setting a drawable's parent to a deformer it is weighted to; a duplicate keeps its
 * source's skin, pointed at the copies of whichever of its deformers were copied with it; and deleting a
 * parameter collapses each influence's offsets as it collapses a drawable's keyforms, leaving no axis that names
 * the parameter.
 *
 * The fixture is one triangle weighted to bones A and B, at the root unless a test puts it under bone P, which
 * sits under A.
 */
class SkinStructureEditsTest {
	private val paramA = ParameterId("A")
	private val drawableId = DrawableId("d")
	private val boneA = DeformerId("A")
	private val boneB = DeformerId("B")
	private val boneP = DeformerId("P")
	private val mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f), FloatArray(6), intArrayOf(0, 1, 2))

	/** Bone B's offsets: at rest on the first key, moved on the second. */
	private val movedDeltas = floatArrayOf(7f, 0f, 9f, 0f)

	/**
	 * A grid over the test parameter at two keys, zero on the first and [movedDeltas] on the second.
	 *
	 * @param Float firstKey The first key's value.
	 * @return KeyformGrid<MeshDeltaForm> The grid.
	 */
	private fun offsetsFrom(firstKey: Float): KeyformGrid<MeshDeltaForm> =
		KeyformGrid(
			listOf(KeyformAxis(paramA, floatArrayOf(firstKey, 1f))),
			listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(4))), KeyformCell(intArrayOf(1), MeshDeltaForm(movedDeltas))),
		)

	private val influenceA = SkinInfluence(boneA, intArrayOf(0, 1), floatArrayOf(0.5f, 0.25f), floatArrayOf(10f, 0f, 12f, 0f))

	/**
	 * Bone B's influence, with offsets keyed from [firstKey].
	 *
	 * @param Float firstKey The offsets' first key.
	 * @return SkinInfluence The influence.
	 */
	private fun influenceB(firstKey: Float = 0f): SkinInfluence = SkinInfluence(boneB, intArrayOf(1, 2), floatArrayOf(0.5f, 1f), floatArrayOf(20f, 0f, 22f, 0f), offsetsFrom(firstKey))

	/**
	 * A bone with no keys.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent Its parent.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId? = null): Deformer.Rotation = Deformer.Rotation(id, id.raw, parent = parent, partId = null, baseAngle = 0f, geometryGrid = null)

	/**
	 * The fixture model.
	 *
	 * @param DeformerId?  parent The triangle's parent deformer.
	 * @param SkinBinding? skin   The triangle's skin.
	 * @return PuppetModel The model.
	 */
	private fun model(parent: DeformerId? = null, skin: SkinBinding? = SkinBinding(listOf(influenceA, influenceB()))): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = listOf(bone(boneA), bone(boneB), bone(boneP, parent = boneA)),
			drawables = listOf(Drawable(drawableId, "d", parent, BlendMode.Normal, emptyList(), mesh, null, skin = skin)),
			rootChildren = listOf(OrgChild.Drawable(drawableId)),
			rootPartId = null,
		)

	/**
	 * The deformers a drawable's skin names, in the skin's order.
	 *
	 * @param PuppetModel edited The model.
	 * @param DrawableId  id     The drawable.
	 * @return List<DeformerId>? The deformers, or null when the drawable has no skin.
	 */
	private fun influencesOf(edited: PuppetModel, id: DrawableId = drawableId): List<DeformerId>? =
		edited.drawables.first { drawable -> drawable.id == id }.skin?.influences?.map { influence -> influence.deformerId }

	/** Deleting a bone drops its influence and leaves the others as they were; the last one takes the skin with it. */
	@Test
	fun deletingADeformerDropsItsInfluence() {
		val source = model()
		val withoutB = source.withDeformerDeleted(boneB, emptyMap())

		assertEquals(listOf(boneA), influencesOf(withoutB), "bone B's weight goes back to the parent")
		assertSame(influenceA, withoutB.drawables.single().skin!!.influences.single(), "bone A's influence is untouched")
		assertNull(withoutB.withDeformerDeleted(boneA, emptyMap()).drawables.single().skin, "a skin with no influence left is no skin")
		assertSame(source.drawables.single(), source.withDeformerDeleted(boneP, emptyMap()).drawables.single(), "a bone the skin does not name leaves the drawable alone")
	}

	/** A drawable re-homed under a bone it is weighted to loses that influence: a parent is no influence of its own drawable. */
	@Test
	fun aDrawableRehomedUnderItsOwnInfluenceLosesThatInfluence() {
		val rehomed = model(parent = boneP).withDeformerDeleted(boneP, emptyMap())

		assertEquals(boneA, rehomed.drawables.single().parentDeformerId, "the triangle lands under bone P's parent")
		assertEquals(listOf(boneB), influencesOf(rehomed), "and its weight on bone A is its parent's now")
	}

	/** Setting a drawable's parent to a bone it is weighted to drops that influence, by the rule a re-homing follows. */
	@Test
	fun aDrawableSetUnderABoneItIsWeightedToLosesThatInfluence() {
		val bound = model().withDrawableParentDeformer(drawableId, boneB, localPositions = null)

		assertEquals(boneB, bound.drawables.single().parentDeformerId)
		assertEquals(listOf(boneA), influencesOf(bound), "a parent is no influence of its own drawable")
		assertTrue(bound.drawables.single().skinProblems().isEmpty())

		val elsewhere = model().withDrawableParentDeformer(drawableId, boneP, localPositions = null)
		assertEquals(listOf(boneA, boneB), influencesOf(elsewhere), "a parent it is not weighted to takes no influence away")

		val unbound = model(parent = boneP).withDrawableParentDeformer(drawableId, null, localPositions = null)
		assertEquals(listOf(boneA, boneB), influencesOf(unbound), "and neither does no parent at all")
	}

	/** A duplicated drawable keeps its skin, with rest positions and offset cells of its own. */
	@Test
	fun aDuplicateKeepsItsSkinWithRestPositionsOfItsOwn() {
		val copied = assertNotNull(model().withObjectsDuplicated(listOf(SelectionTarget.Drawable(drawableId))))
		val duplicated = copied.model
		val copyId = copied.drawableCopies.getValue(drawableId)
		val sourceSkin = assertNotNull(duplicated.drawables.first { drawable -> drawable.id == drawableId }.skin)
		val copySkin = assertNotNull(duplicated.drawables.first { drawable -> drawable.id == copyId }.skin)

		assertEquals(listOf(boneA, boneB), influencesOf(duplicated, copyId), "a drawable copied alone stays on its source's bones")

		for ((influenceIndex, influence) in copySkin.influences.withIndex()) {
			val original = sourceSkin.influences[influenceIndex]
			assertNotSame(original.restPositions, influence.restPositions, "the copy rests in arrays of its own")
			assertContentEquals(original.restPositions, influence.restPositions)
			assertSame(original.vertices, influence.vertices, "its members are shared, as a mesh's indices are")
			assertSame(original.weights, influence.weights)
		}

		val originalCell = sourceSkin.influences[1].offsetGrid!!.cells[1]
		val copyCell = copySkin.influences[1].offsetGrid!!.cells[1]
		assertNotSame(originalCell, copyCell, "the copy's offsets sit in cells of its own")
		assertSame(originalCell.form, copyCell.form, "holding the forms its source's hold")
	}

	/** Copied together with one of its bones, a drawable's copy is weighted to that bone's copy and to the other bone itself. */
	@Test
	fun aCopySkinNamesTheCopiedBones() {
		val session = EditorSession(model())
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(drawableId), SelectionTarget.Deformer(boneA)), SelectionTarget.Drawable(drawableId)))

		val copies = session.duplicateSelectedObjects()

		val drawableCopy = copies.filterIsInstance<SelectionTarget.Drawable>().single().id
		val boneCopy = copies.filterIsInstance<SelectionTarget.Deformer>().single().id
		val edited = session.model.value
		assertEquals(listOf(boneCopy, boneB), influencesOf(edited, drawableCopy), "bone A was copied, bone B was not")
		assertEquals(listOf(boneA, boneB), influencesOf(edited), "the source stays on its own bones")

		val alone = EditorSession(model())
		alone.setSelection(Selection(setOf(SelectionTarget.Deformer(boneA)), SelectionTarget.Deformer(boneA)))
		val aloneCopy = alone.duplicateSelectedObjects().filterIsInstance<SelectionTarget.Deformer>().single().id

		assertTrue(alone.model.value.drawables.none { drawable -> drawable.skin?.influences?.any { influence -> influence.deformerId == aloneCopy } == true }, "a bone copied alone influences nothing")
	}

	/** Deleting a parameter collapses an influence's offsets to their slice at its default, and names the drawable when that moves its rest. */
	@Test
	fun deletingAParameterCollapsesAnInfluencesOffsets() {
		val source = model()
		val deleted = source.withParameterDeleted(paramA)
		val skin = assertNotNull(deleted.drawables.single().skin)
		val collapsed = skin.influences[1].offsetGrid

		assertTrue(collapsed == null || collapsed.axes.none { axis -> axis.parameterId == paramA }, "no axis names the deleted parameter")
		assertContentEquals(FloatArray(4), collapsed?.cells?.singleOrNull()?.form?.positionDeltas ?: FloatArray(4), "the slice at the default, where the members rest, is what stays")
		assertSame(influenceA, skin.influences[0], "an unkeyed influence is untouched")
		assertSame(influenceA.vertices, skin.influences[0].vertices)
		assertContentEquals(floatArrayOf(0.5f, 1f), skin.influences[1].weights, "the collapsed influence keeps its weights")
		assertTrue(assertNotNull(source.parameterDeletionOf(paramA)).restChangedOwners.isEmpty(), "the default was on a key, so nothing moves at rest")

		val offKey = model(skin = SkinBinding(listOf(influenceA, influenceB(firstKey = 0.5f))))

		assertEquals(listOf<KeyformOwner>(KeyformOwner.Drawable(drawableId)), assertNotNull(offKey.parameterDeletionOf(paramA)).restChangedOwners, "with the default on no key, the kept slice moves the drawable's rest")
		assertSame(model(skin = null).drawables.single().skin, model(skin = null).withParameterDeleted(paramA).drawables.single().skin, "a drawable with no skin stays without one")
	}
}