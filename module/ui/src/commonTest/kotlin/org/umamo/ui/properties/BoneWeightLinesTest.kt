package org.umamo.ui.properties

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.ui.transform.SkinTestRig
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The lines the Bone Weights section draws, over the skin rig's strip: four vertices, the first three weighted to
 * the upper bone and the last three to the lower, with the middle two leaving a quarter with the parent.
 */
class BoneWeightLinesTest {
	private fun drawable(id: String): Drawable = SkinTestRig.model().drawables.first { drawable -> drawable.id.raw == id }

	private val strip = drawable(SkinTestRig.strip.raw)

	@Test
	fun eachWeightedDeformerHasALineInTheSkinsOrderThenTheParent() {
		assertEquals(listOf(BoneWeightLine(SkinTestRig.upper, 3), BoneWeightLine(SkinTestRig.lower, 3), BoneWeightLine(null, 2)), boneWeightLines(strip))
	}

	/** A parent no vertex leaves any weight has no line. */
	@Test
	fun aParentLeftNoWeightHasNoLine() {
		val whole = strip.copy(skin = SkinBinding(listOf(SkinInfluence(SkinTestRig.upper, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), FloatArray(8)))))

		assertEquals(listOf(BoneWeightLine(SkinTestRig.upper, 4)), boneWeightLines(whole))
	}

	/** A member at weight 0 follows its deformer no way, so it is not counted there. */
	@Test
	fun aMemberAtNoWeightIsNotCounted() {
		val skin = checkNotNull(strip.skin)
		val upper = skin.influences[0].copy(weights = floatArrayOf(1f, 0f, 0.25f))

		assertEquals(
			listOf(BoneWeightLine(SkinTestRig.upper, 2), BoneWeightLine(SkinTestRig.lower, 3), BoneWeightLine(null, 2)),
			boneWeightLines(strip.copy(skin = SkinBinding(listOf(upper, skin.influences[1])))),
		)
	}

	@Test
	fun aDrawableWithNoSkinHasNoLines() {
		assertEquals(emptyList(), boneWeightLines(drawable(SkinTestRig.parentShare.raw)))
	}
}