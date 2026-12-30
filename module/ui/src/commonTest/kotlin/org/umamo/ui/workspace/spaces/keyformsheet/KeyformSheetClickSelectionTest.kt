package org.umamo.ui.workspace.spaces.keyformsheet

import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.ParameterId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests [selectionAfterAdditiveClick] for Shift+click toggling on the keyform sheet.
 */
class KeyformSheetClickSelectionTest {
	private val angleX = ParameterId("ParamAngleX")

	/** A key on the geometry row at [ordinal]. */
	private fun key(ordinal: Int): TrackKeyRef = TrackKeyRef(angleX, "drawable:d/geometry", ordinal)

	/** Shift+click adds an unselected mark without altering existing selections. */
	@Test
	fun anUnselectedMarkIsAdded() {
		assertEquals(setOf(key(0), key(2)), selectionAfterAdditiveClick(setOf(key(0)), setOf(key(2))))
		assertEquals(setOf(key(1)), selectionAfterAdditiveClick(emptySet(), setOf(key(1))), "from nothing selected")
	}

	/** Shift+click removes an already-selected mark. */
	@Test
	fun anAlreadySelectedMarkIsRemoved() {
		assertEquals(setOf(key(0)), selectionAfterAdditiveClick(setOf(key(0), key(2)), setOf(key(2))))
		assertEquals(emptySet(), selectionAfterAdditiveClick(setOf(key(2)), setOf(key(2))), "down to nothing")
	}

	/** A summary mark toggles as one unit, completing a partial selection before clearing. */
	@Test
	fun aSummaryTogglesAsOneUnit() {
		val members = setOf(key(0), key(1), key(2))
		assertEquals(members, selectionAfterAdditiveClick(emptySet(), members), "none selected -> all")
		assertEquals(members, selectionAfterAdditiveClick(setOf(key(1)), members), "partly selected -> all")
		assertEquals(emptySet(), selectionAfterAdditiveClick(members, members), "all selected -> none")
	}

	/** An empty click leaves the selection unchanged. */
	@Test
	fun anEmptyClickChangesNothing() {
		val selection = setOf(key(0), key(1))
		assertEquals(selection, selectionAfterAdditiveClick(selection, emptySet()))
	}
}