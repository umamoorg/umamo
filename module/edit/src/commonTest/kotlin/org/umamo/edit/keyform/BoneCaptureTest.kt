package org.umamo.edit.keyform

import org.umamo.edit.EditorSession
import org.umamo.edit.KeyformAim
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ParameterSelection
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.PoseBoneTestRig.spine
import org.umamo.edit.PoseBoneTestRig.tip
import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.edit.PoseLatticeTestRig.parameterQ
import org.umamo.edit.change.DeformerChange
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins how a key captures a bone's pivot: the pending Pose-mode pivot lands at the pose whether the pose sits on a
 * key, between keys, or on a parameter the bone was never keyed on; with nothing pending the key pins what is shown;
 * several bones key in one step; and a removal takes the key under the pose.  The lattice's twin is
 * [LatticeCaptureTest].
 */
class BoneCaptureTest {
	private val posed = RotationPivotForm(12f, 18f, 77f, 1.5f)

	private fun track(boneId: DeformerId): KeyformTrackRef = KeyformTrackRef.Geometry(KeyformOwner.Deformer(boneId))

	/**
	 * A session posed at [pose] with the spine and the tip selected as whole bones, targeting [targeted] for keying,
	 * with [pivots] held pending.
	 *
	 * @param Map<ParameterId, Float>            pose     The pose.
	 * @param Map<DeformerId, RotationPivotForm> pivots   The pending pivots.
	 * @param Set<ParameterId>                   targeted The parameters targeted for keying.
	 * @return EditorSession The session.
	 */
	private fun session(
		pose: Map<ParameterId, Float>,
		pivots: Map<DeformerId, RotationPivotForm>,
		targeted: Set<ParameterId> = setOf(parameterP),
	): EditorSession {
		val session = PoseBoneTestRig.posing(listOf(tip, spine), pose)
		session.setParameterSelection(ParameterSelection(targeted, targeted.last()))

		if (pivots.isNotEmpty()) {
			session.commitPendingDeformerForms(DeformerChange.PoseBone(pivots.keys.toList(), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = pivots))
		}

		return session
	}

	private fun keysOf(session: EditorSession, boneId: DeformerId, parameterId: ParameterId): List<Float> {
		val grid = assertNotNull((session.model.value.deformerById.getValue(boneId) as Deformer.Rotation).geometryGrid)

		return assertNotNull(grid.axes.firstOrNull { axis -> axis.parameterId == parameterId }).keys.toList()
	}

	private fun assertPivot(expected: RotationPivotForm, actual: RotationPivotForm?, what: String) {
		val pivot = assertNotNull(actual, what)

		assertEquals(expected.originX, pivot.originX, 1e-4f, "$what: origin x")
		assertEquals(expected.originY, pivot.originY, 1e-4f, "$what: origin y")
		assertEquals(expected.angle, pivot.angle, 1e-4f, "$what: angle")
		assertEquals(expected.scale, pivot.scale, 1e-4f, "$what: scale")
	}

	@Test
	fun aKeyBetweenKeysStoresThePendingPivot() {
		val session = session(mapOf(parameterP to 0.5f), mapOf(spine to posed))
		val stepsBefore = session.historyView.value.steps.size

		session.captureKeysOnTracks(listOf(track(spine)), null, KeyformAim.Pose)

		assertEquals(listOf(-1f, 0.5f, 1f), keysOf(session, spine, parameterP))
		assertPivot(posed, session.model.value.rotationGridPivotAt(spine, session.pose.value), "the key at the pose")
		assertTrue(session.pendingDeformerForms.value.isEmpty, "the key consumed it")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("change.keyform.insert", session.historyView.value.steps.last().labelKey)
	}

