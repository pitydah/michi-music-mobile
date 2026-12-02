@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.dto.PlaybackStateDto
import org.michimusic.link.dto.QueueAddRequestDto
import org.michimusic.link.dto.QueueDto
import org.michimusic.link.dto.QueueItemDto
import org.michimusic.link.dto.QueueJumpRequestDto
import org.michimusic.link.dto.QueueReorderRequest
import org.michimusic.link.errors.LinkException

/**
 * MIM04-08: exact R1.5 wire shapes from
 * `michi-link/tests/vectors/interop/r15-queue-playback-vectors.json`.
 */
class R15QueuePlaybackContractTest {

    private val json = Json { encodeDefaults = false }
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(engine: MockEngine): LinkClient = LinkClient.createForTest(
        baseUrl = "https://127.0.0.1:443",
        sessionToken = "legacy",
        deviceToken = "legacy",
        clientDeviceId = "c".repeat(43),
        httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        },
    )

    @Test
    fun `canonical jump encodes item id and both preconditions only`() {
        val request = QueueJumpRequestDto(
            queueItemId = "22222222-2222-4222-8222-222222222222",
            queueId = "11111111-1111-4111-8111-111111111111",
            expectedQueueVersion = 42,
            serverBootId = "33333333-3333-4333-8333-333333333333",
        )
        val obj = json.parseToJsonElement(json.encodeToString(QueueJumpRequestDto.serializer(), request))
            .jsonObject
        assertEquals("22222222-2222-4222-8222-222222222222", obj["queue_item_id"]?.jsonPrimitive?.content)
        assertEquals(42L, obj["expected_queue_version"]?.jsonPrimitive?.content?.toLong())
        assertNull(obj["index"])
        assertNull(obj["position_ms"])
    }

    @Test
    fun `atomic add next preserves duplicates and exact position`() {
        val request = QueueAddRequestDto(
            trackIds = listOf(
                "44444444-4444-4444-8444-444444444444",
                "44444444-4444-4444-8444-444444444444",
            ),
            position = "next",
            queueId = "11111111-1111-4111-8111-111111111111",
            expectedQueueVersion = 42,
            serverBootId = "33333333-3333-4333-8333-333333333333",
        )
        val obj = json.parseToJsonElement(json.encodeToString(QueueAddRequestDto.serializer(), request))
            .jsonObject
        assertEquals("next", obj["position"]?.jsonPrimitive?.content)
        assertEquals(2, Regex("44444444-4444-4444-8444-444444444444")
            .findAll(obj["track_ids"].toString()).count())
        assertNull(obj["after_item_id"])
    }

    @Test
    fun `jump sends one atomic post and never performs a queue lookup`() = runTest {
        var posts = 0
        var gets = 0
        var body = ""
        val engine = MockEngine { request ->
            if (request.method.value == "GET") gets++ else posts++
            body = request.body.toByteArray().decodeToString()
            respond("""{"status":"ok"}""", HttpStatusCode.OK, headers)
        }
        val result = client(engine).jumpQueueToItem(
            itemId = "22222222-2222-4222-8222-222222222222",
            expectedQueueVersion = 42,
            queueId = "11111111-1111-4111-8111-111111111111",
            serverBootId = "33333333-3333-4333-8333-333333333333",
        )
        assertTrue(result.isSuccess)
        assertEquals(0, gets)
        assertEquals(1, posts)
        assertTrue(body.contains("\"queue_item_id\""))
        assertTrue(body.contains("\"expected_queue_version\":42"))
    }

    @Test
    fun `precondition conflict maps to a typed refreshable error and is not retried`() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond(
                """{"error":{"code":"QUEUE_VERSION_CONFLICT","message":"conflict",
                    "details":{"expected_queue_version":42,"actual_queue_version":43}}}""",
                HttpStatusCode.Conflict,
                headers,
            )
        }
        val result = client(engine).queueJumpToItem("item", expectedQueueVersion = 42)
        val error = result.exceptionOrNull()
        assertTrue(error is LinkException.QueueVersionConflict)
        assertEquals(42L, (error as LinkException.QueueVersionConflict).expected)
        assertEquals(43L, error.actual)
        assertEquals(1, calls)
    }

    @Test
    fun `boot mismatch and conflicting selectors are distinct typed refusals`() = runTest {
        val bootEngine = MockEngine {
            respond(
                """{"error":{"code":"SERVER_BOOT_MISMATCH","message":"boot",
                    "details":{"expected_server_boot_id":"old","actual_server_boot_id":"new"}}}""",
                HttpStatusCode.Conflict,
                headers,
            )
        }
        val selectorEngine = MockEngine {
            respond(
                """{"error":{"code":"CONFLICTING_SELECTORS","message":"selectors"}}""",
                HttpStatusCode.Conflict,
                headers,
            )
        }
        assertTrue(client(bootEngine).queueJumpToItem("item").exceptionOrNull() is LinkException.ServerBootMismatch)
        assertTrue(client(selectorEngine).queueJumpToItem("item").exceptionOrNull() is LinkException.ConflictingSelectors)
    }

    @Test
    fun `r15 queue items are authoritative and current item is resolved by instance`() {
        val dto = json.decodeFromString<QueueDto>(
            """{"queue_id":"q","queue_version":7,"server_boot_id":"boot",
                "current_item_id":"item-b","current_index":1,
                "items":[{"id":"item-a","track_id":"track-1","position":0},
                         {"id":"item-b","track_id":"track-1","position":1}],
                "shuffle_enabled":true,"repeat_mode":"all"}""",
        )
        assertEquals(listOf("item-a", "item-b"), dto.effectiveItemIds)
        assertTrue(dto.hasStableItemIds())
        assertEquals("track-1", dto.effectiveCurrentTrackId)
        assertTrue(dto.effectiveShuffle)
        assertEquals("all", dto.effectiveRepeatMode)
        assertEquals("boot", dto.serverBootId)
    }

    @Test
    fun `truthful nullable playback fields survive deserialization`() {
        val dto = json.decodeFromString<PlaybackStateDto>(
            """{"state":"stopped","lifecycle":"stopped","track_id":null,
                "current_track":null,"duration_ms":null,"current_index":null,
                "current_item_id":null,"muted":true,"previous_volume":37,
                "queue_id":"q","queue_version":9,"server_boot_id":"boot"}""",
        )
        assertEquals("stopped", dto.effectiveState)
        assertEquals("", dto.effectiveTrackId)
        assertNull(dto.currentTrack)
        assertNull(dto.durationMs)
        assertEquals(0L, dto.effectiveDuration)
        assertEquals(37, dto.previousVolume)
        assertTrue(dto.effectiveMuted)
        assertEquals(9L, dto.queueVersion)
    }

    @Test
    fun `reorder carries the full permutation and preconditions`() {
        val request = QueueReorderRequest(
            itemIds = listOf("b", "a"),
            queueId = "q",
            expectedQueueVersion = 44,
            serverBootId = "boot",
        )
        val obj = json.parseToJsonElement(json.encodeToString(QueueReorderRequest.serializer(), request))
            .jsonObject
        assertEquals(listOf("b", "a"), obj["item_ids"]?.let {
            it.toString().replace("[", "").replace("]", "").replace("\"", "").split(",")
        })
        assertEquals(44L, obj["expected_queue_version"]?.jsonPrimitive?.content?.toLong())
    }
}
