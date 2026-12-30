package org.umamo.ui.workspace

import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.ui.viewport.ViewportOverlayState

/**
 * Maps each work-surface area id to its live [ViewportOverlayState] for overlay and snap command dispatch.
 */
internal typealias AreaOverlayHub = AreaHub<ViewportOverlayState>

/**
 * The shell's area overlay hub, or null outside an editor shell (previews, tests).  Work surfaces register
 * their areas; the overlay commands resolve the hovered area at dispatch.
 */
internal val LocalAreaOverlayHub = staticCompositionLocalOf<AreaOverlayHub?> { null }