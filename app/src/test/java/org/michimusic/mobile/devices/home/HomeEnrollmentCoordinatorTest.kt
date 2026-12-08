@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.mobile.devices.home

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.LinkClient
import org.michimusic.link.home.HomeAuthTranscript
import org.michimusic.link.home.HomeEd25519
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor

class HomeEnrollmentCoordinatorTest {

    private val seed = ByteArray(32) { 0x33 }
    private val clientMichiId = "rz2gnw8LRcZPMln7OHAknoEL5Dg8TFyJ7utfFKJyPlE"
    private val clientPublicKey = "F8t5-ytBIPKx7GXkGY1uCLKOgT_rAeSkAIObheGAgM4"
    private val homeId = "SniHfEoJJvxdXLKCu0XBHISJsgL-GJD6DGWT5hkrn3U"
    private val rootKey = "0EqyMnQrtKs6E2i9RhXk5tAiSrcaAWuvhSCjMsl3hzc"
    private val serverMichiId = "NKN0pxzkWmTO9G3q4UWDq0oXVPjjU5tE80bIE4RIUcM"
    private val serverPublicKey = "oJql9HpnWYAv-VX43C0qFKXJnSO-l_hkEn_5ODRVpPA"
    private val challengeId = "550e8400-e29b-41d4-a716-446655440099"
    private val authChallengeId = "550e8400-e29b-41d4-a716-446655440111"
    private val nonce = "VFfZjzw8JeAM7-RFiTSrMA"
    private val authNonce = "WnBfQ2hhbGxlbmdlTm9uY2VfMTIzNDU2"
    private val sessionToken = "michi_home_deterministic_golden_token_v1"

    private val membership = """
        {"version":1,"home_id":"$homeId","device_michi_id":"$clientMichiId",
         "device_public_key":"$clientPublicKey","device_type":"mobile",
         "roles":["mobile_player","remote_controller","sync_client"],
         "issued_at":"2026-11-18T12:00:00Z","serial":2,
         "signature":"pKaiBn7O5Cxm3cgWE-d7q8a0kFFXqMF2oax4yffpXH-LoM45H4Rpp4QLEokCe8HhIqdFFZNGCfFGJAEgDfSGDw"}
    """.trimIndent()

    private val serverMembership = """
        {"version":1,"home_id":"$homeId","device_michi_id":"$serverMichiId",
         "device_public_key":"$serverPublicKey","device_type":"server",
         "roles":["music_server","library_host","playback_host"],
         "issued_at":"2026-11-18T12:00:00Z","serial":1,
         "signature":"UIMvNv9CSFkAtskUZzhkmvbziWulUYULzskcDecTG4QFPzvY9OQi5uyDEw3Mp0ohIOwopbIIL90d8LyTe9BMBQ"}
    """.trimIndent()

    private val anchor = AirCatHomeAnchor(
        homeId = homeId,
        authorityMichiId = homeId,
        authorityPublicKeyBase64Url = rootKey,
        sourceMichiId = serverMichiId,
        tlsSpkiSha256 = "sha256/" + "A".repeat(44),
        pinnedBaseUrl = "https://home.example:7443",
    )

    private val signer = object : MichiSigner {
        private val key = Ed25519PrivateKeyParameters(seed, 0)
        override val publicKeyBase64Url = clientPublicKey
        override val michiId = clientMichiId
        override fun signCanonicalPayload(payload: ByteArray): String = HomeEd25519.sign(key, payload)
    }

