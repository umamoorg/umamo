package org.umamo.ui.help

import androidx.compose.ui.platform.UriHandler
import org.umamo.storage.UmamoLog

/**
 * Opens [url] through the platform handler, logging failures instead of crashing.
 *
 * @param String url The URL to open.
 */
internal fun UriHandler.openLinkQuietly(url: String) {
	runCatching { openUri(url) }.onFailure { failure -> UmamoLog.error("could not open $url", failure) }
}