package org.umamo.ui.transform

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * What an export would take from a drawable's weights, on the skin rig: the vertices under too many deformers, the
 * triangles whose corners have none in common, and when the answer is worked out again.
 */
class ExportWeightLossTest {
	/**
	 * The rig with the strip changed.
	 *
	 * @param Function change The strip's change.
	 * @return PuppetModel The rig.
	 */
	private fun rigWith(change: (Drawable) -> Drawable): PuppetModel {
		val rig = SkinTestRig.model()

		return rig.copy(drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) change(drawable) else drawable })
	}

	/** The strip of a rig. */
	private fun stripOf(model: PuppetModel): Drawable = model.drawables.single { drawable -> drawable.id == SkinTestRig.strip }

	/** What an export would take from a rig's strip. */
	private fun lossOf(model: PuppetModel): ExportWeightLoss? = exportWeightLossOf(model, stripOf(model))

	/**
	 * An influence over some of the strip's vertices.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @param Pair       members    Each vertex with its weight, ascending.
	 * @return SkinInfluence The influence.
	 */
	private fun influence(deformerId: DeformerId, vararg members: Pair<Int, Float>): SkinInfluence =
		SkinInfluence(deformerId, members.map { (vertexIndex, _) -> vertexIndex }.toIntArray(), members.map { (_, weight) -> weight }.toFloatArray(), FloatArray(members.size * 2))

	/** A skin whose first triangle has a deformer in common for every two of its corners and none for all three. */
	private fun pairwiseSkin(): SkinBinding = SkinBinding(listOf(influence(SkinTestRig.upper, 0 to 0.6f, 1 to 0.4f), influence(SkinTestRig.lower, 1 to 0.6f, 2 to 0.4f, 3 to 1f)))

	@Test
	fun aVertexUnderThreeDeformersLosesWeightAndOneUnderTwoDoesNot() {
		val loss = assertNotNull(lossOf(SkinTestRig.model()))

		assertEquals(listOf(1, 2), loss.vertices.toList(), "both bones and the cage hold the two in the middle")
		assertEquals(emptyList(), loss.triangles.toList(), "with those held to two, every triangle has the cage")
		assertNull(lossOf(rigWith { strip -> strip.copy(skin = SkinBinding(listOf(influence(SkinTestRig.upper, 0 to 1f, 1 to 0.5f, 2 to 0.25f)))) }), "one bone and the cage are two")
		assertNull(lossOf(rigWith { strip -> strip.copy(skin = null) }))
	}

	/** Each corner of the first triangle is under two deformers of the three and no two under the same two, so none has all three. */
	@Test
	fun aTriangleWithNoDeformerInCommonLosesWeight() {
		val loss = assertNotNull(lossOf(rigWith { strip -> strip.copy(skin = pairwiseSkin()) }))

		assertEquals(listOf(0), loss.triangles.toList())
		assertEquals(1, loss.vertices.size, "one corner gives a weight up for it")
	}

	/** A mesh that names a vertex it does not have is left to whoever reports it. */
	@Test
	fun aBrokenMeshHasNoLossToTell() {
		assertNull(lossOf(rigWith { strip -> strip.copy(mesh = strip.mesh?.let { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, intArrayOf(0, 1, 9)) }) }))
	}

	/** A runtime that plays any weights has nothing to warn of, and the memo follows a change of target. */
	@Test
	fun aTargetThatPlaysAnyWeightsLosesNone() {
		val memo = ExportWeightLossMemo()

		for (target in RuntimeTarget.entries + RuntimeTarget.entries.reversed()) {
			val targeted = SkinTestRig.model().copy(runtimeTarget = target)
			val expected = if (target == RuntimeTarget.NoTarget) null else listOf(1, 2)
			assertEquals(expected, lossOf(targeted)?.vertices?.toList(), "$target")
			assertEquals(expected, memo.lossOf(targeted, stripOf(targeted))?.vertices?.toList(), "$target, from the memo")
		}
	}

	@Test
	fun theAnswerIsKeptUntilTheWeightsTheTrianglesOrTheTreeChange() {
		val model = SkinTestRig.model()
		val memo = ExportWeightLossMemo()
		val first = assertNotNull(memo.lossOf(model, stripOf(model)))
		val skin = assertNotNull(stripOf(model).skin)

		assertSame(first, memo.lossOf(model, stripOf(model)))

		val moved = rigOver(model) { strip -> strip.copy(skin = SkinBinding(skin.influences.map { held -> held.copy(restPositions = FloatArray(held.restPositions.size)) })) }
		assertSame(first, memo.lossOf(moved, stripOf(moved)), "a move leaves the weights")

		val turned = moved.copy(deformers = moved.deformers.map { deformer -> if (deformer is Deformer.Rotation) deformer.copy(baseAngle = 30f) else deformer })
		assertSame(first, memo.lossOf(turned, stripOf(turned)), "and so does a turned bone")

		// The same vertices are over the limit still, so what is drawn for them stays.
		val reweighted = rigOver(model) { strip -> strip.copy(skin = SkinBinding(skin.influences.map { held -> held.copy(weights = FloatArray(held.weights.size) { memberIndex -> held.weights[memberIndex] * 0.9f }) })) }
		assertSame(first, memo.lossOf(reweighted, stripOf(reweighted)))

		val single = rigOver(model) { strip -> strip.copy(skin = SkinBinding(skin.influences.take(1))) }
		assertNull(memo.lossOf(single, stripOf(single)), "one bone fits")

		val again = assertNotNull(memo.lossOf(model, stripOf(model)))
		assertNotSame(first, again)
		assertEquals(first.vertices.toList(), again.vertices.toList())

		// The same two triangles the other way round: the loss is told by their ordinals.
		val pairwise = rigOver(model) { strip -> strip.copy(skin = pairwiseSkin()) }
		assertEquals(listOf(0), memo.lossOf(pairwise, stripOf(pairwise))?.triangles?.toList())
		val reordered =
			rigOver(pairwise) { strip ->
				val mesh = assertNotNull(strip.mesh)

				strip.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, (mesh.indices.drop(3) + mesh.indices.take(3)).toIntArray()))
			}
		assertEquals(listOf(1), memo.lossOf(reordered, stripOf(reordered))?.triangles?.toList())
		assertNotNull(memo.lossOf(model, stripOf(model)))

		// The two bones cost the first triangle the same, so it goes to whichever stands nearer the root.
		val tied = rigOver(model) { strip -> strip.copy(skin = SkinBinding(listOf(influence(SkinTestRig.upper, 0 to 0.6f, 1 to 0.5f), influence(SkinTestRig.lower, 1 to 0.5f, 2 to 0.6f, 3 to 1f)))) }
		val swapped =
			tied.copy(
				deformers =
					tied.deformers.map { deformer ->
						when (deformer.id) {
							SkinTestRig.upper -> (deformer as Deformer.Rotation).copy(parent = SkinTestRig.lower)
							SkinTestRig.lower -> (deformer as Deformer.Rotation).copy(parent = SkinTestRig.cage)
							else -> deformer
						}
					},
			)
		assertEquals(listOf(2), memo.lossOf(tied, stripOf(tied))?.vertices?.toList())
		assertEquals(listOf(0), memo.lossOf(swapped, stripOf(swapped))?.vertices?.toList(), "the bones trade places")
	}

	/**
	 * A rig with its strip changed.
	 *
	 * @param PuppetModel model  The rig.
	 * @param Function    change The strip's change.
	 * @return PuppetModel The changed rig.
	 */
	private fun rigOver(model: PuppetModel, change: (Drawable) -> Drawable): PuppetModel =
		model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == SkinTestRig.strip) change(drawable) else drawable })
}