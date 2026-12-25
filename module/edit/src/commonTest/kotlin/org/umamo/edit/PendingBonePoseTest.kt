package org.umamo.edit

import org.umamo.edit.PoseBoneTestRig.posing
import org.umamo.edit.PoseBoneTestRig.spine
import org.umamo.edit.PoseBoneTestRig.tip
import org.umamo.edit.PoseLatticeTestRig.cage
import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.edit.PoseLatticeTestRig.shaped
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.keyform.rotationGridPivotAt
import org.umamo.runtime.keyform.withPivotsShifted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins a bone's pending Pose-mode pivot: a posed bone is one undo step that leaves the document alone, a pivot that
 * holds what the bone already shows records nothing, the pose
 * moving discards it and undo brings it back, a mode switch keeps it, a write that rewrites the bone's pivots or
 * re-parents it drops that bone's entry alone, the strip amends the step in place, and a lattice and a pivot are held
 * and cleared together.  The lattice's twin is [PendingLatticeEditTest].
 */
class PendingBonePoseTest {
	private val pose = mapOf(parameterP to 0.5f)

	private fun pivot(angle: Float): RotationPivotForm = RotationPivotForm(12f, 18f, angle, 1.5f)

	private fun EditorSession.poseBone(boneId: DeformerId, form: RotationPivotForm, kind: MeshOperatorKind = MeshOperatorKind.Grab) {
		commitPendingDeformerForms(DeformerChange.PoseBone(listOf(boneId), kind), DeformerFormOverrides(pivots = mapOf(boneId to form)))
	}

	@Test
	fun aPendingPivotIsOneStepThatLeavesTheModelAlone() {
		val session = posing(listOf(spine), pose)
		val modelBefore = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val form = pivot(77f)

		session.poseBone(spine, form)

		assertSame(form, session.pendingDeformerForms.value.pivots[spine])
		assertSame(modelBefore, session.model.value, "the document is untouched")
		assertFalse(session.dirty.value)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("change.pose.bone.move", session.historyView.value.steps.last().labelKey)

		session.undo()
		assertTrue(session.pendingDeformerForms.value.isEmpty)

		session.redo()
		assertSame(form, session.pendingDeformerForms.value.pivots[spine])
	}

