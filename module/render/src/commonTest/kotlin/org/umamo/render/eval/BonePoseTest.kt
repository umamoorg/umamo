package org.umamo.render.eval

import org.umamo.render.puppet.BONE_RIG_ARM
import org.umamo.render.puppet.BONE_RIG_CAGE
import org.umamo.render.puppet.BONE_RIG_HELD
import org.umamo.render.puppet.BONE_RIG_RANGE
import org.umamo.render.puppet.BONE_RIG_RANGED
import org.umamo.render.puppet.BONE_RIG_SPINE
import org.umamo.render.puppet.BONE_RIG_STUB
import org.umamo.render.puppet.BONE_RIG_TURN
import org.umamo.render.puppet.boneRigModel
import org.umamo.runtime.keyform.withEveryPivotMapped
import org.umamo.runtime.keyform.withPivotsShifted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.rotationAboutAffine
import org.umamo.runtime.model.scaleAboutAffine
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins where an edit of a bone lands: the pivot a move, a turn, or a scale of the whole bone holds at the pose, and
 * the change of its rest a new head and tail come to, under a root, a bone, a reflected bone, and a warp.  Each
 * landing is checked by evaluating it: the bone must be drawn where the edit put it.  What an edit leaves as it was
 * keeps its numbers exactly.
 */
class BonePoseTest {
	/** One bone of one rig at one pose, named for the failure message. */
	private class Case(
		val label: String,
		val model: PuppetModel,
		val pose: Map<ParameterId, Float>,
		val boneId: DeformerId,
	)

