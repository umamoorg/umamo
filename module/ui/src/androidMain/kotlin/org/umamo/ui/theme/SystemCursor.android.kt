package org.umamo.ui.theme

import androidx.compose.ui.input.pointer.PointerIcon

/**
 * Returns [PointerIcon.Default] on Android; custom cursor bitmaps are not supported here.
 *
 * @param UmamoCursor cursor The cursor definition (unused on Android).
 * @return PointerIcon The default pointer icon.
 */
actual fun umamoPointerIcon(cursor: UmamoCursor): PointerIcon = PointerIcon.Default

/**
 * Returns [PointerIcon.Default] on Android; touch has no cursor to hide.
 *
 * @return PointerIcon The default pointer icon.
 */
actual fun hiddenPointerIcon(): PointerIcon = PointerIcon.Default