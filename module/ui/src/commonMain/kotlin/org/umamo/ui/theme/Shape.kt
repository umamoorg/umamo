package org.umamo.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

/*
 * Compact corner radii for dense editor panels, chips, and menus.
 */

/** The compact shape set. */
val umamoShapes =
	UmamoShapes(
		extraSmall = RoundedCornerShape(2.dp),
		small = RoundedCornerShape(4.dp),
		medium = RoundedCornerShape(6.dp),
		large = RoundedCornerShape(10.dp),
		extraLarge = RoundedCornerShape(14.dp),
	)

/** The active shape set (defaults to [umamoShapes]; [UmamoTheme] provides it). */
val LocalUmamoShapes = staticCompositionLocalOf { umamoShapes }

/**
 * Corner-radius roles typed as [CornerBasedShape] so callers can override individual corners via `copy()`.
 */
data class UmamoShapes(
	val extraSmall: CornerBasedShape,
	val small: CornerBasedShape,
	val medium: CornerBasedShape,
	val large: CornerBasedShape,
	val extraLarge: CornerBasedShape,
)