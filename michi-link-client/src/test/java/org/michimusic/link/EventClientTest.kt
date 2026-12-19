package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class EventClientTest {
    @Test
    fun rejectsCleartextToANonLocalEndpoint() {
        val result = runCatching { EventClient("http://public.example.com:8400", "tok") }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun acceptsOnlyAnSseHandshakeAndEmitsParsedEvents() = runBlocking {
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            assertEquals("Bearer tok", request.headers[HttpHeaders.Authorization])
            respond(
                content = "data: {\"type\":\"playback_state_changed\",\"payload\":{\"playing\":true}}\n\n",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = EventClient("https://michi.test", "tok", client = HttpClient(engine))
        val received = CompletableDeferred<ServerEvent>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.events.collect { if (!received.isCompleted) received.complete(it) }
        }
        client.connect(scope)
        try {
            val event = withTimeout(5_000L) { received.await() }
            assertEquals("playback_state_changed", event.type)
            assertTrue(requests >= 1)
        } finally {
            client.disconnect()
            collector.cancel()
            scope.cancel()
        }
    }

    @Test
    fun blankBearerIsAClosedSessionWithoutAnyHttpRequest() = runBlocking {
        var requests = 0
        val engine = MockEngine {
            requests++
            respond("", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = EventClient("https://michi.test", "", client = HttpClient(engine))
        val error = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.connectionState.collect { if (it == EventConnectionState.ERROR) error.complete(Unit) }
        }
        client.connect(scope)
        try {
            withTimeout(5_000L) { error.await() }
            assertEquals(0, requests)
        } finally {
            client.disconnect()
            collector.cancel()
            scope.cancel()
        }
    }

    @Test
    fun nonSseResponseNeverPublishesConnectedOrAnEvent() = runBlocking {
        val engine = MockEngine {
            respond(
                content = """{"type":"not-sse"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = EventClient("https://michi.test", "tok", client = HttpClient(engine))
        val error = CompletableDeferred<Unit>()
        var events = 0
        val stateCollector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.connectionState.collect { if (it == EventConnectionState.ERROR) error.complete(Unit) }
        }
        val eventCollector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.events.collect { events += 1 }
        }
        client.connect(scope)
        try {
            withTimeout(5_000L) { error.await() }
            delay(200L)
            assertEquals(0, events)
        } finally {
            client.disconnect()
            stateCollector.cancel()
            eventCollector.cancel()
            scope.cancel()
        }
    }

    @Test
    fun tokenProviderIsReadAtConnectionTimeAndNeverFallsBackToTheConstructorToken() = runBlocking {
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            assertEquals("Bearer fresh-home-bearer", request.headers[HttpHeaders.Authorization])
            respond(
                content = "",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = EventClient(
            baseUrl = "https://michi.test",
            token = "stale-token",
            client = HttpClient(engine),
            tokenProvider = { "fresh-home-bearer" },
        )
        val connected = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.connectionState.collect { if (it == EventConnectionState.CONNECTED) connected.complete(Unit) }
        }
        client.connect(scope)
        try {
            withTimeout(5_000L) { connected.await() }
            assertEquals(1, requests)
        } finally {
            client.disconnect()
            collector.cancel()
            scope.cancel()
        }
    }

    @Test
    fun reconnectRereadsHomeBearerInsteadOfReusingAStaleOne() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        val providerCalls = AtomicInteger()
        val engine = MockEngine { request ->
            seen += request.headers[HttpHeaders.Authorization].orEmpty()
            if (seen.size == 1) {
                respond("{}", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond(":keepalive\n\n", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = EventClient(
            baseUrl = "https://michi.test",
            token = "legacy",
            client = HttpClient(engine),
            tokenProvider = { "home-${providerCalls.incrementAndGet()}" },
        )
        val connected = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.connectionState.collect { if (it == EventConnectionState.CONNECTED) connected.complete(Unit) }
        }
        client.connect(scope)
        try {
            withTimeout(6_000L) { connected.await() }
            assertEquals(2, seen.size)
            assertEquals("Bearer home-1", seen[0])
            assertEquals("Bearer home-2", seen[1])
        } finally {
            client.disconnect()
            collector.cancel()
            scope.cancel()
        }
    }

    @Test
    fun serverRestartDoesNotReplayThePreviousEvent() = runBlocking {
        val requests = AtomicInteger()
        val engine = MockEngine {
            val type = if (requests.incrementAndGet() == 1) "playback_state_changed" else "queue_changed"
            respond(
                "data: {\"type\":\"$type\"}\n\n",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = EventClient("https://michi.test", "token", client = HttpClient(engine))
        val received = CopyOnWriteArrayList<String>()
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.events.collect {
                received += it.type
                if (received.size == 2) done.complete(Unit)
            }
        }
        client.connect(scope)
        try {
            withTimeout(8_000L) { done.await() }
            assertEquals(listOf("playback_state_changed", "queue_changed"), received.toList())
        } finally {
            client.disconnect()
            collector.cancel()
            scope.cancel()
        }
    }

    @Test
    fun malformedEventIsDroppedAndTheStreamContinues() = runBlocking {
        val engine = MockEngine {
            respond(
                "data: not-json\n\ndata: {\"type\":\"queue_changed\"}\n\n",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = EventClient("https://michi.test", "token", client = HttpClient(engine))
        val received = CopyOnWriteArrayList<String>()
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.events.collect {
                received += it.type
                done.complete(Unit)
            }
        }
        client.connect(scope)
        try {
            withTimeout(5_000L) { done.await() }
            assertEquals(listOf("queue_changed"), received.toList())
        } finally {
            client.disconnect()
            collector.cancel()
            scope.cancel()
        }
    }
}
