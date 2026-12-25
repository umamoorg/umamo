package org.umamo.ui.workspace.spaces.parameters

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.BlendWeightLimit
import org.umamo.runtime.model.BlendWeightLimitPoint
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.WarpForm
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the effective object -> parameters relation behind the filter: a drawable's set unions its own
 * keyform axes with its whole parent deformer chain's and with those of any deformer its skin weights it to, a
 * deformer's unions its ancestors', and an empty selection yields nothing.
 */
class ParameterObjectBindingTest {
	private val angleX = ParameterId("ParamAngleX")
	private val angleY = ParameterId("ParamAngleY")
	private val angleZ = ParameterId("ParamAngleZ")
	private val offsetParam = ParameterId("ParamOffset")

	/** A warp deformer keyed on [paramId] (a 1x1 grid), nesting under [parent]. */
	private fun warp(id: String, parent: DeformerId?, paramId: ParameterId): Deformer.Warp =
		Deformer.Warp(
			id = DeformerId(id),
			name = id,
			parent = parent,
			partId = null,
			rows = 1,
			columns = 1,
			isQuadTransform = true,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(paramId, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(floatArrayOf(0f, 0f))))),
		)

	/** A drawable under [parentDeformerId], keyed on [ownParamId] when non-null. */
	private fun drawable(id: String, parentDeformerId: DeformerId?, ownParamId: ParameterId?): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = parentDeformerId,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = null,
			geometryGrid =
				ownParamId?.let {
					KeyformGrid(listOf(KeyformAxis(it, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(0f, 0f)))))
				},
		)

	/** A model holding [drawables] and [deformers]. */
	private fun model(drawables: List<Drawable>, deformers: List<Deformer>): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = deformers,
			drawables = drawables,
			rootChildren = emptyList(),
			rootPartId = null,
		)

	/** A selected drawable's set unions its own axis with every parent deformer's up the chain. */
	@Test
	fun drawableInheritsParentDeformerChainAxes() {
		// Chain: warp1 (angleX) <- warp2 (angleY); drawable keyed on angleZ, deformed by warp2.
		val warp1 = warp("w1", parent = null, paramId = angleX)
		val warp2 = warp("w2", parent = warp1.id, paramId = angleY)
		val art = drawable("d", parentDeformerId = warp2.id, ownParamId = angleZ)
		val puppet = model(listOf(art), listOf(warp1, warp2))

		val result = effectiveParameterIds(puppet, Selection(setOf(SelectionTarget.Drawable(art.id))))
		assertEquals(setOf(angleX, angleY, angleZ), result)
	}

	/**
	 * A skinned drawable's set also holds the chain of every deformer its vertices are weighted to, and the axes of
	 * the offsets keyed on those vertices: each moves the drawable as its parent's chain does.
	 */
	@Test
	fun aSkinnedDrawableInheritsTheChainsOfTheDeformersItIsWeightedTo() {
		// The drawable sits under w1 (angleX) and is weighted to w3 (angleZ), which sits under w2 (angleY).
		val warp1 = warp("w1", parent = null, paramId = angleX)
		val warp2 = warp("w2", parent = null, paramId = angleY)
		val warp3 = warp("w3", parent = warp2.id, paramId = angleZ)
		val offsets = KeyformGrid(listOf(KeyformAxis(offsetParam, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(0f, 0f)))))
		val weighted = drawable("d", parentDeformerId = warp1.id, ownParamId = null).copy(skin = SkinBinding(listOf(SkinInfluence(warp3.id, intArrayOf(0), floatArrayOf(1f), floatArrayOf(0f, 0f), offsets))))
		val puppet = model(listOf(weighted), listOf(warp1, warp2, warp3))

		assertEquals(setOf(angleX, angleY, angleZ, offsetParam), effectiveParameterIds(puppet, Selection(setOf(SelectionTarget.Drawable(weighted.id)))))
		assertEquals(setOf(angleX), effectiveParameterIds(model(listOf(weighted.copy(skin = null)), listOf(warp1, warp2, warp3)), Selection(setOf(SelectionTarget.Drawable(weighted.id)))), "with no skin, only its parent's chain")
	}

	/** A selected deformer's set unions its own axis with its ancestors'. */
	@Test
	fun deformerUnionsAncestors() {
		val warp1 = warp("w1", parent = null, paramId = angleX)
		val warp2 = warp("w2", parent = warp1.id, paramId = angleY)
		val puppet = model(emptyList(), listOf(warp1, warp2))

		val result = effectiveParameterIds(puppet, Selection(setOf(SelectionTarget.Deformer(warp2.id))))
		assertEquals(setOf(angleX, angleY), result, "the deformer contributes its own axis plus its parent's")
	}

	/** An empty selection affects no parameters. */
	@Test
	fun emptySelectionIsEmpty() {
		val puppet = model(listOf(drawable("d", parentDeformerId = null, ownParamId = angleX)), emptyList())
		assertTrue(effectiveParameterIds(puppet, Selection()).isEmpty())
	}

	/**
	 * A blend-shape binding is an object -> parameter edge like a keyform axis: an object whose ONLY
	 * link to a parameter is a blend shape still lists it.  Limit-curve constraint parameters are NOT
	 * edges - a limit gates the binding's weight, it does not key the object.
	 */
	@Test
	fun blendShapeBindingsAreEdgesButLimitConstraintsAreNot() {
		val shrink = ParameterId("ParamShrink")
		val binding =
			BlendShapeBinding(
				parameterId = shrink,
				keys = floatArrayOf(-1f, 0f),
				neutralIndex = 1,
				forms = listOf(WarpForm(floatArrayOf(0f, 0f)), null),
				limits = listOf(BlendWeightLimit(angleX, listOf(BlendWeightLimitPoint(0f, 1f)))),
			)
		val warpWithBlendShape =
			warp("w1", parent = null, paramId = angleY).copy(blendShapes = listOf(binding))
		val meshBinding =
			BlendShapeBinding(
				parameterId = shrink,
				keys = floatArrayOf(-1f, 0f),
				neutralIndex = 1,
				forms = listOf(MeshForm(floatArrayOf(0f, 0f)), null),
			)
		val art =
			drawable("d", parentDeformerId = warpWithBlendShape.id, ownParamId = null)
				.copy(blendShapes = listOf(meshBinding))
		val puppet = model(listOf(art), listOf(warpWithBlendShape))

		val drawableResult = effectiveParameterIds(puppet, Selection(setOf(SelectionTarget.Drawable(art.id))))
		assertEquals(
			setOf(shrink, angleY),
			drawableResult,
			"drawable: own blend driver + chain's grid axis + chain's blend driver; limit param angleX excluded",
		)
		val deformerResult = effectiveParameterIds(puppet, Selection(setOf(SelectionTarget.Deformer(warpWithBlendShape.id))))
		assertEquals(setOf(shrink, angleY), deformerResult, "deformer: own axis + own blend driver; limit param excluded")
	}

	/**
	 * A glue's intensity track affects the drawables it welds: scrubbing its parameter visibly moves
	 * their vertices, so selecting either welded mesh must keep that parameter in the filtered list.
	 * Glues were the one owner this walk missed.
	 */
	@Test
	fun glueIntensityCountsForItsWeldedDrawables() {
		val meshA = drawable("a", parentDeformerId = null, ownParamId = null)
		val meshB = drawable("b", parentDeformerId = null, ownParamId = angleZ)
		val weld =
			Glue(
				meshA = meshA.id,
				meshB = meshB.id,
				pairs = emptyList(),
				channelGrids =
					ChannelGrids(
						mapOf(
							FormChannel.GLUE_INTENSITY to
								KeyformGrid(
									listOf(KeyformAxis(angleX, floatArrayOf(-1f, 1f))),
									listOf(
										KeyformCell(intArrayOf(0), ChannelValue.Scalar(0.5f)),
										KeyformCell(intArrayOf(1), ChannelValue.Scalar(1f)),
									),
								),
						),
					),
			)
		val puppet = model(listOf(meshA, meshB), emptyList()).copy(glues = listOf(weld))

		val result = effectiveParameterIds(puppet, Selection(setOf(SelectionTarget.Drawable(meshA.id))))
		assertEquals(setOf(angleX), result, "the weld's driving parameter counts for a welded drawable")

		val marks = puppet.parameterKeyMarks()
		assertEquals(listOf(-1f, 1f), marks[angleX]?.gridKeys, "the glue's keys show as slider marks")
	}
}