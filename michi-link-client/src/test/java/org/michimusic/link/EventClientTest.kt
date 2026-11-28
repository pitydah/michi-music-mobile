package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * MIM05-11: the SSE transport must survive a server restart, re-read the
 * bearer on every reconnect, and never turn a rejected handshake into a
 * connected stream. Generation filtering lives in the playback session; this
 * test covers the transport's own lifecycle.
 */
class EventClientTest {

    @Test
    fun `a blank Home bearer never opens an HTTP request`() = runBlocking {
        val calls = AtomicInteger()
        val engine = MockEngine {
            calls.incrementAndGet()
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = EventClient(
            baseUrl = "https://127.0.0.1:7443",
            token = "",
            client = HttpClient(engine),
            ioDispatcher = Dispatchers.Default,
        )
        val scope = CoroutineScope(Dispatchers.Default)
        client.connect(scope)
        withTimeout(5_000) {
            client.connectionState.first { it == EventConnectionState.ERROR }
        }
        assertEquals(0, calls.get())
        client.disconnect()
        scope.cancel()
    }

    @Test
    fun `a non-SSE response is an error not a connected stream`() = runBlocking {
        val engine = MockEngine {
            respond(
                "{\"error\":\"unauthorized\"}",
                HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = EventClient(
            baseUrl = "https://127.0.0.1:7443",
            token = "token",
            client = HttpClient(engine),
            ioDispatcher = Dispatchers.Default,
        )
        val scope = CoroutineScope(Dispatchers.Default)
        client.connect(scope)
        withTimeout(5_000) {
            client.connectionState.first { it == EventConnectionState.ERROR }
        }
        client.disconnect()
        scope.cancel()
    }

    @Test
    fun `reconnect rereads the Home bearer instead of reusing a stale one`() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        val providerCalls = AtomicInteger()
        val engine = MockEngine { request ->
            val bearer = request.headers[HttpHeaders.Authorization].orEmpty()
            seen += bearer
            if (seen.size == 1) {
                respond(
                    "{}",
                    HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            } else {
                respond(
                    ":keepalive\n\n",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/event-stream"),
                )
            }
        }
        val client = EventClient(
            baseUrl = "https://127.0.0.1:7443",
            token = "legacy",
            client = HttpClient(engine),
            ioDispatcher = Dispatchers.Default,
            tokenProvider = { "home-${providerCalls.incrementAndGet()}" },
        )
        val scope = CoroutineScope(Dispatchers.Default)
        client.connect(scope)
        withTimeout(6_000) {
            client.connectionState.first { it == EventConnectionState.CONNECTED }
        }
        client.disconnect()
        scope.cancel()
        assertEquals(2, seen.size)
        assertEquals("Bearer home-1", seen[0])
        assertEquals("Bearer home-2", seen[1])
    }

    @Test
    fun `a server restart does not replay the previous event`() = runBlocking {
        val requests = AtomicInteger()
        val engine = MockEngine {
            val n = requests.incrementAndGet()
            val type = if (n == 1) "playback_state_changed" else "queue_changed"
            respond(
                "data: {\"type\":\"$type\"}\n\n",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )
        }
        val client = EventClient(
            baseUrl = "https://127.0.0.1:7443",
            token = "token",
            client = HttpClient(engine),
            ioDispatcher = Dispatchers.Default,
        )
        val scope = CoroutineScope(Dispatchers.Default)
        val received = mutableListOf<ServerEvent>()
        val collector = scope.launch {
            client.events.take(2).toList(received)
        }
        client.connect(scope)
        withTimeout(8_000) { collector.join() }
        client.disconnect()
        scope.cancel()
        assertEquals(2, requests.get())
        assertEquals(
            listOf("playback_state_changed", "queue_changed"),
            received.map { it.type },
        )
    }

    @Test
    fun `a malformed event is dropped and the stream continues`() = runBlocking {
        val engine = MockEngine {
            respond(
                "data: not-json\n\ndata: {\"type\":\"queue_changed\"}\n\n",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )
        }
        val client = EventClient(
            baseUrl = "https://127.0.0.1:7443",
            token = "token",
            client = HttpClient(engine),
            ioDispatcher = Dispatchers.Default,
        )
        val scope = CoroutineScope(Dispatchers.Default)
        val received = mutableListOf<ServerEvent>()
        val collector = scope.launch {
            client.events.take(1).toList(received)
        }
        client.connect(scope)
        withTimeout(5_000) { collector.join() }
        client.disconnect()
        scope.cancel()
        assertEquals(listOf("queue_changed"), received.map { it.type })
    }
}
