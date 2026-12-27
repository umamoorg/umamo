package org.umamo.ui.transform

import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.keyform.withPivotsShifted
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.rotationAboutAffine
import org.umamo.runtime.model.scaleAboutAffine
import org.umamo.runtime.model.translationAffine
import org.umamo.ui.assertArrayNear
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins a bone moved as a whole object: a root bone is drawn at the world affine of where it was at every pose, keyed
 * motion and blend shapes included, and the bone on it follows; a turn lands on the base angle and a scale on every
 * key; a bone on a keyed bone, a reflected one here, lands on the affine at rest and moves in its parent's frame at
 * every pose; a bone inside a warp lands where it was moved and keeps the direction it had; the drag preview draws
 * exactly what the confirm lands, over the model before it and after it; a move that changes nothing rewrites nothing;
 * and a turn about the bone's own head keeps the origins that draw the head there.
 */
class BoneObjectTransformTest {
	private val angle = ParameterId("ParamAngle")
	private val blend = ParameterId("ParamBlend")
	private val spine = DeformerId("spine")
	private val arm = DeformerId("arm")
	private val mirror = DeformerId("mirror")
	private val mirrored = DeformerId("mirrored")
	private val cage = DeformerId("cage")
	private val caged = DeformerId("caged")

	// A tolerance well inside a pixel: every check compares world points tens of units across.
	private val tolerance = 2e-3f

	/** Every pose the exactness checks sweep: the angle across and off its keys, with and without the blend shape. */
	private val poses: List<Map<ParameterId, Float>> =
		listOf(-1f, -0.4f, 0f, 0.7f, 1f).flatMap { angleValue -> listOf(0f, 0.5f, 1f).map { blendValue -> mapOf(angle to angleValue, blend to blendValue) } }

	/**
	 * A bone keyed on the angle parameter, one pivot per key.
	 *
	 * @param DeformerId              id     The bone.
	 * @param DeformerId?             parent Its parent.
	 * @param FloatArray              keys   Its keys.
	 * @param List<RotationPivotForm> pivots Its pivot at each key.
	 * @param Float                   length Its length.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?, keys: FloatArray, pivots: List<RotationPivotForm>, length: Float): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(angle, keys)), pivots.mapIndexed { keyIndex, pivot -> KeyformCell(intArrayOf(keyIndex), pivot) }),
			length = length,
		)

	/**
	 * The rig: a keyed root bone with a base angle and a blend shape, and a bone on it whose default lies between its
	 * two keys; a reflected root bone with a bone on it; and a bone inside a warp whose sides are not parallel, so the
	 * warp turns what is inside it by a different angle at each spot.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel {
		val spineBone =
			bone(spine, null, floatArrayOf(-1f, 0f, 1f), listOf(RotationPivotForm(10f, -20f, -30f, 1f), RotationPivotForm(10f, -20f, 0f, 1f), RotationPivotForm(14f, -22f, 30f, 1.2f)), 20f)
				.copy(baseAngle = 15f, blendShapes = listOf(BlendShapeBinding(blend, floatArrayOf(0f, 1f), 0, listOf(null, RotationForm(12f, -20f, 8f, 1.1f, flipX = false, flipY = false)))))
		val lattice = WarpLatticeForm(floatArrayOf(200f, 0f, 260f, 0f, 200f, 60f, 280f, 90f))
		val cageWarp =
			Deformer.Warp(
				id = cage,
				name = "cage",
				parent = null,
				partId = null,
				rows = 1,
				columns = 1,
				isQuadTransform = true,
				geometryGrid = KeyformGrid(listOf(KeyformAxis(angle, floatArrayOf(-1f, 1f))), listOf(KeyformCell(intArrayOf(0), lattice), KeyformCell(intArrayOf(1), lattice))),
			)

		return PuppetModel(
			parameters = listOf(Parameter(angle, "Angle", -1f, 1f, 0f), Parameter(blend, "Blend", 0f, 1f, 0f)),
			parts = emptyList(),
			deformers =
				listOf(
					spineBone,
					bone(arm, spine, floatArrayOf(-1f, 1f), listOf(RotationPivotForm(0f, -20f, -10f, 1f), RotationPivotForm(4f, -20f, 10f, 1f)), 10f),
					bone(mirror, null, floatArrayOf(-1f, 1f), listOf(RotationPivotForm(50f, 0f, 0f, 1f), RotationPivotForm(50f, 0f, 20f, 1f)), 10f).copy(flipX = true),
					bone(mirrored, mirror, floatArrayOf(-1f, 1f), listOf(RotationPivotForm(5f, -10f, -20f, 1f), RotationPivotForm(5f, -12f, 20f, 1f)), 10f),
					cageWarp,
					bone(caged, cage, floatArrayOf(-1f, 1f), listOf(RotationPivotForm(0.3f, 0.4f, 0f, 1f), RotationPivotForm(0.3f, 0.4f, 0f, 1f)), 15f),
				),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
		)
	}

	/**
	 * A bone's head and tail in world space at a pose.
	 *
	 * @param PuppetModel             model         The model.
	 * @param DeformerId              boneId        The bone.
	 * @param Map<ParameterId, Float> pose          The pose.
	 * @param DeformerFormOverrides   formOverrides Forms standing in for grid blends.
	 * @return FloatArray The head's x and z, then the tail's.
	 */
	private fun drawn(
		model: PuppetModel,
		boneId: DeformerId,
		pose: Map<ParameterId, Float> = emptyMap(),
		formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty,
	): FloatArray {
		val bone = assertNotNull(bonePoseAt(model, pose, boneId, formOverrides), "${boneId.raw} is drawn at $pose")

		return floatArrayOf(bone.headWorldX, bone.headWorldZ, bone.tailWorldX, bone.tailWorldZ)
	}

