package org.umamo.edit

import org.umamo.edit.PoseBoneTestRig.late
import org.umamo.edit.PoseBoneTestRig.spine
import org.umamo.edit.PoseBoneTestRig.tip
import org.umamo.edit.PoseLatticeTestRig.art
import org.umamo.edit.PoseLatticeTestRig.cage
import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.model.DeformerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the whole-bone transform in Pose mode as the session sees it: which selected bones a Grab, a Scale, and a
 * Rotate pose, that the object operator latches while bones are posed at any pose, that it refuses with a notice when
 * no bone is drawn, and that a whole bone's Scale takes an axis lock, posed or moved as an object.
 */
class PoseBoneLatchTest {
	private fun selection(vararg targets: SelectionTarget): Selection = Selection(targets.toSet(), targets.lastOrNull())

	private fun targets(pose: Pose, kind: MeshOperatorKind, pivotMode: TransformPivotMode, vararg selected: SelectionTarget): List<DeformerId> {
		val model = PoseBoneTestRig.model()

		return posedBoneTargets(selection(*selected), model, model.poseValueLookup(pose), kind, pivotMode)
	}

	private val spineTarget = SelectionTarget.Deformer(spine)
	private val tipTarget = SelectionTarget.Deformer(tip)
	private val lateTarget = SelectionTarget.Deformer(late)

	@Test
	fun aBoneUnderASelectedBoneMovesWithItOnce() {
		for (kind in listOf(MeshOperatorKind.Grab, MeshOperatorKind.Scale, MeshOperatorKind.Rotate)) {
			assertEquals(listOf(spine), targets(emptyMap(), kind, TransformPivotMode.MedianPoint, tipTarget, spineTarget), "$kind about the median")
		}

		assertEquals(listOf(spine), targets(emptyMap(), MeshOperatorKind.Grab, TransformPivotMode.IndividualOrigins, tipTarget, spineTarget), "a Grab is no exception")
		assertEquals(listOf(tip), targets(emptyMap(), MeshOperatorKind.Rotate, TransformPivotMode.MedianPoint, tipTarget), "a child alone is posed itself")
	}

	@Test
	fun aRotateAboutIndividualOriginsTurnsEverySelectedBone() {
		assertEquals(listOf(tip, spine), targets(emptyMap(), MeshOperatorKind.Rotate, TransformPivotMode.IndividualOrigins, tipTarget, spineTarget))
	}

	@Test
	fun onlyBonesThePoseDrawsArePosed() {
		val everything = arrayOf(SelectionTarget.Drawable(art), SelectionTarget.Deformer(cage), lateTarget, spineTarget)

		assertEquals(listOf(spine), targets(emptyMap(), MeshOperatorKind.Grab, TransformPivotMode.MedianPoint, *everything), "the late bone is keyed off the rest pose")
		assertEquals(listOf(late, spine), targets(mapOf(parameterP to 0.75f), MeshOperatorKind.Grab, TransformPivotMode.MedianPoint, *everything))
		assertTrue(targets(emptyMap(), MeshOperatorKind.Grab, TransformPivotMode.MedianPoint, SelectionTarget.Drawable(art), SelectionTarget.Deformer(cage)).isEmpty(), "no bone, nothing to pose")
	}

	@Test
	fun theObjectOperatorLatchesWhileBonesArePosedAtAnyPose() {
		val session = PoseBoneTestRig.posing(listOf(spine), mapOf(parameterP to 0.5f))

		session.beginObjectOperator(MeshOperatorKind.Rotate, "area")

		assertEquals(ActiveOperator(MeshOperatorKind.Rotate, "area"), session.activeObjectOperator.value, "posing needs no rest pose")
		assertNull(session.activeMeshOperator.value)
		assertNull(session.notice.value)
	}

	@Test
	fun withNoBoneToPoseItRefusesWithANotice() {
		val session = PoseBoneTestRig.posing(listOf(late))

		session.beginObjectOperator(MeshOperatorKind.Grab, "area")

		assertNull(session.activeObjectOperator.value)
		assertEquals("notice.pose.noBone", session.notice.value?.messageKey)
	}

	@Test
	fun aWholeBonesScaleTakesAnAxisLockInPoseAndInObjectMode() {
		val objects = EditorSession(PoseBoneTestRig.model())
		objects.setSelection(selection(spineTarget))

		for (session in listOf(PoseBoneTestRig.posing(listOf(spine)), objects)) {
			for (kind in listOf(MeshOperatorKind.Scale, MeshOperatorKind.Grab)) {
				val label = "${session.mode.value} $kind"
				session.beginObjectOperator(kind, "area")
				assertEquals(ActiveOperator(kind, "area"), session.activeObjectOperator.value, "$label: the fixture must actually latch")
				session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
				assertEquals(TransformAxisConstraint.AxisX, session.axisConstraint.value, "$label locks to the axis")
			}
		}
	}

	@Test
	fun aLatticeSessionAndObjectModeAreAsTheyWere() {
		val lattice = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(cage)), rig = PoseBoneTestRig.model())
		lattice.beginObjectOperator(MeshOperatorKind.Grab, "area")
		assertNull(lattice.activeObjectOperator.value, "a posed lattice moves by its points, through the mesh operator")
		assertNull(lattice.notice.value)

		val drawable = EditorSession(PoseBoneTestRig.model())
		drawable.setSelection(selection(SelectionTarget.Drawable(art)))
		drawable.beginObjectOperator(MeshOperatorKind.Scale, "area")
		assertEquals(ActiveOperator(MeshOperatorKind.Scale, "area"), drawable.activeObjectOperator.value)
		drawable.toggleAxisConstraint(TransformAxisConstraint.AxisX)
		assertEquals(TransformAxisConstraint.AxisX, drawable.axisConstraint.value, "a drawable's Scale still locks to an axis")
	}
}