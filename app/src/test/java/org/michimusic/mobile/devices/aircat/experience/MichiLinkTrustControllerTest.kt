package org.michimusic.mobile.devices.aircat.experience

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.mobile.devices.aircat.AirCatEnrolledHomeAuthority
import org.michimusic.mobile.devices.aircat.AirCatEnrolledHomeSource
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.link.home.HomeEnrollmentPhase
import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.mobile.devices.aircat.AirCatHomeTrustAdmin
import org.michimusic.mobile.devices.home.HomeEnrollmentCoordinator
import org.michimusic.mobile.devices.home.HomeEnrollmentRecovery
import org.michimusic.mobile.devices.home.HomeEnrollmentService
import org.michimusic.mobile.devices.home.HomeMembershipStore
import org.michimusic.mobile.devices.home.HomeSessionAuthenticator
import org.michimusic.mobile.devices.home.HomeSessionException
import org.michimusic.mobile.devices.home.HomeSessionLease

/**
 * A71-09: the trust controller must never turn a `false` from the store into a
 * generic sentence, and must never claim a revocation it cannot prove. These
 * tests drive the real controller against a scripted store so each of the five
 * realities — committed, changed, already gone, failed commit, unreadable
 * Keystore — is observed as a distinct outcome.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MichiLinkTrustControllerTest {

    private class FakeStore(
        var homes: List<AirCatEnrolledHomeAuthority> = listOf(homeOf(listOf(SOURCE_A))),
        var sources: List<AirCatEnrolledHomeSource> = listOf(sourceOf(SOURCE_A)),
    ) : AirCatHomeTrustAdmin {

        var failReads = false
        var revokeSourceResult = true
        var revokeHomeResult = true
        var lastRevokedSource: AirCatEnrolledHomeSource? = null
        var lastRevokedHome: AirCatEnrolledHomeAuthority? = null
        var sourceRevocations = 0
        var homeRevocations = 0

        override fun enrolledHomes(): List<AirCatEnrolledHomeAuthority> =
            if (failReads) error("keystore unavailable") else homes

        override fun enrolledSources(): List<AirCatEnrolledHomeSource> =
            if (failReads) error("keystore unavailable") else sources

        override fun anchorFor(homeId: String): AirCatHomeAnchor? {
            if (failReads) error("keystore unavailable")
            return homes.firstOrNull { it.homeId == homeId }?.let { home ->
                AirCatHomeAnchor(
                    homeId = home.homeId,
                    authorityMichiId = home.authorityMichiId,
                    authorityPublicKeyBase64Url = home.authorityPublicKeyBase64Url,
                    sourceMichiId = home.homeId,
                    tlsSpkiSha256 = "",
                    pinnedBaseUrl = "",
                )
            }
        }

        override fun anchorForSource(sourceMichiId: String): AirCatHomeAnchor? {
            if (failReads) error("keystore unavailable")
            val record = sources.firstOrNull { it.sourceMichiId == sourceMichiId } ?: return null
            val home = homes.firstOrNull { it.homeId == record.homeId } ?: return null
            return AirCatHomeAnchor(
                homeId = record.homeId,
                authorityMichiId = home.authorityMichiId,
                authorityPublicKeyBase64Url = home.authorityPublicKeyBase64Url,
                sourceMichiId = record.sourceMichiId,
                tlsSpkiSha256 = record.tlsSpkiSha256,
                pinnedBaseUrl = record.pinnedBaseUrl,
            )
        }

        override fun revokeSourceIfUnchanged(expected: AirCatEnrolledHomeSource): Boolean {
            sourceRevocations += 1
            lastRevokedSource = expected
            if (!revokeSourceResult) return false
            sources = sources.filterNot { it.sourceMichiId == expected.sourceMichiId }
            return true
        }

        override fun revokeHomeIfUnchanged(expected: AirCatEnrolledHomeAuthority): Boolean {
            homeRevocations += 1
            lastRevokedHome = expected
            if (!revokeHomeResult) return false
            homes = homes.filterNot { it.homeId == expected.homeId }
            sources = sources.filterNot { it.homeId == expected.homeId }
            return true
        }
    }

    private companion object {
        private const val HOME_A = "home-a"
        private const val SOURCE_A = "source-a"
        private const val SOURCE_B = "source-b"
        private const val PINNED_URL = "https://home.example:8443"

        private fun sourceOf(
            id: String,
            home: String = HOME_A,
            url: String = PINNED_URL,
        ) = AirCatEnrolledHomeSource(
            sourceMichiId = id,
            homeId = home,
            pinnedBaseUrl = url,
            tlsSpkiSha256 = "b".repeat(64),
        )

        private fun homeOf(sourceIds: List<String>, id: String = HOME_A) =
            AirCatEnrolledHomeAuthority(
                homeId = id,
                authorityMichiId = id,
                authorityPublicKeyBase64Url = "authority-key-$id",
                sourceMichiIds = sourceIds,
                sourceBindingsSha256 = "c".repeat(64),
            )
    }

    private fun TestScope.controllerFor(store: FakeStore): MichiLinkTrustController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return MichiLinkTrustController(
            scope = CoroutineScope(dispatcher),
            admin = MichiLinkTrustAdmin(store, dispatcher),
        )
    }

    private class FakeEnrollment(
        var requestOutcome: HomeEnrollmentCoordinator.Outcome =
            HomeEnrollmentCoordinator.Outcome.Pending("request-1", "2026-11-27T21:00:00Z"),
        var refreshOutcome: HomeEnrollmentCoordinator.Outcome = requestOutcome,
    ) : HomeEnrollmentService {
        var requests = 0
        var refreshes = 0
        var approvals = 0
        var requestThrows: Exception? = null
        var refreshThrows: Exception? = null
        var approvalThrows: Exception? = null
        var memberships: Map<String, HomeMembershipDto> = emptyMap()
        var pendings: Map<String, HomeMembershipStore.PendingEnrollment> = emptyMap()
        var recoveryOverride: HomeEnrollmentRecovery? = null
        var lastRefreshAnchor: AirCatHomeAnchor? = null
        var lastRequestAnchor: AirCatHomeAnchor? = null
        val requestStarted = mutableMapOf<String, CompletableDeferred<Unit>>()
        val requestGates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val refreshStarted = mutableMapOf<String, CompletableDeferred<Unit>>()
        val refreshGates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val approvalStarted = mutableMapOf<String, CompletableDeferred<Unit>>()
        val approvalGates = mutableMapOf<String, CompletableDeferred<Unit>>()

        override suspend fun requestEnrollment(
            anchor: AirCatHomeAnchor,
            deviceName: String,
            requestedRoles: List<String>,
        ): HomeEnrollmentCoordinator.Outcome {
            requests += 1
            lastRequestAnchor = anchor
            requestStarted.getOrPut(anchor.sourceMichiId) { CompletableDeferred() }.complete(Unit)
            requestGates[anchor.sourceMichiId]?.let { gate ->
                withContext(NonCancellable) { gate.await() }
            }
            requestThrows?.let { throw it }
            return requestOutcome
        }
        override suspend fun refreshEnrollment(anchor: AirCatHomeAnchor): HomeEnrollmentCoordinator.Outcome {
            refreshes += 1
            lastRefreshAnchor = anchor
            refreshStarted.getOrPut(anchor.sourceMichiId) { CompletableDeferred() }.complete(Unit)
            refreshGates[anchor.sourceMichiId]?.let { gate ->
                withContext(NonCancellable) { gate.await() }
            }
            refreshThrows?.let { throw it }
            return refreshOutcome
        }
        override suspend fun awaitApproval(
            anchor: AirCatHomeAnchor,
            maxAttempts: Int,
            intervalMillis: Long,
        ): HomeEnrollmentCoordinator.Outcome {
            approvals += 1
            approvalStarted.getOrPut(anchor.sourceMichiId) { CompletableDeferred() }.complete(Unit)
            approvalGates[anchor.sourceMichiId]?.let { gate ->
                withContext(NonCancellable) { gate.await() }
            }
            approvalThrows?.let { throw it }
            return refreshOutcome
        }
        override fun storedMembership(anchor: AirCatHomeAnchor): HomeMembershipDto? =
            memberships[anchor.sourceMichiId]
        override fun pendingRequest(anchor: AirCatHomeAnchor): HomeMembershipStore.PendingEnrollment? =
            pendings[anchor.sourceMichiId]
        override suspend fun recoveryState(anchor: AirCatHomeAnchor): HomeEnrollmentRecovery =
            recoveryOverride ?: super.recoveryState(anchor)
    }

    private class FakeAuthority(
        var result: Result<HomeSessionLease> =
            Result.failure(HomeSessionException("TEST", "Resultado de prueba")),
    ) : HomeSessionAuthenticator {
        var calls = 0
        var lastAnchor: AirCatHomeAnchor? = null
        var authThrows: Exception? = null
        val started = CompletableDeferred<Unit>()
        var gate: CompletableDeferred<Unit>? = null
        val clearedRevocations = mutableListOf<String>()

        override suspend fun ensureAuthenticated(anchor: AirCatHomeAnchor): Result<HomeSessionLease> {
            calls += 1
            lastAnchor = anchor
            started.complete(Unit)
            gate?.let { gate -> withContext(NonCancellable) { gate.await() } }
            authThrows?.let { throw it }
            return result
        }

        override fun clearRevocation(homeId: String) {
            clearedRevocations += homeId
        }
    }

    private fun TestScope.enrollmentControllerFor(
        store: FakeStore,
        enrollment: HomeEnrollmentService,
        authority: HomeSessionAuthenticator? = null,
    ): MichiLinkTrustController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return MichiLinkTrustController(
            scope = CoroutineScope(dispatcher),
            admin = MichiLinkTrustAdmin(store, dispatcher),
            homeTrust = store,
            enrollment = enrollment,
            sessionAuthority = authority,
        )
    }

    @Test
    fun enrollmentRequestIsExplicitAndPublishesOnlyThePendingState() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A)))
        val enrollment = FakeEnrollment()
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        advanceUntilIdle()

        assertEquals(1, enrollment.requests)
        val state = controller.state.value
        assertEquals(HomeEnrollmentPhase.ENROLLMENT_PENDING, state.enrollment.phase)
        assertEquals(SOURCE_A, state.enrollment.sourceMichiId)
        assertEquals("request-1", state.enrollment.requestId)
        assertEquals(false, state.busy)
    }

    @Test
    fun approvedStatusBecomesEnrolledOfflineNotConnected() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A)))
        val enrollment = FakeEnrollment().apply {
            refreshOutcome = HomeEnrollmentCoordinator.Outcome.EnrolledOffline(
                org.michimusic.link.home.HomeMembershipDto(
                    homeId = "home-a",
                    deviceMichiId = "device-a",
                    devicePublicKey = "key-a",
                    deviceType = "mobile",
                    roles = listOf("mobile_player"),
                    issuedAt = "2026-11-27T21:00:00Z",
                    serial = 1,
                    signature = "signature",
                ),
            )
        }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        advanceUntilIdle()
        controller.dispatch(MichiLinkTrustIntent.RefreshEnrollment(SOURCE_A))
        advanceUntilIdle()

        assertEquals(1, enrollment.refreshes)
        assertEquals(HomeEnrollmentPhase.ENROLLED_OFFLINE, controller.state.value.enrollment.phase)
        assertEquals(false, controller.state.value.enrollment.isAuthenticated)
    }

    @Test
    fun aPendingEnrollmentIsRestoredFromTheDurableStoreOnLoad() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A)))
        val enrollment = FakeEnrollment().apply {
            pendings = mapOf(
                SOURCE_A to HomeMembershipStore.PendingEnrollment(
                    requestId = "request-restored",
                    claimToken = "claim-token-1234567890",
                    homeId = HOME_A,
                    sourceMichiId = SOURCE_A,
                    deviceName = "Michi Music Mobile",
                    requestedRoles = listOf("mobile_player"),
                    expiresAt = "2026-12-06T21:00:00Z",
                    createdAtMillis = 1_000L,
                ),
            )
        }
        val controller = enrollmentControllerFor(store, enrollment)

        load(controller)

        val restored = controller.state.value.enrollmentFor(SOURCE_A)
        assertEquals(HomeEnrollmentPhase.ENROLLMENT_PENDING, restored?.phase)
        assertEquals("request-restored", restored?.requestId)
        assertEquals(SOURCE_A, controller.state.value.enrollment.sourceMichiId)
    }

    @Test
    fun aFinishedWaitWindowKeepsTheDurableRequestVisible() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A)))
        val enrollment = FakeEnrollment()
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        advanceUntilIdle()
        controller.dispatch(MichiLinkTrustIntent.PollEnrollment(SOURCE_A))
        advanceUntilIdle()

        assertEquals(1, enrollment.approvals)
        val state = controller.state.value.enrollmentFor(SOURCE_A)
        assertEquals(HomeEnrollmentPhase.ENROLLMENT_PENDING, state?.phase)
        assertEquals("request-1", state?.requestId)
        assertTrue(state?.message?.contains("La espera terminó") == true)
        assertEquals(false, controller.state.value.busy)
    }

    @Test
    fun anApprovedMembershipIsRestoredFromTheDurableStoreOnLoad() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A)))
        val enrollment = FakeEnrollment().apply {
            memberships = mapOf(
                SOURCE_A to HomeMembershipDto(
                    homeId = HOME_A,
                    deviceMichiId = "device-a",
                    devicePublicKey = "key-a",
                    deviceType = "mobile",
                    roles = listOf("mobile_player"),
                    issuedAt = "2026-11-27T21:00:00Z",
                    serial = 1,
                    signature = "signature",
                ),
            )
        }
        val controller = enrollmentControllerFor(store, enrollment)

        load(controller)

        val restored = controller.state.value.enrollmentFor(SOURCE_A)
        assertEquals(HomeEnrollmentPhase.ENROLLED_OFFLINE, restored?.phase)
        assertEquals(false, restored?.isAuthenticated)
    }

    @Test
    fun followUpActionsTargetTheRequestedSourceNotTheFirstOne() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A), sourceOf(SOURCE_B)))
        val enrollment = FakeEnrollment()
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RefreshEnrollment(SOURCE_B))
        advanceUntilIdle()

        assertEquals(1, enrollment.refreshes)
        assertEquals(SOURCE_B, enrollment.lastRefreshAnchor?.sourceMichiId)
    }

    @Test
    fun requestingASecondSourceKeepsTheFirstSourceState() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A), sourceOf(SOURCE_B)))
        val enrollment = FakeEnrollment().apply {
            pendings = mapOf(
                SOURCE_B to HomeMembershipStore.PendingEnrollment(
                    requestId = "request-b",
                    claimToken = "claim-token-b-1234567890",
                    homeId = HOME_A,
                    sourceMichiId = SOURCE_B,
                    deviceName = "Michi Music Mobile",
                    requestedRoles = listOf("mobile_player"),
                    expiresAt = "2026-12-06T21:00:00Z",
                    createdAtMillis = 1_000L,
                ),
            )
        }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.first { it.sourceMichiId == SOURCE_A }))
        advanceUntilIdle()

        assertEquals(HomeEnrollmentPhase.ENROLLMENT_PENDING, controller.state.value.enrollmentFor(SOURCE_A)?.phase)
        assertEquals("request-1", controller.state.value.enrollmentFor(SOURCE_A)?.requestId)
        assertEquals(HomeEnrollmentPhase.ENROLLMENT_PENDING, controller.state.value.enrollmentFor(SOURCE_B)?.phase)
        assertEquals("request-b", controller.state.value.enrollmentFor(SOURCE_B)?.requestId)
    }

    @Test
    fun enrollmentIsUnavailableWithoutAWiredCoordinator() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A)))
        val controller = controllerFor(store)
        load(controller)
        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        advanceUntilIdle()
        assertEquals(false, controller.state.value.enrollmentAvailable)
        assertEquals(HomeEnrollmentPhase.NOT_ENROLLED, controller.state.value.enrollment.phase)
    }

    private fun TestScope.load(controller: MichiLinkTrustController) {
        controller.dispatch(MichiLinkTrustIntent.Refresh)
        advanceUntilIdle()
    }

    @Test
    fun theInitialReadExposesTheExactInventory() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A), sourceOf(SOURCE_B)))
        val controller = controllerFor(store)

        load(controller)

        val state = controller.state.value
        assertEquals(false, state.loading)
        assertNull(state.loadFailure)
        assertEquals(store.homes, state.homes)
        assertEquals(store.sources, state.sources)
    }

    @Test
    fun anUnreadableKeystoreIsNotDrawnAsAnEmptyAuthorisedInventory() = runTest {
        val store = FakeStore().apply { failReads = true }
        val controller = controllerFor(store)

        load(controller)

        val state = controller.state.value
        assertEquals(MichiLinkTrustLoadFailure.KEYSTORE_UNAVAILABLE, state.loadFailure)
        assertTrue(state.homes.isEmpty())
        assertTrue(state.sources.isEmpty())
        assertNull(state.notice)
    }

    @Test
    fun aCommittedSourceRevocationRefreshesTheInventoryAndClaimsSuccess() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)
        val expected = store.sources.single()

        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(expected))
        advanceUntilIdle()
        assertEquals(MichiLinkTrustPending.Source(expected), controller.state.value.pending)

        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.pending)
        assertEquals(MichiLinkTrustOutcome.REVOKED, state.notice?.outcome)
        assertEquals(MichiLinkTrustSubject.SOURCE, state.notice?.subject)
        assertEquals(expected, store.lastRevokedSource)
        assertTrue(state.sources.isEmpty())
    }

    @Test
    fun aRecordThatChangedUnderTheScreenIsAChangeAndNotASuccess() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)
        val displayed = store.sources.single()
        // Someone re-enrolled the same source with a different pinned endpoint.
        store.sources = listOf(sourceOf(SOURCE_A, url = "https://changed.example"))

        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(displayed))
        advanceUntilIdle()
        store.revokeSourceResult = false
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(MichiLinkTrustOutcome.HOME_CHANGED, state.notice?.outcome)
        assertEquals(store.sources, state.sources)
    }

    @Test
    fun aRecordThatWasAlreadyGoneIsReportedAsAlreadyRemoved() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)
        val displayed = store.sources.single()
        store.sources = emptyList()

        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(displayed))
        advanceUntilIdle()
        store.revokeSourceResult = false
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        assertEquals(MichiLinkTrustOutcome.ALREADY_REMOVED, controller.state.value.notice?.outcome)
    }

    @Test
    fun aCommitThatDidNotLandIsNotReportedAsRevoked() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)
        val displayed = store.sources.single()
        store.revokeSourceResult = false

        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(displayed))
        advanceUntilIdle()
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(MichiLinkTrustOutcome.PERSISTENCE_ERROR, state.notice?.outcome)
        assertEquals(store.sources, state.sources)
    }

    @Test
    fun revokingAHomeUsesTheExactSnapshotAndItsFullSourceCount() = runTest {
        val store = FakeStore(
            homes = listOf(homeOf(listOf(SOURCE_A, SOURCE_B))),
            sources = listOf(sourceOf(SOURCE_A), sourceOf(SOURCE_B)),
        )
        val controller = controllerFor(store)
        load(controller)
        val expected = store.homes.single()

        controller.dispatch(MichiLinkTrustIntent.RequestHomeRevocation(expected))
        advanceUntilIdle()
        val pending = controller.state.value.pending
        assertTrue(pending is MichiLinkTrustPending.Home)
        assertTrue(pending!!.impact.contains("2 orígenes registrados"))

        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(MichiLinkTrustOutcome.REVOKED, state.notice?.outcome)
        assertEquals(expected, store.lastRevokedHome)
        assertTrue(state.homes.isEmpty())
        assertTrue(state.sources.isEmpty())
    }

    @Test
    fun aChangedHomeSnapshotIsNotRevoked() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)
        val expected = store.homes.single()
        store.revokeHomeResult = false
        store.homes = listOf(homeOf(listOf(SOURCE_A)).copy(sourceBindingsSha256 = "d".repeat(64)))

        controller.dispatch(MichiLinkTrustIntent.RequestHomeRevocation(expected))
        advanceUntilIdle()
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        assertEquals(MichiLinkTrustOutcome.HOME_CHANGED, controller.state.value.notice?.outcome)
    }

    @Test
    fun aSecondConfirmationWhileOneIsInFlightIsIgnored() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)
        val displayed = store.sources.single()

        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(displayed))
        advanceUntilIdle()
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        assertEquals(1, store.sourceRevocations)
    }

    @Test
    fun aFailedReReadAfterCommitKeepsTheOutcomeButDrawsNoStaleRows() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)
        val displayed = store.sources.single()
        store.failReads = true

        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(displayed))
        advanceUntilIdle()
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(MichiLinkTrustOutcome.REVOKED, state.notice?.outcome)
        assertEquals(MichiLinkTrustLoadFailure.KEYSTORE_UNAVAILABLE, state.loadFailure)
        assertTrue(state.homes.isEmpty())
        assertTrue(state.sources.isEmpty())
    }

    @Test
    fun cancellingTheSecondStepRevokesNothing() = runTest {
        val store = FakeStore()
        val controller = controllerFor(store)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(store.sources.single()))
        advanceUntilIdle()
        controller.dispatch(MichiLinkTrustIntent.CancelRevocation)

        assertNull(controller.state.value.pending)
        assertEquals(0, store.sourceRevocations)
    }

    @Test
    fun cancellingAnotherSourceDoesNotCancelTheActiveRequest() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A), sourceOf(SOURCE_B)))
        val enrollment = FakeEnrollment().apply { requestGates[SOURCE_A] = CompletableDeferred() }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(
            MichiLinkTrustIntent.RequestEnrollment(store.sources.first { it.sourceMichiId == SOURCE_A }),
        )
        runCurrent()
        assertTrue(enrollment.requestStarted.containsKey(SOURCE_A))
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_B))
        runCurrent()
        assertEquals(true, controller.state.value.enrollmentFor(SOURCE_A)?.busy)
        assertTrue(controller.state.value.busy)
        enrollment.requestGates.getValue(SOURCE_A).complete(Unit)
        advanceUntilIdle()
        assertEquals(
            HomeEnrollmentPhase.ENROLLMENT_PENDING,
            controller.state.value.enrollmentFor(SOURCE_A)?.phase,
        )
        assertEquals(false, controller.state.value.enrollmentFor(SOURCE_A)?.busy)
    }

    @Test
    fun cancellingTheActiveSourceClearsOnlyItsBusyState() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A), sourceOf(SOURCE_B)))
        val enrollment = FakeEnrollment().apply { requestGates[SOURCE_A] = CompletableDeferred() }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(
            MichiLinkTrustIntent.RequestEnrollment(store.sources.first { it.sourceMichiId == SOURCE_A }),
        )
        runCurrent()
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        runCurrent()
        assertEquals(false, controller.state.value.enrollmentFor(SOURCE_A)?.busy)
        assertEquals(false, controller.state.value.busy)
        enrollment.requestGates.getValue(SOURCE_A).complete(Unit)
        advanceUntilIdle()
        assertEquals(false, controller.state.value.enrollmentFor(SOURCE_A)?.busy)
    }

    @Test
    fun lateResultFromACancelledSourceCannotOverwriteTheActiveSource() = runTest {
        val store = FakeStore(sources = listOf(sourceOf(SOURCE_A), sourceOf(SOURCE_B)))
        val enrollment = FakeEnrollment().apply {
            requestGates[SOURCE_A] = CompletableDeferred()
            requestGates[SOURCE_B] = CompletableDeferred()
            requestOutcome = HomeEnrollmentCoordinator.Outcome.Pending("late-a", "2026-11-27T21:00:00Z")
        }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(
            MichiLinkTrustIntent.RequestEnrollment(store.sources.first { it.sourceMichiId == SOURCE_A }),
        )
        runCurrent()
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        runCurrent()
        controller.dispatch(
            MichiLinkTrustIntent.RequestEnrollment(store.sources.first { it.sourceMichiId == SOURCE_B }),
        )
        runCurrent()
        enrollment.requestOutcome = HomeEnrollmentCoordinator.Outcome.Pending("request-b", "2026-11-27T21:00:00Z")
        enrollment.requestGates.getValue(SOURCE_A).complete(Unit)
        advanceUntilIdle()
        assertNull(controller.state.value.enrollmentFor(SOURCE_A)?.requestId)
        assertEquals(true, controller.state.value.enrollmentFor(SOURCE_B)?.busy)
        enrollment.requestGates.getValue(SOURCE_B).complete(Unit)
        advanceUntilIdle()
        assertEquals("request-b", controller.state.value.enrollmentFor(SOURCE_B)?.requestId)
    }

    private fun membership() = HomeMembershipDto(
        homeId = HOME_A,
        deviceMichiId = "device-a",
        devicePublicKey = "key-a",
        deviceType = "mobile",
        roles = listOf("mobile_player"),
        issuedAt = "2026-11-27T21:00:00Z",
        serial = 1,
        signature = "signature",
    )

    private fun lease() = HomeSessionLease(
        client = org.michimusic.link.LinkClient(PINNED_URL, clientDeviceId = "device-a"),
        homeId = HOME_A,
        serverMichiId = SOURCE_A,
        clientMichiId = "device-a",
        canonicalOrigin = PINNED_URL,
        tlsSpkiSha256 = "b".repeat(64),
        generation = 1L,
        expiresAtMonotonicMs = Long.MAX_VALUE,
        roles = setOf("mobile_player"),
    )

    @Test
    fun anExceptionBeforeTheEnrollmentResponseReleasesBusyAndPublishesError() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply { requestThrows = IllegalStateException("boom") }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(false, state.busy)
        assertEquals(false, state.enrollment.busy)
        assertEquals(HomeEnrollmentPhase.ERROR, state.enrollment.phase)
        assertTrue(state.enrollment.message.orEmpty().contains("IllegalStateException"))
        // The active slot was released: a later operation can start.
        controller.dispatch(MichiLinkTrustIntent.RefreshEnrollment(SOURCE_A))
        advanceUntilIdle()
        assertEquals(1, enrollment.refreshes)
    }

    @Test
    fun anExceptionDuringRefreshReleasesBusyAndPublishesError() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply { refreshThrows = IllegalArgumentException("persist") }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RefreshEnrollment(SOURCE_A))
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(false, state.busy)
        assertEquals(false, state.enrollment.busy)
        assertEquals(HomeEnrollmentPhase.ERROR, state.enrollment.phase)
        assertTrue(state.enrollment.message.orEmpty().contains("IllegalArgumentException"))
    }

    @Test
    fun aCancelledRefreshCannotPublishItsLateApproval() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply {
            refreshGates[SOURCE_A] = CompletableDeferred()
        }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        advanceUntilIdle()

        controller.dispatch(MichiLinkTrustIntent.RefreshEnrollment(SOURCE_A))
        runCurrent()
        assertTrue(enrollment.refreshStarted.containsKey(SOURCE_A))
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        runCurrent()
        enrollment.refreshOutcome = HomeEnrollmentCoordinator.Outcome.EnrolledOffline(membership())
        enrollment.refreshGates.getValue(SOURCE_A).complete(Unit)
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(HomeEnrollmentPhase.ENROLLMENT_PENDING, state.enrollment.phase)
        assertEquals("request-1", state.enrollment.requestId)
        assertEquals(false, state.busy)
    }

    @Test
    fun aCancelledPollCannotPublishItsLateApproval() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply {
            approvalGates[SOURCE_A] = CompletableDeferred()
        }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        advanceUntilIdle()

        controller.dispatch(MichiLinkTrustIntent.PollEnrollment(SOURCE_A))
        runCurrent()
        assertTrue(enrollment.approvalStarted.containsKey(SOURCE_A))
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        runCurrent()
        enrollment.refreshOutcome = HomeEnrollmentCoordinator.Outcome.EnrolledOffline(membership())
        enrollment.approvalGates.getValue(SOURCE_A).complete(Unit)
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(HomeEnrollmentPhase.ENROLLMENT_PENDING, state.enrollment.phase)
        assertEquals("request-1", state.enrollment.requestId)
        assertEquals(false, state.busy)
    }

    @Test
    fun aCancelledAuthenticationCannotPublishItsLateSession() = runTest {
        val store = FakeStore()
        val authority = FakeAuthority().apply { gate = CompletableDeferred() }
        val controller = enrollmentControllerFor(store, FakeEnrollment(), authority)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.AuthenticateEnrollment(SOURCE_A))
        runCurrent()
        assertTrue(authority.started.isCompleted)
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        runCurrent()
        authority.result = Result.success(lease())
        authority.gate!!.complete(Unit)
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(HomeEnrollmentPhase.ENROLLED_OFFLINE, state.enrollment.phase)
        assertEquals(false, state.enrollment.isAuthenticated)
        assertEquals(false, state.busy)
        assertEquals(1, authority.calls)
    }

    @Test
    fun anExceptionDuringAuthenticationReleasesBusyAndPublishesError() = runTest {
        val store = FakeStore()
        val authority = FakeAuthority().apply { authThrows = IllegalStateException("auth") }
        val controller = enrollmentControllerFor(store, FakeEnrollment(), authority)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.AuthenticateEnrollment(SOURCE_A))
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(false, state.busy)
        assertEquals(false, state.enrollment.busy)
        assertEquals(HomeEnrollmentPhase.ERROR, state.enrollment.phase)
        assertTrue(state.enrollment.message.orEmpty().contains("IllegalStateException"))
    }

    @Test
    fun repeatedCancelIsANoOp() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply { requestGates[SOURCE_A] = CompletableDeferred() }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        runCurrent()
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        runCurrent()
        enrollment.requestGates.getValue(SOURCE_A).complete(Unit)
        advanceUntilIdle()

        assertEquals(false, controller.state.value.busy)
        assertEquals(false, controller.state.value.enrollmentFor(SOURCE_A)?.busy)
        assertEquals(1, enrollment.requests)
    }

    @Test
    fun aDoubleTapIssuesOnlyOneEnrollmentRequest() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply { requestGates[SOURCE_A] = CompletableDeferred() }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        val source = store.sources.single()

        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(source))
        runCurrent()
        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(source))
        runCurrent()
        enrollment.requestGates.getValue(SOURCE_A).complete(Unit)
        advanceUntilIdle()

        assertEquals(1, enrollment.requests)
        assertEquals(false, controller.state.value.busy)
    }

    @Test
    fun aRevocationCannotStartWhileEnrollmentOwnsTheBusySlot() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply { requestGates[SOURCE_A] = CompletableDeferred() }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)
        controller.dispatch(MichiLinkTrustIntent.RequestSourceRevocation(store.sources.single()))
        advanceUntilIdle()

        controller.dispatch(MichiLinkTrustIntent.RequestEnrollment(store.sources.single()))
        runCurrent()
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()
        assertEquals(0, store.sourceRevocations)

        controller.dispatch(MichiLinkTrustIntent.CancelEnrollment(SOURCE_A))
        runCurrent()
        controller.dispatch(MichiLinkTrustIntent.ConfirmRevocation)
        advanceUntilIdle()
        assertEquals(1, store.sourceRevocations)
    }

    @Test
    fun aRefreshStorageFailureKeepsTheRequestActionBlocked() = runTest {
        val store = FakeStore()
        val enrollment = FakeEnrollment().apply {
            refreshOutcome = HomeEnrollmentCoordinator.Outcome.Failure(
                "MEMBERSHIP_STORE_CORRUPT",
                "El almacén de solicitudes está dañado",
            )
        }
        val controller = enrollmentControllerFor(store, enrollment)
        load(controller)

        controller.dispatch(MichiLinkTrustIntent.RefreshEnrollment(SOURCE_A))
        advanceUntilIdle()

        val row = controller.state.value.enrollmentFor(SOURCE_A)
            ?: throw AssertionError("missing failure row")
        assertEquals(HomeEnrollmentPhase.ERROR, row.phase)
        assertTrue("expected recoveryBlocked", row.recoveryBlocked)
        assertTrue(
            "message was ${row.message}",
            row.message.orEmpty().contains("no se envió nada"),
        )
    }

    @Test
    fun ambiguousRecoveryStatesSurfaceAsExplicitErrors() = runTest {
        val cases = listOf(
            HomeEnrollmentRecovery.StorageUnavailable(
                "El almacenamiento seguro no está disponible",
            ) to "No se borraron credenciales",
            HomeEnrollmentRecovery.Corrupt(
                "El registro de membresía está dañado",
            ) to "No se borraron credenciales",
            HomeEnrollmentRecovery.IdentityMismatch(
                "La membresía pertenece a otra identidad",
            ) to "No se reenlazó automáticamente",
            HomeEnrollmentRecovery.IdentityUnavailable(
                "La identidad local no está disponible",
            ) to "No se modificó ningún dato guardado",
        )
        for ((recovery, expected) in cases) {
            val store = FakeStore()
            val enrollment = FakeEnrollment().apply { recoveryOverride = recovery }
            val controller = enrollmentControllerFor(store, enrollment)
            load(controller)

            val row = controller.state.value.enrollmentFor(SOURCE_A)
                ?: throw AssertionError("missing recovery row for $recovery")
            assertEquals(HomeEnrollmentPhase.ERROR, row.phase)
            assertTrue(
                "message was ${row.message}",
                row.message.orEmpty().contains(expected),
            )
            assertTrue(enrollment.pendings.isEmpty())
        }
    }
}
