package org.umamo.render

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * The base a skinned drawable under no deformer is given at load: where its skin draws it at the default pose, for
 * each vertex the parent holds no weight on, so weight handed back to the parent later draws the vertex where it
 * was.  The canvas mesh, and the base of a vertex the parent already holds, stay as they are.
 */
class SkinRestTest {
	private val boneId = DeformerId("Bone")
	private val tailId = DrawableId("Tail")
	private val otherId = DrawableId("Other")

	/** Where the default pose draws the mesh. */
	private val drawn = floatArrayOf(2f, 4f, 8f, 4f, 8f, 10f, 2f, 10f)

	/** The canvas mesh of a project scaled after it was rigged: twice the drawn size. */
	private val canvas = FloatArray(drawn.size) { componentIndex -> drawn[componentIndex] * 2f }

	/** The bone carries two corners whole and half of a third; the fourth is the parent's. */
	private val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(0, 1, 2), floatArrayOf(1f, 1f, 0.5f), floatArrayOf(-3f, -3f, 3f, -3f, 3f, 3f))))

	/**
	 * A skinned quad resting on its canvas mesh, as a chain merged with no mesh it was cut from does.
	 *
	 * @param DrawableId  id     The drawable.
	 * @param DeformerId? parent Its parent deformer.
	 * @return Drawable The quad.
	 */
	private fun quad(id: DrawableId, parent: DeformerId? = null): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(canvas.copyOf(), floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = null,
			skin = skin,
		)

	private fun puppet(vararg drawables: Drawable): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers =
				listOf(
					Deformer.Rotation(
						id = boneId,
						name = boneId.raw,
						parent = null,
						partId = null,
						baseAngle = 0f,
						geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(5f, 7f, 0f, 1f)))),
						length = 4f,
					),
				),
			drawables = drawables.toList(),
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
			canvasWidth = 32f,
			canvasHeight = 32f,
		)

	@Test
	fun aVertexTheParentHoldsNoWeightOnRestsWhereItsSkinDrawsIt() {
		val model = puppet(quad(tailId))
		val rested = withSkinsRestingAtTheDefaultPose(model, listOf(tailId))
		val before = model.drawables.single().mesh!!
		val after = rested.drawables.single().mesh!!

		// The two corners the bone carries whole come to where the bone puts them: its pivot and their rest.
		assertContentEquals(floatArrayOf(2f, 4f, 8f, 4f), after.localPositions.copyOfRange(0, 4), "the bone's corners rest where they are drawn")
		// The parent holds weight on the other two, so their base already decides where they are drawn.
		assertContentEquals(before.localPositions.copyOfRange(4, 8), after.localPositions.copyOfRange(4, 8), "a corner the parent holds keeps its base")
		assertSame(before.positions, after.positions, "the canvas mesh is the file's")
		assertSame(before.uvs, after.uvs)
		assertSame(before.indices, after.indices)
		assertSame(rested, withSkinsRestingAtTheDefaultPose(rested, listOf(tailId)), "a base already there is left as it is")
	}

	@Test
	fun onlyTheGivenDrawablesUnderNoDeformerAreRested() {
		val model = puppet(quad(tailId), quad(otherId))

		assertSame(model, withSkinsRestingAtTheDefaultPose(model, emptyList()))
		assertEquals(listOf(false, true), withSkinsRestingAtTheDefaultPose(model, listOf(tailId)).drawables.mapIndexed { place, drawable -> drawable === model.drawables[place] }, "the drawable not asked for is the same one")

		// A drawable under a deformer rests in that deformer's space, which the canvas says nothing of.
		val parented = puppet(quad(tailId, parent = boneId))
		assertSame(parented, withSkinsRestingAtTheDefaultPose(parented, listOf(tailId)))
	}
}