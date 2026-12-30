package org.umamo.ui.kit

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * No-op on Android; touch scrolling uses overscroll indicators and Foundation's draggable
 * scrollbar is desktop-only.
 *
 * @param ScrollState scrollState Unused on Android.
 */
@Composable
actual fun BoxScope.VerticalScrollbarOverlay(scrollState: ScrollState) {
}

/**
 * Returns `0.dp` on Android since no scrollbar is drawn.
 *
 * @param ScrollState scrollState Unused on Android.
 * @return Dp Always 0.
 */
@Composable
actual fun scrollbarGutter(scrollState: ScrollState): Dp = 0.dp

/**
 * No-op on Android; see the [ScrollState] overload.
 *
 * @param LazyListState listState Unused on Android.
 */
@Composable
actual fun BoxScope.VerticalScrollbarOverlay(listState: LazyListState) {
}