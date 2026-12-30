package org.umamo.editor.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.umamo.ui.app.TransportResponse
import org.umamo.ui.app.UpdateTransport
import java.net.HttpURLConnection
import java.net.URI

/**
 * System property overriding the update-check URL for manual testing.  Command line only; never set
 * in `application.jvmArgs` (enforced by the release workflow).
 */
internal const val UPDATE_CHECK_URL_PROPERTY = "umamo.updateCheckUrl"

/** How long the update check waits to connect, and then for an answer, before giving up. */
private const val UPDATE_CHECK_TIMEOUT_MILLIS = 10_000

/**
 * [UpdateTransport] over `HttpURLConnection` (part of `java.base`, honoring OS proxy settings).
 * Runs on `Dispatchers.IO` and returns HTTP error statuses with their response bodies.
 *
 * @param String? overrideUrl An address that replaces the one asked for, from [UPDATE_CHECK_URL_PROPERTY]; null for
 *                            the real one.
 */
internal class HttpUpdateTransport(
	private val overrideUrl: String? = null,
) : UpdateTransport {
	/**
	 * Fetches [url] (or the override) with [headers], following redirects.
	 *
	 * @param String url     The address to fetch.
	 * @param Map    headers The request headers, by name.
	 * @return TransportResponse The status and the body, read as UTF-8.
	 */
	override suspend fun get(
		url: String,
		headers: Map<String, String>,
	): TransportResponse =
		withContext(Dispatchers.IO) {
			val connection = URI(overrideUrl ?: url).toURL().openConnection() as HttpURLConnection

			try {
				connection.requestMethod = "GET"
				connection.connectTimeout = UPDATE_CHECK_TIMEOUT_MILLIS
				connection.readTimeout = UPDATE_CHECK_TIMEOUT_MILLIS
				connection.instanceFollowRedirects = true

				for ((name, value) in headers) {
					connection.setRequestProperty(name, value)
				}

				val status = connection.responseCode
				val stream = if (status in 200..299) connection.inputStream else connection.errorStream
				TransportResponse(status, stream?.use { input -> input.readBytes().toString(Charsets.UTF_8) } ?: "")
			} finally {
				connection.disconnect()
			}
		}
}