	/**
	 * The move of bone [boneId] by [affine], captured at the default pose as an Object-mode gesture captures it.
	 *
	 * @param PuppetModel model       The model.
	 * @param DeformerId  boneId      The bone.
	 * @param FloatArray  affine      The world affine that places its head.
	 * @param Float       turnDegrees How far it turns, counter-clockwise as the viewport shows it.
	 * @param Float       scaleFactor What its scale is multiplied by.
	 * @return BoneMove The move.
	 */
	private fun moveOf(model: PuppetModel, boneId: DeformerId, affine: FloatArray, turnDegrees: Float = 0f, scaleFactor: Float = 1f): BoneMove =
		BoneMove(assertNotNull(bonePoseAt(model, emptyMap(), boneId)), affine, turnDegrees, scaleFactor)

	/**
	 * A world affine that turns by [degrees], counter-clockwise with z up, and scales by [factor] about a pivot.
	 *
	 * @param Float pivotX  The pivot's world x.
	 * @param Float pivotZ  The pivot's world z.
	 * @param Float degrees The turn.
	 * @param Float factor  The scale.
	 * @return FloatArray The affine.
	 */
	private fun turnAndGrowAbout(pivotX: Float, pivotZ: Float, degrees: Float, factor: Float): FloatArray {
		val radians = degrees * PI.toFloat() / 180f
		val cosine = cos(radians) * factor
		val sine = sin(radians) * factor

		return floatArrayOf(cosine, -sine, pivotX - cosine * pivotX + sine * pivotZ, sine, cosine, pivotZ - sine * pivotX - cosine * pivotZ)
	}

	/**
	 * [world] moved by [affine].
	 *
	 * @param FloatArray world  Interleaved x, z points.
	 * @param FloatArray affine The 2x3 affine.
	 * @return FloatArray The moved points.
	 */
	private fun moved(world: FloatArray, affine: FloatArray): FloatArray =
		FloatArray(world.size) { componentIndex ->
			val x = world[componentIndex - componentIndex % 2]
			val z = world[componentIndex - componentIndex % 2 + 1]

			if (componentIndex % 2 == 0) affine[0] * x + affine[1] * z + affine[2] else affine[3] * x + affine[4] * z + affine[5]
		}

	/**
	 * Asserts [after] draws each of [boneIds] at [affine] of where [before] draws it, at every pose of the sweep.
	 *
	 * @param PuppetModel      before  The model before the move.
	 * @param PuppetModel      after   The model after it.
	 * @param FloatArray       affine  The world affine.
	 * @param List<DeformerId> boneIds The moved bone and the bones on it.
	 */
	private fun assertDrawnAtTheAffine(before: PuppetModel, after: PuppetModel, affine: FloatArray, boneIds: List<DeformerId>) {
		for (pose in poses) {
			for (boneId in boneIds) {
				assertArrayNear(moved(drawn(before, boneId, pose), affine), drawn(after, boneId, pose), tolerance, "${boneId.raw} at $pose")
			}
		}
	}

	private fun keyed(model: PuppetModel, boneId: DeformerId): List<RotationPivotForm> = assertNotNull((model.deformerById.getValue(boneId) as Deformer.Rotation).geometryGrid).cells.map { cell -> cell.form }

	@Test
	fun aMoveCarriesEveryKeyAndBlendShapeWithIt() {
		val before = model()
		val shift = translationAffine(7f, -3f)

		val after = before.withBonesTransformed(mapOf(spine to moveOf(before, spine, shift)))

		assertDrawnAtTheAffine(before, after, shift, listOf(spine, arm))
		val landed = after.deformerById.getValue(spine) as Deformer.Rotation
		assertEquals(15f, landed.baseAngle, "a move turns nothing")
		assertEquals(listOf(-30f, 0f, 30f), keyed(after, spine).map { pivot -> pivot.angle })
		assertEquals(listOf(1f, 1f, 1.2f), keyed(after, spine).map { pivot -> pivot.scale })
		assertSame(before.deformerById.getValue(arm), after.deformerById.getValue(arm), "the bone on it is not rewritten: it follows through its parent")
	}

