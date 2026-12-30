package org.umamo.ui.workspace.spaces.logs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.storage.UmamoLog
import org.umamo.ui.action.CommandIconButton
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.button.IconButtonAppearance
import org.umamo.ui.kit.container.OverflowRowScope
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes

/**
 * Logs panel area-header controls to copy all entries to the clipboard and export them to a file.
 * Copy stays inline because it reads the composition-local clipboard; export dispatches `logs.export`.
 */
internal fun OverflowRowScope.logsHeaderControls() {
	flexibleSpace()
	item("logTools") {
		// Suppress deprecation to avoid introducing a platform ClipEntry and coroutine scope for a one-shot copy.
		@Suppress("DEPRECATION")
		val clipboard = LocalClipboardManager.current
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			IconButton(
				icon = LocalUmamoIcons.copy,
				onClick = {
					@Suppress("DEPRECATION")
					clipboard.setText(AnnotatedString(UmamoLog.entries.value.joinToString("\n") { entry -> entry.message }))
				},
				contentDescription = stringResource(Res.string.logs_copy),
				appearance = IconButtonAppearance.Filled(LocalUmamoShapes.current.small),
			)
			CommandIconButton("logs.export", appearance = IconButtonAppearance.Filled(LocalUmamoShapes.current.small))
		}
	}
}