package org.umamo.edit.clipboard

import org.umamo.edit.ParameterSelection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyClipboardTestRig.keysAt
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Pins which tracks and which parameter pasted keys go to. */
class KeyLandingTest {
	private val rig = KeyClipboardTestRig
	private val model = rig.model()
	private val onTurn = ParameterSelection(setOf(rig.turn.id), rig.turn.id)
	private val faceTarget = SelectionTarget.Drawable(rig.face)
	private val earTarget = SelectionTarget.Drawable(rig.ear)
	private val bodyTarget = SelectionTarget.Part(rig.body)

	/** A copy of [keys] made with [selection] selected. */
	private fun copyOf(vararg keys: List<Triple<KeyformTrackRef, Parameter, Int>>, selection: Set<SelectionTarget> = emptySet()): KeyCopy = assertNotNull(model.keyCopyOf(keys.toList().flatten(), emptyMap(), selection))

	private fun tracksFor(copy: KeyCopy, selection: Set<SelectionTarget>): List<KeyformTrackRef> = keyLandingsFor(copy, selection, onTurn).map { landing -> landing.track }

	private fun parametersFor(copy: KeyCopy, parameters: ParameterSelection): Set<ParameterId> = keyLandingsFor(copy, emptySet(), parameters).mapTo(HashSet()) { landing -> landing.parameterId }

	private val shapeKey = model.keysAt(rig.faceShape, rig.turn, 30f)
	private val opacityKey = model.keysAt(rig.faceOpacity, rig.turn, 30f)

	/** Clicking a key in the sheet does not select its object, so whatever was selected before means nothing. */
	@Test
	fun aSelectionThatWasThereAtTheCopyDoesNotTakeTheKeys() {
		assertEquals(listOf<KeyformTrackRef>(rig.faceShape), tracksFor(copyOf(shapeKey, selection = setOf(earTarget)), setOf(earTarget)))
		assertEquals(listOf<KeyformTrackRef>(rig.faceShape), tracksFor(copyOf(shapeKey, selection = setOf(earTarget)), emptySet()))
	}

	@Test
	fun objectsSelectedAfterTheCopyGetTheSameTrackEach() {
		val copy = copyOf(shapeKey, opacityKey, selection = setOf(faceTarget))

		assertEquals(
			listOf(
				rig.earShape,
				KeyformTrackRef.Geometry(KeyformOwner.Part(rig.body)),
				rig.opacityOf(KeyformOwner.Drawable(rig.ear)),
				rig.opacityOf(KeyformOwner.Part(rig.body)),
			),
			tracksFor(copy, linkedSetOf(earTarget, bodyTarget)),
		)
	}

	@Test
	fun theObjectItselfIsOneOfThemWhenItIsSelectedToo() {
		assertEquals(listOf<KeyformTrackRef>(rig.faceShape, rig.earShape), tracksFor(copyOf(shapeKey, selection = setOf(faceTarget)), linkedSetOf(faceTarget, earTarget)))
	}

	@Test
	fun theObjectsPasteWasPickedOnGetTheKeysWhateverIsSelected() {
		val copy = copyOf(shapeKey, selection = setOf(earTarget))

		for (selection in listOf(emptySet(), setOf(earTarget), setOf(bodyTarget))) {
			assertEquals(listOf<KeyformTrackRef>(rig.earShape), keyLandingsFor(copy, selection, onTurn, clicked = setOf(earTarget)).map { landing -> landing.track }, "with $selection selected")
		}

		assertEquals(listOf<KeyformTrackRef>(rig.faceShape), keyLandingsFor(copy, setOf(bodyTarget), onTurn, clicked = setOf(faceTarget)).map { landing -> landing.track })
		assertEquals(listOf<KeyformTrackRef>(rig.faceShape, rig.earShape), keyLandingsFor(copy, setOf(bodyTarget), onTurn, clicked = linkedSetOf(faceTarget, earTarget)).map { landing -> landing.track })
		val ofGlue = copyOf(model.keysAt(rig.glueIntensity, rig.turn, 30f))
		assertEquals(listOf<KeyformTrackRef>(rig.glueIntensity), keyLandingsFor(ofGlue, emptySet(), onTurn, clicked = setOf(earTarget)).map { landing -> landing.track })
	}

	@Test
	fun keysOfSeveralObjectsGoBackToTheirOwn() {
		val copy = copyOf(shapeKey, model.keysAt(rig.earShape, rig.turn, 30f))

		assertEquals(listOf<KeyformTrackRef>(rig.faceShape, rig.earShape), tracksFor(copy, setOf(SelectionTarget.Drawable(rig.cheek))))
	}

	@Test
	fun keysOfAGlueGoBackToIt() {
		assertEquals(listOf<KeyformTrackRef>(rig.glueIntensity), tracksFor(copyOf(model.keysAt(rig.glueIntensity, rig.turn, 30f)), setOf(earTarget)))
	}

	// Copied in another document.

