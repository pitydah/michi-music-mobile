package org.michimusic.link

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.link.dto.UI9QueueRevision
import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.link.home.VerifiedHomeSession

@OptIn(MichiTestOnly::class)
class UI9VersionedQueueWireTest {
    private val revision = UI9QueueRevision("boot", "queue", 7, listOf("item1", "item2"), listOf("song", "song"))
    private fun verifiedHomeSession() = VerifiedHomeSession(
        homeId = "h".repeat(43),
        serverMichiId = "s".repeat(43),
        clientMichiId = "mobile_1",
        sessionToken = "michi_home_test_token_0123456789",
        expiresInSeconds = 60,
        challengeId = "550e8400-e29b-41d4-a716-446655440111",
        serverMembership = HomeMembershipDto(
            homeId = "h".repeat(43), deviceMichiId = "s".repeat(43),
            devicePublicKey = "p".repeat(43), deviceType = "server",
            roles = listOf("music_server"), issuedAt = "2026-11-18T12:00:00Z",
            serial = 1, signature = "x".repeat(86),
        ),
    )

    private fun client(engine: MockEngine) = LinkClient.createForTest(
        baseUrl = "https://127.0.0.1:7331", deviceToken = "test_tok", clientDeviceId = "mobile_1",
        httpClient = HttpClient(engine) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } },
        assumePinnedAirCatForTest = true,
    ).also {
        it.homeAnchorRequired = true
        it.acceptVerifiedHomeSession(verifiedHomeSession())
    }

    @Test fun removeSendsExactOccurrenceAndAllPreconditions() = runTest {
        var calls = 0
        val c = client(MockEngine { request ->
            calls++
            assertEquals(HttpMethod.Delete, request.method)
            assertEquals("/api/v1/queue/items/item2", request.url.encodedPath)
            assertEquals("queue", request.url.parameters["queue_id"])
            assertEquals("7", request.url.parameters["expected_queue_version"])
            assertEquals("boot", request.url.parameters["server_boot_id"])
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        assertTrue(c.ui9RemoveQueueOccurrence(revision, 1).isSuccess)
        assertEquals(1, calls)
    }

    @Test fun reorderSendsOccurrencePermutationNotTrackIdsOrIndices() = runTest {
        val c = client(MockEngine { request ->
            assertEquals(HttpMethod.Put, request.method)
            assertEquals("/api/v1/queue/reorder", request.url.encodedPath)
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals(listOf("item2", "item1"), body.getValue("item_ids").jsonArray.map { it.jsonPrimitive.content })
            assertEquals("queue", body.getValue("queue_id").jsonPrimitive.content)
            assertEquals(7L, body.getValue("expected_queue_version").jsonPrimitive.long)
            assertEquals("boot", body.getValue("server_boot_id").jsonPrimitive.content)
            assertFalse("from_index" in body)
            assertFalse("to_index" in body)
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        assertTrue(c.ui9ReorderQueueOccurrences(revision, listOf("item2", "item1")).isSuccess)
    }

    @Test fun addNextPreservesDuplicateTracksAndConflictNeverRetries() = runTest {
        var calls = 0
        val c = client(MockEngine { request ->
            calls++
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/queue/items", request.url.encodedPath)
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals(listOf("song", "song"), body.getValue("track_ids").jsonArray.map { it.jsonPrimitive.content })
            assertEquals("next", body.getValue("position").jsonPrimitive.content)
            assertEquals("item2", body.getValue("after_item_id").jsonPrimitive.content)
            assertEquals("queue", body.getValue("queue_id").jsonPrimitive.content)
            assertEquals(7L, body.getValue("expected_queue_version").jsonPrimitive.long)
            assertEquals("boot", body.getValue("server_boot_id").jsonPrimitive.content)
            respond("{}", HttpStatusCode.Conflict, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        assertTrue(c.ui9InsertQueueOccurrences(revision, listOf("song", "song"), true, "item2").isFailure)
        assertEquals(1, calls)
    }
    @Test fun clearUsesOneDeleteWithAllPreconditions() = runTest {
        var calls = 0
        val c = client(MockEngine { request ->
            calls++
            assertEquals(HttpMethod.Delete, request.method)
            assertEquals("/api/v1/queue/queue", request.url.encodedPath)
            assertEquals("queue", request.url.parameters["queue_id"])
            assertEquals("7", request.url.parameters["expected_queue_version"])
            assertEquals("boot", request.url.parameters["server_boot_id"])
            respond("""{"status":"deleted","queue_id":"queue","queue_version":8,"server_boot_id":"boot"}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        assertEquals(8L, c.ui9ClearQueueRevision(revision).getOrThrow().version)
        assertEquals(1, calls)
    }
    @Test fun explicitJumpSendsPositionAndRejectsMismatchedReceipt() = runTest {
        var calls = 0
        val c = client(MockEngine { request ->
            calls++
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/queue/jump", request.url.encodedPath)
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals("item2", body.getValue("queue_item_id").jsonPrimitive.content)
            assertEquals(500L, body.getValue("position_ms").jsonPrimitive.long)
            assertEquals(7L, body.getValue("expected_queue_version").jsonPrimitive.long)
            respond("""{"status":"ok","queue_id":"queue","queue_item_id":"item1","track_id":"song","index":1,"position_ms":500,"queue_version":8,"server_boot_id":"boot"}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        assertTrue(c.ui9JumpQueueRevision(revision, 1, 500L).isFailure)
        assertEquals(1, calls)
    }
    @Test fun transferUsesCanonicalAcceptedAndRevisionZero() = runTest {
        val c = client(MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/queue/transfer", request.url.encodedPath)
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals(0L, body.getValue("expected_queue_version").jsonPrimitive.long)
            assertEquals("boot", body.getValue("server_boot_id").jsonPrimitive.content)
            respond("""{"accepted":true,"session_id":"session","queue_id":"queue","queue_version":1,"server_boot_id":"boot","item_ids":["new"],"current_index":0,"position_ms":0}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val ack = c.transferQueue(org.michimusic.link.dto.QueueTransferRequest(listOf("song"), 0, 0, "mobile", "queue", 0, "boot")).getOrThrow()
        assertEquals(true, ack.accepted)
        assertEquals(listOf("new"), ack.itemIds)
    }
    @Test fun canonicalIdleStateDecodesNullsAndVersionZero() = runTest {
        val c = client(MockEngine { _ ->
            respond("""{"state":"stopped","playing":false,"track_id":null,"duration_ms":null,"queue_id":"queue","queue_version":0,"server_boot_id":"boot","current_index":null,"current_item_id":null}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val state = c.getPlaybackState().getOrThrow()
        assertEquals(0L, state.ui9QueueVersion)
        assertEquals("boot", state.ui9ServerBootId)
        assertEquals("", state.trackId)
        assertNull(state.ui9CurrentItemId)
    }

    @Test fun playbackStateProjectsExplicitFieldEvidenceAndCanonicalIndex() = runTest {
        val c = client(MockEngine { _ ->
            respond("""{"state":"playing","playing":true,"shuffle_enabled":false,"shuffle":false,"repeat_mode":"all","repeat":"all","current_index":0,"current_item_id":"item1","queue_version":0,"server_boot_id":"boot","track_id":"song"}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val state = c.getPlaybackState().getOrThrow()
        assertEquals(true, state.ui9Fields?.playing)
        assertEquals(false, state.ui9Fields?.shuffle)
        assertEquals(2, state.ui9Fields?.repeat)
        assertEquals(0, state.ui9CurrentIndex)
        assertEquals(0L, state.ui9QueueVersion)
        assertEquals("item1", state.ui9CurrentItemId)
    }

    @Test fun playbackStateNeverBorrowsEvidenceFromAbsentOrConflictingFields() = runTest {
        val absent = client(MockEngine { _ ->
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }).getPlaybackState().getOrThrow()
        assertNull(absent.ui9Fields)
        assertNull(absent.ui9CurrentIndex)

        val conflict = client(MockEngine { _ ->
            respond("""{"state":"playing","playing":false,"shuffle_enabled":true,"shuffle":false,"repeat_mode":"off","repeat":"all"}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }).getPlaybackState().getOrThrow()
        assertNull(conflict.ui9Fields)
    }

    @Test fun emptyQueueStillCarriesAnExplicitRevision() = runTest {
        val c = client(MockEngine { _ ->
            respond("""{"queue_id":"queue","queue_version":0,"server_boot_id":"boot","items":[],"current_index":null,"current_item_id":null}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val queue = c.getQueue().getOrThrow()
        assertNotNull(queue.ui9Revision)
        assertEquals("queue", queue.ui9Revision?.queueId)
        assertEquals("boot", queue.ui9Revision?.bootId)
        assertEquals(0L, queue.ui9Revision?.version)
        assertTrue(queue.ui9Revision?.itemIds?.isEmpty() == true)
        assertNull(queue.ui9CurrentItemId)
    }

    @Test fun queueRevisionRequiresExactPositionsAndCurrentOccurrenceIdentity() = runTest {
        val c = client(MockEngine { _ ->
            respond("""{"queue_id":"queue","queue_version":4,"server_boot_id":"boot","current_index":0,"current_item_id":"item-1","current_track_id":"song-1","items":[{"id":"item-0","track_id":"song-0","position":1},{"id":"item-1","track_id":"song-1","position":0}]}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val queue = c.getQueue().getOrThrow()
        assertNull(queue.ui9Revision)
        assertEquals(listOf("item-0", "item-1"), queue.itemIds)
        assertNull(queue.ui9CurrentItemId)
    }

    @Test fun queueRevisionRejectsDegradedOrContradictoryCurrentTrack() = runTest {
        val degraded = client(MockEngine { _ ->
            respond("""{"queue_id":"queue","queue_version":4,"server_boot_id":"boot","queue_degraded":true,"items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":0,"current_item_id":"item-0"}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }).getQueue().getOrThrow()
        assertNull(degraded.ui9Revision)
        assertEquals(listOf("item-0"), degraded.itemIds)

        val contradictory = client(MockEngine { _ ->
            respond("""{"queue_id":"queue","queue_version":4,"server_boot_id":"boot","items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":0,"current_item_id":"item-0","current_track_id":"other"}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }).getQueue().getOrThrow()
        assertNull(contradictory.ui9Revision)
        assertEquals("item-0", contradictory.ui9CurrentItemId)
    }

    @Test fun canonicalQueueWithoutVersionNeverManufacturesModernZeroOrLegacyFallback() = runTest {
        val c = client(MockEngine { _ ->
            respond("""{"queue_id":"queue","server_boot_id":"boot","items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":0}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val queue = c.getQueue().getOrThrow()
        assertFalse(queue.ui9QueueVersionPresent)
        assertFalse(queue.ui9QueueVersionValid)
        assertNull(queue.ui9Revision)
        assertEquals(-1L, queue.queueVersion)
        assertEquals(listOf("item-0"), queue.itemIds)
    }

    @Test fun malformedQueueVersionNeverFallsBackToLegacyOrManufacturesEvidence() = runTest {
        val c = client(MockEngine { _ ->
            respond(
                """{"queue_id":"queue","server_boot_id":"boot","queue_version":"7","items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":0}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        })
        val result = c.getQueue()
        assertTrue("A malformed modern queue_version must fail closed", result.isFailure)
    }

    @Test fun malformedPlaybackQueueVersionIsAContractError() = runTest {
        val c = client(MockEngine { _ ->
            respond(
                """{"state":"paused","queue_version":"7","server_boot_id":"boot"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        })
        val result = c.getPlaybackState()
        assertTrue("A malformed playback queue_version must fail closed", result.isFailure)
    }

    @Test fun malformedPlaybackCurrentIndexIsAContractError() = runTest {
        val c = client(MockEngine { _ ->
            respond(
                """{"state":"paused","queue_version":1,"current_index":"0"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        })
        val result = c.getPlaybackState()
        assertTrue("A malformed playback current_index must fail closed", result.isFailure)
    }

    @Test fun malformedQueueCurrentIndexIsAContractError() = runTest {
        val c = client(MockEngine { _ ->
            respond(
                """{"queue_id":"queue","queue_version":1,"server_boot_id":"boot","items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":"0"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        })
        val result = c.getQueue()
        assertTrue("A malformed queue current_index must fail closed", result.isFailure)
    }

    @Test fun everyMalformedModernQueueVersionFailsClosed() = runTest {
        val bodies = listOf(
            "7.5", "true", "[]", "{}", "\"7\"", "-1", "9223372036854775808",
        )
        bodies.forEach { version ->
            val c = client(MockEngine { _ ->
                respond(
                    """{"queue_id":"queue","server_boot_id":"boot","queue_version":$version,"items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":0}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            })
            assertTrue("queue_version=$version must fail closed", c.getQueue().isFailure)
            c.close()
        }
    }

    @Test fun contradictoryQueueIndexNeverProducesARevisionOrLegacyAuthorization() = runTest {
        val bodies = listOf(
            """{"queue_id":"queue","server_boot_id":"boot","queue_version":1,"items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":-2}""",
            """{"queue_id":"queue","server_boot_id":"boot","queue_version":1,"items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":9}""",
            """{"queue_id":"queue","server_boot_id":"boot","queue_version":1,"items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":1.5}""",
            """{"queue_id":"queue","server_boot_id":"boot","queue_version":1,"items":[{"id":"item-0","track_id":"song-0","position":0}],"current_index":true}""",
        )
        bodies.forEach { body ->
            val c = client(MockEngine { _ ->
                respond(body, HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
            })
            val result = c.getQueue()
            val malformedType = "1.5" in body || "true" in body
            if (malformedType) {
                assertTrue("malformed current_index must fail closed", result.isFailure)
            } else {
                val queue = result.getOrThrow()
                assertNull("contradictory queue index cannot authorize a revision", queue.ui9Revision)
                assertEquals(listOf("item-0"), queue.itemIds)
            }
            c.close()
        }
    }

    @Test fun explicitHostPlayUsesCanonicalTrackAndPositionNotLegacyCommand() = runTest {
        val c = client(MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/playback/control", request.url.encodedPath)
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals("play", body.getValue("command").jsonPrimitive.content)
            assertEquals("song", body.getValue("track_id").jsonPrimitive.content)
            assertEquals(42L, body.getValue("position_ms").jsonPrimitive.long)
            assertFalse(body.containsKey("value"))
            respond("""{"status":"accepted","lifecycle":"preparing"}""", HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        assertTrue(c.ui9PlayExplicitHostTrack("song", 42L).isSuccess)
    }

}
