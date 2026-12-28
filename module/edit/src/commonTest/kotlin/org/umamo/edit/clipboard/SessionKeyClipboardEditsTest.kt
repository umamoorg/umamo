package org.umamo.edit.clipboard

import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.KeyformChange
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.clipboard.KeyClipboardTestRig.keysAt
import org.umamo.edit.clipboard.KeyClipboardTestRig.movesOf
import org.umamo.edit.keyform.channelValueAt
import org.umamo.edit.keyform.removeTrackKeys
import org.umamo.edit.keyform.trackFormsOf
import org.umamo.edit.keyform.trackKeyIndexAt
import org.umamo.edit.keyform.withTrackKeyRemoved
import org.umamo.edit.withParameter
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.depthAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins the undo steps of a cut and a paste of keys, and what each leaves selected. */
class SessionKeyClipboardEditsTest {
	private val rig = KeyClipboardTestRig
	private val turn = rig.turn

	private fun session(model: PuppetModel = rig.model()): EditorSession = EditorSession(model).also { session -> session.setParameterSelection(ParameterSelection(setOf(turn.id), turn.id)) }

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
		val session =
			EditorSession(
				rigModel.copy(
					drawables =
						buildList {
							addAll(rigModel.drawables)
							remove(ear)
							add(ear.copy(geometryGrid = KeyformGrid(keyed.axes, keyed.cells.drop(1))))
						},
				),
			)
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

	/** What is left is halfway between the two keys here, as the default is, and the shape of neither. */
	@Test
	fun cuttingEveryKeyLeavesTheShapeAtADefaultThatHasNoKey() {
		with(rig) {
			for ((track, id) in listOf(fringeShape to fringe, leftArmShape to leftArm)) {
				val session = session(rig.model().withTrackKeyRemoved(track, turn, 1))
				val before = session.model.value
				val atRest = before.shapeAt(id, 0f)

				assertEquals(2, session.cutKeys(before.keysAt(track, turn, -30f, 30f), emptySet()), "$track")

				assertTrue(atRest != before.shapeAt(id, -30f) && atRest != before.shapeAt(id, 30f), "$track rests between its keys")

				for (turnAt in listOf(-30f, 0f, 30f)) {
					assertEquals(atRest, session.model.value.shapeAt(id, turnAt), "$track at $turnAt")
				}
			}
		}
	}

