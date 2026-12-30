package org.umamo.ui.workspace.shell

import androidx.compose.ui.input.pointer.PointerIcon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests the shell root's window-wide cursor claim priority and descendant override rules.
 */
class ShellCursorClaimTest {
	/** With nothing running the shell claims nothing, so every panel, splitter, and gizmo still decides. */
	@Test
	fun withNoModeRunningTheShellClaimsNothing() {
		val claim = shellCursorClaim(relationPickArmed = false, textEntryActive = false, pointerOnEditorControl = false, busy = false)
		assertEquals(ShellCursorClaim.None, claim)
		assertFalse(claim.overridesDescendants, "an empty claim must leave the descendants' cursors alone")
	}

	/** An armed relation pick hides the OS pointer, because the shell draws the eyedropper itself. */
	@Test
	fun anArmedRelationPickHidesThePointer() {
		assertEquals(ShellCursorClaim.Hidden, shellCursorClaim(relationPickArmed = true, textEntryActive = false, pointerOnEditorControl = false, busy = false))
	}

	/** Live text entry shows the editor's I-beam, which is what makes the mode visible window-wide. */
	@Test
	fun liveTextEntryShowsTheTextCursor() {
		assertEquals(ShellCursorClaim.TextEdit, shellCursorClaim(relationPickArmed = false, textEntryActive = true, pointerOnEditorControl = false, busy = false))
	}

	/** Text entry yields over an editor's own control so the control's pointer or the busy wait pointer shows. */
	@Test
	fun textEntryGivesWayOverAnEditorsControl() {
		assertEquals(ShellCursorClaim.None, shellCursorClaim(relationPickArmed = false, textEntryActive = true, pointerOnEditorControl = true, busy = false))
		assertEquals(ShellCursorClaim.Busy, shellCursorClaim(relationPickArmed = false, textEntryActive = true, pointerOnEditorControl = true, busy = true))
		assertEquals(ShellCursorClaim.Hidden, shellCursorClaim(relationPickArmed = true, textEntryActive = true, pointerOnEditorControl = true, busy = false))
	}

	/** A tracked operation past its grace shows the wait pointer. */
	@Test
	fun aBusyWindowShowsTheWaitPointer() {
		assertEquals(ShellCursorClaim.Busy, shellCursorClaim(relationPickArmed = false, textEntryActive = false, pointerOnEditorControl = false, busy = true))
	}

	/**
	 * A pick outranks text entry: the shell draws the eyedropper at the pointer, so an I-beam under it
	 * would read as two cursors at once.
	 */
	@Test
	fun aPickOutranksTextEntry() {
		assertEquals(ShellCursorClaim.Hidden, shellCursorClaim(relationPickArmed = true, textEntryActive = true, pointerOnEditorControl = false, busy = false))
	}

	/** Both modes outrank busy: they are what the rigger is in the middle of, and busy is background work. */
	@Test
	fun eachModeOutranksBusy() {
		assertEquals(ShellCursorClaim.Hidden, shellCursorClaim(relationPickArmed = true, textEntryActive = false, pointerOnEditorControl = false, busy = true))
		assertEquals(ShellCursorClaim.TextEdit, shellCursorClaim(relationPickArmed = false, textEntryActive = true, pointerOnEditorControl = false, busy = true))
	}

	/** Every mode claim overrides its descendants - a mode a splitter edge could break is not a mode. */
	@Test
	fun everyModeClaimOverridesItsDescendants() {
		listOf(ShellCursorClaim.Hidden, ShellCursorClaim.TextEdit).forEach { claim ->
			assertTrue(claim.overridesDescendants, "$claim must beat the cursors its descendants ask for")
		}
	}

	/** Busy yields: the work runs in the background, so a control that still works keeps its own cursor. */
	@Test
	fun theBusyClaimYieldsToItsDescendants() {
		assertFalse(ShellCursorClaim.Busy.overridesDescendants)
	}

	/** Only the busy claim propagates its icon as the resting pointer; other claims leave [PointerIcon.Default]. */
	@Test
	fun onlyTheBusyClaimChangesTheRestingPointer() {
		assertEquals(ShellCursorClaim.Busy.pointerIcon(), ShellCursorClaim.Busy.restingPointerIcon())
		listOf(ShellCursorClaim.None, ShellCursorClaim.Hidden, ShellCursorClaim.TextEdit).forEach { claim ->
			assertEquals(PointerIcon.Default, claim.restingPointerIcon(), "$claim must leave the plain pointer at rest")
		}
	}
}