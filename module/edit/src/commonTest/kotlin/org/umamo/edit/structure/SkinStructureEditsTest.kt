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
 * Verifies how structural edits update skins: deleting a deformer or reparenting under an influence
 * drops that influence, duplication clones skins and remaps copied bones, and deleting a parameter
 * collapses influence offset grids.
 */
class SkinStructureEditsTest {
	private val paramA = ParameterId("A")
	private val drawableId = DrawableId("d")
	private val boneA = DeformerId("A")
	private val boneB = DeformerId("B")
	private val boneP = DeformerId("P")
	private val mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f), FloatArray(6), intArrayOf(0, 1, 2))

	/** Bone B's offsets, zero on the first key and non-zero on the second. */
	private val movedDeltas = floatArrayOf(7f, 0f, 9f, 0f)

	/**
	 * Builds a two-key offset grid over paramA, zero at [firstKey] and [movedDeltas] at 1.
	 *
	 * @param Float firstKey First key position.
	 * @return KeyformGrid<MeshDeltaForm> Offset grid.
	 */
	private fun offsetsFrom(firstKey: Float): KeyformGrid<MeshDeltaForm> =
		KeyformGrid(
			listOf(KeyformAxis(paramA, floatArrayOf(firstKey, 1f))),
			listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(4))), KeyformCell(intArrayOf(1), MeshDeltaForm(movedDeltas))),
		)

	private val influenceA = SkinInfluence(boneA, intArrayOf(0, 1), floatArrayOf(0.5f, 0.25f), floatArrayOf(10f, 0f, 12f, 0f))

	/**
	 * Returns bone B's influence with offsets starting at [firstKey].
	 *
	 * @param Float firstKey First offset key position.
	 * @return SkinInfluence The influence.
	 */
	private fun influenceB(firstKey: Float = 0f): SkinInfluence = SkinInfluence(boneB, intArrayOf(1, 2), floatArrayOf(0.5f, 1f), floatArrayOf(20f, 0f, 22f, 0f), offsetsFrom(firstKey))

	/**
	 * Creates an unkeyed rotation deformer.
	 *
	 * @param DeformerId  id     Bone id.
	 * @param DeformerId? parent Parent deformer id.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId? = null): Deformer.Rotation = Deformer.Rotation(id, id.raw, parent = parent, partId = null, baseAngle = 0f, geometryGrid = null)

	/**
	 * Builds the fixture model.
	 *
	 * @param DeformerId?  parent Triangle's parent deformer.
	 * @param SkinBinding? skin   Triangle's skin binding.
	 * @return PuppetModel The test model.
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
	 * Returns skin influence deformer ids in order, or null if unskinned.
	 *
	 * @param PuppetModel edited Target model.
	 * @param DrawableId  id     Drawable id.
	 * @return List<DeformerId>? Influence ids, or null.
	 */
	private fun influencesOf(edited: PuppetModel, id: DrawableId = drawableId): List<DeformerId>? =
		edited.drawables.first { drawable -> drawable.id == id }.skin?.influences?.map { influence -> influence.deformerId }

	/** Deleting a bone drops its influence; deleting the last removes the skin binding. */
	@Test
	fun deletingADeformerDropsItsInfluence() {
		val source = model()
		val withoutB = source.withDeformerDeleted(boneB, emptyMap())

		assertEquals(listOf(boneA), influencesOf(withoutB), "bone B's weight goes back to the parent")
		assertSame(influenceA, withoutB.drawables.single().skin!!.influences.single(), "bone A's influence is untouched")
		assertNull(withoutB.withDeformerDeleted(boneA, emptyMap()).drawables.single().skin, "a skin with no influence left is no skin")
		assertSame(source.drawables.single(), source.withDeformerDeleted(boneP, emptyMap()).drawables.single(), "a bone the skin does not name leaves the drawable alone")
	}

	/** Re-homing a drawable under one of its influences drops that influence. */
	@Test
	fun aDrawableRehomedUnderItsOwnInfluenceLosesThatInfluence() {
		val rehomed = model(parent = boneP).withDeformerDeleted(boneP, emptyMap())

		assertEquals(boneA, rehomed.drawables.single().parentDeformerId, "the triangle lands under bone P's parent")
		assertEquals(listOf(boneB), influencesOf(rehomed), "and its weight on bone A is its parent's now")
	}

	/** Reparenting a drawable under one of its influences drops that influence. */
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

	/** Duplicating a drawable clones its rest positions and offset cells while sharing indices and weights. */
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

	/** Copying a drawable alongside a bone remaps that influence to the bone's copy. */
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

	/** Deleting a parameter collapses offset grids at default and reports drawables whose rest shape changes. */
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