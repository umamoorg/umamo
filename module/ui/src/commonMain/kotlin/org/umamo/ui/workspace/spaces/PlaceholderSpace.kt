package org.umamo.ui.workspace.spaces

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.Text
import org.umamo.ui.theme.LocalUmamoTypography

/**
 * Centered-label fallback body for spaces with nothing to display (such as an unrendered UV editor or an
 * empty Properties search).
 *
 * @param String   label    The text to show centered; empty for a bare panel.
 * @param Modifier modifier The layout modifier.
 */
@Composable
fun PlaceholderSpace(label: String, modifier: Modifier = Modifier) {
	Box(
		modifier = modifier.fillMaxSize().padding(8.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = label,
			style = LocalUmamoTypography.current.titleSmall,
			textAlign = TextAlign.Center,
		)
	}
}