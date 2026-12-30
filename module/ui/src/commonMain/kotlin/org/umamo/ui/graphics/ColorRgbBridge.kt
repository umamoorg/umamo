package org.umamo.ui.graphics

import androidx.compose.ui.graphics.Color
import org.umamo.runtime.model.ColorRgb

/**
 * Converts a model [ColorRgb] (three 0..1 float channels, no alpha) to an opaque Compose [Color].
 *
 * @return Color The opaque Compose color with the same red, green, and blue channels.
 */
fun ColorRgb.toComposeColor(): Color = Color(red = red, green = green, blue = blue, alpha = 1f)

/**
 * Converts a Compose [Color] to a model [ColorRgb], dropping alpha.
 *
 * @return ColorRgb The red, green, and blue channels as 0..1 floats.
 */
fun Color.toColorRgb(): ColorRgb = ColorRgb(red = red, green = green, blue = blue)