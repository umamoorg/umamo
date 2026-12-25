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
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins which deformers a pose draws: one whose own keyform grid, and every grid up its parent chain, brackets the
 * pose, with the chain reaching the root; and that the warp and bone forms of the question each answer for their own
 * kind alone.
 */
class DeformerDrawnAtTest {
	private val swing = ParameterId("Swing")
	private val cage = DeformerId("cage")
	private val spine = DeformerId("spine")
	private val late = DeformerId("late")
	private val underLate = DeformerId("underLate")
	private val unkeyed = DeformerId("unkeyed")
	private val loopA = DeformerId("loopA")
	private val loopB = DeformerId("loopB")

	private fun warp(id: DeformerId, parent: DeformerId?, keys: FloatArray): Deformer.Warp =
		Deformer.Warp(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			rows = 1,
			columns = 1,
			isQuadTransform = false,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(swing, keys)), keys.indices.map { keyIndex -> KeyformCell(intArrayOf(keyIndex), WarpLatticeForm(FloatArray(8))) }),
		)

	private fun bone(id: DeformerId, parent: DeformerId?, keys: FloatArray?): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid =
				keys?.let { axisKeys ->
					KeyformGrid(listOf(KeyformAxis(swing, axisKeys)), axisKeys.indices.map { keyIndex -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(0f, 0f, 0f, 1f)) })
				},
		)

	/**
	 * A rig keyed on one parameter from -1 to 1: a warp and a bone inside it keyed across the range, a bone keyed
	 * only from 0.5 up with a warp inside it, a bone with no keys, and two bones parented to each other.
	 */
	private val model =
		PuppetModel(
			parameters = listOf(Parameter(swing, "Swing", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers =
				listOf(
					warp(cage, null, floatArrayOf(-1f, 1f)),
					bone(spine, cage, floatArrayOf(-1f, 1f)),
					bone(late, null, floatArrayOf(0.5f, 1f)),
					warp(underLate, late, floatArrayOf(-1f, 1f)),
					bone(unkeyed, null, null),
					bone(loopA, loopB, floatArrayOf(-1f, 1f)),
					bone(loopB, loopA, floatArrayOf(-1f, 1f)),
				),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
		)

	private val atRest = model.defaultValueLookup()
	private val raised = model.poseValueLookup(mapOf(swing to 0.75f))

	@Test
	fun aDeformerKeyedAcrossThePoseIsDrawnWithItsWholeChain() {
		assertTrue(model.deformerDrawnAt(cage, atRest))
		assertTrue(model.deformerDrawnAt(spine, atRest), "a bone inside a drawn warp")
	}

	@Test
	fun aPoseOutsideADeformersKeysHidesItAndWhatIsInsideIt() {
		assertFalse(model.deformerDrawnAt(late, atRest), "keyed from 0.5 up, so hidden at the default")
		assertFalse(model.deformerDrawnAt(underLate, atRest), "and so is the warp inside it, though its own keys bracket the pose")
		assertTrue(model.deformerDrawnAt(late, raised))
		assertTrue(model.deformerDrawnAt(underLate, raised))
	}

	@Test
	fun anUnkeyedACyclicAndAMissingDeformerAreNeverDrawn() {
		assertFalse(model.deformerDrawnAt(unkeyed, atRest))
		assertFalse(model.deformerDrawnAt(loopA, atRest), "a parent chain that never reaches the root")
		assertFalse(model.deformerDrawnAt(DeformerId("gone"), atRest))
	}

	@Test
	fun eachKindsQuestionAnswersForItsOwnKindAlone() {
		assertTrue(model.warpDrawnAt(cage, atRest))
		assertFalse(model.boneDrawnAt(cage, atRest), "a warp is not a bone")
		assertTrue(model.boneDrawnAt(spine, atRest))
		assertFalse(model.warpDrawnAt(spine, atRest), "a bone is not a warp")
		assertFalse(model.boneDrawnAt(late, atRest), "a bone the pose hides")
		assertTrue(model.boneDrawnAt(late, raised))
		assertFalse(model.boneDrawnAt(DeformerId("gone"), atRest))
	}
}