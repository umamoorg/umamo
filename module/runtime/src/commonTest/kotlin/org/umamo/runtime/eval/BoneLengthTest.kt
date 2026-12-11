package org.umamo.runtime.eval

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * Pins the length a bone gets when its source stored none, and where a length puts the tail.
 */
class BoneLengthTest {
	private val swing = ParameterId("Swing")
	private val root = DeformerId("root")
	private val child = DeformerId("child")

	/**
	 * A bone whose pivot sits at ([originX], [originY]) in its parent's space only at the middle key, where the
	 * default lands; the outer keys sit far off, so a rule reading the wrong cell is seen.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?, originX: Float, originY: Float): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid =
				KeyformGrid(
					axes = listOf(KeyformAxis(swing, floatArrayOf(-1f, 0f, 1f))),
					cells =
						listOf(
							KeyformCell(intArrayOf(0), RotationPivotForm(900f, 900f, -30f, 1f)),
							KeyformCell(intArrayOf(1), RotationPivotForm(originX, originY, 0f, 1f)),
							KeyformCell(intArrayOf(2), RotationPivotForm(-900f, -900f, 30f, 1f)),
						),
				),
		)

	private fun warp(id: DeformerId, parent: DeformerId?): Deformer.Warp =
		Deformer.Warp(id = id, name = id.raw, parent = parent, partId = null, rows = 1, columns = 1, isQuadTransform = false, geometryGrid = null)

	private fun model(vararg deformers: Deformer, canvasWidth: Float = 2000f, canvasHeight: Float = 3000f): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(swing, "Swing", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = deformers.toList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
			canvasWidth = canvasWidth,
			canvasHeight = canvasHeight,
		)

	@Test
	fun theTailSitsStraightUpTheBonesOwnSpace() {
		assertContentEquals(floatArrayOf(0f, -120f), boneTailLocal(120f))
	}

	@Test
	fun aBoneWithOneChildBoneReachesItsPivotAtRest() {
		val puppet = model(bone(root, null, 500f, 500f), bone(child, root, 30f, -40f))

		assertEquals(50f, puppet.defaultBoneLengthOf(root), "the child's pivot at the default's cell, in the bone's own space")
	}

	@Test
	fun aBoneWithNoChildBoneTakesAShareOfTheShorterSide() {
		val puppet = model(bone(root, null, 500f, 500f), warp(child, root))

		assertEquals(200f, puppet.defaultBoneLengthOf(root), "a warp child is not a bone to reach")
		assertEquals(200f, model(bone(root, null, 500f, 500f), canvasWidth = 5000f, canvasHeight = 2000f).defaultBoneLengthOf(root), "the shorter side, whichever it is")
	}

	@Test
	fun aBoneWithSeveralChildBonesTakesTheCanvasShare() {
		val puppet = model(bone(root, null, 500f, 500f), bone(child, root, 30f, -40f), bone(DeformerId("other"), root, 0f, -80f))

		assertEquals(200f, puppet.defaultBoneLengthOf(root))
	}

	@Test
	fun aChildBoneOnThePivotOrUnkeyedIsNoReach() {
		val onThePivot = model(bone(root, null, 500f, 500f), bone(child, root, 0f, 0f))
		val unkeyed = model(bone(root, null, 500f, 500f), bone(child, root, 30f, -40f).copy(geometryGrid = null))

		assertEquals(200f, onThePivot.defaultBoneLengthOf(root))
		assertEquals(200f, unkeyed.defaultBoneLengthOf(root))
	}

	@Test
	fun aCanvasWithNoSizeGivesALoneBoneNoBody() {
		assertEquals(0f, model(bone(root, null, 500f, 500f), canvasWidth = 0f, canvasHeight = 0f).defaultBoneLengthOf(root))
	}

	@Test
	fun everyBoneOfAModelTakesItsLengthAndWarpsAreLeftAlone() {
		val lattice = warp(DeformerId("lattice"), null)
		val puppet = model(bone(root, null, 500f, 500f).copy(length = 7f), bone(child, root, 30f, -40f), lattice)
		val sized = puppet.withDefaultBoneLengths()

		assertEquals(50f, (sized.deformerById.getValue(root) as Deformer.Rotation).length, "a length the source did not store is replaced")
		assertEquals(200f, (sized.deformerById.getValue(child) as Deformer.Rotation).length)
		assertSame(lattice, sized.deformerById.getValue(lattice.id))
	}

	@Test
	fun aModelWithNoBoneIsHandedBackAsItIs() {
		val puppet = model(warp(root, null))

		assertSame(puppet, puppet.withDefaultBoneLengths())
	}
}