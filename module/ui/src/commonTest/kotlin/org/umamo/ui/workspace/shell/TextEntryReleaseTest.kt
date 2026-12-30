package org.umamo.ui.workspace.shell

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests when a finished press ends text entry and returns focus to the shell root.
 */
class TextEntryReleaseTest {
	/** With no editor live there is nothing to release, wherever the press landed. */
	@Test
	fun noEditorLiveReleasesNothing() {
		listOf(true, false).forEach { onEditor ->
			assertFalse(
				shouldReleaseTextEntry(
					textEntryActive = false,
					pressLandedOnTextEditor = onEditor,
					selfFocusedOverlayOpen = false,
				),
				"no text entry is live, so a press (onEditor=$onEditor) has nothing to end",
			)
		}
	}

	/** A press on the field itself is a caret move, not a way out of it. */
	@Test
	fun aPressOnTheEditorItselfKeepsTextEntry() {
		assertFalse(
			shouldReleaseTextEntry(
				textEntryActive = true,
				pressLandedOnTextEditor = true,
				selfFocusedOverlayOpen = false,
			),
		)
	}

	/** A press outside the editor ends text entry. */
	@Test
	fun aPressElsewhereReleases() {
		assertTrue(
			shouldReleaseTextEntry(
				textEntryActive = true,
				pressLandedOnTextEditor = false,
				selfFocusedOverlayOpen = false,
			),
		)
	}

	/** A self-focused overlay keeps focus while open. */
	@Test
	fun aSelfFocusedOverlayNeverReleases() {
		assertFalse(
			shouldReleaseTextEntry(
				textEntryActive = true,
				pressLandedOnTextEditor = false,
				selfFocusedOverlayOpen = true,
			),
		)
	}
}