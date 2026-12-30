package org.umamo.editor.desktop

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Tests [HttpUpdateTransport] against a loopback HTTP server: header forwarding, body preservation on
 * success and error responses (GitHub returns rate-limit details in 403 bodies), and [IOException] on
 * refused connections.
 */
class HttpUpdateTransportTest {
	/**
	 * Runs [block] against a local server returning [status] and [body] for every request.
	 *
	 * @param Int      status Response status code.
	 * @param String   body   Response body.
	 * @param Function block  Callback receiving the server URL.
	 * @return Pair The callback result and the lower-cased headers from the last request.
	 */
	private fun <T> withServer(
		status: Int,
		body: String,
		block: (String) -> T,
	): Pair<T, Map<String, String>> {
		val seenHeaders = HashMap<String, String>()
		val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			for ((name, values) in exchange.requestHeaders) {
				seenHeaders[name.lowercase()] = values.joinToString(",")
			}

			val bytes = body.toByteArray(Charsets.UTF_8)
			exchange.sendResponseHeaders(status, bytes.size.toLong())
			exchange.responseBody.use { output -> output.write(bytes) }
		}
		server.start()

		try {
			return block("http://127.0.0.1:${server.address.port}/repos/umamoorg/umamo/releases/latest") to seenHeaders
		} finally {
			server.stop(0)
		}
	}

	@Test
	fun theHeadersArriveAndTheBodyComesBack() {
		val (response, headers) =
			withServer(200, """{"tag_name":"v0.5.0"}""") { url ->
				runBlocking { HttpUpdateTransport().get(url, mapOf("User-Agent" to "Umamo/0.4.0", "Accept" to "application/vnd.github+json")) }
			}

		assertEquals(200, response.status)
		assertEquals("""{"tag_name":"v0.5.0"}""", response.body)
		assertEquals("Umamo/0.4.0", headers["user-agent"])
		assertEquals("application/vnd.github+json", headers["accept"])
	}

	@Test
	fun anErrorStatusComesBackWithItsBody() {
		for ((status, body) in listOf(404 to """{"message":"Not Found"}""", 403 to """{"message":"API rate limit exceeded"}""")) {
			val (response, _) = withServer(status, body) { url -> runBlocking { HttpUpdateTransport().get(url, emptyMap()) } }

			assertEquals(status, response.status)
			assertEquals(body, response.body)
		}
	}

	@Test
	fun theOverrideReplacesTheAddressAskedFor() {
		val (response, _) =
			withServer(200, "from the override") { url ->
				runBlocking { HttpUpdateTransport(overrideUrl = url).get("https://api.github.com/unused", emptyMap()) }
			}

		assertEquals("from the override", response.body)
	}

	@Test
	fun noAnswerThrows() {
		// Closed port; nothing listens on it, so the connection is refused.
		val closedPort = ServerSocket(0).use { socket -> socket.localPort }

		assertFailsWith<IOException> {
			runBlocking { HttpUpdateTransport().get("http://127.0.0.1:$closedPort/", emptyMap()) }
		}
	}
}