	@Test
	fun aTurnLandsOnTheBaseAngleAndSwingsEveryKeyAboutThePivot() {
		val before = model()
		val turn = turnAndGrowAbout(30f, 10f, 40f, 1f)

		val after = before.withBonesTransformed(mapOf(spine to moveOf(before, spine, turn, turnDegrees = 40f)))

		assertDrawnAtTheAffine(before, after, turn, listOf(spine, arm))
		val landed = after.deformerById.getValue(spine) as Deformer.Rotation
		assertEquals(-25f, landed.baseAngle, 1e-4f, "forty degrees counter-clockwise on screen come off the stored angle")
		assertEquals(listOf(-30f, 0f, 30f), keyed(after, spine).map { pivot -> pivot.angle }, "and no key's angle is rewritten")
	}

	@Test
	fun aScaleMultipliesEveryKeyAndSpreadsThemFromThePivot() {
		val before = model()
		val grow = turnAndGrowAbout(30f, 10f, 0f, 1.5f)

		val after = before.withBonesTransformed(mapOf(spine to moveOf(before, spine, grow, scaleFactor = 1.5f)))

		assertDrawnAtTheAffine(before, after, grow, listOf(spine, arm))
		val landed = after.deformerById.getValue(spine) as Deformer.Rotation
		assertEquals(15f, landed.baseAngle)
		assertArrayNear(floatArrayOf(1.5f, 1.5f, 1.8f), keyed(after, spine).map { pivot -> pivot.scale }.toFloatArray(), 1e-5f, "every key's scale")
		assertEquals(1.65f, assertNotNull(landed.blendShapes.single().forms[1]).scale, 1e-5f, "and the blend shape's")
	}

	/**
	 * On a keyed bone the bone moves in its parent's frame: at rest it lands on the world affine, turned the way the
	 * viewport shows even though its parent is reflected, and at every pose it is, in the parent's space, the old bone
	 * moved the same way - so the parent's own keyed turn still swings it as it swung it before.
	 */
	@Test
	fun aBoneOnAKeyedReflectedBoneMovesInItsParentsFrame() {
		val before = model()
		val rest = drawn(before, mirrored)
		val turn = turnAndGrowAbout(rest[0] + 6f, rest[1] - 4f, 30f, 1f)

		val after = before.withBonesTransformed(mapOf(mirrored to moveOf(before, mirrored, turn, turnDegrees = 30f)))

		assertArrayNear(moved(rest, turn), drawn(after, mirrored), tolerance, "the bone at rest lands on the affine")
		val restMapping = assertNotNull(bonePoseAt(before, emptyMap(), mirrored)).parentMapping
		val headAndTail = setOf(0, 1)

		for (pose in poses) {
			val poseMapping = assertNotNull(bonePoseAt(before, pose, mirrored)).parentMapping
			val world = drawn(before, mirrored, pose)
			val local = poseMapping.worldToLocalLinearized(world, world, headAndTail)
			val movedLocal = restMapping.worldToLocalLinearized(moved(restMapping.localToWorld(local), turn), local, headAndTail)
			assertArrayNear(poseMapping.localToWorld(movedLocal), drawn(after, mirrored, pose), tolerance, "the bone in its parent's frame at $pose")
		}
	}

	@Test
	fun underAWarpTheBoneLandsWhereItWasMovedAndKeepsItsDirection() {
		val before = model()
		val rest = drawn(before, caged)

		val after = before.withBonesTransformed(mapOf(caged to moveOf(before, caged, translationAffine(18f, -22f))))

		val landed = drawn(after, caged)
		assertEquals(rest[0] + 18f, landed[0], 1e-2f, "the head lands where it was moved")
		assertEquals(rest[1] - 22f, landed[1], 1e-2f)
		val directionBefore = atan2(rest[3] - rest[1], rest[2] - rest[0])
		val directionAfter = atan2(landed[3] - landed[1], landed[2] - landed[0])
		assertEquals(directionBefore, directionAfter, 1e-3f, "and the bone points the way it did")
		val baseAngle = (after.deformerById.getValue(caged) as Deformer.Rotation).baseAngle
		assertTrue(abs(baseAngle) > 1f, "which takes the warp's own turn at the new head off the base angle ($baseAngle)")
	}

