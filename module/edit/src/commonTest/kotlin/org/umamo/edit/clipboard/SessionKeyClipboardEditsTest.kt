package org.umamo.edit.clipboard

import org.umamo.edit.EditorSession
import org.umamo.edit.ParameterSelection
import org.umamo.edit.change.KeyformChange
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.clipboard.KeyClipboardTestRig.keysAt
import org.umamo.edit.keyform.removeTrackKeys
import org.umamo.edit.keyform.trackFormsOf
import org.umamo.edit.keyform.trackKeyIndexAt
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.depthAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Pins the undo steps of a cut and a paste of keys, and what each leaves selected. */
class SessionKeyClipboardEditsTest {
	private val rig = KeyClipboardTestRig
	private val turn = rig.turn

	private fun session(): EditorSession = EditorSession(rig.model()).also { session -> session.setParameterSelection(ParameterSelection(setOf(turn.id), turn.id)) }

	private fun EditorSession.copyOf(keys: List<Triple<KeyformTrackRef, Parameter, Int>>): KeyCopy = assertNotNull(model.value.keyCopyOf(keys, shownPose, selection.value.targets))

	private fun EditorSession.turnTo(value: Float) = commitPose(ParameterChange.SetValue(listOf(turn.id)), mapOf(turn.id to value))

	private fun EditorSession.stepCount(): Int = historyView.value.steps.size

	@Test
	fun aPasteIsOneStepThatSelectsItsKeys() {
		val session = session()
		val before = session.model.value
		val copy = session.copyOf(before.keysAt(rig.earShape, turn, -30f, 0f))
		session.turnTo(-10f)
		val stepsBefore = session.stepCount()

		val pasted = session.pasteKeys(copy, rig::keyRefOf)

		assertEquals(stepsBefore + 1, session.stepCount())
		assertEquals("change.clipboard.pasteKeys", session.historyView.value.steps.last().labelKey)
		assertSame(pasted.model, session.model.value)
		assertEquals(setOf(rig.keyRefOf(rig.earShape, turn, 1), rig.keyRefOf(rig.earShape, turn, 3)), session.keySelection.value)

		session.undo()
		assertSame(before, session.model.value)
		assertEquals(emptySet(), session.keySelection.value)
	}

	@Test
	fun aPasteThatChangesNothingRecordsNothing() {
		val session = session()
		session.turnTo(30f)
		val copy = session.copyOf(session.model.value.keysAt(rig.faceShape, turn, 30f))
		val stepsBefore = session.stepCount()

		assertEquals(1, session.pasteKeys(copy, rig::keyRefOf).landed.size)
		assertEquals(stepsBefore, session.stepCount())
	}

	/** A held value is shown instead of the track, so it would hide the key that was just pasted under it. */
	@Test
	fun aPasteAtThePoseDropsTheUnkeyedValueOfItsOwnChannelAlone() {
		val session = session()
		val copy = session.copyOf(session.model.value.keysAt(rig.faceOpacity, turn, 30f))
		val other = rig.opacityOf(KeyformOwner.Drawable(rig.cheek)).target
		session.commitPendingChannelEdit(rig.faceOpacity.target, ChannelValue.Scalar(0.5f), KeyformChange.InsertKey(rig.faceOpacity.target.channel))
		session.commitPendingChannelEdit(other, ChannelValue.Scalar(0.6f), KeyformChange.InsertKey(other.channel))

		session.pasteKeys(copy, rig::keyRefOf)

		assertEquals(mapOf(other to ChannelValue.Scalar(0.6f)), session.pendingChannelEdits.value.toMap())

		session.undo()
		assertEquals(ChannelValue.Scalar(0.5f), session.pendingChannelEdits.value[rig.faceOpacity.target], "undo brings it back")
	}

	@Test
	fun aCutRemovesWhatDeleteRemovesAsItsOwnStep() {
		for ((track, values) in listOf(rig.earShape to listOf(-30f, 0f, 30f), rig.faceOpacity to listOf(0f), rig.fringeShape to listOf(-30f, 0f, 30f))) {
			val cut = session()
			val deleted = session()
			val before = cut.model.value
			val keys = before.keysAt(track, turn, *values.toFloatArray())
			val refs = keys.mapTo(HashSet()) { (ownTrack, parameter, keyIndex) -> rig.keyRefOf(ownTrack, parameter, keyIndex) }
			cut.setKeySelection(refs)
			val stepsBefore = cut.stepCount()

			val removedCount = cut.cutKeys(keys, refs)
			deleted.removeTrackKeys(deleted.model.value.keysAt(track, turn, *values.toFloatArray()))

			assertEquals(keyValues(deleted, track), keyValues(cut, track), "$track")
			assertEquals(values.count { value -> cut.model.value.trackKeyIndexAt(track, turn, value) < 0 }, removedCount, "$track")
			assertEquals(stepsBefore + 1, cut.stepCount())
			assertEquals("change.clipboard.cutKeys", cut.historyView.value.steps.last().labelKey)
			assertEquals(emptySet(), cut.keySelection.value)

			cut.undo()
			assertSame(before, cut.model.value)
			assertEquals(refs, cut.keySelection.value)
		}
	}

