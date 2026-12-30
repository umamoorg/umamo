package org.umamo.ui.workspace.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.drop

/**
 * Reclaims keyboard focus on the shell root after transitions that can leave focus null: closing
 * overlays, menus, inline editors, area-tree edits, window focus regain, and language switches.
 *
 * Called outside the shell's locale key so a language switch does not restart these effects.
 *
 * @param ShellControllers controllers The shell's controllers and root focus requester.
 * @param String           languageTag The active UI language tag.
 */
@Composable
internal fun ReclaimShellFocus(controllers: ShellControllers, languageTag: String) {
	val workspaces = controllers.workspaces
	val overlays = controllers.overlays
	val inlineEditController = controllers.inlineEditController
	val menuBarController = controllers.menuBarController
	val focusRequester = controllers.focusRequester
	// Compose leaves focus null when the focused node leaves composition, which silences shortcuts
	// until the next click.  Key on topmostModalAlert (not just open state) because alerts queue:
	// dismissing one can drop focus while the next shows.  Wait two frames so closing popups (notably
	// the menu bar) finish tearing down before requesting focus.
	val overlaySelfFocused = overlays.selfFocusedOverlayOpen || inlineEditController.cancel != null
	val menuBarOpen = menuBarController.closeOpenMenu != null
	LaunchedEffect(workspaces.structuralEditCount, overlaySelfFocused, overlays.topmostModalAlert, menuBarOpen) {
		if (overlaySelfFocused || menuBarOpen) {
			return@LaunchedEffect
		}

		withFrameNanos {}
		withFrameNanos {}
		focusRequester.requestFocus()
	}

	// Closing a text editor inside an open overlay (such as a Preferences number field confirming
	// Enter) leaves focus null while selfFocusedOverlayOpen remains true, so the effect above does
	// not fire.  Key on textEntryActive alone so opening the palette still focuses its search field.
	val textEntryActive = inlineEditController.cancel != null
	LaunchedEffect(textEntryActive) {
		if (textEntryActive || !overlays.selfFocusedOverlayOpen) {
			return@LaunchedEffect
		}

		withFrameNanos {}
		withFrameNanos {}

		if (!controllers.rootHoldsFocus) {
			focusRequester.requestFocus()
		}
	}

	// OS focus regain restores window focus without focusing any Compose node.  Reclaim root focus
	// unless an overlay that owns focus is open; modal alerts route keys through the root ladder.
	val windowInfo = LocalWindowInfo.current
	LaunchedEffect(windowInfo) {
		snapshotFlow { windowInfo.isWindowFocused }.collect { windowFocused ->
			val overlayOwnsFocus =
				inlineEditController.cancel != null ||
					overlays.selfFocusedOverlayOpen

			if (windowFocused && !overlayOwnsFocus) {
				focusRequester.requestFocus()
			}
		}
	}

	// A language switch rebuilds content under the locale key, dropping focus from any open field
	// without changing the overlay state.  Reclaim root focus unless a newly composed field took it.
	val currentLanguageTag by rememberUpdatedState(languageTag)
	LaunchedEffect(Unit) {
		snapshotFlow { currentLanguageTag }.drop(1).collect {
			withFrameNanos {}
			withFrameNanos {}

			if (!controllers.rootHoldsFocus) {
				focusRequester.requestFocus()
			}
		}
	}
}