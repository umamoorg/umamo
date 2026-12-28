package org.umamo.edit.clipboard

import org.umamo.edit.ParameterSelection
import org.umamo.edit.Pose
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyClipboardTestRig.depthOf
import org.umamo.edit.clipboard.KeyClipboardTestRig.keysAt
import org.umamo.edit.clipboard.KeyClipboardTestRig.movesOf
import org.umamo.edit.clipboard.KeyClipboardTestRig.pivotOf
import org.umamo.edit.clipboard.KeyClipboardTestRig.pointsOf
import org.umamo.edit.keyform.channelValueAt
import org.umamo.edit.keyform.trackKeyValue
import org.umamo.edit.keyform.withTrackKeyMoved
import org.umamo.edit.keyform.withTrackKeyRemoved
import org.umamo.edit.keyform.withTrackKeysRemoved
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.valuesFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins what pasted keys hold and where they land, by what the evaluator then shows. */
class KeyPasteTest {
	private val rig = KeyClipboardTestRig
	private val model = rig.model()
	private val turn = rig.turn
	private val nod = rig.nod
	private val show = rig.show

	/** Pastes [keys] of [model] into [into] with [selected] selected since the copy and [target] targeted. */
	private fun paste(
		keys: List<Triple<KeyformTrackRef, Parameter, Int>>,
		at: Pose = emptyMap(),
		selected: SelectionTarget? = null,
		target: Parameter = keys.first().second,
		into: PuppetModel = model,
		copyPose: Pose = emptyMap(),
		position: KeyPastePosition = KeyPastePosition.AtPlayhead,
		merge: KeyPasteMerge = KeyPasteMerge.Mix,
	): PastedKeys {
		val copy = assertNotNull(model.keyCopyOf(keys, copyPose, emptySet()))
		val landings = keyLandingsFor(copy, setOfNotNull(selected), ParameterSelection(setOf(target.id), target.id))

		return into.withKeysPasted(copy, landings, at, position, merge)
	}

	private fun PuppetModel.keyValuesOf(track: KeyformTrackRef, parameter: Parameter): List<Float> = generateSequence(0) { index -> index + 1 }.map { index -> trackKeyValue(track, parameter, index) }.takeWhile { value -> value != null }.toList().filterNotNull()

	private fun PuppetModel.opacityAt(track: KeyformTrackRef.Channel, pose: Pose): Float = (channelValueAt(track.target, pose) as ChannelValue.Scalar).value

	private fun PastedKeys.reasons(): List<Pair<KeyLeftOutReason, Int>> = leftOut.map { left -> left.reason to left.count }

	private fun assertNear(expected: List<Float>, actual: List<Float>?, message: String = "") {
		assertEquals(expected.size, assertNotNull(actual, message).size, message)
		expected.zip(actual).forEach { (wanted, got) -> assertEquals(wanted, got, 0.001f, "$message: $expected and $actual") }
	}

	// On its own track and parameter.

	@Test
	fun aKeyPastedWhereItWasChangesNothing() {
		for ((track, value) in listOf(rig.faceShape to 30f, rig.faceOpacity to -30f, rig.fringeShape to 30f, rig.leftArmShape to 0f, rig.glueIntensity to 30f)) {
			val pasted = paste(model.keysAt(track, turn, value), at = mapOf(turn.id to value))

			assertSame(model, pasted.model, "$track at $value")
			assertEquals(1, pasted.landed.size)
		}
	}

	@Test
	fun allKeysPastedAtTheirOriginalValuesChangeNothingWhereverThePlayheadIs() {
		val keys = model.keysAt(rig.faceShape, turn, -30f, 0f, 30f) + model.keysAt(rig.faceShape, nod, -30f, 30f)

		assertSame(model, paste(keys, at = mapOf(turn.id to 12f, nod.id to -7f), position = KeyPastePosition.OriginalValues).model)
	}

	@Test
	fun aPastedKeyIsTheOriginalAtEveryKeyOfTheOtherParameter() {
		val pasted = paste(model.keysAt(rig.faceShape, turn, 30f), at = mapOf(turn.id to 12f))

		assertEquals(listOf(-30f, 0f, 12f, 30f), pasted.model.keyValuesOf(rig.faceShape, turn))
		assertEquals(listOf(Triple(rig.faceShape, turn, 2)), pasted.landed)

		for (nodAt in listOf(-30f, 0f, 30f)) {
			assertEquals(model.movesOf(rig.face, mapOf(turn.id to 30f, nod.id to nodAt)), pasted.model.movesOf(rig.face, mapOf(turn.id to 12f, nod.id to nodAt)))
		}
	}

