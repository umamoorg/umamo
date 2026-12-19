package org.umamo.edit

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.umamo.edit.PoseLatticeTestRig.cage
import org.umamo.edit.PoseLatticeTestRig.parameterP
import org.umamo.edit.PoseLatticeTestRig.posing
import org.umamo.edit.PoseLatticeTestRig.second
import org.umamo.edit.PoseLatticeTestRig.shaped
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.keyform.previewChannelEdit
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the one rule for "this track holds an edit": a typed value holds its channel track when the channel has one,
 * a Pose-mode lattice its warp's geometry track, and the session shows them only in a mode that shows the pose they
 * were made for.
 */
class HeldTracksTest {
	private val opacity = KeyableTarget(KeyformOwner.Deformer(second), FormChannel.OPACITY)
	private val cageOpacity = KeyableTarget(KeyformOwner.Deformer(cage), FormChannel.OPACITY)

	/**
	 * The lattice rig with the second warp's opacity keyed on P at its ends, so a value typed there is held; the cage's
	 * opacity stays unkeyed.
	 *
	 * @return PuppetModel The rig.
	 */
	private fun opacityKeyedRig(): PuppetModel {
		val rig = PoseLatticeTestRig.model()
		val track =
			KeyformGrid<ChannelValue>(
				axes = listOf(KeyformAxis(parameterP, floatArrayOf(-1f, 1f))),
				cells = listOf(KeyformCell(intArrayOf(0), ChannelValue.Scalar(1f)), KeyformCell(intArrayOf(1), ChannelValue.Scalar(1f))),
			)

		return rig.copy(
			deformers =
				rig.deformers.map { deformer ->
					if (deformer is Deformer.Warp && deformer.id == second) deformer.copy(channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to track))) else deformer
				},
		)
	}

	/**
	 * A session posed at P = 0.5 over the cage, holding a shaped lattice on the cage and a typed opacity on the second
	 * warp.
	 *
	 * @return EditorSession The session.
	 */
	private fun holding(): EditorSession {
		val session = posing(listOf(SelectionTarget.Deformer(cage)), mapOf(parameterP to 0.5f), opacityKeyedRig())
		session.commitPendingDeformerForms(DeformerChange.PoseLattice(listOf(cage), ElementEditKind.Grab), DeformerFormOverrides(lattices = mapOf(cage to shaped(1f, 2f))))
		session.commitPendingChannelEdit(opacity, ChannelValue.Scalar(0.25f), DeformerChange.SetOpacity(second, 0.25f))

		return session
	}

	@Test
	fun aValueHoldsItsChannelAndALatticeItsGeometry() {
		val held = heldTracks(opacityKeyedRig(), mapOf(opacity to ChannelValue.Scalar(0.25f)), DeformerFormOverrides(lattices = mapOf(cage to shaped(1f, 2f))))

		assertEquals(setOf(KeyformTrackRef.Channel(opacity), KeyformTrackRef.Geometry(KeyformOwner.Deformer(cage))), held)
	}

	/** A channel with no track has one value everywhere, so a value on it is a scrub preview and holds nothing. */
	@Test
	fun aValueOnAChannelWithNoTrackHoldsNothing() {
		val held = heldTracks(opacityKeyedRig(), mapOf(cageOpacity to ChannelValue.Scalar(0.25f)), DeformerFormOverrides.Empty)

		assertTrue(held.isEmpty())
	}

	/** A scrub previews every channel through the pending map, but only the keyed channel's preview shows as held. */
	@Test
	fun aScrubHoldsOnlyAKeyedChannel() =
		runTest {
			val session = posing(listOf(SelectionTarget.Deformer(cage)), mapOf(parameterP to 0.5f), opacityKeyedRig())
			session.previewChannelEdit(cageOpacity, ChannelValue.Scalar(0.25f))
			assertTrue(session.shownHeldTracks.first().isEmpty(), "an unkeyed channel's scrub holds nothing")

			session.previewChannelEdit(opacity, ChannelValue.Scalar(0.25f))
			assertEquals(setOf(KeyformTrackRef.Channel(opacity)), session.shownHeldTracks.first(), "a keyed channel's scrub holds its track")
		}

	@Test
	fun theSessionShowsThemOnlyWhereThePoseShows() =
		runTest {
			val session = holding()
			val everyHeld = setOf(KeyformTrackRef.Channel(opacity), KeyformTrackRef.Geometry(KeyformOwner.Deformer(cage)))
			assertEquals(everyHeld, session.shownHeldTracks.first(), "Pose mode")

			session.setMode(EditorMode.Object)
			assertEquals(everyHeld, session.shownHeldTracks.first(), "Object mode")

			session.setMode(EditorMode.Edit)
			assertTrue(session.shownHeldTracks.first().isEmpty(), "Edit mode shows rest, where nothing is held")
		}
}