	/** The same for a shape and a value that another parameter keeps keyed, at each of its keys. */
	@Test
	fun cuttingEveryKeyOfOneOfTwoParametersLeavesTheOtherAsAtADefaultThatHasNoKey() {
		with(rig) {
			// Not a sum of what the two parameters do, so an opacity read at the wrong nod shows.
			val opacity = KeyformGrid(listOf(KeyformAxis(turn.id, floatArrayOf(-30f, 30f)), KeyformAxis(nod.id, floatArrayOf(-30f, 30f))), listOf(0f to intArrayOf(0, 0), 0.5f to intArrayOf(1, 0), 0.25f to intArrayOf(0, 1), 1f to intArrayOf(1, 1)).map { (value, at) -> KeyformCell<ChannelValue>(at, ChannelValue.Scalar(value)) })
			val model = rig.model().withTrackKeyRemoved(faceShape, turn, 1)
			val session = session(model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == face) drawable.copy(channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to opacity))) else drawable }))
			val before = session.model.value

			assertEquals(4, session.cutKeys(before.keysAt(faceShape, turn, -30f, 30f) + before.keysAt(faceOpacity, turn, -30f, 30f), emptySet()))

			for (nodAt in listOf(-30f, 10f, 30f)) {
				val atRest = mapOf(turn.id to 0f, nod.id to nodAt)
				val turned = mapOf(turn.id to 30f, nod.id to nodAt)

				assertEquals(before.movesOf(face, atRest), session.model.value.movesOf(face, turned), "the shape, nod at $nodAt")
				assertEquals(before.channelValueAt(faceOpacity.target, atRest), session.model.value.channelValueAt(faceOpacity.target, turned), "the opacity, nod at $nodAt")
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

	// On the operation strip.

	/** Sets the strip's rows, as the rigger does one at a time. */
	private fun EditorSession.setRows(position: KeyPastePosition? = null, merge: KeyPasteMerge? = null) {
		for ((key, choiceKey) in listOf(KeyPasteParameterKeys.POSITION to position?.choiceKey, KeyPasteParameterKeys.MERGE to merge?.choiceKey)) {
			val rows = assertNotNull(adjustableOperation.value).parameters
			val row = rows.single { candidate -> candidate.key == key } as OperatorParameter.ChoiceParameter

			if (choiceKey != null) {
				adjustLastOperation(rows.withParameter(key, row.copy(value = choiceKey)), key)
			}
		}
	}

	/** From any choice to any other, a changed row leaves the document and the selected keys as a first paste would have. */
	@Test
	fun aChangedRowPastesAgainFromWhereTheFirstPasteStarted() {
		val session = session()
		val before = session.model.value
		val copy = session.copyOf(before.keysAt(rig.earShape, turn, -30f, 0f))
		session.turnTo(-10f)
		session.pasteKeys(copy, rig::keyRefOf)
		val steps = session.stepCount()
		val landings = keyLandingsFor(copy, emptySet(), session.parameterSelection.value)
		val choices = KeyPastePosition.entries.flatMap { position -> KeyPasteMerge.entries.map { merge -> position to merge } }

		for ((position, merge) in choices + choices.reversed()) {
			session.setRows(position, merge)

			val expected = before.withKeysPasted(copy, landings, mapOf(turn.id to -10f), position, merge)
			assertEquals(expected.model.keyValuesOf(rig.earShape), keyValues(session, rig.earShape), "$position, $merge")
			val selected = if (expected.model === before) emptySet() else expected.landed.mapTo(HashSet()) { (track, parameter, keyIndex) -> rig.keyRefOf(track, parameter, keyIndex) }
			assertEquals(selected, session.keySelection.value, "$position, $merge")
			assertEquals(steps, session.stepCount(), "still one step")
		}

		session.undo()
		assertSame(before, session.model.value)
		assertEquals(emptySet(), session.keySelection.value)
	}

	@Test
	fun theNextPasteStartsFromTheRowsOfTheLast() {
		val session = session()
		val copy = session.copyOf(session.model.value.keysAt(rig.earShape, turn, -30f, 30f))
		session.turnTo(-10f)
		session.pasteKeys(copy, rig::keyRefOf)
		session.setRows(KeyPastePosition.OriginalValues, KeyPasteMerge.ReplaceRange)
		assertEquals(listOf(-30f, 30f), keyValues(session, rig.earShape))
		session.undo()

		session.pasteKeys(copy, rig::keyRefOf)

		assertEquals(listOf(-30f, 30f), keyValues(session, rig.earShape), "at their own values, without the key between")
		assertEquals(keyPasteParameters(KeyPastePosition.OriginalValues, KeyPasteMerge.ReplaceRange), assertNotNull(session.adjustableOperation.value).parameters)
	}

	/** With every key past the end of the parameter there is nothing to undo, but the row that lands them is one click away. */
	@Test
	fun aPasteThatIsAllOutOfRangeRecordsItsStepOnceARowLandsTheKeys() {
		val session = session()
		val copy = session.copyOf(session.model.value.keysAt(rig.earShape, turn, -30f, 30f))
		session.pasteKeys(copy, rig::keyRefOf)
		session.setRows(KeyPastePosition.OriginalValues)
		session.undo()
		session.setParameterSelection(ParameterSelection(setOf(rig.show.id), rig.show.id))
		val before = session.model.value
		val steps = session.stepCount()
		val adjusted = ArrayList<PastedKeys>()

		val refused = session.pasteKeys(copy, rig::keyRefOf, areaId = "area", adjusted = adjusted::add)

		assertEquals(emptyList(), refused.landed)
		assertSame(before, session.model.value)
		assertEquals(steps, session.stepCount())
		assertEquals("area", session.adjustableOperation.value?.areaId)
		assertEquals(emptyList(), adjusted, "the paste itself is reported by what it returns")

		session.setRows(KeyPastePosition.ScaleToRange)

		assertEquals(steps + 1, session.stepCount())
		assertEquals("change.clipboard.pasteKeys", session.historyView.value.steps.last().labelKey)
		assertEquals(2, session.keySelection.value.size)
		assertEquals(listOf(2), adjusted.map { pasted -> pasted.landed.size })

		session.setRows(KeyPastePosition.AtPlayhead)

		assertEquals(steps + 1, session.stepCount())
		assertEquals(1, session.keySelection.value.size)
		assertEquals(listOf(2, 1), adjusted.map { pasted -> pasted.landed.size })

		session.undo()
		assertSame(before, session.model.value)
	}

	/** No row changes which objects the keys fit, so there is nothing to offer. */
	@Test
	fun aPasteThatFitsNowhereShowsNoRows() {
		val session = session()
		val copy = session.copyOf(session.model.value.keysAt(rig.earShape, turn, 30f))

		val pasted = session.pasteKeys(copy, rig::keyRefOf, clicked = setOf(SelectionTarget.Drawable(rig.collar)))

		assertEquals(listOf(KeyLeftOutReason.OtherShape), pasted.leftOut.map { leftOut -> leftOut.reason })
		assertNull(session.adjustableOperation.value)
	}

	/** The rows paste again onto the objects the first paste went to. */
	@Test
	fun keysOfAnotherDocumentGoToTheSelectedObjectUnderEveryRow() {
		val cheek = SelectionTarget.Drawable(rig.cheek)
		// The same object is selected at the copy, where that would send the keys back to the ear.
		val (source, session) = List(2) { session().also { opened -> opened.setSelection(Selection(setOf(cheek), cheek)) } }
		val copy = source.copyOf(source.model.value.keysAt(rig.earShape, turn, 0f, 30f))
		session.turnTo(-30f)
		val before = session.model.value
		val rest = rig.moved(0f, 0f).positionDeltas.toList()
		val turned = rig.moved(2f, 0f).positionDeltas.toList()

		/** What the cheek does at each of its three keys. */
		fun cheekMoves(): List<List<Float>?> = listOf(-30f, 0f, 30f).map { value -> session.model.value.movesOf(rig.cheek, mapOf(turn.id to value)) }

		val pasted = session.pasteKeys(copy, rig::keyRefOf, fromAnotherDocument = true)
		assertEquals(listOf<KeyformTrackRef>(rig.shapeOf(rig.cheek)), pasted.landed.map { (track, _, _) -> track }.distinct())
		assertEquals(listOf<List<Float>?>(rest, turned, rest), cheekMoves(), "from the playhead on")

		session.setRows(position = KeyPastePosition.OriginalValues)
		assertEquals(listOf<List<Float>?>(rest, rest, turned), cheekMoves())
		assertSame(before.drawables.single { drawable -> drawable.id == rig.ear }, session.model.value.drawables.single { drawable -> drawable.id == rig.ear }, "the object that has the copied one's id is not selected")

		session.undo()
		assertSame(before, session.model.value)
	}

	/** What is held over a channel or a bone goes while a key is pasted right under it, and comes back when the row moves that key away. */
	@Test
	fun aHeldValueComesBackWhenARowMovesTheKeyAwayFromThePlayhead() {
		val session = session()
		session.setParameterSelection(ParameterSelection(setOf(rig.nod.id), rig.nod.id))
		val copy = session.copyOf(session.model.value.keysAt(rig.faceOpacity, turn, 30f))
		val held = mapOf(rig.faceOpacity.target to ChannelValue.Scalar(0.5f))
		session.commitPendingChannelEdit(rig.faceOpacity.target, held.values.single(), KeyformChange.InsertKey(rig.faceOpacity.target.channel))

		session.pasteKeys(copy, rig::keyRefOf)
		assertEquals(emptyMap(), session.pendingChannelEdits.value.toMap())

		session.setRows(KeyPastePosition.OriginalValues)
		assertEquals(held.toMap(), session.pendingChannelEdits.value.toMap(), "the key is at 30 now")

		session.setRows(KeyPastePosition.AtPlayhead)
		assertEquals(emptyMap(), session.pendingChannelEdits.value.toMap())
	}

	@Test
	fun aHeldBonePoseComesBackWhenARowLeavesTheBoneAsItWas() {
		val session = session()
		val copy = session.copyOf(session.model.value.keysAt(rig.leftArmShape, turn, 30f))
		val held = mapOf(rig.leftArm to RotationPivotForm(1f, 1f, 5f, 1f), rig.rightArm to RotationPivotForm(51f, 1f, 5f, 2f))
		session.commitPendingDeformerForms(DeformerChange.PoseBone(held.keys.toList(), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = held))
		assertEquals(held.keys, session.pendingDeformerForms.value.pivots.keys, "probe: both are held")

		session.pasteKeys(copy, rig::keyRefOf)
		assertEquals(setOf(rig.rightArm), session.pendingDeformerForms.value.pivots.keys)

		session.setRows(KeyPastePosition.OriginalValues)
		assertEquals(held.keys, session.pendingDeformerForms.value.pivots.keys, "pasted onto itself, so nothing changed")

		session.setRows(KeyPastePosition.AtPlayhead)
		assertEquals(setOf(rig.rightArm), session.pendingDeformerForms.value.pivots.keys)
	}

	/** Where a track's keys are, or null with none. */
	private fun PuppetModel.keyValuesOf(track: KeyformTrackRef): List<Float>? =
		trackFormsOf(track)
			?.grid
			?.axes
			?.singleOrNull()
			?.keys
			?.toList()

	private fun keyValues(session: EditorSession, track: KeyformTrackRef): List<Float>? = session.model.value.keyValuesOf(track)
}