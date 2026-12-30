package org.umamo.ui.workspace.spaces.logs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.storage.LogEntry
import org.umamo.storage.LogLevel
import org.umamo.storage.UmamoLog
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.VerticalScrollbarOverlay
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography

/**
 * Displays retained [UmamoLog] entries as a scrolling console independent of any open document.
 *
 * @param Modifier modifier The layout modifier.
 */
@Composable
fun LogsSpace(modifier: Modifier = Modifier) {
	val entries by UmamoLog.entries.collectAsState()

	if (entries.isEmpty()) {
		Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
			Text(text = stringResource(Res.string.logs_empty), color = LocalUmamoColors.current.textMuted)
		}

		return
	}

	val listState = rememberLazyListState()
	// Auto-scroll only when the previous last line was already visible.
	LaunchedEffect(entries.size) {
		val lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
		val previousLastIndex = entries.size - 2

		if (lastVisibleIndex >= previousLastIndex) {
			listState.scrollToItem(entries.lastIndex)
		}
	}
	Box(modifier = modifier.fillMaxSize()) {
		LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
			items(entries) { entry ->
				LogLineRow(entry)
			}
		}
		VerticalScrollbarOverlay(listState)
	}
}

/**
 * Renders one log line tinted by [LogEntry.level], wrapping long messages instead of truncating.
 *
 * @param LogEntry entry The line to render.
 */
@Composable
private fun LogLineRow(entry: LogEntry) {
	val colors = LocalUmamoColors.current
	val lineColor =
		when (entry.level) {
			LogLevel.Info -> colors.textMuted
			LogLevel.Warn -> colors.text
			LogLevel.Error -> colors.accent
		}
	Text(
		text = entry.message,
		style = LocalUmamoTypography.current.bodySmall,
		color = lineColor,
		modifier =
			Modifier.fillMaxWidth()
				.padding(horizontal = 8.dp, vertical = 1.dp),
	)
}