	/** The key was not there when the copy was made, so its form is what the copied key blends to there. */
	@Test
	fun aKeyTheOtherParameterGotSinceIsFilledIn() {
		val since = model.withTrackKeyMoved(rig.faceShape, nod, 1, 15f)
		val pasted = paste(model.keysAt(rig.faceShape, turn, 30f), at = mapOf(turn.id to 12f), into = since)

		assertNear(assertNotNull(model.movesOf(rig.face, mapOf(turn.id to 30f, nod.id to 15f))), pasted.model.movesOf(rig.face, mapOf(turn.id to 12f, nod.id to 15f)))
	}

	@Test
	fun theFirstKeyLandsAtThePlayheadAndTheRestKeepTheirDistances() {
		val pasted = paste(model.keysAt(rig.earShape, turn, -30f, 0f), at = mapOf(turn.id to -10f))

		assertEquals(listOf(-30f, -10f, 0f, 20f, 30f), pasted.model.keyValuesOf(rig.earShape, turn))
		assertEquals(listOf(1, 3), pasted.landed.map { (_, _, keyIndex) -> keyIndex })
		assertEquals(rig.moved(-2f, 0f).positionDeltas.toList(), pasted.model.movesOf(rig.ear, mapOf(turn.id to -10f)))
		assertEquals(rig.moved(0f, 0f).positionDeltas.toList(), pasted.model.movesOf(rig.ear, mapOf(turn.id to 20f)))
	}

	@Test
	fun theFirstKeyIsTheLowestOfAllTracksOnTheParameter() {
		val pasted = paste(model.keysAt(rig.earShape, turn, 0f) + model.keysAt(rig.faceOpacity, turn, -30f), at = mapOf(turn.id to -20f))

		assertEquals(listOf(-20f, 10f), pasted.landed.map { (track, parameter, keyIndex) -> assertNotNull(pasted.model.trackKeyValue(track, parameter, keyIndex)) }.sorted())
	}

	@Test
	fun eachParameterHasItsOwnPlayhead() {
		val pasted = paste(model.keysAt(rig.faceShape, turn, 30f) + model.keysAt(rig.faceShape, nod, -30f), at = mapOf(turn.id to 5f, nod.id to 9f))

		assertEquals(listOf(-30f, 0f, 5f, 30f), pasted.model.keyValuesOf(rig.faceShape, turn))
		assertEquals(listOf(-30f, 0f, 9f, 30f), pasted.model.keyValuesOf(rig.faceShape, nod))
	}

	@Test
	fun aKeyPastTheRangeIsLeftOutAndCounted() {
		val pasted = paste(model.keysAt(rig.earShape, turn, -30f, 0f, 30f), at = mapOf(turn.id to 0f))

		assertEquals(listOf(-30f, 0f, 30f), pasted.model.keyValuesOf(rig.earShape, turn))
		assertEquals(2, pasted.landed.size)
		assertEquals(listOf(KeyLeftOutReason.OutOfRange to 1), pasted.reasons())
	}

	@Test
	fun nothingIsBoundWhenEveryKeyIsPastTheRange() {
		val pasted = paste(model.keysAt(rig.earShape, turn, 0f, 30f).drop(1) + model.keysAt(rig.faceOpacity, turn, -30f), at = mapOf(turn.id to 20f), selected = null)

		assertEquals(listOf(rig.faceOpacity as KeyformTrackRef), pasted.landed.map { (track, _, _) -> track })
		assertSame(model.drawables.single { drawable -> drawable.id == rig.ear }.geometryGrid, pasted.model.drawables.single { drawable -> drawable.id == rig.ear }.geometryGrid)
	}

