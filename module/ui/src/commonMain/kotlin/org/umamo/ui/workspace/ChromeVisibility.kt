package org.umamo.ui.workspace

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The shell's area toolbar hub, or null outside an editor shell (previews, tests).  Work surfaces register
 * their areas; the toolbar toggle resolves the hovered area at dispatch.
 */
internal val LocalAreaToolbarHub = staticCompositionLocalOf<AreaToolbarHub?> { null }

/**
 * Tracks whether one area shows a piece of chrome.  Once toggled, the area keeps its explicit choice even
 * when it matches the default so later default changes do not override it.
 */
class ChromeVisibility {
	/** The area's own choice, or null while the area follows the application's default. */
	var choice: Boolean? by mutableStateOf(null)

	/**
	 * Whether the chrome shows, using the area's choice or falling back to [default].
	 *
	 * @param Boolean default The application's default for areas with no choice of their own.
	 * @return Boolean True when the chrome shows.
	 */
	fun isShown(default: Boolean): Boolean = choice ?: default

	/**
	 * Hides the chrome if it shows and shows it if it is hidden, making that the area's own choice.
	 *
	 * @param Boolean default The application's default for areas with no choice of their own.
	 */
	fun toggle(default: Boolean) {
		choice = !isShown(default)
	}
}

/**
 * The registry from a work surface's area id to its toolbar's [ChromeVisibility]: each surface registers its
 * visibility for the area's lifetime, and view.toggleToolbar resolves the hovered area here at dispatch time.
 */
internal typealias AreaToolbarHub = AreaHub<ChromeVisibility>