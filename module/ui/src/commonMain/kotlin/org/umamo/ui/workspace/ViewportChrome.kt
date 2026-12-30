package org.umamo.ui.workspace

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp
import org.umamo.ui.viewport.ViewportSettings

/* Application defaults for the 2D viewport's floating chrome (toolbar and sidebar visibility),
 * resolved from settings (ViewportSettings.SHOW_TOOLBAR_KEY / SHOW_SIDEBAR_KEY) and overridden per area
 * by ChromeVisibility.  LocalOperationStripInset sits here as the seam between the strip host and the
 * viewport zoom badge. */

/**
 * The active [ViewportChromeState] defaults.  Non-static: the persistent shell swaps the value on every
 * settings change, and readers (the viewport body, the sidebar) must recompose with it.
 */
val LocalViewportChrome = compositionLocalOf { ViewportChromeState() }

/**
 * How far an area's own bottom-left chrome must lift to clear the strip: the strip's height plus its
 * margin while one shows in that area, else zero.  Provided by the strip host around the space
 * body; the viewport's zoom badge reads it, so the two never overlap.
 */
val LocalOperationStripInset = compositionLocalOf { 0.dp }

/**
 * The viewport chrome's application defaults, resolved from settings by the persistent shell wrapper (or
 * [ViewportSettings]' fallbacks in a standalone shell).  An area that has a choice of its own ignores them;
 * the view.toggleToolbar / view.toggleSidebar commands make such a choice for the hovered area.
 *
 * @property Boolean showToolbar Whether the left tool toolbar shows in an area with no choice of its own.
 * @property Boolean showSidebar Whether the right sidebar shows in an area with no choice of its own.
 */
data class ViewportChromeState(
	val showToolbar: Boolean = ViewportSettings.SHOW_TOOLBAR_DEFAULT,
	val showSidebar: Boolean = ViewportSettings.SHOW_SIDEBAR_DEFAULT,
)