	@Test
	fun thePreviewDrawsWhatTheMoveCommits() {
		val before = model()
		val bone = before.deformerById.getValue(arm) as Deformer.Rotation
		val landed = assertNotNull(landedBone(bone, moveOf(before, arm, turnAndGrowAbout(30f, 10f, 25f, 1.2f), turnDegrees = 25f, scaleFactor = 1.2f)))

		val preview = assertNotNull(bonePreviewOf(before.poseValueLookup(emptyMap()), landed))

		val committed = drawn(before.withDeformersReplaced(mapOf(arm to landed)), arm)
		assertArrayNear(committed, drawn(before, arm, formOverrides = preview), tolerance, "the preview over the unmoved model")
	}

	/**
	 * The renderer can take the committed model a frame before the preview clears, so the last preview over the
	 * committed model draws the bone where it landed too, not turned a second time.
	 */
	@Test
	fun theLastPreviewOverTheCommittedModelDrawsWhereTheBoneLanded() {
		val before = model()
		val bone = before.deformerById.getValue(arm) as Deformer.Rotation
		val landed = assertNotNull(landedBone(bone, moveOf(before, arm, turnAndGrowAbout(30f, 10f, 120f, 1f), turnDegrees = 120f)))
		val preview = assertNotNull(bonePreviewOf(before.poseValueLookup(emptyMap()), landed))
		val after = before.withDeformersReplaced(mapOf(arm to landed))

		assertArrayNear(drawn(after, arm), drawn(after, arm, formOverrides = preview), tolerance, "the preview over the moved model")
	}

	@Test
	fun nothingToMoveLeavesTheModelAsItIs() {
		val before = model()

		assertSame(before, before.withBonesTransformed(emptyMap()))
		assertSame(before, before.withBonesTransformed(mapOf(cage to moveOf(before, spine, translationAffine(1f, 1f)))), "a warp is not a bone")
	}

	/** A gesture that ends where it began is a move by no distance, a turn by no angle, or a scale by 1: it rewrites no key. */
	@Test
	fun aMoveThatChangesNothingLeavesTheModelAsItIs() {
		val before = model()

		assertSame(before, before.withBonesTransformed(mapOf(spine to moveOf(before, spine, translationAffine(0f, 0f)))))
		assertSame(before, before.withBonesTransformed(mapOf(spine to moveOf(before, spine, rotationAboutAffine(30f, 10f, 0f)))))
		assertSame(before, before.withBonesTransformed(mapOf(spine to moveOf(before, spine, scaleAboutAffine(30f, 10f, 1f, 1f)))))
		assertSame(before, before.withWarpsTransformed(mapOf(cage to translationAffine(0f, 0f))), "nor does it rewrite a warp's forms")
	}

	/**
	 * A turn about the bone's own head hands the head back through the affine a few float steps off at canvas
	 * coordinates in the thousands.  The keys whose origin draws the head there keep that origin exactly; the key that
	 * puts the origin elsewhere still swings about the head.
	 */
	@Test
	fun aTurnAboutTheBonesOwnHeadKeepsTheOriginsThatDrawTheHeadThere() {
		val rig = model()
		val before = rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == spine) (deformer as Deformer.Rotation).withPivotsShifted(1234.5f, 987.6f) else deformer })
		val rest = assertNotNull(bonePoseAt(before, emptyMap(), spine))
		val head = floatArrayOf(rest.headWorldX, rest.headWorldZ)
		val originsBefore = keyed(before, spine).map { pivot -> pivot.originX to pivot.originY }
		var roundedOff = false

		for (degrees in listOf(10f, 40f, 77f, 123f, 201f)) {
			val turn = rotationAboutAffine(head[0], head[1], degrees * PI.toFloat() / 180f)
			val turnedHead = applyAffine(head, turn)
			roundedOff = roundedOff || turnedHead[0] != head[0] || turnedHead[1] != head[1]

			val after = before.withBonesTransformed(mapOf(spine to BoneMove(rest, turn, degrees, 1f)))

			val origins = keyed(after, spine).map { pivot -> pivot.originX to pivot.originY }
			assertEquals(originsBefore[0], origins[0], "a turn of $degrees: the first key's origin, to the last digit")
			assertEquals(originsBefore[1], origins[1], "a turn of $degrees: the default pose's own")
			assertTrue(origins[2] != originsBefore[2], "a turn of $degrees: the key that puts the origin elsewhere swings about the head")
			assertEquals(15f - degrees, (after.deformerById.getValue(spine) as Deformer.Rotation).baseAngle, "a turn of $degrees: the base angle takes the whole turn and no more")
			assertDrawnAtTheAffine(before, after, turn, listOf(spine, arm))
		}

		assertTrue(roundedOff, "precondition: at least one affine handed the head back off by a float step, or this pinned nothing")
	}
}