	/** Delete leaves the keys of a track with forms missing, so there is nothing for a cut of one of them to remove. */
	@Test
	fun aCutThatDeleteRefusesRemovesNothingAndRecordsNothing() {
		val rigModel = rig.model()
		val ear = rigModel.drawables.single { drawable -> drawable.id == rig.ear }
		val keyed = assertNotNull(ear.geometryGrid)
		val session = EditorSession(rigModel.copy(drawables = rigModel.drawables - ear + ear.copy(geometryGrid = KeyformGrid(keyed.axes, keyed.cells.drop(1)))))
		val before = session.model.value
		val stepsBefore = session.stepCount()

		assertEquals(0, session.cutKeys(before.keysAt(rig.earShape, turn, -30f, 0f, 30f), emptySet()))
		assertSame(before, session.model.value)
		assertEquals(stepsBefore, session.stepCount())
	}

	/** With all of its keys gone a warp or bone is unkeyed, and stays where it is with the parameter at its default. */
	@Test
	fun cuttingEveryKeyOfAWarpOrBoneLeavesItAtRest() {
		with(rig) {
			for ((track, id) in listOf(fringeShape to fringe, leftArmShape to leftArm)) {
				val session = session()
				val before = session.model.value
				val keys = before.keysAt(track, turn, -30f, 0f, 30f)
				val copy = session.copyOf(keys)

				assertEquals(3, session.cutKeys(keys, emptySet()), "$track")

				assertEquals(emptyList(), keyValues(session, track) ?: emptyList(), "$track")

				for (turnAt in listOf(-30f, 0f, 12f, 30f)) {
					assertEquals(before.shapeAt(id, 0f), session.model.value.shapeAt(id, turnAt), "$track at $turnAt")
				}

				session.turnTo(-30f)
				session.pasteKeys(copy, rig::keyRefOf)

				for (turnAt in listOf(-30f, -12f, 0f, 12f, 30f)) {
					assertEquals(before.shapeAt(id, turnAt), session.model.value.shapeAt(id, turnAt), "$track pasted back, at $turnAt")
				}
			}
		}
	}

	/** Only the cut parameter's motion goes: what the other one does at the cut one's default is what is left. */
	@Test
	fun cuttingEveryKeyOfOneOfTwoParametersLeavesTheOther() {
		val session = session()
		val before = session.model.value

		assertEquals(3, session.cutKeys(before.keysAt(rig.faceShape, turn, -30f, 0f, 30f), emptySet()))

		with(rig) {
			for (nodAt in listOf(-30f, 10f, 30f)) {
				assertEquals(before.movesOf(face, mapOf(nod.id to nodAt)), session.model.value.movesOf(face, mapOf(turn.id to 30f, nod.id to nodAt)), "nod at $nodAt")
			}
		}
	}

	/** The shape of a warp or bone with turn at [turnAt]. */
	private fun PuppetModel.shapeAt(id: DeformerId, turnAt: Float): List<Any?> =
		with(rig) {
			val pose = mapOf(turn.id to turnAt)
			if (id == fringe) listOf(pointsOf(id, pose), depthOf(id, pose)?.let { depth -> List(4, depth::depthAt) }) else listOf(pivotOf(id, pose))
		}

	@Test
	fun theKeysOfACutCanBePastedBack() {
		val session = session()
		val before = session.model.value
		val keys = before.keysAt(rig.earShape, turn, -30f, 0f, 30f)
		val copy = session.copyOf(keys)
		session.cutKeys(keys, emptySet())
		assertNull(session.model.value.drawables.single { drawable -> drawable.id == rig.ear }.geometryGrid)

		session.turnTo(-30f)
		session.pasteKeys(copy, rig::keyRefOf)

		with(rig) {
			for (turnAt in listOf(-30f, -12f, 0f, 30f)) {
				assertEquals(before.movesOf(ear, mapOf(turn.id to turnAt)), session.model.value.movesOf(ear, mapOf(turn.id to turnAt)))
			}
		}
	}

	/** Where a track's keys are, or null with none. */
	private fun keyValues(session: EditorSession, track: KeyformTrackRef): List<Float>? =
		session.model.value
			.trackFormsOf(track)
			?.grid
			?.axes
			?.singleOrNull()
			?.keys
			?.toList()
}