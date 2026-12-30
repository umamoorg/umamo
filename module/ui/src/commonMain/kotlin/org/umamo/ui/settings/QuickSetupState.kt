package org.umamo.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** The app's [QuickSetupState], or null where no app provides one (the standalone shell, tests). */
val LocalQuickSetup = staticCompositionLocalOf<QuickSetupState?> { null }

/**
 * Visibility state for the Quick Setup modal.  Held at application scope so opening a file does not
 * dismiss it when the shell rebuilds.
 *
 * @param Boolean visible Whether the modal starts open.
 */
class QuickSetupState(visible: Boolean) {
	/** Whether the modal is showing. */
	var visible: Boolean by mutableStateOf(visible)
}