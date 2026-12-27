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
 * Pins the length a bone gets when its source stored none, where a length puts the tail, and what a length measured on
 * the canvas is in the bone's own space.
 */
class BoneLengthTest {
	private val swing = ParameterId("Swing")
	private val root = DeformerId("root")
	private val child = DeformerId("child")

	/**
	 * A bone whose pivot sits at ([originX], [originY]) in its parent's space only at the middle key, where the
	 * default lands, at [scale]; the outer keys sit far off at another scale, so a rule reading the wrong cell is seen.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?, originX: Float, originY: Float, scale: Float = 1f, length: Float = 0f): Deformer.Rotation =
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
							KeyformCell(intArrayOf(0), RotationPivotForm(900f, 900f, -30f, 3f)),
							KeyformCell(intArrayOf(1), RotationPivotForm(originX, originY, 0f, scale)),
							KeyformCell(intArrayOf(2), RotationPivotForm(-900f, -900f, 30f, 7f)),
						),
				),
			length = length,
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

	private fun lengthOf(model: PuppetModel, id: DeformerId): Float = (model.deformerById.getValue(id) as Deformer.Rotation).length

	private fun defaultLengthOf(model: PuppetModel): Float = lengthOf(model.withDefaultBoneLengths(), root)

	@Test
	fun theTailSitsStraightUpTheBonesOwnSpace() {
		assertContentEquals(floatArrayOf(0f, -120f), boneTailLocal(120f))
	}

	@Test
	fun aBoneWithOneChildBoneReachesItsPivotAtRest() {
		val puppet = model(bone(root, null, 500f, 500f), bone(child, root, 30f, -40f))

		assertEquals(50f, defaultLengthOf(puppet), "the child's pivot at the default's cell, in the bone's own space")
	}

	@Test
	fun aBoneWithNoChildBoneTakesAShareOfTheShorterSide() {
		val puppet = model(bone(root, null, 500f, 500f), warp(child, root))

		assertEquals(200f, defaultLengthOf(puppet), "a warp child is not a bone to reach")
		assertEquals(200f, defaultLengthOf(model(bone(root, null, 500f, 500f), canvasWidth = 5000f, canvasHeight = 2000f)), "the shorter side, whichever it is")
	}

	@Test
	fun aBoneWithSeveralChildBonesTakesTheCanvasShare() {
		val puppet = model(bone(root, null, 500f, 500f), bone(child, root, 30f, -40f), bone(DeformerId("other"), root, 0f, -80f))

		assertEquals(200f, defaultLengthOf(puppet))
	}

	@Test
	fun aChildBoneOnThePivotOrUnkeyedIsNoReach() {
		val onThePivot = model(bone(root, null, 500f, 500f), bone(child, root, 0f, 0f))
		val unkeyed = model(bone(root, null, 500f, 500f), bone(child, root, 30f, -40f).copy(geometryGrid = null))

		assertEquals(200f, defaultLengthOf(onThePivot))
		assertEquals(200f, defaultLengthOf(unkeyed))
	}

	@Test
	fun aCanvasWithNoSizeGivesALoneBoneNoBody() {
		assertEquals(0f, defaultLengthOf(model(bone(root, null, 500f, 500f), canvasWidth = 0f, canvasHeight = 0f)))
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
		assertSame(puppet, puppet.withBoneLengthsFromCanvas())
	}

	@Test
	fun aLengthOnTheCanvasIsDividedByEveryScaleAboveTheBone() {
		val lattice = DeformerId("lattice")
		val puppet =
			model(
				bone(root, null, 500f, 500f, scale = 0.5f, length = 100f),
				warp(lattice, root),
				bone(child, lattice, 0.5f, 0.5f, scale = 0.25f, length = 100f),
				bone(DeformerId("tip"), child, 0f, -10f, scale = 8f, length = 100f),
			)
		val own = puppet.withBoneLengthsFromCanvas()

		assertEquals(200f, lengthOf(own, root), "its own scale")
		assertEquals(800f, lengthOf(own, child), "its own and the bone's above the warp, which adds none")
		assertEquals(100f, lengthOf(own, DeformerId("tip")), "scales that cancel leave the length exactly as it was")
		assertEquals(listOf(100f, 100f, 100f), own.boneLengthsOnCanvas().values.toList(), "and back again")
	}

	@Test
	fun theRestScaleIsWhatTheKeysBlendToAtTheDefault() {
		val betweenKeys = model(bone(root, null, 500f, 500f, scale = 1f, length = 100f)).let { puppet -> puppet.copy(parameters = puppet.parameters.map { parameter -> parameter.copy(default = 0.5f) }) }

		assertEquals(25f, lengthOf(betweenKeys.withBoneLengthsFromCanvas(), root), "halfway from 1 to 7 is 4")
	}

	@Test
	fun aBoneWithNoScaleToMeasureByKeepsItsLength() {
		val keptAtNothing = model(bone(root, null, 500f, 500f, scale = 0f, length = 100f), bone(child, root, 0f, -10f, scale = 2f, length = 100f))
		val undrawn = model(bone(root, null, 500f, 500f, scale = 4f, length = 100f)).let { puppet -> puppet.copy(parameters = puppet.parameters.map { parameter -> parameter.copy(default = 5f) }) }

		for (puppet in listOf(keptAtNothing, undrawn)) {
			for (bone in puppet.deformers) {
				assertEquals(100f, lengthOf(puppet.withBoneLengthsFromCanvas(), bone.id), "read as it is")
				assertEquals(100f, puppet.boneLengthsOnCanvas()[bone.id], "and written as it is")
			}
		}
	}

	@Test
	fun aNegativeScaleMeasuresByItsSize() {
		assertEquals(200f, lengthOf(model(bone(root, null, 500f, 500f, scale = -0.5f, length = 100f)).withBoneLengthsFromCanvas(), root))
	}

	@Test
	fun theCanvasShareIsALengthOnTheCanvasAndTheReachIsNot() {
		val puppet = model(bone(root, null, 500f, 500f, scale = 0.5f), bone(child, root, 30f, -40f, scale = 0.5f)).withDefaultBoneLengths()

		assertEquals(50f, lengthOf(puppet, root), "the child's pivot is in the bone's own space already")
		assertEquals(800f, lengthOf(puppet, child), "200 on the canvas at a quarter of the size")
	}
}