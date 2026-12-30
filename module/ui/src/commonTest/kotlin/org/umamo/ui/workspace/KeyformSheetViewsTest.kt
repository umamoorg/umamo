package org.umamo.ui.workspace

import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetSurface
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Verifies [KeyformSheetViews] dispatch resolution and identity-based unregistration. */
class KeyformSheetViewsTest {
	private fun surface(
		hasSelection: Boolean = false,
		boxSelectArmed: Boolean = false,
		pointerHeld: Boolean = false,
		reveal: (Set<TrackKeyRef>) -> Unit = {},
	): KeyformSheetSurface =
		KeyformSheetSurface(
			selectedTracks = { emptyList() },
			hasSelection = { hasSelection },
			frameAll = {},
			armBoxSelect = {},
			boxSelectArmed = { boxSelectArmed },
			disarmBoxSelect = {},
			nudgeSelection = {},
			pointerHeld = { pointerHeld },
			reveal = reveal,
		)

	/** Arming is per area, so Escape looks up whichever sheet is armed. */
	@Test
	fun theArmedSheetIsFoundWhicheverAreaHoldsIt() {
		val views = KeyformSheetViews()
		views.register("a", surface())
		val armed = surface(boxSelectArmed = true)
		views.register("b", armed)
		assertSame(armed, views.armedBoxSelect())

		val quiet = KeyformSheetViews()
		quiet.register("a", surface())
		assertNull(quiet.armedBoxSelect(), "with nothing armed, Escape falls through to the branches below it")
	}

	/** A pointer held in any sheet counts as held across all sheets, since they share the same tracks. */
	@Test
	fun aPointerHeldOnOneSheetIsHeldForAll() {
		val views = KeyformSheetViews()
		assertFalse(views.pointerHeld(), "no sheet is open")
		views.register("a", surface())
		assertFalse(views.pointerHeld())
		val held = surface(pointerHeld = true)
		views.register("b", held)
		assertTrue(views.pointerHeld())
		views.unregister("b", held)
		assertFalse(views.pointerHeld())
	}

	/** The hovered sheet area takes precedence over all other open sheets. */
	@Test
	fun hoveredAreaWins() {
		val views = KeyformSheetViews()
		val sheetA = surface()
		val sheetB = surface()
		views.register("a", sheetA)
		views.register("b", sheetB)
		assertSame(sheetB, views.resolve("b"))
		assertSame(sheetA, views.resolve("a"))
	}

	/** Revealing keys targets the given area, or every registered sheet when no area is given. */
	@Test
	fun newKeysAreShownInTheSheetTheyWereMadeOverOrElseInEverySheet() {
		val views = KeyformSheetViews()
		val shownIn = ArrayList<String>()
		val keys = setOf(TrackKeyRef(ParameterId("P"), "drawable:a/geometry", 0))

		for (areaId in listOf("a", "b")) {
			views.register(
				areaId,
				surface(
					reveal = { shown ->
						assertEquals(keys, shown)
						shownIn.add(areaId)
					},
				),
			)
		}

		views.reveal("b", keys)
		assertEquals(listOf("b"), shownIn)

		shownIn.clear()
		views.reveal(null, keys)
		assertEquals(listOf("a", "b"), shownIn)
	}

	/** A single open sheet resolves without hover. */
	@Test
	fun aLoneSheetResolvesWithoutHover() {
		val views = KeyformSheetViews()
		val sheet = surface()
		views.register("a", sheet)
		assertSame(sheet, views.resolve(null))
		assertSame(sheet, views.resolveForSelection(null))
	}

	/** Multiple unhovered sheets are ambiguous for view operations and resolve to null. */
	@Test
	fun twoUnhoveredSheetsAreAmbiguousForViewOps() {
		val views = KeyformSheetViews()
		views.register("a", surface())
		views.register("b", surface())
		assertNull(views.resolve(null))
	}

	/** A unique selection disambiguates selection operations when no sheet is hovered. */
	@Test
	fun aUniqueSelectionDisambiguatesSelectionOps() {
		val views = KeyformSheetViews()
		val selected = surface(hasSelection = true)
		views.register("a", surface(hasSelection = false))
		views.register("b", selected)
		assertSame(selected, views.resolveForSelection(null))
	}

	/** Unregistration checks identity so a stale dispose leaves a replacement registered. */
	@Test
	fun unregisterIsByIdentity() {
		val views = KeyformSheetViews()
		val older = surface()
		val newer = surface()
		views.register("a", older)
		views.register("a", newer)
		views.unregister("a", older)
		assertSame(newer, views.resolve("a"), "the stale dispose left the replacement registered")
		views.unregister("a", newer)
		assertNull(views.resolve("a"))
	}
}