    private fun headers() = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private fun client(engine: MockEngine): LinkClient = LinkClient.createForTest(
        baseUrl = "https://home.example:7443",
        clientDeviceId = clientMichiId,
        httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        },
        assumePinnedAirCatForTest = true,
    )

    private fun fake() = FakePersistence()

    @Test
    fun `request enrollment signs canonical pop and persists only pending state`() = runTest {
        var requestBody = ""
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/home/enrollment/challenge" -> respond(
                    """{"challenge_id":"$challengeId","challenge_nonce":"$nonce",
                       "home_id":"$homeId","server_michi_id":"$serverMichiId",
                       "server_public_key":"$serverPublicKey","expires_in":120}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/home/enrollment/request" -> {
                    requestBody = request.body.toByteArray().decodeToString()
                    respond(
                        """{"request_id":"550e8400-e29b-41d4-a716-446655440099",
                           "status":"pending","home_id":"$homeId","client_michi_id":"$clientMichiId",
                           "expires_at":"2026-11-18T12:10:00Z",
                           "claim_token":"claim-token-0123456789abcdef"}""",
                        HttpStatusCode.Accepted, headers(),
                    )
                }
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val store = fake()
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.requestEnrollment(anchor, "Pixel de Cristian")
        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.Outcome.Pending)
        assertEquals(challengeId, (outcome as HomeEnrollmentCoordinator.Outcome.Pending).requestId)
        assertEquals(1, store.pending.size)
        assertTrue(store.memberships.isEmpty())
        assertTrue(requestBody.contains("\"client_signature\":\"aPjc7KhYzS5WiexMph2QLGAtZkGEmZDw62i1Xip203XgSYlZpaFcsHxkZ_5iBp25yatLRlQ4T0ptaguS925FDQ\""))
        assertTrue(requestBody.contains("\"device_type\":\"mobile\""))
        assertTrue(requestBody.contains("\"requested_roles\":[\"mobile_player\",\"remote_controller\",\"sync_client\"]"))
    }

    @Test
    fun `approved status verifies membership against the QR root before persisting`() = runTest {
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        var calls = 0
        val engine = MockEngine {
            calls++
            val status = if (calls == 1) "pending" else "approved"
            val approvedFields = if (status == "approved")
                ""","home_root_public_key":"$rootKey","membership":$membership""" else ""
            respond(
                """{"request_id":"$challengeId","status":"$status","home_id":"$homeId"$approvedFields}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        assertTrue(coordinator.refreshEnrollment(anchor) is HomeEnrollmentCoordinator.Outcome.Pending)
        val approved = coordinator.refreshEnrollment(anchor)
        assertTrue("unexpected $approved", approved is HomeEnrollmentCoordinator.Outcome.EnrolledOffline)
        assertEquals(clientMichiId, store.memberships[homeId]?.membership?.deviceMichiId)
        assertNull(store.pending[homeId])
    }

    @Test
    fun `tampered membership is never persisted`() = runTest {
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val tampered = membership.replace(
            "pKaiBn7O5Cxm3cgWE-d7q8a0kFFXqMF2oax4yffpXH-LoM45H4Rpp4QLEokCe8HhIqdFFZNGCfFGJAEgDfSGDw",
            "A".repeat(86),
        )
        val engine = MockEngine {
            respond(
                """{"request_id":"$challengeId","status":"approved","home_id":"$homeId",
                    "home_root_public_key":"$rootKey","membership":$tampered}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.refreshEnrollment(anchor)
        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.Outcome.Failure)
        assertEquals("INVALID_MEMBERSHIP", (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code)
        assertTrue(store.memberships.isEmpty())
    }

    @Test
    fun `root key rotation without a fresh QR fails closed`() = runTest {
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val engine = MockEngine {
            respond(
                """{"request_id":"$challengeId","status":"approved","home_id":"$homeId",
                    "home_root_public_key":"$serverPublicKey","membership":$membership}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.refreshEnrollment(anchor)
        assertEquals(
            "ROOT_KEY_CHANGED",
            (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code,
        )
        assertTrue(store.memberships.isEmpty())
    }

    @Test
    fun `authenticate publishes token only after server membership and signature verify`() = runTest {
        val store = fake()
        store.saveMembership(
            HomeMembershipStore.MembershipRecord(
                homeId, serverMichiId,
                Json.decodeFromString(membership), 1L,
            ),
        )
        val serverSignature = "9dc8fk0sVb3TdZdqElA72asiPDhAW8tDcz7HbnlnLtxoV4-K_SUvEp6GCca5yotTK7TewjYeP_0FBb9W2wLjAw"
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> respond(
                    """{"session_token":"$sessionToken","token_type":"Bearer","expires_in":3600,
                       "server_michi_id":"$serverMichiId","server_membership":$serverMembership,
                       "server_signature":"$serverSignature"}""",
                    HttpStatusCode.OK, headers(),
                )
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val sessionClient = client(engine)
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.authenticate(anchor, sessionClient)
        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.AuthOutcome.Authenticated)
        assertTrue(sessionClient.isHomeSessionValid())
        sessionClient.close()
    }

    @Test
    fun `hostile server confirmation cannot publish a token`() = runTest {
        val store = fake()
        store.saveMembership(
            HomeMembershipStore.MembershipRecord(
                homeId, serverMichiId,
                Json.decodeFromString(membership), 1L,
            ),
        )
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                else -> respond(
                    """{"session_token":"$sessionToken","token_type":"Bearer","expires_in":3600,
                       "server_michi_id":"$serverMichiId","server_membership":$serverMembership,
                       "server_signature":"${"A".repeat(86)}"}""",
                    HttpStatusCode.OK, headers(),
                )
            }
        }
        val sessionClient = client(engine)
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.authenticate(anchor, sessionClient)
        assertEquals(
            "SERVER_AUTH_REJECTED",
            (outcome as HomeEnrollmentCoordinator.AuthOutcome.Failure).code,
        )
        assertTrue(!sessionClient.isHomeSessionValid())
        sessionClient.close()
    }

    @Test
    fun `expired enrollment clears the pending claim`() = runTest {
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val engine = MockEngine {
            respond(
                """{"request_id":"$challengeId","status":"expired","home_id":"$homeId"}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.refreshEnrollment(anchor)
        assertEquals("expired", (outcome as HomeEnrollmentCoordinator.Outcome.Rejected).status)
        assertTrue(store.pending.isEmpty())
    }

    @Test
    fun `missing enrollment status is recorded as an expired terminal`() = runTest {
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val engine = MockEngine {
            respond(
                """{"error":{"code":"ENROLLMENT_NOT_FOUND","message":"gone","details":{}}}""",
                HttpStatusCode.NotFound, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store, { 0L }) { _, _, _ ->
            client(engine)
        }

        val outcome = coordinator.refreshEnrollment(anchor)

        assertEquals("expired", (outcome as HomeEnrollmentCoordinator.Outcome.Rejected).status)
        assertNull(store.pending[homeId])
        assertEquals("expired", store.outcomes[homeId]?.status)
        assertEquals(challengeId, store.outcomes[homeId]?.requestId)
    }

    @Test
    fun `a rejected request is persisted after the pending row is cleared`() = runTest {
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val engine = MockEngine {
            respond(
                """{"request_id":"$challengeId","status":"rejected","home_id":"$homeId"}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.refreshEnrollment(anchor)
        assertEquals("rejected", (outcome as HomeEnrollmentCoordinator.Outcome.Rejected).status)
        assertNull(store.pending[homeId])
        assertTrue(store.memberships.isEmpty())
        assertEquals("rejected", store.outcomes[homeId]?.status)
    }

    @Test
    fun `approval written by a previous process is consumed by a restarted coordinator`() = runTest {
        // Simulates: request while the app was open, kill the process, admin
        // approves in WebUI, app restarts and polls the persisted pending row.
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val engine = MockEngine {
            respond(
                """{"request_id":"$challengeId","status":"approved","home_id":"$homeId",
                    "home_root_public_key":"$rootKey","membership":$membership}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val restarted = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = restarted.refreshEnrollment(anchor)
        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.Outcome.EnrolledOffline)
        assertEquals(clientMichiId, store.memberships[homeId]?.membership?.deviceMichiId)
        assertNull(store.pending[homeId])
    }

    @Test
    fun `pending persistence failure never reports a resumable request`() = runTest {
        val store = fake().apply { failPendingWrites = true }
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/home/enrollment/challenge" -> respond(
                    """{"challenge_id":"$challengeId","challenge_nonce":"$nonce",
                       "home_id":"$homeId","server_michi_id":"$serverMichiId",
                       "server_public_key":"$serverPublicKey","expires_in":120}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/home/enrollment/request" -> respond(
                    """{"request_id":"550e8400-e29b-41d4-a716-446655440099",
                       "status":"pending","home_id":"$homeId","client_michi_id":"$clientMichiId",
                       "expires_at":"2026-11-18T12:10:00Z",
                       "claim_token":"claim-token-0123456789abcdef"}""",
                    HttpStatusCode.Accepted, headers(),
                )
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.requestEnrollment(anchor, "Pixel de Cristian")
        assertEquals(
            "PENDING_PERSISTENCE_FAILED",
            (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code,
        )
        assertTrue(store.pending.isEmpty())
        assertTrue(store.memberships.isEmpty())
    }

    @Test
    fun `membership persistence failure never publishes a session or drops pending`() = runTest {
        val store = fake().apply {
            failMembershipWrites = true
            savePending(
                HomeMembershipStore.PendingEnrollment(
                    challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                    "Pixel", listOf("mobile_player"), "", 1L,
                ),
            )
        }
        val engine = MockEngine {
            respond(
                """{"request_id":"$challengeId","status":"approved","home_id":"$homeId",
                    "home_root_public_key":"$rootKey","membership":$membership}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.refreshEnrollment(anchor)
        assertEquals(
            "MEMBERSHIP_PERSISTENCE_FAILED",
            (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code,
        )
        assertTrue(store.memberships.isEmpty())
        assertTrue(store.pending.containsKey(homeId))
    }

    @Test
    fun `late approval cannot overwrite a newer membership or outcome`() = runTest {
        val store = fake()
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val newerMembership = Json.decodeFromString<org.michimusic.link.home.HomeMembershipDto>(membership)
            .copy(serial = 3, roles = listOf("mobile_player"))
        val newerRecord = HomeMembershipStore.MembershipRecord(
            homeId = homeId,
            sourceMichiId = serverMichiId,
            membership = newerMembership,
            storedAtMillis = 2L,
            enrollmentRequestId = "newer-request",
            sequence = 20L,
        )
        val engine = MockEngine {
            // A concurrent newer enrollment completes while the old status
            // response is still in flight. Its pending row is cleared and its
            // membership/outcome are durable before the late N response arrives.
            store.memberships[homeId] = newerRecord
            store.outcomes[homeId] = HomeMembershipStore.LastEnrollmentOutcome(
                homeId = homeId,
                status = "approved",
                storedAtMillis = 3L,
                sequence = 21L,
            )
            store.pending.remove(homeId)
            respond(
                """{"request_id":"$challengeId","status":"approved","home_id":"$homeId",
                    "home_root_public_key":"$rootKey","membership":$membership}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
        val outcome = coordinator.refreshEnrollment(anchor)

        assertEquals(
            "ENROLLMENT_SUPERSEDED",
            (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code,
        )
        assertEquals("newer-request", store.memberships[homeId]?.enrollmentRequestId)
        assertEquals(20L, store.memberships[homeId]?.sequence)
        assertEquals("approved", store.outcomes[homeId]?.status)
    }

    @Test
    fun `late rejection of P1 never overwrites the newer P2 pending or outcome`() = runTest {
        val store = fake()
        val newerRequestId = "550e8400-e29b-41d4-a716-446655440222"
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
                "Pixel", listOf("mobile_player"), "", 1L,
            ),
        )
        val newerPending = HomeMembershipStore.PendingEnrollment(
            newerRequestId, "claim-token-0123456789abcdef", homeId, serverMichiId,
            "Pixel", listOf("mobile_player"), "2026-11-18T12:20:00Z", 2L,
        )
        val newerOutcome = HomeMembershipStore.LastEnrollmentOutcome(
            homeId = homeId,
            status = "approved",
            storedAtMillis = 5L,
            requestId = newerRequestId,
            sequence = 9L,
        )
        val engine = MockEngine {
            // P2 is created and resolved while P1's status response is in flight.
            store.savePending(newerPending)
            store.outcomes[homeId] = newerOutcome
            respond(
                """{"request_id":"$challengeId","status":"rejected","home_id":"$homeId"}""",
                HttpStatusCode.OK, headers(),
            )
        }
        val coordinator = HomeEnrollmentCoordinator({ signer }, store, { 0L }) { _, _, _ ->
            client(engine)
        }

        val outcome = coordinator.refreshEnrollment(anchor)

        assertEquals(newerRequestId, store.pending[homeId]?.requestId)
        assertEquals(newerOutcome, store.outcomes[homeId])
        assertTrue(store.memberships.isEmpty())
        when (outcome) {
            is HomeEnrollmentCoordinator.Outcome.Pending ->
                assertEquals(newerRequestId, outcome.requestId)
            is HomeEnrollmentCoordinator.Outcome.Failure ->
                assertEquals("ENROLLMENT_SUPERSEDED", outcome.code)
            else -> throw AssertionError("stale terminal result published: $outcome")
        }
    }

    @Test
    fun `invalid anchor fails security validation before missing pending request`() = runTest {
        val store = fake()
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.NotFound, headers())
        }
        val invalidAnchor = anchor.copy(tlsSpkiSha256 = "sha256/not-a-valid-pin")

        val outcome = HomeEnrollmentCoordinator({ signer }, store) { _, _, _ -> client(engine) }
            .refreshEnrollment(invalidAnchor)

        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.Outcome.Failure)
        assertEquals(
            "INVALID_ANCHOR",
            (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code,
        )
        assertEquals(0, calls)
        assertTrue(store.pending.isEmpty())
    }

    @Test
    fun `live pending request is reused without a second network request`() = runTest {
        val store = fake()
        val pending = HomeMembershipStore.PendingEnrollment(
            challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
            "Pixel", listOf("mobile_player", "remote_controller", "sync_client"),
            "2026-11-18T12:10:00Z", 1L,
        )
        store.savePending(pending)
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.InternalServerError, headers())
        }

        val diagnostics = mutableListOf<String>()
        org.michimusic.mobile.diagnostics.PairingDiagnostics.setSinkForTest { diagnostics += it }
        val outcome = HomeEnrollmentCoordinator({ signer }, store, { 1_000L }) { _, _, _ ->
            client(engine)
        }.requestEnrollment(anchor, "Pixel")
        org.michimusic.mobile.diagnostics.PairingDiagnostics.resetSink()

        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.Outcome.Pending)
        assertEquals(challengeId, (outcome as HomeEnrollmentCoordinator.Outcome.Pending).requestId)
        assertTrue((outcome as HomeEnrollmentCoordinator.Outcome.Pending).reused)
        assertTrue(diagnostics.any { "phase=HOME_REQUEST_REUSED" in it && "result=COMPLETED" in it })
        assertFalse(diagnostics.any { "phase=HOME_REQUEST_SENT" in it })
        assertEquals(0, calls)
        assertEquals(1, store.pending.size)
        assertEquals(challengeId, store.pending[homeId]?.requestId)
    }

    @Test
    fun `recovery keeps a corrupt certificate distinct from an absent one`() = runTest {
        val store = fake()
        store.membershipReadOverride = MembershipRead.Corrupt

        val recovery = HomeEnrollmentCoordinator({ signer }, store).recoveryState(anchor)

        assertTrue("unexpected $recovery", recovery is HomeEnrollmentRecovery.Corrupt)
        assertTrue(store.memberships.isEmpty())
        assertTrue(store.pending.isEmpty())
    }

    @Test
    fun `recovery reports unavailable storage instead of recommending a re-link`() = runTest {
        val store = fake()
        store.membershipReadOverride = MembershipRead.StorageUnavailable

        val recovery = HomeEnrollmentCoordinator({ signer }, store).recoveryState(anchor)

        assertTrue("unexpected $recovery", recovery is HomeEnrollmentRecovery.StorageUnavailable)
        assertTrue(store.memberships.isEmpty())
        assertTrue(store.pending.isEmpty())
    }

    @Test
    fun `recovery rejects a certificate issued to another device identity`() = runTest {
        val store = fake()
        val stored = HomeMembershipStore.MembershipRecord(
            homeId = homeId,
            sourceMichiId = serverMichiId,
            membership = Json.decodeFromString<org.michimusic.link.home.HomeMembershipDto>(membership)
                .copy(deviceMichiId = "Z".repeat(43)),
            storedAtMillis = 1L,
            enrollmentRequestId = challengeId,
            sequence = 1L,
        )
        store.memberships[homeId] = stored

        val recovery = HomeEnrollmentCoordinator({ signer }, store).recoveryState(anchor)

        assertTrue("unexpected $recovery", recovery is HomeEnrollmentRecovery.IdentityMismatch)
        assertEquals(stored, store.memberships[homeId])
    }

    @Test
    fun `recovery reports a live pending request by id`() = runTest {
        val store = fake()
        store.pending[homeId] = HomeMembershipStore.PendingEnrollment(
            challengeId, "claim-token-0123456789abcdef", homeId, serverMichiId,
            "Pixel", listOf("mobile_player"), "2026-11-18T12:10:00Z", 1L,
        )

        val recovery = HomeEnrollmentCoordinator({ signer }, store, { 1_000L })
            .recoveryState(anchor)

        assertEquals(HomeEnrollmentRecovery.Pending(challengeId), recovery)
    }

    @Test
    fun `an unreadable pending store fails closed before sending a request`() = runTest {
        val store = fake()
        store.pendingReadOverride = PendingRead.StorageUnavailable
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.InternalServerError, headers())
        }

        val outcome = HomeEnrollmentCoordinator({ signer }, store, { 1_000L }) { _, _, _ ->
            client(engine)
        }.requestEnrollment(anchor, "Pixel")

        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.Outcome.Failure)
        assertEquals(
            "MEMBERSHIP_STORE_UNAVAILABLE",
            (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code,
        )
        assertEquals(0, calls)
        assertTrue(store.pending.isEmpty())
    }

    @Test
    fun `a corrupt pending store does not trigger a duplicate request on refresh`() = runTest {
        val store = fake()
        store.pendingReadOverride = PendingRead.Corrupt
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.InternalServerError, headers())
        }

        val outcome = HomeEnrollmentCoordinator({ signer }, store, { 1_000L }) { _, _, _ ->
            client(engine)
        }.refreshEnrollment(anchor)

        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.Outcome.Failure)
        assertEquals(
            "MEMBERSHIP_STORE_CORRUPT",
            (outcome as HomeEnrollmentCoordinator.Outcome.Failure).code,
        )
        assertEquals(0, calls)
    }

    @Test
    fun `a corrupt membership store is not reported as not enrolled`() = runTest {
        val store = fake()
        store.membershipReadOverride = MembershipRead.Corrupt
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.InternalServerError, headers())
        }

        val outcome = HomeEnrollmentCoordinator({ signer }, store)
            .authenticate(anchor, client(engine))

        assertTrue("unexpected $outcome", outcome is HomeEnrollmentCoordinator.AuthOutcome.Failure)
        assertEquals(
            "MEMBERSHIP_STORE_CORRUPT",
            (outcome as HomeEnrollmentCoordinator.AuthOutcome.Failure).code,
        )
        assertEquals(0, calls)
    }

    private class FakePersistence : HomeMembershipPersistence {
        var membershipReadOverride: MembershipRead? = null
        var pendingReadOverride: PendingRead? = null
        val pending = mutableMapOf<String, HomeMembershipStore.PendingEnrollment>()
        val memberships = mutableMapOf<String, HomeMembershipStore.MembershipRecord>()
        val outcomes = mutableMapOf<String, HomeMembershipStore.LastEnrollmentOutcome>()
        var failPendingWrites = false
        var failMembershipWrites = false
        override fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean {
            if (failPendingWrites) return false
            this.pending[pending.homeId] = pending; return true
        }
        override fun savePendingAndResetOutcome(
            pending: HomeMembershipStore.PendingEnrollment,
        ): Boolean = synchronized(this) {
            if (!savePending(pending)) return@synchronized false
            clearLastOutcome(pending.homeId)
            true
        }
        override fun loadPending(homeId: String) = pending[homeId]
        override fun readPendingState(homeId: String): PendingRead =
            pendingReadOverride ?: pending[homeId]?.let { PendingRead.Found(it) }
            ?: PendingRead.Absent
        override fun clearPending(homeId: String): Boolean { pending.remove(homeId); return true }
        override fun clearPendingIf(homeId: String, expectedRequestId: String): Boolean {
            val current = pending[homeId] ?: return false
            if (current.requestId != expectedRequestId) return false
            pending.remove(homeId); return true
        }
        override fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean {
            if (failMembershipWrites) return false
            memberships[record.homeId] = record; return true
        }
        override fun saveMembershipIf(
            homeId: String,
            expectedRequestId: String,
            record: HomeMembershipStore.MembershipRecord,
        ): MembershipWriteResult = synchronized(this) {
            val plan = planMembershipApproval(
                homeId, expectedRequestId, record,
                pending[homeId], memberships[homeId], outcomes[homeId],
            )
            if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
            if (failMembershipWrites) return@synchronized MembershipWriteResult.STORAGE_FAILED
            memberships[homeId] = record
            if (plan.clearPending) pending.remove(homeId)
            if (plan.clearOutcome) outcomes.remove(homeId)
            MembershipWriteResult.SAVED
        }
        override fun saveTerminalEnrollmentIf(
            homeId: String,
            expectedRequestId: String,
            outcome: HomeMembershipStore.LastEnrollmentOutcome,
        ): MembershipWriteResult = synchronized(this) {
            val plan = planTerminalEnrollment(
                homeId, expectedRequestId, outcome,
                pending[homeId], memberships[homeId], outcomes[homeId],
            )
            if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
            if (failMembershipWrites) return@synchronized MembershipWriteResult.STORAGE_FAILED
            if (plan.clearPending) {
                pending.remove(homeId)
                outcomes[homeId] = outcome
            }
            MembershipWriteResult.SAVED
        }
        override fun loadMembership(homeId: String) = memberships[homeId]
        override fun readMembershipState(homeId: String): MembershipRead =
            membershipReadOverride ?: memberships[homeId]?.let { MembershipRead.Found(it) }
            ?: MembershipRead.Absent
        override fun saveLastOutcome(outcome: HomeMembershipStore.LastEnrollmentOutcome): Boolean {
            outcomes[outcome.homeId] = outcome; return true
        }
        override fun loadLastOutcome(homeId: String) = outcomes[homeId]
        override fun clearLastOutcome(homeId: String): Boolean { outcomes.remove(homeId); return true }
        override fun clearMembership(homeId: String): Boolean {
            memberships.remove(homeId); pending.remove(homeId); outcomes.remove(homeId); return true
        }

        override fun clearMembershipIf(
            homeId: String,
            expected: org.michimusic.link.home.HomeMembershipDto,
        ): MembershipClearResult = synchronized(this) {
            val current = memberships[homeId]
            when {
                current == null -> MembershipClearResult.CLEARED
                current.membership != expected -> MembershipClearResult.SUPERSEDED
                else -> {
                    memberships.remove(homeId)
                    pending.remove(homeId)
                    outcomes.remove(homeId)
                    MembershipClearResult.CLEARED
                }
            }
        }
    }
}
