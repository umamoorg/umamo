package org.umamo.render.pick

import org.umamo.render.ViewportCamera
import org.umamo.render.puppet.BonePoints
import org.umamo.render.puppet.DeformerRole
import org.umamo.render.puppet.DeformerShape
import org.umamo.render.puppet.LatticePoints
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.WarpLatticeLayout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the bone pick: a bone is a target on its head and tail, along its kite's lines, and anywhere inside the
 * kite; a dot outranks a line and a line the fill, whichever deformer each belongs to; a bone with no length picks
 * by its head alone; and a region select takes a bone by the middle of its length.
 */
class BonePickTest {
	private val viewportSize = 400
	private val camera = ViewportCamera(0f, 0f, 1f)
	private val parent = DeformerId("parent")
	private val child = DeformerId("child")

	/**
	 * An upright bone of [length] with its head at ([headX], [headZ]), in world space.
	 *
	 * @param Float headX  The head's x.
	 * @param Float headZ  The head's z.
	 * @param Float length The bone's length.
	 * @return BonePoints The bone.
	 */
	private fun bone(headX: Float, headZ: Float, length: Float): BonePoints =
		BonePoints(floatArrayOf(headX, headZ, headX, headZ + length, headX + 0.1f * length, headZ + 0.1f * length, headX - 0.1f * length, headZ + 0.1f * length))

	/**
	 * The shape a bone draws, which is the same in every role.
	 *
	 * @param BonePoints bone The bone.
	 * @return DeformerShape Its shape.
	 */
	private fun shapeOf(bone: BonePoints): DeformerShape = bone.shapeFor(DeformerRole.Selected)

	/**
	 * The deformers a pointer at a world point takes, at a 3 pixel reach.
	 *
	 * @param Map<DeformerId, DeformerShape> shapes The drawn shapes.
	 * @param Float                          worldX The pointer's world x.
	 * @param Float                          worldZ The pointer's world z.
	 * @return List<DeformerId> The hits, best first.
	 */
	private fun hitsAt(shapes: Map<DeformerId, DeformerShape>, worldX: Float, worldZ: Float): List<DeformerId> =
		deformerHitsAt(shapes, worldToScreenX(worldX, camera, viewportSize), worldToScreenY(worldZ, camera, viewportSize), 3f, 3f, camera, viewportSize, viewportSize)

	@Test
	fun theHeadAndTheTailAreTargetsAndTheShouldersAreNot() {
		val shapes = mapOf(parent to shapeOf(bone(0f, 0f, 100f)))

		assertEquals(listOf(parent), hitsAt(shapes, 2f, -2f), "just off the head, outside the kite")
		assertEquals(listOf(parent), hitsAt(shapes, 2f, 102f), "just past the tail")
		assertTrue(hitsAt(shapes, 15f, 10f).isEmpty(), "5 units out from a shoulder is past a line's reach, and a shoulder has no dot")
	}

	@Test
	fun theKitesLinesAreTargets() {
		val shapes = mapOf(parent to shapeOf(bone(0f, 0f, 100f)))

		// Halfway along the line from the right shoulder (10, 10) to the tail (0, 100), 2 units outside it.
		assertEquals(listOf(parent), hitsAt(shapes, 7f, 55.2f))
		assertTrue(hitsAt(shapes, 12f, 55f).isEmpty(), "7 units outside the line is neither on it nor inside the kite")
	}

	@Test
	fun anywhereInsideTheKiteIsATarget() {
		val shapes = mapOf(parent to shapeOf(bone(0f, 0f, 100f)))

		assertEquals(listOf(parent), hitsAt(shapes, 0f, 50f), "the middle of the body, far from every line and dot")
		assertEquals(listOf(parent), hitsAt(shapes, 0f, 6f), "the head's half")
		assertTrue(hitsAt(shapes, 0f, -10f).isEmpty(), "below the head is outside")
	}

	@Test
	fun aDotOutranksALineAndALineTheFillAcrossDeformers() {
		// The child sits inside the parent's wide body, far from the parent's own lines and dots.
		val shapes = mapOf(parent to shapeOf(bone(0f, 0f, 400f)), child to shapeOf(bone(0f, 100f, 80f)))

		assertEquals(listOf(child, parent), hitsAt(shapes, 0f, 100f), "the child's head, a dot, over the parent's fill")

		// A quarter of the way along the child's right line, from its shoulder (8, 108) to its tail (0, 180).
		assertEquals(listOf(child, parent), hitsAt(shapes, 6f, 126f), "the child's line over the parent's fill")

		// Inside both bodies and off every line, creating a tie in the fill that the later bone in the model takes.
		assertEquals(listOf(child, parent), hitsAt(shapes, 0f, 120f), "the child, drawn over its parent")
		assertEquals(listOf(parent), hitsAt(shapes, 20f, 120f), "and beside the child, the parent alone")
	}

	@Test
	fun aLatticePointOutranksABonesFill() {
		val layout = WarpLatticeLayout(1, 1)
		val lattice = LatticePoints(layout, floatArrayOf(-20f, 80f, 20f, 80f, -20f, 40f, 20f, 40f))
		// A slim bone whose body passes under the lattice's top left corner.
		val shapes = mapOf(parent to shapeOf(bone(-20f, 0f, 400f)), child to lattice.full)

		assertEquals(listOf(child, parent), hitsAt(shapes, -20f, 80f), "the corner's dot over the fill under it")
	}

	@Test
	fun aBoneWithNoLengthPicksByItsHeadAlone() {
		val stub = BonePoints(floatArrayOf(30f, 30f))
		val shapes = mapOf(parent to shapeOf(stub))

		assertEquals(listOf(parent), hitsAt(shapes, 32f, 30f))
		assertTrue(hitsAt(shapes, 36f, 30f).isEmpty(), "past the dot's reach there is nothing of it")
		assertContentEquals(floatArrayOf(30f, 30f), stub.center)
	}

	@Test
	fun aRegionSelectTakesABoneByTheMiddleOfItsLength() {
		val centers = deformerCenters(mapOf(parent to bone(10f, 20f, 100f), child to bone(0f, 0f, 40f)))

		assertContentEquals(floatArrayOf(10f, 70f), centers[parent])
		assertContentEquals(floatArrayOf(0f, 20f), centers[child])
		assertEquals(listOf(parent, child), centers.keys.toList(), "in the deformers' order")
	}
}