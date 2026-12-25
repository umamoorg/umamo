package org.umamo.ui.viewport.gizmo

import org.umamo.edit.VertexGroupRef
import org.umamo.render.puppet.OVERLAY_WEIGHT_UNHELD
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests the weights shown by the mesh overlay: the active group's weight on its members, 0 where only another
 * group holds the vertex, unheld where no group weights it, and the remaining share for the parent.
 */
class VertexGroupWeightsTest {
	private val upper = DeformerId("upper")
	private val lower = DeformerId("lower")

	/**
	 * Five vertices: 0 is wholly on the upper bone, 1 is on both with a quarter left over, 2 is wholly on the lower
	 * bone, 3 is a member of the upper bone with weight 0, and 4 is in no group.
	 */
	private val skin =
		SkinBinding(
			listOf(
				SkinInfluence(upper, intArrayOf(0, 1, 3), floatArrayOf(1f, 0.5f, 0f), FloatArray(6)),
				SkinInfluence(lower, intArrayOf(1, 2), floatArrayOf(0.25f, 1f), FloatArray(4)),
			),
		)

	/** A member shows its weight, another group's vertex 0, and a vertex no group gives any weight is unheld, a member at 0 included. */
	@Test
	fun aGroupShowsItsWeightsAndWhatNoGroupHolds() {
		assertEquals(listOf(1f, 0.5f, 0f, OVERLAY_WEIGHT_UNHELD, OVERLAY_WEIGHT_UNHELD), shownVertexWeights(skin, VertexGroupRef.OfDeformer(upper), 5).toList())
		assertEquals(listOf(0f, 0.25f, 1f, OVERLAY_WEIGHT_UNHELD, OVERLAY_WEIGHT_UNHELD), shownVertexWeights(skin, VertexGroupRef.OfDeformer(lower), 5).toList())
	}

	/** The parent's share is what the bones leave, the whole of a vertex in no group included, and never unheld. */
	@Test
	fun theParentsShareIsWhatTheBonesLeave() {
		assertEquals(listOf(0f, 0.25f, 0f, 1f, 1f), shownVertexWeights(skin, VertexGroupRef.ParentShare, 5).toList())
	}

	/** A drawable with no group has nothing to show, whichever group is named; so has a group it does not have. */
	@Test
	fun aDrawableWithNoGroupIsUnheldThroughout() {
		assertEquals(List(3) { OVERLAY_WEIGHT_UNHELD }, shownVertexWeights(null, VertexGroupRef.ParentShare, 3).toList())
		assertEquals(List(3) { OVERLAY_WEIGHT_UNHELD }, shownVertexWeights(SkinBinding(emptyList()), VertexGroupRef.ParentShare, 3).toList())
		assertEquals(listOf(0f, 0f, 0f, OVERLAY_WEIGHT_UNHELD, OVERLAY_WEIGHT_UNHELD), shownVertexWeights(skin, VertexGroupRef.OfDeformer(DeformerId("absent")), 5).toList())
	}

	/** A group with no member yet colors the vertices other groups hold as 0 and leaves the rest unheld. */
	@Test
	fun anEmptyGroupShowsNoWeightAnywhere() {
		val withEmpty = SkinBinding(skin.influences + SkinInfluence(DeformerId("empty"), IntArray(0), FloatArray(0), FloatArray(0)))

		assertEquals(listOf(0f, 0f, 0f, OVERLAY_WEIGHT_UNHELD, OVERLAY_WEIGHT_UNHELD), shownVertexWeights(withEmpty, VertexGroupRef.OfDeformer(DeformerId("empty")), 5).toList())
	}
}