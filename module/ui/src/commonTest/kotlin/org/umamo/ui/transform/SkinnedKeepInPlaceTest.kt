package org.umamo.ui.transform

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.ui.assertArrayNear
import org.umamo.ui.transform.SkinTestRig.cage
import org.umamo.ui.transform.SkinTestRig.lower
import org.umamo.ui.transform.SkinTestRig.lowerShare
import org.umamo.ui.transform.SkinTestRig.poses
import org.umamo.ui.transform.SkinTestRig.strip
import org.umamo.ui.transform.SkinTestRig.upper
import org.umamo.ui.transform.SkinTestRig.upperShare
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * Pins that an edit of a deformer's own space keeps skinned art where it rests: an Edit-mode edit of a bone's rest
 * and a reshape of a warp's lattice re-express the vertices weighted to that deformer, as they re-express what is
 * under it, so the mesh rests where it rested and its keyed motion stays what it was.
 *
 * The oracle is [SkinTestRig]'s shares: each influence's members also stand under the same deformer as a drawable
 * with no skin, which the edit keeps in place as a child, so the skinned mesh must stay on their weighted sum at
 * every pose.
 */
class SkinnedKeepInPlaceTest {
	private val rest = emptyMap<ParameterId, Float>()
	private val tolerance = 1e-2f
	private val caged = DrawableId("caged")
	private val cagedShare = DrawableId("cagedShare")
	private val rootShare = DrawableId("rootShare")

	/** A bone's edited rest leaves the strip resting where it rested, the members on that bone moved with its frame. */
	@Test
	fun aBonesEditedRestLeavesTheVerticesWeightedToItInPlace() {
		val model = SkinTestRig.model()
		val binding = assertNotNull(model.drawables.first().skin)
		// The upper bone rests from (100, -100) to (160, -100) in world space; its head goes left and down, its tail further.
		val edit = boneRestOf(model, mapOf(upper to floatArrayOf(95f, -108f, 150f, -125f)))

		assertEquals(0, edit.unconvertedCount)
		assertStripHolds(model, edit.model, "the upper bone's rest edit")
		val kept = assertNotNull(edit.model.drawables.first().skin)
		assertNotSame(binding.influences[0], kept.influences[0], "the members on the edited bone are re-expressed")
		assertFalse(binding.influences[0].restPositions.contentEquals(kept.influences[0].restPositions))
		assertSame(binding.influences[1], kept.influences[1], "the members on the bone under it are left as they were: that bone is kept in place itself")
		assertSame(model.drawables.first().mesh, edit.model.drawables.first().mesh, "and so is the parent's share")
	}

	/** The same for the bone on its end, whose members carry keyed offsets. */
	@Test
	fun aBonesEditedRestCarriesItsMembersKeyedOffsets() {
		val model = SkinTestRig.model()
		val binding = assertNotNull(model.drawables.first().skin)
		// The lower bone rests from (160, -100) to (220, -100); it is turned up about a moved head.
		val edit = boneRestOf(model, mapOf(lower to floatArrayOf(166f, -96f, 210f, -60f)))

		assertEquals(0, edit.unconvertedCount)
		assertStripHolds(model, edit.model, "the lower bone's rest edit")
		val kept = assertNotNull(edit.model.drawables.first().skin)
		assertSame(binding.influences[0], kept.influences[0], "the upper bone's members are left as they were")
		assertNotSame(binding.influences[1].offsetGrid, kept.influences[1].offsetGrid, "the lower bone's keyed offsets are carried into its new frame")
	}

	/** A reshaped lattice leaves the vertices weighted to that warp resting where they rested. */
	@Test
	fun aReshapedLatticeLeavesTheVerticesWeightedToItInPlace() {
		val model = withCagedTriangle(SkinTestRig.model())
		val lattice = assertNotNull(captureLatticeWorld(model, cage)).world.copyOf()
		// One corner of the cage is pulled out, which no affine map of the lattice gives.
		lattice[6] += 15f
		lattice[7] -= 10f

		val reshape = latticeReshapeOf(model, mapOf(cage to lattice))

		assertEquals(0, reshape.unconvertedCount)
		assertArrayNear(SkinTestRig.worldOf(model, caged, rest), SkinTestRig.worldOf(reshape.model, caged, rest), tolerance, "the triangle at rest")
		assertFalse(skinOf(model, caged).influences.single().restPositions.contentEquals(skinOf(reshape.model, caged).influences.single().restPositions), "probe sanity: its members were re-expressed")

		for (pose in poses) {
			assertArrayNear(cagedBlend(reshape.model, pose), SkinTestRig.worldOf(reshape.model, caged, pose), tolerance, "the triangle at $pose is where its shares put it")
		}

		// The strip itself is the cage's child, kept in place as any child is, its bones' members untouched.
		assertStripHolds(model, reshape.model, "the cage's reshape")
		assertSame(skinOf(model, strip), skinOf(reshape.model, strip), "a change of the strip's parent's space leaves its skin as it was")
	}

