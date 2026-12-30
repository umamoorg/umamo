package org.umamo.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Renders [content] inside a wrapper [Box] with [modifier].  Touch input has no hover state,
 * so [text] is currently unused on Android.
 *
 * @param String   text     The tooltip label (unused on Android).
 * @param Modifier modifier The layout modifier, applied to the wrapper.
 * @param Function content  The control the tooltip describes.
 */
@Composable
actual fun Tooltip(text: String, modifier: Modifier, content: @Composable () -> Unit) {
	Box(modifier = modifier) {
		content()
	}
}