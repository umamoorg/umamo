package org.umamo.ui.workspace

import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.ui.viewport.CameraController

/**
 * Registry mapping a camera-bearing area id to its live [CameraController].  Both the 2D viewport and
 * the UV editor register here so view commands resolve the hovered area uniformly.
 */
internal typealias AreaCameraHub = AreaHub<CameraController>

/** The shell's area camera hub, or null outside an editor shell. */
internal val LocalAreaCameraHub = staticCompositionLocalOf<AreaCameraHub?> { null }