	@Test
	fun aPivotThatHoldsWhatTheBoneAlreadyShowsRecordsNothing() {
		val session = posing(listOf(spine, tip), pose)
		val stepsBefore = session.historyView.value.steps.size
		val keyed = assertNotNull(session.model.value.rotationGridPivotAt(spine, pose))

		session.poseBone(spine, RotationPivotForm(keyed.originX, keyed.originY, keyed.angle, keyed.scale))

		assertTrue(session.pendingDeformerForms.value.isEmpty, "the keys' own pivot poses nothing")
		assertEquals(stepsBefore, session.historyView.value.steps.size)

		val held = pivot(5f)
		session.poseBone(spine, held)
		session.poseBone(spine, pivot(5f))

		assertSame(held, session.pendingDeformerForms.value.pivots[spine], "the same numbers again leave the held pivot as it is")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)

		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(spine, tip), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = mapOf(spine to pivot(5f), tip to pivot(9f))))

		assertSame(held, session.pendingDeformerForms.value.pivots[spine], "beside a bone that did move, the one that did not is left out")
		assertNotNull(session.pendingDeformerForms.value.pivots[tip])
		assertEquals(stepsBefore + 2, session.historyView.value.steps.size)
	}

	@Test
	fun eachOperatorNamesItsStep() {
		val session = posing(listOf(spine), pose)

		session.poseBone(spine, pivot(1f), MeshOperatorKind.Rotate)
		assertEquals("change.pose.bone.rotate", session.historyView.value.steps.last().labelKey)

		session.poseBone(spine, pivot(2f), MeshOperatorKind.Scale)
		assertEquals("change.pose.bone.scale", session.historyView.value.steps.last().labelKey)
	}

	@Test
	fun aPoseMoveDiscardsItAndUndoBringsItBack() {
		val session = posing(listOf(spine, tip), pose)
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(spine, tip), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = mapOf(spine to pivot(1f), tip to pivot(2f))))

		session.commitPose(ParameterChange.SetValue(listOf(parameterP)), session.pose.value + (parameterP to -0.25f))
		assertTrue(session.pendingDeformerForms.value.isEmpty, "posed for the pose being left")

		session.undo()
		assertEquals(0.5f, session.pose.value[parameterP])
		assertEquals(setOf(spine, tip), session.pendingDeformerForms.value.pivots.keys, "back with the pose they were made for")
	}

	@Test
	fun aPosePreviewDiscardsIt() {
		val session = posing(listOf(spine), pose)
		session.poseBone(spine, pivot(1f))

		session.discardPendingEditsForPose()

		assertTrue(session.pendingDeformerForms.value.isEmpty)
	}

	@Test
	fun aModeSwitchKeepsItWhileThePoseStays() {
		val session = posing(listOf(spine), pose)
		val form = pivot(1f)
		session.poseBone(spine, form)

		session.setMode(EditorMode.Object)
		assertSame(form, session.pendingDeformerForms.value.pivots[spine])

		session.setMode(EditorMode.Pose)
		assertSame(form, session.pendingDeformerForms.value.pivots[spine])
	}

	@Test
	fun aWriteThatRewritesABonesPivotsOrParentDropsThatBoneAlone() {
		val session = posing(listOf(spine, tip), pose)
		session.commitPendingDeformerForms(
			DeformerChange.PoseBone(listOf(spine, tip), MeshOperatorKind.Grab),
			DeformerFormOverrides(lattices = mapOf(cage to shaped(1f, 2f)), pivots = mapOf(spine to pivot(1f), tip to pivot(2f))),
		)

		session.mutate(DeformerChange.Rename(tip, "renamed")) { model ->
			model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == tip) (deformer as Deformer.Rotation).copy(name = "renamed") else deformer })
		}
		assertEquals(setOf(spine, tip), session.pendingDeformerForms.value.pivots.keys, "a rename leaves the pivots alone")

		session.mutate(DeformerChange.SetBaseAngle(spine, 15f)) { model ->
			model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == spine) (deformer as Deformer.Rotation).withPivotsShifted(3f, 0f) else deformer })
		}
		assertEquals(setOf(tip), session.pendingDeformerForms.value.pivots.keys, "the bone whose pivots were rewritten loses its entry")
		assertEquals(setOf(cage), session.pendingDeformerForms.value.lattices.keys, "and the lattice held beside it stays")

		session.mutate(DeformerChange.Move(tip, null, null)) { model ->
			model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == tip) (deformer as Deformer.Rotation).copy(parent = null) else deformer })
		}
		assertTrue(session.pendingDeformerForms.value.pivots.isEmpty(), "a re-parented bone's entry goes")
	}

	@Test
	fun theStripAmendsTheStepInPlace() {
		val session = posing(listOf(spine, tip), pose)
		val held = pivot(3f)
		session.poseBone(tip, held)
		session.poseBone(spine, pivot(1f))
		val operation = assertNotNull(session.registerAdjustableOperation(AdjustableOperationKind.MergeVertices, session.model.value, "area", listOf(OperatorParameter.IntParameter("x", "op.x", 1, 0, 2))) {})
		val stepsBefore = session.historyView.value.steps.size
		val amended = pivot(5f)

		assertTrue(session.amendLastPendingDeformerForms(operation, DeformerFormOverrides(pivots = mapOf(spine to amended))))

		assertSame(amended, session.pendingDeformerForms.value.pivots[spine])
		assertSame(held, session.pendingDeformerForms.value.pivots[tip], "the pivots held before the step stay")
		assertEquals(stepsBefore, session.historyView.value.steps.size, "no step is added")

		session.undo()
		assertNull(session.pendingDeformerForms.value.pivots[spine])
		assertSame(held, session.pendingDeformerForms.value.pivots[tip])
	}

	@Test
	fun aLatticeAndAPivotAreHeldMarkedAndClearedTogether() {
		val session = posing(listOf(spine), pose)
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(cage), ElementEditKind.Grab), DeformerFormOverrides(lattices = mapOf(cage to shaped(1f, 2f))))
		session.poseBone(spine, pivot(1f))

		assertEquals(setOf(cage), session.pendingDeformerForms.value.lattices.keys, "a posed bone is laid over what was held")
		assertEquals(setOf(spine), session.pendingDeformerForms.value.pivots.keys)
		assertEquals(
			setOf<KeyformTrackRef>(KeyformTrackRef.Geometry(KeyformOwner.Deformer(cage)), KeyformTrackRef.Geometry(KeyformOwner.Deformer(spine))),
			heldTracks(session.model.value, emptyMap(), session.pendingDeformerForms.value),
			"each holds an edit a key would store",
		)

		val stepsBefore = session.historyView.value.steps.size
		session.clearPoseEdits()
		assertTrue(session.pendingDeformerForms.value.isEmpty)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one step clears both")

		session.undo()
		assertEquals(setOf(cage, spine), session.pendingDeformerForms.value.deformerIds)
	}

	@Test
	fun aPoseThatChangesNothingRecordsNothing() {
		val session = posing(listOf(spine), pose)
		val form = pivot(1f)
		session.poseBone(spine, form)
		val stepsBefore = session.historyView.value.steps.size

		session.poseBone(spine, form)
		session.commitPendingDeformerForms(DeformerChange.PoseBone(emptyList(), MeshOperatorKind.Grab), DeformerFormOverrides.Empty)

		assertEquals(stepsBefore, session.historyView.value.steps.size)
	}
}