	/** Two keys closer than a pose can tell apart cannot both exist, so the one already there takes the form. */
	@Test
	fun aKeyThatLandsRightBesideAnotherOverwritesIt() {
		val pasted = paste(model.keysAt(rig.earShape, turn, 30f), at = mapOf(turn.id to 0.0012f))

		assertEquals(listOf(-30f, 0f, 30f), pasted.model.keyValuesOf(rig.earShape, turn))
		assertEquals(listOf(1), pasted.landed.map { (_, _, keyIndex) -> keyIndex })
		assertEquals(rig.moved(2f, 0f).positionDeltas.toList(), pasted.model.movesOf(rig.ear))
	}

	// What becomes of the keys already there.

	@Test
	fun mixKeepsTheKeysBetweenAndReplaceRangeRemovesThem() {
		val crowded = paste(model.keysAt(rig.earShape, turn, 30f), at = mapOf(turn.id to -14f)).model
		val keys = model.keysAt(rig.earShape, turn, -30f, 0f)

		val mixed = paste(keys, at = mapOf(turn.id to -20f), into = crowded)
		val replaced = paste(keys, at = mapOf(turn.id to -20f), into = crowded, merge = KeyPasteMerge.ReplaceRange)

		assertEquals(listOf(-30f, -20f, -14f, 0f, 10f, 30f), mixed.model.keyValuesOf(rig.earShape, turn))
		assertEquals(listOf(-30f, -20f, 10f, 30f), replaced.model.keyValuesOf(rig.earShape, turn))
		assertEquals(listOf(1, 4), mixed.landed.map { (_, _, keyIndex) -> keyIndex })
		assertEquals(listOf(1, 2), replaced.landed.map { (_, _, keyIndex) -> keyIndex })
	}

	@Test
	fun replaceRangeWithOneKeyRemovesNothing() {
		assertEquals(listOf(-30f, 0f, 7f, 30f), paste(model.keysAt(rig.earShape, turn, 30f), at = mapOf(turn.id to 7f), merge = KeyPasteMerge.ReplaceRange).model.keyValuesOf(rig.earShape, turn))
	}

	// On another parameter of the same track.

	/** The first parameter would stop moving the object wherever the second is on a pasted key, its default included. */
	@Test
	fun onAnotherParameterTheKeysAddWhatTheyChange() {
		val pasted = paste(model.keysAt(rig.earShape, turn, -30f, 0f, 30f), at = mapOf(show.id to 0f), target = show, position = KeyPastePosition.OriginalValues)

		assertEquals(listOf(KeyLeftOutReason.OutOfRange to 2), pasted.reasons(), "show goes from 0 to 1")

		val onNod = paste(model.keysAt(rig.earShape, turn, -30f, 0f, 30f), at = mapOf(nod.id to -30f), target = nod).model

		for (turnAt in listOf(-30f, -10f, 0f, 30f)) {
			assertEquals(model.movesOf(rig.ear, mapOf(turn.id to turnAt)), onNod.movesOf(rig.ear, mapOf(turn.id to turnAt)), "turn alone still moves it")
			assertEquals(model.movesOf(rig.ear, mapOf(turn.id to turnAt)), onNod.movesOf(rig.ear, mapOf(nod.id to turnAt)), "nod alone moves it as turn did")
		}

		assertNear(rig.moved(4f, 0f).positionDeltas.toList(), onNod.movesOf(rig.ear, mapOf(turn.id to 30f, nod.id to 30f)), "and the two add up")
	}

	@Test
	fun onAnotherParameterTheTrackHasAlreadyItsOwnMotionStays() {
		val onNod = paste(model.keysAt(rig.faceShape, turn, 30f), at = mapOf(nod.id to 12f), target = nod).model

		assertEquals(rig.faceMove(30f, 0f).positionDeltas.toList(), onNod.movesOf(rig.face, mapOf(nod.id to 12f)))
		assertNear(rig.moved(0f, 0f).positionDeltas.toList(), onNod.movesOf(rig.face, mapOf(turn.id to -30f, nod.id to 12f)), "turned back as far as the key turned it")
		assertEquals(model.movesOf(rig.face, mapOf(turn.id to 30f, nod.id to 30f)), onNod.movesOf(rig.face, mapOf(turn.id to 30f, nod.id to 30f)), "the other keys are as they were")
	}

