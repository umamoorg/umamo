package org.umamo.ui.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * The active [ViewportHost], or null on a platform that supplies no render service.  A Viewport2D area
 * with no host shows the plain viewport backdrop.
 */
val LocalViewportHost = staticCompositionLocalOf<ViewportHost?> { null }

/**
 * Seam between a 2D viewport area and its renderer.  `rememberPuppetViewportHost` builds one per open
 * document over the platform's render service, registering each area under its [areaId].
 */
fun interface ViewportHost {
	/**
	 * Renders the 2D GL viewport for the given area.
	 *
	 * @param String   areaId   The hosting area's stable id (used to key the GL surface).
	 * @param Modifier modifier The layout modifier for the viewport (typically fillMaxSize).
	 */
	@Composable
	fun Viewport2D(areaId: String, modifier: Modifier)
}