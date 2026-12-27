package org.umamo.ui.transform

import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.assertArrayNear
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins an Edit-mode edit of a bone's rest lowered onto the model: the bone rests from the head to the tail it was
 * given, its keyed motion untouched, and what is under it - art with keyform deltas, a warp, another bone - rests
 * where it rested; a moved tail turns the base angle and leaves the origin's numbers alone; a tail pulled straight out
 * is the length alone and rewrites no child; nested edited bones each land where they were dragged; a bone inside a
 * warp lands where it was dragged; points left where they are change nothing; and a child the edit cannot keep in
 * place is reported.
 */
class BoneRestTest {
	private val angle = ParameterId("ParamAngle")
	private val spine = DeformerId("spine")
	private val arm = DeformerId("arm")
	private val sleeve = DeformerId("sleeve")
	private val skin = DrawableId("skin")
	private val cage = DeformerId("cage")
	private val caged = DeformerId("caged")
	private val flat = DeformerId("flat")
	private val flatArt = DrawableId("flatArt")

	// A tolerance well inside a pixel: every check compares world points tens of units across.
	private val tolerance = 2e-3f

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
	 * A 1 x 1 warp keyed on the angle parameter at -1 and 1.
	 *
	 * @param DeformerId  id     The warp.
	 * @param DeformerId? parent Its parent.
	 * @param FloatArray  low    Its four points at -1.
	 * @param FloatArray  high   Its four points at 1.
	 * @return Deformer.Warp The warp.
	 */
	private fun warp(id: DeformerId, parent: DeformerId?, low: FloatArray, high: FloatArray): Deformer.Warp =
		Deformer.Warp(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			rows = 1,
			columns = 1,
			isQuadTransform = true,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(angle, floatArrayOf(-1f, 1f))), listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(low)), KeyformCell(intArrayOf(1), WarpLatticeForm(high)))),
		)

	/**
	 * A quad of art under [parent], its keyform deltas growing it as the angle rises when [keyed].
	 *
	 * @param DrawableId id     The drawable.
	 * @param DeformerId parent Its parent deformer.
	 * @param Boolean    keyed  Whether it carries keyform deltas.
	 * @return Drawable The drawable.
	 */
	private fun art(id: DrawableId, parent: DeformerId, keyed: Boolean): Drawable {
		val base = floatArrayOf(-6f, -18f, 6f, -18f, 6f, -4f, -6f, -4f)
		val grown = floatArrayOf(-1f, -2f, 1f, -2f, 1f, 0f, -1f, 0f)
		val grid =
			if (keyed) {
				KeyformGrid(listOf(KeyformAxis(angle, floatArrayOf(-1f, 1f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(8))), KeyformCell(intArrayOf(1), MeshDeltaForm(grown))))
			} else {
				null
			}

		return Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh(base.copyOf(), base, FloatArray(8), intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = grid,
		)
	}

	/**
	 * The rig: a keyed root bone with a base angle holding a bone, a warp, and art with keyform deltas; a bone inside
	 * a warp whose sides are not parallel; and a bone whose scale is nothing, with art under it.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel {
		val spineBone =
			bone(spine, null, floatArrayOf(-1f, 0f, 1f), listOf(RotationPivotForm(10f, -20f, -30f, 1f), RotationPivotForm(10f, -20f, 0f, 1f), RotationPivotForm(14f, -22f, 30f, 1.2f)), 20f)
				.copy(baseAngle = 15f)
		val bent = floatArrayOf(200f, 0f, 260f, 0f, 200f, 60f, 280f, 90f)

		return PuppetModel(
			parameters = listOf(Parameter(angle, "Angle", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers =
				listOf(
					spineBone,
					bone(arm, spine, floatArrayOf(-1f, 1f), listOf(RotationPivotForm(0f, -20f, -10f, 1f), RotationPivotForm(4f, -20f, 10f, 1f)), 10f),
					warp(sleeve, spine, floatArrayOf(-10f, -30f, 10f, -30f, -10f, -10f, 10f, -10f), floatArrayOf(-7f, -30f, 13f, -30f, -7f, -10f, 13f, -10f)),
					warp(cage, null, bent, bent),
					bone(caged, cage, floatArrayOf(-1f, 1f), listOf(RotationPivotForm(0.3f, 0.4f, 0f, 1f), RotationPivotForm(0.3f, 0.4f, 0f, 1f)), 15f),
					bone(flat, null, floatArrayOf(-1f, 1f), listOf(RotationPivotForm(-80f, 0f, 0f, 0f), RotationPivotForm(-80f, 0f, 0f, 0f)), 10f),
				),
			drawables = listOf(art(skin, spine, keyed = true), art(flatArt, flat, keyed = false)),
			rootChildren = listOf(OrgChild.Drawable(skin), OrgChild.Drawable(flatArt)),
			rootPartId = null,
		)
	}

	/**
	 * A bone's head, then tail, in world space at rest.
	 *
	 * @param PuppetModel model  The model.
	 * @param DeformerId  boneId The bone.
	 * @return FloatArray The head's x and z, then the tail's.
	 */
	private fun drawn(model: PuppetModel, boneId: DeformerId): FloatArray {
		val bone = assertNotNull(bonePoseAt(model, emptyMap(), boneId), "${boneId.raw} is drawn at rest")

		return floatArrayOf(bone.headWorldX, bone.headWorldZ, bone.tailWorldX, bone.tailWorldZ)
	}

	private fun artAtRest(model: PuppetModel, drawableId: DrawableId): FloatArray = captureDrawableWorlds(model, emptyMap(), listOf(drawableId)).single().world

	private fun latticeAtRest(model: PuppetModel, warpId: DeformerId): FloatArray = assertNotNull(captureLatticeWorld(model, warpId)).world

	private fun rotation(model: PuppetModel, boneId: DeformerId): Deformer.Rotation = model.deformerById.getValue(boneId) as Deformer.Rotation

	private fun keyed(model: PuppetModel, boneId: DeformerId): List<RotationPivotForm> = assertNotNull(rotation(model, boneId).geometryGrid).cells.map { cell -> cell.form }

	private fun numbersOf(model: PuppetModel, boneId: DeformerId): List<List<Float>> = keyed(model, boneId).map { pivot -> listOf(pivot.originX, pivot.originY, pivot.angle, pivot.scale) }

	/**
	 * Asserts everything under the spine rests in [after] where it rests in [before].
	 *
	 * @param PuppetModel before The model before the edit.
	 * @param PuppetModel after  The model after it.
	 */
	private fun assertChildrenRestInPlace(before: PuppetModel, after: PuppetModel) {
		assertArrayNear(drawn(before, arm), drawn(after, arm), tolerance, "the bone on it")
		assertArrayNear(latticeAtRest(before, sleeve), latticeAtRest(after, sleeve), tolerance, "the warp under it")
		assertArrayNear(artAtRest(before, skin), artAtRest(after, skin), tolerance, "the art under it")
	}

	@Test
	fun aMovedHeadKeepsTheTailAndEverythingUnderTheBoneInPlace() {
		val before = model()
		val rest = drawn(before, spine)
		val target = floatArrayOf(rest[0] + 6f, rest[1] - 4f, rest[2], rest[3])

		val edit = boneRestOf(before, mapOf(spine to target))

		assertArrayNear(target, drawn(edit.model, spine), tolerance, "the bone rests from the new head to the old tail")
		assertEquals(listOf(spine), edit.boneIds)
		assertEquals(0, edit.unconvertedCount)
		assertChildrenRestInPlace(before, edit.model)
		assertEquals(keyed(before, spine).map { pivot -> pivot.angle }, keyed(edit.model, spine).map { pivot -> pivot.angle }, "its keyed turn is untouched")
		assertEquals(keyed(before, spine).map { pivot -> pivot.scale }, keyed(edit.model, spine).map { pivot -> pivot.scale }, "and its keyed scale")
		val shifts = keyed(before, spine).zip(keyed(edit.model, spine)).map { (was, now) -> (now.originX - was.originX) to (now.originY - was.originY) }
		assertTrue(shifts.all { shift -> abs(shift.first - shifts[0].first) < 1e-4f && abs(shift.second - shifts[0].second) < 1e-4f }, "every key's origin moved alike: $shifts")
		assertNotEquals(15f, rotation(edit.model, spine).baseAngle, "the bone now points from its new head")
	}

	@Test
	fun aMovedTailTurnsTheBaseAngleAndLeavesTheOriginAlone() {
		val before = model()
		val rest = drawn(before, spine)
		val target = floatArrayOf(rest[0], rest[1], rest[2] + 9f, rest[3] - 3f)

		val edit = boneRestOf(before, mapOf(spine to target))

		assertArrayNear(target, drawn(edit.model, spine), tolerance, "the bone rests from the old head to the new tail")
		assertEquals(keyed(before, spine).map { pivot -> pivot.originX to pivot.originY }, keyed(edit.model, spine).map { pivot -> pivot.originX to pivot.originY }, "no origin's number changed")
		assertNotEquals(15f, rotation(edit.model, spine).baseAngle)
		assertChildrenRestInPlace(before, edit.model)
	}

	@Test
	fun aTailPulledStraightOutIsTheLengthAloneAndRewritesNoChild() {
		val before = model()
		val rest = drawn(before, spine)
		val target = floatArrayOf(rest[0], rest[1], rest[0] + (rest[2] - rest[0]) * 1.5f, rest[1] + (rest[3] - rest[1]) * 1.5f)

		val edit = boneRestOf(before, mapOf(spine to target))

		assertEquals(30f, rotation(edit.model, spine).length, 1e-3f, "half as long again")
		assertEquals(15f, rotation(edit.model, spine).baseAngle, 1e-3f, "pointing the way it did")
		assertEquals(numbersOf(before, spine), numbersOf(edit.model, spine), "with every pivot as it was")
		assertSame(before.deformerById.getValue(arm), edit.model.deformerById.getValue(arm), "the bone's space did not change, so the bone on it is not rewritten")
		assertSame(before.deformerById.getValue(sleeve), edit.model.deformerById.getValue(sleeve), "nor the warp")
		assertSame(before.drawables.single { drawable -> drawable.id == skin }, edit.model.drawables.single { drawable -> drawable.id == skin }, "nor the art")
	}

	@Test
	fun aBonesOwnEnvelopeFollowsItsLengthAndNothingElse() {
		val envelope = BoneEnvelope(headRadius = 4f, tailRadius = 2f, falloff = 10f)
		val before = model().let { rig -> rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == spine) (deformer as Deformer.Rotation).copy(envelope = envelope) else deformer }) }
		val rest = drawn(before, spine)
		val pulled = floatArrayOf(rest[0], rest[1], rest[0] + (rest[2] - rest[0]) * 1.5f, rest[1] + (rest[3] - rest[1]) * 1.5f)
		val moved = floatArrayOf(rest[0] + 30f, rest[1] - 8f, rest[2] + 30f, rest[3] - 8f)

		val longer = assertNotNull(rotation(boneRestOf(before, mapOf(spine to pulled)).model, spine).envelope)

		assertArrayNear(floatArrayOf(6f, 3f, 15f), floatArrayOf(longer.headRadius, longer.tailRadius, longer.falloff), 1e-3f, "half as large again with a tail pulled half as far out again")
		assertEquals(envelope, rotation(boneRestOf(before, mapOf(spine to moved)).model, spine).envelope, "a bone moved whole keeps it exactly")
	}

	@Test
	fun nestedEditedBonesEachLandWhereTheyWereDragged() {
		val before = model()
		val spineRest = drawn(before, spine)
		val armRest = drawn(before, arm)
		val spineTarget = floatArrayOf(spineRest[0] - 5f, spineRest[1] + 3f, spineRest[2] + 4f, spineRest[3] + 6f)
		val armTarget = floatArrayOf(armRest[0] + 2f, armRest[1] + 1f, armRest[2] - 7f, armRest[3] + 5f)

		val edit = boneRestOf(before, mapOf(arm to armTarget, spine to spineTarget))

		assertArrayNear(spineTarget, drawn(edit.model, spine), tolerance, "the outer bone")
		assertArrayNear(armTarget, drawn(edit.model, arm), tolerance, "the bone on it, landed through the outer bone as its own edit left it")
		assertArrayNear(artAtRest(before, skin), artAtRest(edit.model, skin), tolerance, "the art under the outer bone stays")
	}

	@Test
	fun aBoneInsideAWarpLandsWhereItWasDragged() {
		val before = model()
		val rest = drawn(before, caged)
		val target = floatArrayOf(rest[0] + 18f, rest[1] - 22f, rest[2] + 25f, rest[3] - 14f)

		val edit = boneRestOf(before, mapOf(caged to target))

		assertArrayNear(target, drawn(edit.model, caged), 1e-2f, "the bone rests where its points were dragged")
	}

	@Test
	fun pointsLeftWhereTheyAreChangeNothing() {
		val before = model()

		assertSame(before, boneRestOf(before, mapOf(spine to drawn(before, spine), arm to drawn(before, arm))).model)
		assertSame(before, boneRestOf(before, emptyMap()).model)
	}

	/** A bone whose scale at rest is nothing draws what is under it on one spot, which no new space can keep in place. */
	@Test
	fun aChildTheEditCannotKeepInPlaceIsReported() {
		val before = model()
		val rest = drawn(before, flat)

		val edit = boneRestOf(before, mapOf(flat to floatArrayOf(rest[0] + 10f, rest[1], rest[2] + 10f, rest[3])))

		assertEquals(listOf(flatArt), edit.unconvertedDrawables, "its art is left as it was")
		assertEquals(1, edit.unconvertedCount)
		assertEquals(rest[0] + 10f, drawn(edit.model, flat)[0], tolerance, "and the bone still moves")
	}
}