	@Test
	fun onAnotherParameterAnObjectIsShownWhereverItWasShownBefore() {
		val toggle = KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Drawable(rig.cheek), FormChannel.OPACITY))
		val hiddenAtRest =
			model.copy(
				drawables =
					model.drawables.map { drawable ->
						if (drawable.id == rig.cheek) drawable.copy(channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to rig.keyed<ChannelValue>(show, 0f to ChannelValue.Scalar(0f), 1f to ChannelValue.Scalar(1f))))) else drawable
					},
			)
		val copy = assertNotNull(hiddenAtRest.keyCopyOf(hiddenAtRest.keysAt(toggle, show, 0f, 1f), emptyMap(), emptySet()))
		val both = hiddenAtRest.withKeysPasted(copy, keyLandingsFor(copy, emptySet(), ParameterSelection(setOf(turn.id), turn.id)), emptyMap()).model

		assertEquals(0f, both.opacityAt(toggle, emptyMap()))
		assertEquals(1f, both.opacityAt(toggle, mapOf(show.id to 1f)), "shown by the first")
		assertEquals(1f, both.opacityAt(toggle, mapOf(turn.id to 1f)), "shown by the second")
		assertEquals(1f, both.opacityAt(toggle, mapOf(show.id to 1f, turn.id to 1f)), "no more than fully shown by both")
	}

	// On another object.

	@Test
	fun aShapeOnAnotherDrawableAddsWhatItChanges() {
		val offset = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.ear) drawable.copy(geometryGrid = rig.keyed(turn, -30f to rig.moved(7f, 0f), 0f to rig.moved(5f, 5f), 30f to rig.moved(3f, 0f))) else drawable })
		val pasted = paste(model.keysAt(rig.faceShape, turn, 30f), at = mapOf(turn.id to 30f), selected = SelectionTarget.Drawable(rig.ear), into = offset)

		assertEquals(offset.movesOf(rig.ear), pasted.model.movesOf(rig.ear), "at the default it is where it was")
		assertNear(rig.moved(35f, 5f).positionDeltas.toList(), pasted.model.movesOf(rig.ear, mapOf(turn.id to 30f)))
	}

	@Test
	fun aDrawableWithNoShapeKeysGetsItsFirst() {
		val pasted = paste(model.keysAt(rig.earShape, turn, -30f, 0f, 30f), at = mapOf(turn.id to -30f), selected = SelectionTarget.Drawable(rig.cheek))

		assertNull(model.movesOf(rig.cheek))
		assertEquals(listOf(-30f, 0f, 30f), pasted.model.keyValuesOf(rig.shapeOf(rig.cheek), turn))
		assertEquals(rig.moved(2f, 0f).positionDeltas.toList(), pasted.model.movesOf(rig.cheek, mapOf(turn.id to 30f)))
		assertEquals(rig.moved(0f, 0f).positionDeltas.toList(), pasted.model.movesOf(rig.cheek))
	}

	/** A warp's points are stored as positions, so written as they are they would move it onto the one they were copied from. */
	@Test
	fun aShapeOnAnotherWarpLeavesItInItsPlace() {
		val pasted = paste(model.keysAt(rig.fringeShape, turn, 30f), at = mapOf(turn.id to 30f), selected = SelectionTarget.Deformer(rig.tuft)).model

		assertEquals(model.pointsOf(rig.tuft), pasted.pointsOf(rig.tuft))
		assertNear(rig.lattice(104f, 102f, pull = 3f).controlPoints.toList(), pasted.pointsOf(rig.tuft, mapOf(turn.id to 30f)))
		assertNear(rig.lattice(104f, 112f, pull = 3f).controlPoints.toList(), pasted.pointsOf(rig.tuft, mapOf(turn.id to 30f, nod.id to 30f)), "nod still moves it")
		assertEquals(listOf(0f, 1f, 2f, 3f), assertNotNull(pasted.depthOf(rig.tuft, mapOf(turn.id to 30f))).valuesFor(4).toList())
	}

	@Test
	fun aPoseOnAnotherBoneAddsItsTurnAndMultipliesItsSize() {
		val pasted = paste(model.keysAt(rig.leftArmShape, turn, 30f), at = mapOf(turn.id to 30f), selected = SelectionTarget.Deformer(rig.rightArm)).model

		assertEquals(model.pivotOf(rig.rightArm), pasted.pivotOf(rig.rightArm))
		assertNear(listOf(53f, 1f, 55f, 3f), pasted.pivotOf(rig.rightArm, mapOf(turn.id to 30f)))
		assertNear(listOf(53f, 7f, 55f, 3f), pasted.pivotOf(rig.rightArm, mapOf(turn.id to 30f, nod.id to 30f)), "nod still moves it")
	}

	/** A copied show or hide has to do the same to art that was shown before. */
	@Test
	fun aValueOnAnotherObjectIsTheCopiedOne() {
		val pasted = paste(model.keysAt(rig.faceOpacity, turn, 0f, 30f), at = mapOf(turn.id to 0f), selected = SelectionTarget.Part(rig.body)).model
		val bodyOpacity = rig.opacityOf(KeyformOwner.Part(rig.body))

		assertEquals(1f, model.opacityAt(bodyOpacity, emptyMap()))
		assertEquals(0.8f, pasted.opacityAt(bodyOpacity, emptyMap()))
		assertEquals(0.2f, pasted.opacityAt(bodyOpacity, mapOf(turn.id to 30f)))
		assertEquals(1f, pasted.opacityAt(bodyOpacity, mapOf(turn.id to -30f)), "where nothing was pasted it is as it was")
	}

	@Test
	fun aParameterOnlyTheCopiedTrackHadIsReadWhereItWas() {
		val pasted = paste(model.keysAt(rig.faceShape, turn, 30f), at = mapOf(turn.id to 30f), selected = SelectionTarget.Drawable(rig.cheek), copyPose = mapOf(nod.id to 30f))

		// The change turn makes while nod is at 30, and none of what nod itself does.
		assertNear(rig.moved(30f, 9f).positionDeltas.toList(), pasted.model.movesOf(rig.cheek, mapOf(turn.id to 30f)))
		assertEquals(listOf(nod.id to 30f), pasted.readAtValue.map { read -> read.parameterId to read.value })
		assertTrue(paste(model.keysAt(rig.earShape, turn, 30f), selected = SelectionTarget.Drawable(rig.cheek)).readAtValue.isEmpty())
	}

	// What is left out.

	@Test
	fun aShapeThatDoesNotFitIsLeftOut() {
		val shape = model.keysAt(rig.earShape, turn, 0f, 30f)
		val warp = model.keysAt(rig.fringeShape, turn, 30f)

		for ((keys, selected, reason) in listOf(
			Triple(shape, SelectionTarget.Drawable(rig.collar), KeyLeftOutReason.OtherShape),
			Triple(shape, SelectionTarget.Drawable(rig.strand), KeyLeftOutReason.OtherParent),
			Triple(shape, SelectionTarget.Part(rig.body), KeyLeftOutReason.NoSuchTrack),
			Triple(warp, SelectionTarget.Deformer(rig.cape), KeyLeftOutReason.OtherShape),
			Triple(warp, SelectionTarget.Deformer(rig.leftArm), KeyLeftOutReason.OtherShape),
			Triple(model.keysAt(rig.leftArmShape, turn, 30f), SelectionTarget.Deformer(rig.hollow), KeyLeftOutReason.NoSuchTrack),
		)) {
			val pasted = paste(keys, selected = selected)

			assertSame(model, pasted.model, "$selected")
			assertEquals(listOf(reason to keys.size), pasted.reasons(), "$selected")
		}
	}

	/** The stored positions are measured from the parent, so they mean another place once it is another one. */
	@Test
	fun aShapeOfAnObjectMovedUnderAnotherParentSinceIsLeftOut() {
		val moved = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.ear) drawable.copy(parentDeformerId = rig.tuft) else drawable })

		assertEquals(listOf(KeyLeftOutReason.OtherParent to 1), paste(model.keysAt(rig.earShape, turn, 30f), into = moved).reasons())
	}

	@Test
	fun keysOfAnObjectOrAParameterThatIsGoneAreLeftOut() {
		assertEquals(listOf(KeyLeftOutReason.ObjectGone to 1), paste(model.keysAt(rig.earShape, turn, 30f), into = model.withDrawableDeleted(rig.ear)).reasons())
		assertEquals(listOf(KeyLeftOutReason.ParameterGone to 1), paste(model.keysAt(rig.earShape, turn, 30f), into = model.copy(parameters = listOf(nod))).reasons())
	}

	@Test
	fun aParameterWithNoRangeAndATrackWithHolesTakeNoKeys() {
		assertEquals(listOf(KeyLeftOutReason.NotKeyable to 1), paste(model.keysAt(rig.earShape, turn, 30f), target = rig.flat).reasons())

		val holed = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.ear) drawable.copy(geometryGrid = drawable.geometryGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.drop(1)) }) else drawable })

		assertEquals(listOf(KeyLeftOutReason.NotKeyable to 1), paste(model.keysAt(rig.earShape, turn, 30f), into = holed).reasons())
	}

	@Test
	fun whatFitsIsPastedAndTheRestIsLeftOut() {
		val pasted = paste(model.keysAt(rig.faceShape, turn, 30f) + model.keysAt(rig.faceOpacity, turn, 30f), at = mapOf(turn.id to 30f), selected = SelectionTarget.Drawable(rig.collar))

		assertEquals(listOf(rig.opacityOf(KeyformOwner.Drawable(rig.collar)) as KeyformTrackRef), pasted.landed.map { (track, _, _) -> track })
		assertEquals(listOf(KeyLeftOutReason.OtherShape to 1), pasted.reasons())
	}

	// In another document.

	/** Pastes [keys] of [from] into another document, onto [selected] there. */
	private fun pasteElsewhere(
		keys: List<Triple<KeyformTrackRef, Parameter, Int>>,
		into: PuppetModel,
		vararg selected: SelectionTarget,
		from: PuppetModel = model,
		position: KeyPastePosition = KeyPastePosition.OriginalValues,
	): PastedKeys {
		val copy = assertNotNull(from.keyCopyOf(keys, emptyMap(), emptySet()))

		return into.withKeysPasted(copy, keyLandingsFor(copy, selected.toSet(), ParameterSelection(), fromAnotherDocument = true), emptyMap(), position)
	}

	private val faceTarget = SelectionTarget.Drawable(rig.face)

	/** Its shape is where that document has it, which is not where the copied one was. */
	@Test
	fun anObjectOfTheSameIdElsewhereIsAnotherObject() {
		val there = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.face) drawable.copy(geometryGrid = rig.keyed(turn, -30f to rig.moved(0f, 0f), 0f to rig.moved(5f, 5f), 30f to rig.moved(9f, 9f))) else drawable })
		val pasted = pasteElsewhere(model.keysAt(rig.faceShape, turn, 30f) + model.keysAt(rig.faceOpacity, turn, 30f), there, faceTarget)

		assertEquals(rig.moved(5f, 5f).positionDeltas.toList(), pasted.model.movesOf(rig.face))
		assertNear(rig.moved(35f, 5f).positionDeltas.toList(), pasted.model.movesOf(rig.face, mapOf(turn.id to 30f)))
		assertEquals(0.2f, pasted.model.opacityAt(rig.faceOpacity, mapOf(turn.id to 30f)))
	}

	/** Two versions of one puppet, where the newer one lacks what the older one does on turn. */
	@Test
	fun theKeysOfSeveralObjectsAreCarriedToAnotherVersionOfTheirPuppet() {
		val tracks = listOf(rig.faceShape, rig.faceOpacity, rig.earShape, rig.fringeShape, rig.leftArmShape)
		val keys = tracks.flatMap { track -> model.keysAt(track, turn, -30f, 0f, 30f) }
		val newer = tracks.fold(model) { working, track -> working.withTrackKeysRemoved(track, turn, listOf(0, 1, 2)) }
		assertTrue(tracks.all { track -> newer.keyValuesOf(track, turn).isEmpty() }, "probe: nothing there is keyed on turn")
		val pasted = pasteElsewhere(keys, newer, faceTarget, SelectionTarget.Drawable(rig.ear), SelectionTarget.Deformer(rig.fringe), SelectionTarget.Deformer(rig.leftArm))

		assertEquals(emptyList(), pasted.reasons())

		for (turnAt in listOf(-30f, -10f, 0f, 30f)) {
			for (nodAt in listOf(-30f, 0f, 30f)) {
				val pose = mapOf(turn.id to turnAt, nod.id to nodAt)
				assertNear(assertNotNull(model.movesOf(rig.face, pose)), pasted.model.movesOf(rig.face, pose), "the face at $pose")
				assertNear(assertNotNull(model.movesOf(rig.ear, pose)), pasted.model.movesOf(rig.ear, pose), "the ear at $pose")
				assertNear(assertNotNull(model.pointsOf(rig.fringe, pose)), pasted.model.pointsOf(rig.fringe, pose), "the fringe at $pose")
				assertNear(assertNotNull(model.pivotOf(rig.leftArm, pose)), pasted.model.pivotOf(rig.leftArm, pose), "the left arm at $pose")
				assertEquals(model.opacityAt(rig.faceOpacity, pose), pasted.model.opacityAt(rig.faceOpacity, pose), 0.001f, "the opacity at $pose")
			}
		}
	}

	/** A warp's children are measured in 0 to 1 and a bone's in pixels, and there the same id can be either. */
	@Test
	fun aParentOfTheSameIdElsewhereHasToBeOfTheSameKind() {
		val strand = SelectionTarget.Drawable(rig.strand)
		val keyed = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.strand) drawable.copy(geometryGrid = rig.keyed(turn, 0f to rig.moved(0f, 0f), 30f to rig.moved(0.5f, 0f))) else drawable })
		val keys = keyed.keysAt(rig.shapeOf(rig.strand), turn, 30f)
		val underABone = model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == rig.fringe) (model.deformerById.getValue(rig.leftArm) as Deformer.Rotation).copy(id = rig.fringe) else deformer })

		assertEquals(emptyList(), pasteElsewhere(keys, model, strand, from = keyed).reasons())
		assertEquals(listOf(KeyLeftOutReason.OtherParent to 1), pasteElsewhere(keys, underABone, strand, from = keyed).reasons())
	}

	@Test
	fun aParameterElsewhereHasToBeThereAndOfTheSameKind() {
		val keys = model.keysAt(rig.earShape, turn, 30f)
		val ear = SelectionTarget.Drawable(rig.ear)
		val forBlendShapes = model.copy(parameters = model.parameters.map { parameter -> if (parameter.id == turn.id) parameter.copy(kind = ParameterKind.BLEND_SHAPE) else parameter })

		assertEquals(listOf(KeyLeftOutReason.ParameterGone to 1), pasteElsewhere(keys, model.copy(parameters = listOf(nod)), ear).reasons())
		assertEquals(listOf(KeyLeftOutReason.OtherParameterKind to 1), pasteElsewhere(keys, forBlendShapes, ear).reasons())
	}

	@Test
	fun keysOfObjectsThatAreNotSelectedElsewhereAreLeftOut() {
		val keys = model.keysAt(rig.faceShape, turn, -30f, 30f) + model.keysAt(rig.earShape, turn, 30f)
		val pasted = pasteElsewhere(keys, model, SelectionTarget.Drawable(rig.ear))

		assertEquals(listOf<KeyformTrackRef>(rig.earShape), pasted.landed.map { (track, _, _) -> track })
		assertEquals(listOf(KeyLeftOutReason.NotSelected to 2), pasted.reasons())
	}

	// Scaled to the range.

	@Test
	fun scaledKeysGoFromEndToEndOfTheOtherParameter() {
		val pasted = paste(model.keysAt(rig.earShape, turn, -30f, 0f, 30f), at = mapOf(show.id to 0.25f), target = show, position = KeyPastePosition.ScaleToRange)

		assertEquals(emptyList(), pasted.reasons())
		assertEquals(listOf(0f, 0.5f, 1f), pasted.model.keyValuesOf(rig.earShape, show))
		assertEquals(listOf(-30f, 0f, 30f), pasted.model.keyValuesOf(rig.earShape, turn), "the copied ones stay")

		// Turn is at rest in the middle of its range and show at the start of its own, so the art is turned at rest now.
		for ((showAt, turnAt) in listOf(0f to -30f, 0.5f to 0f, 1f to 30f)) {
			assertNear(assertNotNull(model.movesOf(rig.ear, mapOf(turn.id to turnAt))), pasted.model.movesOf(rig.ear, mapOf(show.id to showAt)), "show at $showAt")
		}
	}

	/** Copied at its distances, the same key would be 30 past the end of the other parameter. */
	@Test
	fun aScaledKeyKeepsItsPlaceInTheRangeAndNotItsDistance() {
		val keys = model.keysAt(rig.earShape, turn, 0f, 30f)

		assertEquals(listOf(KeyLeftOutReason.OutOfRange to 1), paste(keys, target = show).reasons())
		assertEquals(listOf(0.5f, 1f), paste(keys, target = show, position = KeyPastePosition.ScaleToRange).run { landed.map { (track, parameter, keyIndex) -> model.trackKeyValue(track, parameter, keyIndex) } })
	}

	/** Equal ranges leave nothing to scale, so both choices land every key on the very same value. */
	@Test
	fun scalingToAnEqualRangeIsPastingAtTheOriginalValues() {
		val since = model.withTrackKeyMoved(rig.earShape, turn, 1, 7.3f)
		val copy = assertNotNull(since.keyCopyOf(since.keysAt(rig.earShape, turn, -30f, 7.3f, 30f), emptyMap(), emptySet()))

		// The ear is not keyed on nod yet, so there it also gets a key at the default that holds what it shows.
		for ((target, values) in listOf(turn to listOf(-30f, 7.3f, 30f), nod to listOf(-30f, 0f, 7.3f, 30f))) {
			val landings = keyLandingsFor(copy, emptySet(), ParameterSelection(setOf(target.id), target.id))
			val scaled = since.withKeysPasted(copy, landings, mapOf(target.id to 12f), KeyPastePosition.ScaleToRange)

			assertEquals(values, scaled.model.keyValuesOf(rig.earShape, target), target.name)
			assertEquals(since.withKeysPasted(copy, landings, mapOf(target.id to 12f), KeyPastePosition.OriginalValues).landed, scaled.landed)
		}

		assertSame(since, since.withKeysPasted(copy, keyLandingsFor(copy, emptySet(), ParameterSelection(setOf(turn.id), turn.id)), emptyMap(), KeyPastePosition.ScaleToRange).model)
	}

	/** The key at the default is not one of the copied ones: Mix keeps it, so the rest pose stays, and Replace Range takes it out. */
	@Test
	fun scaledKeysReachTheEndsOfALargerRangeAroundTheRestPose() {
		val small = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.cheek) drawable.copy(geometryGrid = rig.keyed(show, 0f to rig.moved(0f, 0f), 1f to rig.moved(4f, 0f))) else drawable })
		val cheekShape = rig.shapeOf(rig.cheek)
		val copy = assertNotNull(small.keyCopyOf(small.keysAt(cheekShape, show, 0f, 1f), emptyMap(), emptySet()))
		val landings = keyLandingsFor(copy, emptySet(), ParameterSelection(setOf(turn.id), turn.id))

		val mixed = small.withKeysPasted(copy, landings, emptyMap(), KeyPastePosition.ScaleToRange).model
		val replaced = small.withKeysPasted(copy, landings, emptyMap(), KeyPastePosition.ScaleToRange, KeyPasteMerge.ReplaceRange).model

		assertEquals(listOf(-30f, 0f, 30f), mixed.keyValuesOf(cheekShape, turn))
		assertEquals(listOf(-30f, 30f), replaced.keyValuesOf(cheekShape, turn))
		assertNear(rig.moved(0f, 0f).positionDeltas.toList(), mixed.movesOf(rig.cheek))
		assertNear(rig.moved(2f, 0f).positionDeltas.toList(), replaced.movesOf(rig.cheek), "halfway, as on the copied parameter")

		for (scaled in listOf(mixed, replaced)) {
			assertNear(rig.moved(4f, 0f).positionDeltas.toList(), scaled.movesOf(rig.cheek, mapOf(turn.id to 30f)))
		}
	}

	/** Nothing goes missing without being counted: two keys that a small range squeezes into one are one pasted, one left out. */
	@Test
	fun keysThatAScaleSqueezesTogetherAreCounted() {
		val close = model.withTrackKeyMoved(rig.earShape, turn, 1, 29.99f)
		val copy = assertNotNull(close.keyCopyOf(close.keysAt(rig.earShape, turn, -30f, 29.99f, 30f), emptyMap(), emptySet()))
		val pasted = close.withKeysPasted(copy, keyLandingsFor(copy, emptySet(), ParameterSelection(setOf(show.id), show.id)), emptyMap(), KeyPastePosition.ScaleToRange)

		assertEquals(listOf(KeyLeftOutReason.TooClose to 1), pasted.reasons())
		assertEquals(2, pasted.landed.size)
		assertEquals(2, pasted.model.keyValuesOf(rig.earShape, show).size)
	}
}