	/**
	 * Asserts the strip rests where it rested and, at every pose, sits where its shares put it after the edit.
	 *
	 * @param PuppetModel before The rig before the edit.
	 * @param PuppetModel after  The rig after it.
	 * @param String      label  What was edited, for the failure message.
	 */
	private fun assertStripHolds(before: PuppetModel, after: PuppetModel, label: String) {
		assertArrayNear(SkinTestRig.worldOf(before, strip, rest), SkinTestRig.worldOf(after, strip, rest), tolerance, "$label: the strip at rest")
		assertArrayNear(SkinTestRig.worldOf(before, upperShare, rest), SkinTestRig.worldOf(after, upperShare, rest), tolerance, "$label, probe sanity: the upper bone's share is kept in place")
		assertArrayNear(SkinTestRig.worldOf(before, lowerShare, rest), SkinTestRig.worldOf(after, lowerShare, rest), tolerance, "$label, probe sanity: the lower bone's share is kept in place")

		for (pose in poses) {
			assertArrayNear(SkinTestRig.blendOfShares(after, pose), SkinTestRig.worldOf(after, strip, pose), tolerance, "$label: the strip at $pose is where its shares put it")
		}
	}

	/**
	 * A drawable's skin.
	 *
	 * @param PuppetModel model      The rig.
	 * @param DrawableId  drawableId The drawable.
	 * @return SkinBinding Its skin.
	 */
	private fun skinOf(model: PuppetModel, drawableId: DrawableId): SkinBinding = assertNotNull(model.drawables.single { drawable -> drawable.id == drawableId }.skin)

	/**
	 * [model] with a root triangle weighted to the cage - its first vertex whole, its second by half, its third by a
	 * quarter - resting in the cage where the strip's first three vertices do, and with each of its two shares
	 * beside it as a drawable with no skin.
	 *
	 * @param PuppetModel model The rig.
	 * @return PuppetModel The rig with the triangle and its shares.
	 */
	private fun withCagedTriangle(model: PuppetModel): PuppetModel {
		val rests = assertNotNull(model.drawables.first().mesh).localPositions.copyOf(6)
		val canvas = floatArrayOf(40f, 40f, 60f, 45f, 80f, 40f)
		val triangle =
			Drawable(
				id = caged,
				name = caged.raw,
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(canvas, FloatArray(6), intArrayOf(0, 1, 2)),
				geometryGrid = null,
				skin = SkinBinding(listOf(SkinInfluence(cage, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.5f, 0.25f), rests))),
			)
		val underCage = triangle.copy(id = cagedShare, name = cagedShare.raw, parentDeformerId = cage, mesh = DrawableMesh(rests.copyOf(), rests.copyOf(), FloatArray(6), intArrayOf(0, 1, 2)), skin = null)

		return model.copy(drawables = model.drawables + listOf(triangle, triangle.copy(id = rootShare, name = rootShare.raw, skin = null), underCage))
	}

	/**
	 * Where the caged triangle's two shares put it at [pose], summed by its weights.
	 *
	 * @param PuppetModel             model The rig with the triangle.
	 * @param Map<ParameterId, Float> pose  The pose.
	 * @return FloatArray The triangle's world positions.
	 */
	private fun cagedBlend(model: PuppetModel, pose: Map<ParameterId, Float>): FloatArray {
		val weights = skinOf(model, caged).influences.single().weights
		val root = SkinTestRig.worldOf(model, rootShare, pose)
		val under = SkinTestRig.worldOf(model, cagedShare, pose)

		return FloatArray(root.size) { componentIndex -> (1f - weights[componentIndex / 2]) * root[componentIndex] + weights[componentIndex / 2] * under[componentIndex] }
	}
}