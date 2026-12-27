package org.umamo.render.puppet

import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RecordingRenderDevice
import org.umamo.render.eval.DeformerPlacement
import org.umamo.render.eval.deformerPlacement
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Pins the renderer's pivot override at the pose: a bone posed with a pivot standing in for its grid blend is drawn
 * there - the deformer layer and the picks read it - and the bone on its tail follows, with no model change; a base angle
 * override stands in for the bone's own.  The lattice's twin is [LatticeOverridePoseTest].
 */
class PivotOverridePoseTest {
	private fun rendererOver(model: PuppetModel): PuppetRenderer {
		val renderer = PuppetRenderer(model, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), RecordingRenderDevice())
		renderer.initGl()
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		return renderer
	}

	@Test
	fun anOverriddenBoneIsDrawnAndTheBoneOnItsTailFollows() {
		val renderer = rendererOver(boneRigModel())
		renderer.setPose(emptyMap())
		val spineBefore = assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_SPINE]).world.copyOf()
		val armBefore = assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_ARM]).world.copyOf()

		// The spine rests upright at (100, 200) in the cascade's space; the override moves it 7 to the right and
		// leaves its angle and scale as the grid blends them at rest.
		renderer.setPose(emptyMap(), formOverrides = DeformerFormOverrides(pivots = mapOf(BONE_RIG_SPINE to RotationPivotForm(107f, 200f, 0f, 1f))))

		val spineAfter = assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_SPINE]).world
		val armAfter = assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_ARM]).world

		for (componentIndex in spineBefore.indices) {
			val expectedShift = if (componentIndex % 2 == 0) 7f else 0f
			assertEquals(spineBefore[componentIndex] + expectedShift, spineAfter[componentIndex], 1e-3f, "the overridden bone is drawn at $componentIndex")
			assertEquals(armBefore[componentIndex] + expectedShift, armAfter[componentIndex], 1e-3f, "the bone on its tail follows at $componentIndex")
		}

		renderer.setPose(emptyMap())
		assertEquals(spineBefore[0], assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_SPINE]).world[0], 1e-3f, "without the override it is back")
	}

	@Test
	fun anOverrideTurnsAndScalesTheBone() {
		val renderer = rendererOver(boneRigModel())
		// Turned a quarter clockwise in the cascade's y-down space, and twice the size: the tail, 50 above the head at
		// rest, sits 100 to the head's right.
		renderer.setPose(emptyMap(), formOverrides = DeformerFormOverrides(pivots = mapOf(BONE_RIG_SPINE to RotationPivotForm(100f, 200f, 90f, 2f))))
		val spine = assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_SPINE]).world

		assertEquals(100f, spine[0], 1e-3f, "head x")
		assertEquals(-200f, spine[1], 1e-3f, "head z")
		assertEquals(200f, spine[2], 1e-3f, "tail x")
		assertEquals(-200f, spine[3], 1e-3f, "tail z")
	}

	@Test
	fun aBaseAngleOverrideStandsInForTheBonesOwn() {
		// The spine stores a base angle of 30.  The override's 90 stands in for it rather than adding to it, so with the
		// pivot's own angle at 0 the tail, 50 above the head at rest, sits 50 to the head's right.
		val model =
			boneRigModel().let { rig ->
				rig.copy(deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == BONE_RIG_SPINE) deformer.copy(baseAngle = 30f) else deformer })
			}
		val renderer = rendererOver(model)
		renderer.setPose(
			emptyMap(),
			formOverrides = DeformerFormOverrides(pivots = mapOf(BONE_RIG_SPINE to RotationPivotForm(100f, 200f, 0f, 1f)), baseAngles = mapOf(BONE_RIG_SPINE to 90f)),
		)
		val spine = assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_SPINE]).world

		assertEquals(100f, spine[0], 1e-3f, "head x")
		assertEquals(-200f, spine[1], 1e-3f, "head z")
		assertEquals(150f, spine[2], 1e-3f, "tail x")
		assertEquals(-200f, spine[3], 1e-3f, "tail z")
	}

	@Test
	fun anOverrideDoesNotShowABoneThePoseHides() {
		val renderer = rendererOver(boneRigModel())
		renderer.setPose(mapOf(BONE_RIG_RANGE to 0.9f), formOverrides = DeformerFormOverrides(pivots = mapOf(BONE_RIG_RANGED to RotationPivotForm(0f, 0f, 0f, 1f))))

		assertNull(renderer.deformerWorldPoints()[BONE_RIG_RANGED], "past its keys the bone stays hidden")
	}

	@Test
	fun blendShapesStillAddOnTopOfAnOverride() {
		// A blend shape that, at the range parameter's maximum, moves the spine's pivot 10 to the right of where its
		// grid rests.  The override stands in for the grid's keys alone, so the blend shape still adds on top.
		val model =
			boneRigModel().let { rig ->
				rig.copy(
					deformers =
						rig.deformers.map { deformer ->
							if (deformer is Deformer.Rotation && deformer.id == BONE_RIG_SPINE) {
								deformer.copy(
									blendShapes =
										listOf(
											BlendShapeBinding(
												parameterId = BONE_RIG_RANGE,
												keys = floatArrayOf(0f, 1f),
												neutralIndex = 0,
												forms = listOf(null, RotationForm(110f, 200f, 0f, 1f, flipX = false, flipY = false)),
											),
										),
								)
							} else {
								deformer
							}
						},
				)
			}
		val pose = mapOf(BONE_RIG_RANGE to 1f)
		val overrides = DeformerFormOverrides(pivots = mapOf(BONE_RIG_SPINE to RotationPivotForm(40f, 200f, 0f, 1f)))
		val placement = assertIs<DeformerPlacement.Rotation>(deformerPlacement(model, pose, BONE_RIG_SPINE, overrides))

		assertEquals(50f, placement.worldPivotX, 1e-3f, "the override's 40 plus the blend shape's 10")
		assertEquals(-200f, placement.worldPivotZ, 1e-3f, "the pivot's height holds")
	}
}