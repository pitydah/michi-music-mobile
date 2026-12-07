@file:OptIn(org.michimusic.link.MichiTestOnly::class)

package org.michimusic.mobile.devices.home

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.LinkClient
import org.michimusic.link.home.HomeEd25519
import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.link.home.MichiIdentityHash
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSessionAuthorityTest {

    private val seed = ByteArray(32) { 0x33 }
    private val clientMichiId = "rz2gnw8LRcZPMln7OHAknoEL5Dg8TFyJ7utfFKJyPlE"
    private val clientPublicKey = "F8t5-ytBIPKx7GXkGY1uCLKOgT_rAeSkAIObheGAgM4"
    private val homeId = "SniHfEoJJvxdXLKCu0XBHISJsgL-GJD6DGWT5hkrn3U"
    private val rootKey = "0EqyMnQrtKs6E2i9RhXk5tAiSrcaAWuvhSCjMsl3hzc"
    private val serverMichiId = "NKN0pxzkWmTO9G3q4UWDq0oXVPjjU5tE80bIE4RIUcM"
    private val serverPublicKey = "oJql9HpnWYAv-VX43C0qFKXJnSO-l_hkEn_5ODRVpPA"
    private val authChallengeId = "550e8400-e29b-41d4-a716-446655440111"
    private val authNonce = "WnBfQ2hhbGxlbmdlTm9uY2VfMTIzNDU2"
    private val token = "michi_home_deterministic_golden_token_v1"
    private val serverSignature =
        "9dc8fk0sVb3TdZdqElA72asiPDhAW8tDcz7HbnlnLtxoV4-K_SUvEp6GCca5yotTK7TewjYeP_0FBb9W2wLjAw"

    private val membership = HomeMembershipDto(
        homeId = homeId,
        deviceMichiId = clientMichiId,
        devicePublicKey = clientPublicKey,
        deviceType = "mobile",
        roles = listOf("mobile_player", "remote_controller", "sync_client"),
        issuedAt = "2026-11-18T12:00:00Z",
        serial = 2,
        signature = "pKaiBn7O5Cxm3cgWE-d7q8a0kFFXqMF2oax4yffpXH-LoM45H4Rpp4QLEokCe8HhIqdFFZNGCfFGJAEgDfSGDw",
    )
    private val serverMembership = HomeMembershipDto(
        homeId = homeId,
        deviceMichiId = serverMichiId,
        devicePublicKey = serverPublicKey,
        deviceType = "server",
        roles = listOf("music_server", "library_host", "playback_host"),
        issuedAt = "2026-11-18T12:00:00Z",
        serial = 1,
        signature = "UIMvNv9CSFkAtskUZzhkmvbziWulUYULzskcDecTG4QFPzvY9OQi5uyDEw3Mp0ohIOwopbIIL90d8LyTe9BMBQ",
    )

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

    private fun authClient(engine: MockEngine): LinkClient = LinkClient.createForTest(
        baseUrl = "https://home.example:7443",
        clientDeviceId = clientMichiId,
        httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        },
        assumePinnedAirCatForTest = true,
    )

    private fun successEngine(counter: () -> Unit = {}): MockEngine = MockEngine { request ->
        when (request.url.encodedPath) {
            "/api/v1/auth/challenge" -> {
                counter()
                respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
            }
            "/api/v1/auth/session" -> respond(
                """{"session_token":"$token","token_type":"Bearer","expires_in":3600,
                   "server_michi_id":"$serverMichiId","server_membership":${json(serverMembership)},
                   "server_signature":"$serverSignature"}""",
                HttpStatusCode.OK, headers(),
            )
            else -> respond("{}", HttpStatusCode.NotFound, headers())
        }
    }

    private fun json(value: HomeMembershipDto): String = Json.encodeToString(HomeMembershipDto.serializer(), value)

    private fun authority(
        engine: MockEngine,
        store: HomeMembershipPersistence,
        now: () -> Long = { 0L },
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = StandardTestDispatcher(),
    ): HomeSessionAuthority {
        val coordinator = HomeEnrollmentCoordinator({ signer }, store)
        return HomeSessionAuthority(
            coordinator = coordinator,
            membershipStore = store,
            identityProvider = { signer },
            clientFactory = { _, _ -> authClient(engine) },
            monotonicClock = now,
            ioDispatcher = dispatcher,
        )
    }

    @Test
    fun `authenticate publishes a verified lease and reuses it without a second challenge`() = runTest {
        var challenges = 0
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine { challenges++ }, store, dispatcher = StandardTestDispatcher(testScheduler))

        val first = authority.ensureAuthenticated(anchor).getOrThrow()
        val second = authority.ensureAuthenticated(anchor).getOrThrow()

        assertEquals(1, challenges)
        assertEquals(first.generation, second.generation)
        assertTrue(first.client.isHomeSessionValid())
        assertEquals(HomeSessionPhase.AUTHENTICATED, authority.state.value.phase)
        assertEquals(setOf("mobile_player", "remote_controller", "sync_client"), first.roles)
    }

    @Test
    fun `two concurrent callers share one single-flight authentication`() = runTest {
        var challenges = 0
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine { challenges++ }, store, dispatcher = StandardTestDispatcher(testScheduler))

        val a = async { authority.ensureAuthenticated(anchor) }
        val b = async { authority.ensureAuthenticated(anchor) }
        assertTrue(a.await().isSuccess)
        assertTrue(b.await().isSuccess)
        assertEquals(1, challenges)
    }

    @Test
    fun `member revoked clears session and persisted membership and cannot resurect`() = runTest {
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                else -> respond(
                    """{"error":{"code":"MEMBER_REVOKED","message":"member is revoked","details":{}}}""",
                    HttpStatusCode.Forbidden, headers(),
                )
            }
        }
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(engine, store, dispatcher = StandardTestDispatcher(testScheduler))

        val first = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBER_REVOKED", (first.exceptionOrNull() as HomeSessionException).code)
        assertNull(store.loadMembership(homeId))
        assertEquals(HomeSessionPhase.REVOKED, authority.state.value.phase)
        val requestsAfterFirst = requests

        val second = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBER_REVOKED", (second.exceptionOrNull() as HomeSessionException).code)
        assertEquals(requestsAfterFirst, requests)
    }

    @Test
    fun `transient revocation store failure backs off instead of storming`() = runTest {
        var now = 1_000L
        var requests = 0
        val engine = MockEngine {
            requests++
            respond(
                """{"error":{"code":"REVOCATION_STORE_UNAVAILABLE","message":"retry","details":{}}}""",
                HttpStatusCode.ServiceUnavailable, headers(),
            )
        }
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(engine, store, now = { now }, dispatcher = StandardTestDispatcher(testScheduler))

        val first = authority.ensureAuthenticated(anchor)
        assertEquals("REVOCATION_STORE_UNAVAILABLE", (first.exceptionOrNull() as HomeSessionException).code)
        val second = authority.ensureAuthenticated(anchor)
        assertEquals("BACKOFF", (second.exceptionOrNull() as HomeSessionException).code)
        assertEquals(1, requests)

        now = 40_000L
        val third = authority.ensureAuthenticated(anchor)
        assertEquals("REVOCATION_STORE_UNAVAILABLE", (third.exceptionOrNull() as HomeSessionException).code)
        assertEquals(2, requests)
    }

    @Test
    fun `invalidate drops the old generation but allows a fresh reauth`() = runTest {
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine(), store, dispatcher = StandardTestDispatcher(testScheduler))
        val first = authority.ensureAuthenticated(anchor).getOrThrow()
        authority.invalidate(homeId, "network changed", clearMembership = false)
        val second = authority.ensureAuthenticated(anchor).getOrThrow()
        assertTrue(second.generation > first.generation)
        assertFalse(second.client === first.client)
        assertTrue(second.client.isHomeSessionValid())
    }

    @Test
    fun `same Home on a different origin or pin never reuses the lease`() = runTest {
        var challenges = 0
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine { challenges++ }, store,
            dispatcher = StandardTestDispatcher(testScheduler))
        val first = authority.ensureAuthenticated(anchor).getOrThrow()
        assertTrue(first.matches(anchor))
        assertTrue(first.client.homeAnchorRequired)
        assertEquals(serverMichiId, first.client.pinnedServerMichiId)

        val moved = anchor.copy(
            pinnedBaseUrl = "https://other-origin.example:7443",
            tlsSpkiSha256 = "sha256/" + "B".repeat(44),
        )
        val second = authority.ensureAuthenticated(moved).getOrThrow()
        assertEquals(2, challenges)
        assertTrue(second.generation > first.generation)
        assertTrue(second.matches(moved))
    }

    @Test
    fun `monotonic expiry forces a fresh authentication not a stale token`() = runTest {
        var challenges = 0
        var now = 1_000L
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine { challenges++ }, store, now = { now },
            dispatcher = StandardTestDispatcher(testScheduler))
        val first = authority.ensureAuthenticated(anchor).getOrThrow()
        now = first.expiresAtMonotonicMs + 1
        val second = authority.ensureAuthenticated(anchor).getOrThrow()
        assertEquals(2, challenges)
        assertTrue(second.generation > first.generation)
    }


    @Test
    fun `a regenerated local identity never inherits the previous Home lease`() = runTest {
        var challenges = 0
        var currentSigner: MichiSigner = signer
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = HomeSessionAuthority(
            coordinator = HomeEnrollmentCoordinator({ currentSigner }, store),
            membershipStore = store,
            identityProvider = { currentSigner },
            clientFactory = { _, _ -> authClient(successEngine { challenges++ }) },
            monotonicClock = { 0L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        assertTrue(authority.ensureAuthenticated(anchor).isSuccess)

        val newSeed = ByteArray(32) { 0x55 }
        val newSigner = object : MichiSigner {
            private val key = Ed25519PrivateKeyParameters(newSeed, 0)
            override val publicKeyBase64Url: String = java.util.Base64.getUrlEncoder()
                .withoutPadding().encodeToString(org.bouncycastle.crypto.params.Ed25519PublicKeyParameters(
                    key.generatePublicKey().encoded, 0,
                ).encoded)
            override val michiId: String = MichiIdentityHash.deriveMichiId(publicKeyBase64Url)!!
            override fun signCanonicalPayload(payload: ByteArray): String = HomeEd25519.sign(key, payload)
        }
        currentSigner = newSigner

        val result = authority.ensureAuthenticated(anchor)
        assertEquals("IDENTITY_CHANGED", (result.exceptionOrNull() as HomeSessionException).code)
        assertNull(authority.currentLease())
        assertEquals(1, challenges)
    }

    @Test
    fun `replaced membership cannot keep a previously published lease`() = runTest {
        var challenges = 0
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine { challenges++ }, store,
            dispatcher = StandardTestDispatcher(testScheduler))
        assertTrue(authority.ensureAuthenticated(anchor).isSuccess)
        store.saveMembership(record().copy(
            membership = membership.copy(deviceMichiId = "other".padEnd(43, 'x')),
        ))

        val result = authority.ensureAuthenticated(anchor)
        val code = (result.exceptionOrNull() as HomeSessionException).code
        assertTrue("unexpected $code", code == "IDENTITY_CHANGED" || code == "NOT_ENROLLED")
        assertNull(authority.currentLease())
        assertEquals(1, challenges)
    }

    @Test
    fun `a stale 401 generation cannot invalidate a newly renewed lease`() = runTest {
        var challenges = 0
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine { challenges++ }, store,
            dispatcher = StandardTestDispatcher(testScheduler))
        val first = authority.ensureAuthenticated(anchor).getOrThrow()
        authority.invalidateIfGeneration(anchor.homeId, first.generation - 1, "old 401")
        assertTrue(authority.currentLease() === first)
        assertEquals(1, challenges)

        authority.invalidateIfGeneration(anchor.homeId, first.generation, "current 401")
        assertNull(authority.currentLease())
        val second = authority.ensureAuthenticated(anchor).getOrThrow()
        assertEquals(2, challenges)
        assertTrue(second.generation > first.generation)
    }

    @Test
    fun `invalidation during authentication cannot publish a stale lease`() = runTest {
        val fakeClient = mockk<LinkClient>(relaxed = true)
        every { fakeClient.isHomeSessionValid(any()) } returns true
        val coordinator = mockk<HomeEnrollmentCoordinator>()
        val gate = CompletableDeferred<Unit>()
        coEvery { coordinator.authenticate(anchor, any()) } coAnswers {
            gate.await()
            HomeEnrollmentCoordinator.AuthOutcome.Authenticated(3600)
        }
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = HomeSessionAuthority(
            coordinator = coordinator,
            membershipStore = store,
            identityProvider = { signer },
            clientFactory = { _, _ -> fakeClient },
            monotonicClock = { 0L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        val pending = async { authority.ensureAuthenticated(anchor) }
        runCurrent()
        authority.invalidate(anchor.homeId, "revocación concurrente", clearMembership = false)
        gate.complete(Unit)
        val result = pending.await()
        assertEquals("STALE_SESSION", (result.exceptionOrNull() as HomeSessionException).code)
        assertNull(authority.currentLease())
        verify(exactly = 1) { fakeClient.close() }
    }

    @Test
    fun `a newer membership serial or role set never reuses the old lease`() = runTest {
        val fakeClient = mockk<LinkClient>(relaxed = true)
        every { fakeClient.isHomeSessionValid(any()) } returns true
        val coordinator = mockk<HomeEnrollmentCoordinator>()
        coEvery { coordinator.authenticate(anchor, any()) } returns
            HomeEnrollmentCoordinator.AuthOutcome.Authenticated(3600)
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = HomeSessionAuthority(
            coordinator = coordinator,
            membershipStore = store,
            identityProvider = { signer },
            clientFactory = { _, _ -> fakeClient },
            monotonicClock = { 0L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val first = authority.ensureAuthenticated(anchor).getOrThrow()
        assertEquals(3, first.roles.size)
        assertEquals(2L, first.membershipSerial)
        coVerify(exactly = 1) { coordinator.authenticate(anchor, any()) }

        store.saveMembership(
            record().copy(
                membership = membership.copy(serial = 3, roles = listOf("mobile_player")),
                storedAtMillis = 2L,
                sequence = 2L,
            ),
        )

        val second = authority.ensureAuthenticated(anchor).getOrThrow()
        assertEquals(setOf("mobile_player"), second.roles)
        assertEquals(3L, second.membershipSerial)
        coVerify(exactly = 2) { coordinator.authenticate(anchor, any()) }
    }

    @Test
    fun `same serial and roles with a different certificate never reuse the lease`() = runTest {
        val fakeClient = mockk<LinkClient>(relaxed = true)
        every { fakeClient.isHomeSessionValid(any()) } returns true
        val coordinator = mockk<HomeEnrollmentCoordinator>()
        coEvery { coordinator.authenticate(anchor, any()) } returns
            HomeEnrollmentCoordinator.AuthOutcome.Authenticated(3600)
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = HomeSessionAuthority(
            coordinator = coordinator,
            membershipStore = store,
            identityProvider = { signer },
            clientFactory = { _, _ -> fakeClient },
            monotonicClock = { 0L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val first = authority.ensureAuthenticated(anchor).getOrThrow()
        coVerify(exactly = 1) { coordinator.authenticate(anchor, any()) }

        // Same serial and roles, but the Home reissued the certificate with a
        // different signed issue time: the old token cannot carry its
        // guarantees even though serial and roles still match.
        store.saveMembership(
            record().copy(
                membership = membership.copy(issuedAt = "2026-11-18T12:00:01Z"),
                storedAtMillis = 2L,
                sequence = 2L,
            ),
        )

        val second = authority.ensureAuthenticated(anchor).getOrThrow()
        coVerify(exactly = 2) { coordinator.authenticate(anchor, any()) }
        assertTrue(second.generation > first.generation)
        assertEquals(2L, second.membershipSerial)
        assertEquals(setOf("mobile_player", "remote_controller", "sync_client"), second.roles)
    }

    @Test
    fun `certificate replaced while the token is in flight is not published`() = runTest {
        val fakeClient = mockk<LinkClient>(relaxed = true)
        every { fakeClient.isHomeSessionValid(any()) } returns true
        val coordinator = mockk<HomeEnrollmentCoordinator>()
        val gate = CompletableDeferred<Unit>()
        coEvery { coordinator.authenticate(anchor, any()) } coAnswers {
            gate.await()
            HomeEnrollmentCoordinator.AuthOutcome.Authenticated(3600)
        }
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = HomeSessionAuthority(
            coordinator = coordinator,
            membershipStore = store,
            identityProvider = { signer },
            clientFactory = { _, _ -> fakeClient },
            monotonicClock = { 0L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val pending = async { authority.ensureAuthenticated(anchor) }
        runCurrent()
        // Same serial and roles; only the signed issue time changed while the
        // token request was in flight.
        store.saveMembership(
            record().copy(
                membership = membership.copy(issuedAt = "2026-11-18T12:00:01Z"),
                storedAtMillis = 2L,
                sequence = 2L,
            ),
        )
        gate.complete(Unit)

        val result = pending.await()
        assertEquals("MEMBERSHIP_SUPERSEDED", (result.exceptionOrNull() as HomeSessionException).code)
        assertNull(authority.currentLease())
        verify(exactly = 1) { fakeClient.close() }
    }

    @Test
    fun `a membership store that becomes corrupt after authentication publishes no token`() = runTest {
        val fakeClient = mockk<LinkClient>(relaxed = true)
        every { fakeClient.isHomeSessionValid(any()) } returns true
        val coordinator = mockk<HomeEnrollmentCoordinator>()
        coEvery { coordinator.authenticate(anchor, any()) } returns
            HomeEnrollmentCoordinator.AuthOutcome.Authenticated(3600)
        val base = FakePersistence().apply { saveMembership(record()) }
        var reads = 0
        val store = object : HomeMembershipPersistence by base {
            override fun readMembershipState(homeId: String): MembershipRead {
                reads++
                // The pre-auth read succeeds; the post-auth recheck sees a
                // corrupt store. The token must not be published.
                return if (reads == 1) {
                    base.readMembershipState(homeId)
                } else {
                    MembershipRead.Corrupt
                }
            }
        }
        val authority = HomeSessionAuthority(
            coordinator = coordinator,
            membershipStore = store,
            identityProvider = { signer },
            clientFactory = { _, _ -> fakeClient },
            monotonicClock = { 0L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = authority.ensureAuthenticated(anchor)

        assertEquals(
            "MEMBERSHIP_STORE_CORRUPT",
            (result.exceptionOrNull() as HomeSessionException).code,
        )
        assertNull(authority.currentLease())
        verify(exactly = 1) { fakeClient.close() }
    }

    @Test
    fun `certificate replaced before publication is never bound to the token`() = runTest {
        val fakeClient = mockk<LinkClient>(relaxed = true)
        every { fakeClient.isHomeSessionValid(any()) } returns true
        val coordinator = mockk<HomeEnrollmentCoordinator>()
        coEvery { coordinator.authenticate(anchor, any()) } returns
            HomeEnrollmentCoordinator.AuthOutcome.Authenticated(3600)
        val base = FakePersistence().apply { saveMembership(record()) }
        var loads = 0
        val store = object : HomeMembershipPersistence by base {
            override fun readMembershipState(homeId: String): MembershipRead {
                loads++
                // The post-auth recheck sees the original certificate; the
                // Home replaces it right before the lease is published.
                if (loads == 2) {
                    base.saveMembership(
                        record().copy(
                            membership = membership.copy(signature = "swapped-before-publish"),
                            storedAtMillis = 2L,
                            sequence = 2L,
                        ),
                    )
                }
                return base.readMembershipState(homeId)
            }
        }
        val authority = HomeSessionAuthority(
            coordinator = coordinator,
            membershipStore = store,
            identityProvider = { signer },
            clientFactory = { _, _ -> fakeClient },
            monotonicClock = { 0L },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = authority.ensureAuthenticated(anchor)

        assertEquals("MEMBERSHIP_SUPERSEDED", (result.exceptionOrNull() as HomeSessionException).code)
        assertNull(authority.currentLease())
        assertEquals(2, loads)
        verify(exactly = 1) { fakeClient.close() }
    }

    private fun record() = HomeMembershipStore.MembershipRecord(
        homeId = homeId,
        sourceMichiId = serverMichiId,
        membership = membership,
        storedAtMillis = 1L,
    )

    private class FakePersistence : HomeMembershipPersistence {
        private val memberships = mutableMapOf<String, HomeMembershipStore.MembershipRecord>()
        private val pendings = mutableMapOf<String, HomeMembershipStore.PendingEnrollment>()
        private val outcomes = mutableMapOf<String, HomeMembershipStore.LastEnrollmentOutcome>()
        var failClearIf = false
        var readOverride: MembershipRead? = null
        override fun readMembershipState(homeId: String): MembershipRead =
            readOverride ?: memberships[homeId]?.let { MembershipRead.Found(it) }
                ?: MembershipRead.Absent
        override fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean {
            pendings[pending.homeId] = pending; return true
        }
        override fun savePendingAndResetOutcome(
            pending: HomeMembershipStore.PendingEnrollment,
        ): Boolean = synchronized(this) {
            if (!savePending(pending)) return@synchronized false
            clearLastOutcome(pending.homeId)
            true
        }
        override fun loadPending(homeId: String): HomeMembershipStore.PendingEnrollment? = pendings[homeId]
        override fun clearPending(homeId: String): Boolean { pendings.remove(homeId); return true }
        override fun clearPendingIf(homeId: String, expectedRequestId: String): Boolean {
            val current = pendings[homeId] ?: return false
            if (current.requestId != expectedRequestId) return false
            pendings.remove(homeId); return true
        }
        override fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean {
            memberships[record.homeId] = record; return true
        }
        override fun saveMembershipIf(
            homeId: String,
            expectedRequestId: String,
            record: HomeMembershipStore.MembershipRecord,
        ): MembershipWriteResult = synchronized(this) {
            val plan = planMembershipApproval(
                homeId, expectedRequestId, record,
                pendings[homeId], memberships[homeId], outcomes[homeId],
            )
            if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
            memberships[homeId] = record
            if (plan.clearPending) pendings.remove(homeId)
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
                pendings[homeId], memberships[homeId], outcomes[homeId],
            )
            if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
            if (plan.clearPending) {
                pendings.remove(homeId)
                outcomes[homeId] = outcome
            }
            MembershipWriteResult.SAVED
        }
        override fun loadMembership(homeId: String): HomeMembershipStore.MembershipRecord? = memberships[homeId]
        override fun clearMembership(homeId: String): Boolean {
            memberships.remove(homeId); pendings.remove(homeId); outcomes.remove(homeId); return true
        }
        override fun saveLastOutcome(outcome: HomeMembershipStore.LastEnrollmentOutcome): Boolean {
            outcomes[outcome.homeId] = outcome; return true
        }
        override fun loadLastOutcome(homeId: String): HomeMembershipStore.LastEnrollmentOutcome? = outcomes[homeId]
        override fun clearLastOutcome(homeId: String): Boolean { outcomes.remove(homeId); return true }

        override fun clearMembershipIf(
            homeId: String,
            expected: org.michimusic.link.home.HomeMembershipDto,
        ): MembershipClearResult = synchronized(this) {
            val current = memberships[homeId]
            when {
                current == null -> MembershipClearResult.CLEARED
                current.membership != expected -> MembershipClearResult.SUPERSEDED
                failClearIf -> MembershipClearResult.STORAGE_FAILED
                else -> {
                    memberships.remove(homeId)
                    pendings[homeId]?.let {
                        val older = current.sequence > 0L && it.sequence > 0L && it.sequence <= current.sequence
                        val sameRequest = current.enrollmentRequestId.isNotBlank() &&
                            it.requestId == current.enrollmentRequestId
                        if (older || sameRequest) pendings.remove(homeId)
                    }
                    outcomes[homeId]?.let {
                        if (current.sequence > 0L && it.sequence > 0L && it.sequence <= current.sequence) {
                            outcomes.remove(homeId)
                        }
                    }
                    MembershipClearResult.CLEARED
                }
            }
        }
    }
    @Test
    fun `MEMBERSHIP_STALE clears the local certificate without marking it revoked`() = runTest {
        val store = FakePersistence().apply { saveMembership(record()) }
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> respond(
                    """{"error":{"code":"MEMBERSHIP_STALE","message":"serial is older than server","details":{}}}""",
                    HttpStatusCode.Forbidden, headers(),
                )
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val authority = authority(engine, store, dispatcher = StandardTestDispatcher(testScheduler))
        val result = authority.ensureAuthenticated(anchor)
        assertTrue(result.isFailure)
        assertEquals("MEMBERSHIP_STALE", (result.exceptionOrNull() as HomeSessionException).code)
        assertEquals(HomeSessionPhase.MEMBERSHIP_STALE, authority.state.value.phase)
        assertNull(store.loadMembership(homeId))
    }


    @Test
    fun `MEMBERSHIP_STORE_CORRUPT fails closed, keeps membership and backs off`() = runTest {
        var now = 1_000L
        var sessionRequests = 0
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> {
                    sessionRequests++
                    respond(
                        """{"error":{"code":"MEMBERSHIP_STORE_CORRUPT","message":"persisted serial invalid","details":{}}}""",
                        HttpStatusCode.ServiceUnavailable, headers(),
                    )
                }
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(engine, store, now = { now }, dispatcher = StandardTestDispatcher(testScheduler))

        val first = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_STORE_CORRUPT", (first.exceptionOrNull() as HomeSessionException).code)
        assertEquals(HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT, authority.state.value.phase)
        assertNull(authority.currentLease())
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)

        val second = authority.ensureAuthenticated(anchor)
        assertEquals("BACKOFF", (second.exceptionOrNull() as HomeSessionException).code)
        assertEquals(1, sessionRequests)
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)

        now = 62_000L
        val third = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_STORE_CORRUPT", (third.exceptionOrNull() as HomeSessionException).code)
        assertEquals(2, sessionRequests)
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
        assertNull(authority.currentLease())
    }

    @Test
    fun `SESSION_STORE_UNAVAILABLE backs off and preserves valid membership`() = runTest {
        var sessionRequests = 0
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> {
                    sessionRequests++
                    respond(
                        """{"error":{"code":"SESSION_STORE_UNAVAILABLE","message":"session lock poisoned","details":{}}}""",
                        HttpStatusCode.ServiceUnavailable, headers(),
                    )
                }
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(engine, store, now = { 1_000L }, dispatcher = StandardTestDispatcher(testScheduler))

        val first = authority.ensureAuthenticated(anchor)
        assertEquals("SESSION_STORE_UNAVAILABLE", (first.exceptionOrNull() as HomeSessionException).code)
        assertEquals(HomeSessionPhase.BACKOFF, authority.state.value.phase)
        assertNull(authority.currentLease())
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)

        val second = authority.ensureAuthenticated(anchor)
        assertEquals("BACKOFF", (second.exceptionOrNull() as HomeSessionException).code)
        assertEquals(1, sessionRequests)
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
    }

    @Test
    fun `stale cleanup never deletes a newer membership saved concurrently`() = runTest {
        lateinit var store: FakePersistence
        val newer = record().copy(membership = membership.copy(serial = 3))
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> {
                    // A concurrent enrollment wins before the stale response is
                    // processed. The cleanup must compare-and-clear, not delete.
                    store.saveMembership(newer)
                    respond(
                        """{"error":{"code":"MEMBERSHIP_STALE","message":"superseded","details":{}}}""",
                        HttpStatusCode.Forbidden, headers(),
                    )
                }
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(engine, store, dispatcher = StandardTestDispatcher(testScheduler))

        val result = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_SUPERSEDED", (result.exceptionOrNull() as HomeSessionException).code)
        assertEquals(HomeSessionPhase.BACKOFF, authority.state.value.phase)
        assertEquals(3L, store.loadMembership(homeId)?.membership?.serial)
        assertNull(authority.currentLease())
    }

    @Test
    fun `late revocation never deletes a newer membership saved concurrently`() = runTest {
        lateinit var store: FakePersistence
        val newer = record().copy(membership = membership.copy(serial = 3))
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> {
                    store.saveMembership(newer)
                    respond(
                        """{"error":{"code":"MEMBER_REVOKED","message":"old member revoked","details":{}}}""",
                        HttpStatusCode.Forbidden, headers(),
                    )
                }
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(engine, store, dispatcher = StandardTestDispatcher(testScheduler))

        val result = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_SUPERSEDED", (result.exceptionOrNull() as HomeSessionException).code)
        assertEquals(HomeSessionPhase.BACKOFF, authority.state.value.phase)
        assertEquals(3L, store.loadMembership(homeId)?.membership?.serial)
        assertNull(authority.currentLease())
    }


    @Test
    fun `stale clear storage failure keeps membership and never authorizes`() = runTest {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> respond(
                    """{"error":{"code":"MEMBERSHIP_STALE","message":"superseded","details":{}}}""",
                    HttpStatusCode.Forbidden, headers(),
                )
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val store = FakePersistence().apply {
            saveMembership(record())
            failClearIf = true
        }
        val authority = authority(engine, store, dispatcher = StandardTestDispatcher(testScheduler))

        val result = authority.ensureAuthenticated(anchor)
        assertEquals(
            "MEMBERSHIP_PERSISTENCE_FAILED",
            (result.exceptionOrNull() as HomeSessionException).code,
        )
        assertEquals(HomeSessionPhase.BACKOFF, authority.state.value.phase)
        assertNull(authority.currentLease())
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
    }


    @Test
    fun `late stale preserves a newer pending enrollment and outcome`() = runTest {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> respond(
                    """{"error":{"code":"MEMBERSHIP_STALE","message":"old N","details":{}}}""",
                    HttpStatusCode.Forbidden, headers(),
                )
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val newerPending = HomeMembershipStore.PendingEnrollment(
            requestId = "new-request-p2",
            claimToken = "claim-token-0123456789abcdef",
            homeId = homeId,
            sourceMichiId = serverMichiId,
            deviceName = "N+1",
            requestedRoles = listOf("mobile_player"),
            createdAtMillis = 100L,
            sequence = 3L,
        )
        val newerOutcome = HomeMembershipStore.LastEnrollmentOutcome(
            homeId = homeId,
            status = "rejected",
            storedAtMillis = 100L,
            sequence = 4L,
        )
        val store = FakePersistence().apply {
            saveMembership(record().copy(sequence = 2L))
            savePending(newerPending)
            saveLastOutcome(newerOutcome)
        }
        val authority = authority(engine, store, dispatcher = StandardTestDispatcher(testScheduler))

        val result = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_STALE", (result.exceptionOrNull() as HomeSessionException).code)
        assertNull(authority.currentLease())
        assertNull(store.loadMembership(homeId))
        assertEquals("new-request-p2", store.loadPending(homeId)?.requestId)
        assertEquals("rejected", store.loadLastOutcome(homeId)?.status)
    }

    @Test
    fun `late stale clears only pending and outcome older than the stale certificate`() = runTest {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/challenge" -> respond(
                    """{"challenge_id":"$authChallengeId","challenge_nonce":"$authNonce",
                       "server_michi_id":"$serverMichiId","server_public_key":"$serverPublicKey",
                       "expires_in":60}""",
                    HttpStatusCode.OK, headers(),
                )
                "/api/v1/auth/session" -> respond(
                    """{"error":{"code":"MEMBERSHIP_STALE","message":"old N","details":{}}}""",
                    HttpStatusCode.Forbidden, headers(),
                )
                else -> respond("{}", HttpStatusCode.NotFound, headers())
            }
        }
        val oldPending = HomeMembershipStore.PendingEnrollment(
            requestId = "old-pending",
            claimToken = "claim-token-0123456789abcdef",
            homeId = homeId,
            sourceMichiId = serverMichiId,
            deviceName = "N",
            requestedRoles = listOf("mobile_player"),
            createdAtMillis = 1L,
            sequence = 1L,
        )
        val oldOutcome = HomeMembershipStore.LastEnrollmentOutcome(
            homeId = homeId,
            status = "rejected",
            storedAtMillis = 1L,
            sequence = 1L,
        )
        val store = FakePersistence().apply {
            saveMembership(record().copy(sequence = 2L))
            savePending(oldPending)
            saveLastOutcome(oldOutcome)
        }
        val authority = authority(engine, store, dispatcher = StandardTestDispatcher(testScheduler))

        authority.ensureAuthenticated(anchor)
        assertNull(store.loadPending(homeId))
        assertNull(store.loadLastOutcome(homeId))
    }


    @Test
    fun `local corrupt membership store fails closed without deleting the callback certificate`() = runTest {
        val store = FakePersistence().apply {
            saveMembership(record())
            readOverride = MembershipRead.Corrupt
        }
        val authority = authority(successEngine(), store, dispatcher = StandardTestDispatcher(testScheduler))
        val result = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_STORE_CORRUPT", (result.exceptionOrNull() as HomeSessionException).code)
        assertEquals(HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT, authority.state.value.phase)
        assertNull(authority.currentLease())
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
    }

    @Test
    fun `local storage unavailable backs off without deleting membership`() = runTest {
        val store = FakePersistence().apply {
            saveMembership(record())
            readOverride = MembershipRead.StorageUnavailable
        }
        val authority = authority(successEngine(), store, dispatcher = StandardTestDispatcher(testScheduler))
        val result = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_STORE_UNAVAILABLE", (result.exceptionOrNull() as HomeSessionException).code)
        assertEquals(HomeSessionPhase.BACKOFF, authority.state.value.phase)
        assertNull(authority.currentLease())
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
        val second = authority.ensureAuthenticated(anchor)
        assertEquals("BACKOFF", (second.exceptionOrNull() as HomeSessionException).code)
    }


    @Test
    fun `local storage failure after a valid lease closes and disables the lease`() = runTest {
        val store = FakePersistence().apply { saveMembership(record()) }
        val authority = authority(successEngine(), store, dispatcher = StandardTestDispatcher(testScheduler))
        val lease = authority.ensureAuthenticated(anchor).getOrThrow()
        assertTrue(authority.currentLease() === lease)

        store.readOverride = MembershipRead.Corrupt
        val result = authority.ensureAuthenticated(anchor)
        assertEquals("MEMBERSHIP_STORE_CORRUPT", (result.exceptionOrNull() as HomeSessionException).code)
        assertNull(authority.currentLease())
        assertEquals(HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT, authority.state.value.phase)

        store.readOverride = MembershipRead.StorageUnavailable
        val unavailable = authority.ensureAuthenticated(anchor)
        assertEquals(
            "MEMBERSHIP_STORE_UNAVAILABLE",
            (unavailable.exceptionOrNull() as HomeSessionException).code,
        )
        assertNull(authority.currentLease())
        val backedOff = authority.ensureAuthenticated(anchor)
        assertEquals("BACKOFF", (backedOff.exceptionOrNull() as HomeSessionException).code)
    }

}
