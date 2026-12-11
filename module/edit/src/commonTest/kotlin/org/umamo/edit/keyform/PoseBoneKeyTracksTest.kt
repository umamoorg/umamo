package org.umamo.edit.keyform

import org.umamo.edit.EditorMode
import org.umamo.edit.KeyformAim
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ParameterSelection
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.PoseBoneTestRig.late
import org.umamo.edit.PoseBoneTestRig.spine
import org.umamo.edit.PoseBoneTestRig.tip
import org.umamo.edit.PoseLatticeTestRig
import org.umamo.edit.PoseLatticeTestRig.cage
import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.posedDeformerIds
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins which tracks a Pose-mode key writes on while whole bones are posed: the selected bones the pose draws stand
 * where a lattice session's warps do, each kind names the bone's own tracks, the lattice and bone kinds each name
 * nothing of the other, and plain Insert Key stores what a bone holds.  The warps' side is [PoseKeyTracksTest].
 */
class PoseBoneKeyTracksTest {
	private val pose = mapOf(parameterP to 0.5f)

	private fun geometry(deformerId: DeformerId): KeyformTrackRef = KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId))

	private fun channel(deformerId: DeformerId, channel: FormChannel): KeyformTrackRef = KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Deformer(deformerId), channel))

	@Test
	fun theSelectedBonesThePoseDrawsAreWhatIsPosed() {
		assertEquals(listOf(spine, tip), PoseBoneTestRig.posing(listOf(spine, tip), pose).posedDeformerIds())
		assertEquals(listOf(spine), PoseBoneTestRig.posing(listOf(late, spine)).posedDeformerIds(), "a bone keyed off the pose is not posed")
		assertEquals(listOf(late, spine), PoseBoneTestRig.posing(listOf(late, spine), mapOf(parameterP to 0.75f)).posedDeformerIds())

		val lattice = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(spine), SelectionTarget.Deformer(cage)), pose, PoseBoneTestRig.model())
		assertEquals(listOf(cage), lattice.posedDeformerIds(), "while a lattice is posed, its warp is, whatever bones are selected")

		lattice.setMode(EditorMode.Object)
		assertTrue(lattice.posedDeformerIds().isEmpty(), "nothing is posed outside Pose mode")
		assertNull(lattice.posedKeyTracks(PoseKeyKind.Held))
	}

	@Test
	fun eachKindNamesTheBonesOwnTracks() {
		val session = PoseBoneTestRig.posing(listOf(spine, tip), pose)
		val colors = session.model.value.runtimeTarget.keyableColorChannels()

		assertEquals(listOf(geometry(spine), geometry(tip)), session.posedKeyTracks(PoseKeyKind.Held))
		assertEquals(listOf(geometry(spine), geometry(tip)), session.posedKeyTracks(PoseKeyKind.Bone))
		assertEquals(listOf(channel(spine, FormChannel.OPACITY), channel(tip, FormChannel.OPACITY)), session.posedKeyTracks(PoseKeyKind.Opacity))
		assertEquals(
			listOf(spine, tip).flatMap { boneId ->
				listOf(geometry(boneId), channel(boneId, FormChannel.OPACITY)) + colors.map { color -> channel(boneId, color) } + listOf(channel(boneId, FormChannel.FLIP_X), channel(boneId, FormChannel.FLIP_Y))
			},
			session.posedKeyTracks(PoseKeyKind.All),
			"everything adds a bone's two reflections",
		)
		assertNull(session.notice.value, "none of these refuses")
	}

	@Test
	fun aReflectionHeldOnABoneIsKeyedWithIt() {
		val session = PoseBoneTestRig.posing(listOf(spine, tip), pose)
		val flip = KeyableTarget(KeyformOwner.Deformer(spine), FormChannel.FLIP_X)
		session.commitPendingChannelEdit(flip, ChannelValue.Flag(true), DeformerChange.SetFlipX(spine, true))

		assertEquals(listOf(geometry(spine), KeyformTrackRef.Channel(flip), geometry(tip)), session.posedKeyTracks(PoseKeyKind.Held))
	}

	@Test
	fun theLatticeAndBoneKindsEachNameNothingOfTheOther() {
		val bones = PoseBoneTestRig.posing(listOf(spine), pose)
		assertEquals(emptyList(), bones.posedKeyTracks(PoseKeyKind.Lattice))
		assertEquals("notice.keyform.noTarget", bones.notice.value?.messageKey)

		val lattice = PoseLatticeTestRig.posing(listOf(SelectionTarget.Deformer(cage)), pose, PoseBoneTestRig.model())
		assertEquals(emptyList(), lattice.posedKeyTracks(PoseKeyKind.Bone))
		assertEquals("notice.keyform.noTarget", lattice.notice.value?.messageKey)
		assertEquals(listOf(geometry(cage)), lattice.posedKeyTracks(PoseKeyKind.Lattice))
		assertEquals(listOf(geometry(cage), channel(cage, FormChannel.OPACITY)) + lattice.model.value.runtimeTarget.keyableColorChannels().map { color -> channel(cage, color) }, lattice.posedKeyTracks(PoseKeyKind.All), "a warp has no reflections")
	}

	@Test
	fun withNoBoneThePoseDrawsAKeyRefuses() {
		val session = PoseBoneTestRig.posing(listOf(late))

		assertEquals(emptyList(), session.posedKeyTracks(PoseKeyKind.Held))
		assertEquals("notice.keyform.noTarget", session.notice.value?.messageKey)
	}

	@Test
	fun plainInsertKeyStoresWhatThePosedBoneHolds() {
		val session = PoseBoneTestRig.posing(listOf(spine), pose)
		session.setParameterSelection(ParameterSelection(setOf(parameterP), parameterP))
		val posed = RotationPivotForm(12f, 18f, 77f, 1.5f)
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(spine), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = mapOf(spine to posed)))

		session.captureKeysOnTracks(assertNotNull(session.posedKeyTracks(PoseKeyKind.Held)), null, KeyformAim.Pose)

		assertEquals(77f, assertNotNull(session.model.value.rotationGridPivotAt(spine, session.pose.value)).angle, 1e-4f)
		assertTrue(session.pendingDeformerForms.value.isEmpty, "the key consumed the pose")
	}
}