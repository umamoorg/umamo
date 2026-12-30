package org.umamo.ui.workspace.spaces.uv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.viewport.RenderedFrame

/**
 * Draws the GL-rendered UV frame over the area, or the viewport backdrop color before the first frame.
 *
 * @param RenderedFrame? rendered The displayed GL frame, or null before the first frame.
 * @param Modifier       modifier The layout modifier.
 */
@Composable
internal fun UvPageUnderlay(
	rendered: RenderedFrame?,
	modifier: Modifier = Modifier,
) {
	if (rendered == null) {
		// Before the first frame there is no camera to draw anything through, so the area is just the
		// backdrop color the frame will arrive over - no grid of its own to swap out a moment later.
		Box(modifier = modifier.fillMaxSize().background(LocalUmamoColors.current.viewportGridBackground))

		return
	}

	Image(
		bitmap = rendered.bitmap,
		contentDescription = null,
		modifier = modifier.fillMaxSize(),
		contentScale = ContentScale.FillBounds,
	)
}