	private fun PuppetModel.withBone(boneId: DeformerId, edit: (Deformer.Rotation) -> Deformer.Rotation): PuppetModel =
		copy(deformers = deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == boneId) edit(deformer) else deformer })

	/** The rig with its cage bent into a quad no two sides of which are parallel, so the turn it gives a bone changes from spot to spot. */
	private fun bentCageModel(): PuppetModel {
		val bent = floatArrayOf(200f, 0f, 260f, 10f, 190f, 60f, 280f, 80f)
		val model = boneRigModel()

		return model.copy(
			deformers =
				model.deformers.map { deformer ->
					if (deformer is Deformer.Warp && deformer.id == BONE_RIG_CAGE) {
						val grid = assertNotNull(deformer.geometryGrid)
						deformer.copy(geometryGrid = KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, WarpLatticeForm(bent)) }))
					} else {
						deformer
					}
				},
		)
	}

	private fun cases(): List<Case> {
		val rig = boneRigModel()
		val turned = mapOf(BONE_RIG_TURN to 0.5f)

		return listOf(
			Case("a root bone at rest", rig, emptyMap(), BONE_RIG_SPINE),
			Case("a root bone turned and grown by its keys", rig, turned, BONE_RIG_SPINE),
			Case("a bone in a bone", rig, turned, BONE_RIG_ARM),
			Case("a bone in a reflected bone", rig.withBone(BONE_RIG_SPINE) { spine -> spine.copy(flipX = true) }, turned, BONE_RIG_ARM),
			Case("a reflected bone", rig.withBone(BONE_RIG_ARM) { arm -> arm.copy(flipY = true) }, turned, BONE_RIG_ARM),
			Case("a bone in a warp", rig, emptyMap(), BONE_RIG_HELD),
			Case("a bone in a bent warp", bentCageModel(), emptyMap(), BONE_RIG_HELD),
		)
	}

	/** ([x], [z]) turned by [degrees] counter-clockwise about ([pivotX], [pivotZ]), in the viewport's x right and z up. */
	private fun turned(x: Float, z: Float, pivotX: Float, pivotZ: Float, degrees: Float): Pair<Float, Float> {
		val radians = degrees * PI_F / 180f
		val offsetX = x - pivotX
		val offsetZ = z - pivotZ

		return (pivotX + offsetX * cos(radians) - offsetZ * sin(radians)) to (pivotZ + offsetX * sin(radians) + offsetZ * cos(radians))
	}

	private fun assertDrawnAt(case: Case, landed: RotationPivotForm?, head: Pair<Float, Float>, tail: Pair<Float, Float>, what: String) {
		val pivot = assertNotNull(landed, "${case.label}, $what: the edit lands")
		val drawn = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId, DeformerFormOverrides(pivots = mapOf(case.boneId to pivot))), "${case.label}, $what: the landed bone is drawn")

		assertEquals(head.first, drawn.headWorldX, TOLERANCE, "${case.label}, $what: head x")
		assertEquals(head.second, drawn.headWorldZ, TOLERANCE, "${case.label}, $what: head z")
		assertEquals(tail.first, drawn.tailWorldX, TOLERANCE, "${case.label}, $what: tail x")
		assertEquals(tail.second, drawn.tailWorldZ, TOLERANCE, "${case.label}, $what: tail z")
	}

	@Test
	fun aMoveLandsTheWholeBoneWhereItWasMoved() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val landed = bone.posedAt(bone.headWorldX + 7f, bone.headWorldZ - 4f, turnDegrees = 0f, scaleFactor = 1f)

			assertDrawnAt(case, landed, (bone.headWorldX + 7f) to (bone.headWorldZ - 4f), (bone.tailWorldX + 7f) to (bone.tailWorldZ - 4f), "a move")
		}
	}

	@Test
	fun aTurnAboutTheHeadKeepsTheHeadAndSwingsTheTail() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val landed = bone.posedAt(bone.headWorldX, bone.headWorldZ, turnDegrees = 30f, scaleFactor = 1f)

			assertDrawnAt(case, landed, bone.headWorldX to bone.headWorldZ, turned(bone.tailWorldX, bone.tailWorldZ, bone.headWorldX, bone.headWorldZ, 30f), "a turn about the head")
		}
	}

	@Test
	fun aTurnAboutAnotherPointCarriesTheHeadRoundIt() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val pivotX = bone.headWorldX + 6f
			val pivotZ = bone.headWorldZ + 3f
			val head = turned(bone.headWorldX, bone.headWorldZ, pivotX, pivotZ, -50f)
			val landed = bone.posedAt(head.first, head.second, turnDegrees = -50f, scaleFactor = 1f)

			assertDrawnAt(case, landed, head, turned(bone.tailWorldX, bone.tailWorldZ, pivotX, pivotZ, -50f), "a turn about another point")
		}
	}

	@Test
	fun aScaleGrowsTheBoneFromItsHead() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val landed = bone.posedAt(bone.headWorldX, bone.headWorldZ, turnDegrees = 0f, scaleFactor = 1.5f)
			val tail = (bone.headWorldX + (bone.tailWorldX - bone.headWorldX) * 1.5f) to (bone.headWorldZ + (bone.tailWorldZ - bone.headWorldZ) * 1.5f)

			assertDrawnAt(case, landed, bone.headWorldX to bone.headWorldZ, tail, "a scale")
		}
	}

	@Test
	fun aTurnPastAFullCircleKeysTheWholeTurn() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val landed = assertNotNull(bone.posedAt(bone.headWorldX, bone.headWorldZ, turnDegrees = 370f, scaleFactor = 1f), case.label)

			assertEquals(370f, abs(landed.angle - bone.gridPivot.angle), 1e-3f, "${case.label}: the keyed angle moves by the whole turn")
			assertDrawnAt(case, landed, bone.headWorldX to bone.headWorldZ, turned(bone.tailWorldX, bone.tailWorldZ, bone.headWorldX, bone.headWorldZ, 10f), "a turn of 370 degrees")
		}
	}

	/** A pose that moves, turns, and scales nothing hands back the numbers of the pivot it started from, to the last digit. */
	@Test
	fun aPoseThatChangesNothingKeepsThePivotExactly() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val landed = assertNotNull(bone.posedAt(bone.headWorldX, bone.headWorldZ, turnDegrees = 0f, scaleFactor = 1f), case.label)

			assertEquals(bone.gridPivot.originX, landed.originX, "${case.label}: the origin's x")
			assertEquals(bone.gridPivot.originY, landed.originY, "${case.label}: the origin's y")
			assertEquals(bone.gridPivot.angle, landed.angle, "${case.label}: the angle")
			assertEquals(bone.gridPivot.scale, landed.scale, "${case.label}: the scale")
		}
	}

	/**
	 * A turn or a scale about the head itself hands the head back through an affine, a few float steps off at canvas
	 * coordinates in the thousands.  That is no move: the pivot keeps its origin's numbers exactly, so a key of the
	 * turn holds the origin its neighbors hold.
	 */
	@Test
	fun aHeadHandedBackByATurnOrAScaleAboutItKeepsItsOriginExactly() {
		val far = boneRigModel().withBone(BONE_RIG_SPINE) { spine -> spine.withPivotsShifted(1234.5f, 987.6f) }
		val bone = assertNotNull(bonePoseAt(far, emptyMap(), BONE_RIG_SPINE))
		val head = floatArrayOf(bone.headWorldX, bone.headWorldZ)
		var roundedOff = false

		for (degrees in listOf(10f, 30f, 77f, 123f, 201f)) {
			val turnedHead = applyAffine(head, rotationAboutAffine(head[0], head[1], degrees * PI_F / 180f))
			roundedOff = roundedOff || turnedHead[0] != head[0] || turnedHead[1] != head[1]
			val landed = assertNotNull(bone.posedAt(turnedHead[0], turnedHead[1], turnDegrees = degrees, scaleFactor = 1f), "a turn of $degrees")

			assertEquals(bone.gridPivot.originX, landed.originX, "a turn of $degrees: the origin's x")
			assertEquals(bone.gridPivot.originY, landed.originY, "a turn of $degrees: the origin's y")
			assertEquals(bone.gridPivot.angle - degrees, landed.angle, "a turn of $degrees: the angle takes the whole turn and no more")
			assertEquals(bone.gridPivot.scale, landed.scale, "a turn of $degrees: the scale")
		}

		for (factor in listOf(0.37f, 1.9f, 3.3f)) {
			val scaledHead = applyAffine(head, scaleAboutAffine(head[0], head[1], factor, factor))
			roundedOff = roundedOff || scaledHead[0] != head[0] || scaledHead[1] != head[1]
			val landed = assertNotNull(bone.posedAt(scaledHead[0], scaledHead[1], turnDegrees = 0f, scaleFactor = factor), "a scale by $factor")

			assertEquals(bone.gridPivot.originX, landed.originX, "a scale by $factor: the origin's x")
			assertEquals(bone.gridPivot.originY, landed.originY, "a scale by $factor: the origin's y")
			assertEquals(bone.gridPivot.angle, landed.angle, "a scale by $factor: the angle")
		}

		assertTrue(roundedOff, "precondition: at least one affine handed the head back off by a float step, or this pinned nothing")
	}

	@Test
	fun aPoseTheBoneIsHiddenAtHasNoBone() {
		assertNull(bonePoseAt(boneRigModel(), mapOf(BONE_RIG_RANGE to 0.9f), BONE_RIG_RANGED), "past its keys the bone is not drawn")
		assertNull(bonePoseAt(boneRigModel(), emptyMap(), BONE_RIG_CAGE), "a warp is not a bone")
	}

	/** [case]'s model with [landing] written into the bone: every pivot shifted, the base angle turned, the length set. */
	private fun restEdited(case: Case, landing: BoneRestLanding): PuppetModel =
		case.model.withBone(case.boneId) { bone ->
			bone.withPivotsShifted(landing.originDeltaX, landing.originDeltaY).copy(baseAngle = bone.baseAngle + landing.baseAngleDelta, length = landing.length)
		}

	private fun assertRestsAt(case: Case, landing: BoneRestLanding?, head: Pair<Float, Float>, tail: Pair<Float, Float>, what: String) {
		val edited = restEdited(case, assertNotNull(landing, "${case.label}, $what: the edit lands"))
		val drawn = assertNotNull(bonePoseAt(edited, case.pose, case.boneId), "${case.label}, $what: the edited bone is drawn")

		assertEquals(head.first, drawn.headWorldX, TOLERANCE, "${case.label}, $what: head x")
		assertEquals(head.second, drawn.headWorldZ, TOLERANCE, "${case.label}, $what: head z")
		assertEquals(tail.first, drawn.tailWorldX, TOLERANCE, "${case.label}, $what: tail x")
		assertEquals(tail.second, drawn.tailWorldZ, TOLERANCE, "${case.label}, $what: tail z")
	}

	/** A size in the bone's own space, as its length is, is drawn at this scale whichever way the bone is turned or reflected. */
	@Test
	fun theDrawnScaleIsWhatTheBonesLengthIsDrawnAt() {
		val shrunk = boneRigModel().withBone(BONE_RIG_SPINE) { spine -> spine.withEveryPivotMapped { pivot -> RotationPivotForm(pivot.originX, pivot.originY, pivot.angle, -0.25f) } }

		for (case in cases() + Case("a bone in a bone at a scale below none", shrunk, mapOf(BONE_RIG_TURN to 0.5f), BONE_RIG_ARM)) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)

			assertEquals(hypot(bone.tailWorldX - bone.headWorldX, bone.tailWorldZ - bone.headWorldZ), lengthOf(case) * bone.drawnScale, TOLERANCE, case.label)
		}

		assertEquals(1f, assertNotNull(bonePoseAt(boneRigModel(), emptyMap(), BONE_RIG_STUB)).drawnScale, TOLERANCE, "a bone with no length has a scale too")
	}

	private fun lengthOf(case: Case): Float = (case.model.deformerById.getValue(case.boneId) as Deformer.Rotation).length

	@Test
	fun aMovedHeadLeavesTheTailWhereItWas() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val head = (bone.headWorldX + 5f) to (bone.headWorldZ + 2f)

			assertRestsAt(case, bone.restLandedAt(head.first, head.second, bone.tailWorldX, bone.tailWorldZ, lengthOf(case)), head, bone.tailWorldX to bone.tailWorldZ, "a moved head")
		}
	}

	@Test
	fun aMovedTailLeavesTheHeadWhereItWas() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val tail = (bone.tailWorldX - 9f) to (bone.tailWorldZ + 4f)

			assertRestsAt(case, bone.restLandedAt(bone.headWorldX, bone.headWorldZ, tail.first, tail.second, lengthOf(case)), bone.headWorldX to bone.headWorldZ, tail, "a moved tail")
		}
	}

	/**
	 * A real rig's bones are thousands of units long and thousands from the origin, where two points a unit apart
	 * differ by a float's last digits: a long bone far out still rests where its head and tail were put.
	 */
	@Test
	fun aLongBoneFarFromTheOriginRestsWhereItWasPut() {
		val far = boneRigModel().withBone(BONE_RIG_SPINE) { spine -> spine.withPivotsShifted(2900f, 2300f).copy(baseAngle = 187.35f, length = 2274.7f) }
		val case = Case("a long bone far from the origin", far, emptyMap(), BONE_RIG_SPINE)
		val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
		val head = (bone.headWorldX + 15f) to (bone.headWorldZ - 6f)
		val tail = (bone.tailWorldX + 40f) to (bone.tailWorldZ + 25f)

		assertRestsAt(case, bone.restLandedAt(head.first, head.second, tail.first, tail.second, lengthOf(case)), head, tail, "a head and a tail moved apart")
	}

	/** An edit writes only what it changed: a tail moved alone leaves the origin's numbers exactly as they are. */
	@Test
	fun aHeadLeftWhereItIsKeepsItsOriginExactly() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val landing = assertNotNull(bone.restLandedAt(bone.headWorldX, bone.headWorldZ, bone.tailWorldX - 9f, bone.tailWorldZ + 4f, lengthOf(case)), case.label)

			assertEquals(0f, landing.originDeltaX, "${case.label}: the origin's x")
			assertEquals(0f, landing.originDeltaY, "${case.label}: the origin's y")
		}
	}

	/**
	 * A bone moved whole, its head and its tail by one distance at canvas coordinates in the thousands, keeps its
	 * length exactly, and its angle too wherever its parent turns it alike at both places.
	 */
	@Test
	fun aBoneMovedWholeKeepsItsLengthAndAngleExactly() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val landing =
				assertNotNull(
					bone.restLandedAt(bone.headWorldX + 2137.3f, bone.headWorldZ - 1958.7f, bone.tailWorldX + 2137.3f, bone.tailWorldZ - 1958.7f, lengthOf(case)),
					case.label,
				)

			assertEquals(lengthOf(case), landing.length, "${case.label}: the length")

			if (!case.label.contains("warp")) {
				assertEquals(0f, landing.baseAngleDelta, "${case.label}: the base angle")
			}
		}
	}

	@Test
	fun aTailPulledStraightOutChangesTheLengthAlone() {
		for (case in cases()) {
			val bone = assertNotNull(bonePoseAt(case.model, case.pose, case.boneId), case.label)
			val tailX = bone.headWorldX + (bone.tailWorldX - bone.headWorldX) * 2f
			val tailZ = bone.headWorldZ + (bone.tailWorldZ - bone.headWorldZ) * 2f
			val landing = assertNotNull(bone.restLandedAt(bone.headWorldX, bone.headWorldZ, tailX, tailZ, lengthOf(case)), case.label)

			assertEquals(lengthOf(case) * 2f, landing.length, 1e-2f, "${case.label}: twice as long")
			assertEquals(0f, landing.baseAngleDelta, "${case.label}: the base angle holds, to the bit")
			assertEquals(0f, landing.originDeltaX, "${case.label}: the origin holds in x")
			assertEquals(0f, landing.originDeltaY, "${case.label}: the origin holds in y")
		}
	}

	@Test
	fun aBoneScaledAtRestTakesItsLengthInItsOwnSpace() {
		// A bone whose every key holds a scale of 2 is drawn twice as long as its length.
		val model = boneRigModel().withBone(BONE_RIG_SPINE) { spine -> spine.withEveryPivotMapped { pivot -> RotationPivotForm(pivot.originX, pivot.originY, pivot.angle, 2f) } }
		val case = Case("a bone scaled at rest", model, emptyMap(), BONE_RIG_SPINE)
		val bone = assertNotNull(bonePoseAt(model, emptyMap(), BONE_RIG_SPINE))
		val tail = (bone.tailWorldX + 30f) to (bone.tailWorldZ - 10f)
		val landing = bone.restLandedAt(bone.headWorldX, bone.headWorldZ, tail.first, tail.second, lengthOf(case))

		assertRestsAt(case, landing, bone.headWorldX to bone.headWorldZ, tail, "a moved tail")
	}

	@Test
	fun aBoneWithNoLengthGainsOneTowardItsNewTail() {
		val case = Case("a bone with no length", boneRigModel(), emptyMap(), BONE_RIG_STUB)
		val bone = assertNotNull(bonePoseAt(case.model, case.pose, BONE_RIG_STUB))
		val tail = (bone.headWorldX + 12f) to (bone.headWorldZ + 16f)
		val landing = assertNotNull(bone.restLandedAt(bone.headWorldX, bone.headWorldZ, tail.first, tail.second, 0f))

		assertEquals(20f, landing.length, 1e-3f, "the length is the distance to the tail")
		assertRestsAt(case, landing, bone.headWorldX to bone.headWorldZ, tail, "a tail pulled out of the head")
	}

	@Test
	fun aTailDroppedOnTheHeadKeepsTheAngle() {
		val bone = assertNotNull(bonePoseAt(boneRigModel(), emptyMap(), BONE_RIG_SPINE))
		val landing = assertNotNull(bone.restLandedAt(bone.headWorldX, bone.headWorldZ, bone.headWorldX, bone.headWorldZ, 50f))

		assertEquals(0f, landing.length, "no length")
		assertEquals(0f, landing.baseAngleDelta, "the angle it had")
	}

	private companion object {
		/** How far, in world px, a landed bone may sit from where the edit put it: a warp's inverse is iterative. */
		const val TOLERANCE = 2e-2f
	}
}