	@Test
	fun aKeyOnAKeyOverwritesThatCellAlone() {
		val session = session(mapOf(parameterP to 1f), mapOf(spine to posed))

		session.captureKeysOnTracks(listOf(track(spine)), null, KeyformAim.Pose)

		assertEquals(listOf(-1f, 1f), keysOf(session, spine, parameterP), "no key is added")
		assertPivot(posed, session.model.value.rotationGridPivotAt(spine, mapOf(parameterP to 1f)), "the key at 1")
		assertPivot(RotationPivotForm(10f, 20f, -30f, 1f), session.model.value.rotationGridPivotAt(spine, mapOf(parameterP to -1f)), "the key at -1")
	}

	@Test
	fun aKeyOnAParameterTheBoneWasNotKeyedOnSeedsThatAxis() {
		val pose = mapOf(parameterP to 0.5f, parameterQ to 1f)
		val session = session(pose, mapOf(spine to posed), targeted = setOf(parameterQ))

		session.captureKeysOnTracks(listOf(track(spine)), null, KeyformAim.Pose)

		assertEquals(listOf(-1f, 0f, 1f), keysOf(session, spine, parameterQ), "seeded at the parameter's minimum, default, and maximum")
		assertPivot(posed, session.model.value.rotationGridPivotAt(spine, pose), "the key at the pose")
		assertPivot(RotationPivotForm(10f, 20f, 15f, 1f), session.model.value.rotationGridPivotAt(spine, mapOf(parameterP to 0.5f)), "with the new parameter at its default the bone is as it was")
	}

	@Test
	fun withNothingPendingTheKeyPinsWhatIsShown() {
		val session = session(mapOf(parameterP to 0.5f), emptyMap())
		val elsewhere = mapOf(parameterP to 0.25f)
		val before = assertNotNull(session.model.value.rotationGridPivotAt(spine, elsewhere))

		session.captureKeysOnTracks(listOf(track(spine)), null, KeyformAim.Pose)

		assertEquals(listOf(-1f, 0.5f, 1f), keysOf(session, spine, parameterP))
		assertPivot(RotationPivotForm(10f, 20f, 15f, 1f), session.model.value.rotationGridPivotAt(spine, session.pose.value), "the key holds the blend that was shown")
		assertPivot(before, session.model.value.rotationGridPivotAt(spine, elsewhere), "and the bone moves as it did")
	}

	@Test
	fun severalBonesKeyInOneStepAndUndoReturnsThemToPending() {
		val tipPosed = RotationPivotForm(11f, 21f, -8f, 1f)
		val session = session(mapOf(parameterP to 0.5f), mapOf(spine to posed, tip to tipPosed))
		val stepsBefore = session.historyView.value.steps.size

		session.captureKeysOnTracks(listOf(track(spine), track(tip)), null, KeyformAim.Pose)

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertPivot(posed, session.model.value.rotationGridPivotAt(spine, session.pose.value), "the spine's key")
		assertPivot(tipPosed, session.model.value.rotationGridPivotAt(tip, session.pose.value), "the tip's key")
		assertTrue(session.pendingDeformerForms.value.isEmpty)

		session.undo()
		assertSame(posed, session.pendingDeformerForms.value.pivots[spine], "undo returns the pose to pending")
		assertSame(tipPosed, session.pendingDeformerForms.value.pivots[tip])
		assertEquals(listOf(-1f, 1f), keysOf(session, spine, parameterP))
	}

	@Test
	fun aKeyOnOneBoneLeavesAnothersPoseHeld() {
		val session = session(mapOf(parameterP to 0.5f), mapOf(spine to posed, tip to posed))

		session.captureKeysOnTracks(listOf(track(spine)), null, KeyformAim.Pose)

		assertEquals(setOf(tip), session.pendingDeformerForms.value.pivots.keys)
	}

	@Test
	fun aRemovalTakesTheKeyUnderThePose() {
		val session = session(mapOf(parameterP to 0.5f), mapOf(spine to posed))
		session.captureKeysOnTracks(listOf(track(spine)), null, KeyformAim.Pose)

		session.removeKeysOnTracks(listOf(track(spine)), null, KeyformAim.Pose)

		assertEquals(listOf(-1f, 1f), keysOf(session, spine, parameterP))
	}
}