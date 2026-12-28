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