	private fun landingsElsewhere(copy: KeyCopy, vararg selection: SelectionTarget, clicked: Set<SelectionTarget> = emptySet()): List<KeyLanding> = keyLandingsFor(copy, linkedSetOf(*selection), onTurn, clicked, fromAnotherDocument = true)

	/** The tracks that are to get keys, and the ones whose keys go nowhere because their object is not selected. */
	private fun placesIn(landings: List<KeyLanding>): Pair<List<KeyformTrackRef>, List<KeyformTrackRef>> {
		val (left, meant) = landings.partition { landing -> landing.refusal != null }
		assertTrue(left.all { landing -> landing.refusal == KeyLeftOutReason.NotSelected })

		return meant.map { landing -> landing.track } to left.map { landing -> landing.track }
	}

	/** The selection there was made for the paste, so it counts also when it names the same ids as the one at the copy. */
	@Test
	fun elsewhereKeysOfOneObjectGoToEachSelectedObject() {
		val copy = copyOf(shapeKey, selection = setOf(earTarget))

		assertEquals(listOf<KeyformTrackRef>(rig.earShape) to emptyList(), placesIn(landingsElsewhere(copy, earTarget)))
		assertEquals(listOf<KeyformTrackRef>(rig.faceShape, rig.earShape) to emptyList(), placesIn(landingsElsewhere(copy, faceTarget, earTarget)))
		assertEquals(listOf<KeyformTrackRef>(rig.earShape) to emptyList(), placesIn(landingsElsewhere(copy, bodyTarget, clicked = setOf(earTarget))))
	}

	@Test
	fun elsewhereKeysOfSeveralObjectsGoToTheSelectedOnesOfTheSameIds() {
		val copy = copyOf(shapeKey, opacityKey, model.keysAt(rig.earShape, rig.turn, 30f))
		val cheekTarget = SelectionTarget.Drawable(rig.cheek)

		assertEquals(listOf<KeyformTrackRef>(rig.faceShape, rig.faceOpacity) to listOf<KeyformTrackRef>(rig.earShape), placesIn(landingsElsewhere(copy, faceTarget, cheekTarget)))
		assertEquals(listOf<KeyformTrackRef>(rig.earShape) to listOf<KeyformTrackRef>(rig.faceShape, rig.faceOpacity), placesIn(landingsElsewhere(copy, faceTarget, clicked = setOf(earTarget))))
	}

	@Test
	fun elsewhereKeysOfAGlueOrWithNothingSelectedGoNowhere() {
		val ofGlue = copyOf(model.keysAt(rig.glueIntensity, rig.turn, 30f))

		assertEquals(emptyList<KeyformTrackRef>() to listOf<KeyformTrackRef>(rig.glueIntensity), placesIn(landingsElsewhere(ofGlue, faceTarget, earTarget)))
		assertEquals(emptyList<KeyformTrackRef>() to listOf<KeyformTrackRef>(rig.faceShape), placesIn(landingsElsewhere(copyOf(shapeKey))))
	}

	@Test
	fun onlyInItsOwnDocumentIsATrackTheOneTheKeysCameFrom() {
		val ofOne = copyOf(shapeKey)
		val ofTwo = copyOf(shapeKey, model.keysAt(rig.earShape, rig.turn, 30f))

		assertEquals(listOf(true, false), keyLandingsFor(ofOne, linkedSetOf(faceTarget, earTarget), onTurn).map { landing -> landing.isOwnTrack })
		assertEquals(listOf(true, true), keyLandingsFor(ofTwo, emptySet(), onTurn).map { landing -> landing.isOwnTrack })
		assertEquals(listOf(false, false), landingsElsewhere(ofOne, faceTarget, earTarget).map { landing -> landing.isOwnTrack })
		assertEquals(listOf(false, false), landingsElsewhere(ofTwo, faceTarget, earTarget).map { landing -> landing.isOwnTrack })
	}

	// Which parameter.

	@Test
	fun keysStayOnTheirParameterWhileItIsTargetedOrNoneIs() {
		assertEquals(setOf(rig.turn.id), parametersFor(copyOf(shapeKey), onTurn))
		assertEquals(setOf(rig.turn.id), parametersFor(copyOf(shapeKey), ParameterSelection()))
		assertEquals(setOf(rig.turn.id), parametersFor(copyOf(shapeKey), ParameterSelection(linkedSetOf(rig.turn.id, rig.nod.id), rig.nod.id)))
	}

	@Test
	fun keysOfOneParameterGoToTheActiveOneOfTheOthers() {
		assertEquals(setOf(rig.show.id), parametersFor(copyOf(shapeKey, opacityKey), ParameterSelection(linkedSetOf(rig.show.id, rig.nod.id), rig.show.id)))
	}

	@Test
	fun keysOfTwoParametersStayOnBoth() {
		val copy = copyOf(shapeKey, model.keysAt(rig.faceShape, rig.nod, 30f))

		assertEquals(setOf(rig.turn.id, rig.nod.id), parametersFor(copy, ParameterSelection(setOf(rig.show.id), rig.show.id)))
	}
}