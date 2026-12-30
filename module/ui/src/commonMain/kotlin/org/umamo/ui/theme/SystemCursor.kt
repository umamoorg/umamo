package org.umamo.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.input.pointer.PointerIcon

/*
 * Platform cursor bridge for the editor's [UmamoCursor] art.
 *
 * Inside the viewport, modal gestures hide the OS pointer ([hiddenPointerIcon]) and draw the cursor
 * on the overlay canvas with `drawCursor`.  Elsewhere (chrome, splitters, fields), [umamoPointerIcon]
 * rasterizes the same [UmamoCursor] definitions into OS cursors.
 *
 * Controls that reset to the resting pointer over a custom cursor should use [LocalRestingPointerIcon]
 * so the shell's busy pointer propagates through them.
 */

/**
 * The resting pointer for regions without a custom cursor: plain pointer, or wait pointer while busy.
 * Use this instead of [PointerIcon.Default] over a descendant's cursor so the busy pointer propagates.
 */
val LocalRestingPointerIcon = compositionLocalOf { PointerIcon.Default }

/**
 * Rasterizes [cursor] (honoring its [CursorHotspot]) into a cached platform cursor on desktop.
 * Touch platforms return the default pointer.
 *
 * @param UmamoCursor cursor The cursor definition to rasterize.
 * @return PointerIcon The platform pointer showing that art.
 */
expect fun umamoPointerIcon(cursor: UmamoCursor): PointerIcon

/**
 * A fully transparent pointer icon, used to hide the OS cursor during a modal transform so the overlay's
 * own drawn cursor reads cleanly without the system pointer doubled on top.  Desktop returns a transparent
 * custom cursor; touch platforms have no cursor to hide and return the default.
 *
 * @return PointerIcon A transparent (invisible) cursor, or the default where none can be built.
 */
expect fun hiddenPointerIcon(): PointerIcon