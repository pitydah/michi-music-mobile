package org.michimusic.mobile.playback

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.Track
import org.michimusic.link.ConnectionManager
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiscovery
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.player.AudioController
import org.michimusic.player.HandoffRecoveryState
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.PlayerState

/**
 * FB-04: a pending sensitive-recovery message is a report, never a permanent
 * state. Every terminal (including an absent one) resolves the message, the await
 * is bounded, a cancelled await retires it, and only a really dispatched Play
 * opens the owning selection fence.
 *
 * Consumer: PlaybackSessionManager.handoffTo(LocalPhone) after
 * AudioController.resumePreparedHandoffResult reports a recovery transaction.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UI9HandoffRecoveryLifecycleTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = CoroutineScope(
        SupervisorJob() + testDispatcher + CoroutineExceptionHandler { _, _ -> },
    )
    private lateinit var manager: PlaybackSessionManager
    private lateinit var controller: AudioController
    private lateinit var state: MutableStateFlow<PlaybackSessionState>
    private var selectionCurrent = true
    private val queue = listOf(Track(id = "a", title = "A", filepath = "content://ui9/a"))

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        PlayerDependencies.resetTestingOverrides()
        selectionCurrent = true
        controller = mockk<AudioController>(relaxed = true)
        every { controller.isSelectionCurrent(SELECTION) } answers { selectionCurrent }
        val linkClient = mockk<LinkClient>(relaxed = true)
        coEvery { linkClient.sendPlaybackCommand("pause") } returns Result.success("ok")
        val connectionManager = object : ConnectionManager(mockk(relaxed = true), mockk(relaxed = true)) {
            override fun getClient(deviceId: String): LinkClient? =
                if (deviceId == REMOTE_ID) linkClient else null
        }
        connectionManager.updateState(REMOTE_ID, SyncConnectionState.CONNECTED)
        every { controller.state } returns MutableStateFlow(PlayerState())
        val discovery = mockk<LinkDiscovery>(relaxed = true)
        every { discovery.peers } returns MutableStateFlow(emptyMap())
        val registry = mockk<PairedDeviceRegistry>(relaxed = true)
        every { registry.getAllDevices() } returns emptyList()
        manager = PlaybackSessionManager(controller, connectionManager, discovery, registry,
            scope = testScope)
        manager.attachRemote(remoteEndpoint()) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
        @Suppress("UNCHECKED_CAST")
        state = PlaybackSessionManager::class.java.getDeclaredField("_sessionState")
            .apply { isAccessible = true }.get(manager) as MutableStateFlow<PlaybackSessionState>
        state.value = state.value.copy(queue = queue, queueItemIds = listOf("occurrence-a"),
            queueIndex = 0, position = 0L, isPlaying = true)
        coEvery { controller.prepareQueueForHandoff(queue, 0, 0L, any()) } returns true
        every { controller.resumePreparedHandoffResult(any()) } returns AudioController.HandoffResumeResult(
            resumed = true, playDispatched = false, recoveryPending = true,
            transactionId = TRANSACTION, selectionGeneration = SELECTION)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        runCatching { testDispatcher.scheduler.advanceUntilIdle() }
        try {
            PlayerDependencies.usbDacManager = null
            PlayerDependencies.resetTestingOverrides()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun remoteEndpoint() =
        PlaybackEndpoint(REMOTE_ID, "Remote", EndpointType.DESKTOP_PLAYER, isLocal = false)

    private fun handOffToPhone() {
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
    }

    private fun answerTerminal(state: HandoffRecoveryState) {
        coEvery { controller.awaitHandoffRecoveryTerminal(TRANSACTION) } returns state
    }

    private fun status(): String = manager.sessionState.value.statusMessage.orEmpty()

    private fun stillPending() = status().contains("pendiente")

    @Test
    fun aRejectedTerminalRetiresThePendingMessage() {
        answerTerminal(HandoffRecoveryState.REJECTED)
        handOffToPhone()
        assertFalse("a rejected recovery must not stay pending", stillPending())
        assertTrue(status(), status().contains("rechazada"))
        verify(exactly = 0) { controller.onHandoffRecoveryDispatched(any()) }
    }

    @Test
    fun aCancelledTerminalRetiresThePendingMessage() {
        answerTerminal(HandoffRecoveryState.CANCELLED)
        handOffToPhone()
        assertFalse("a cancelled recovery must not stay pending", stillPending())
        assertTrue(status(), status().contains("cancelada"))
        verify(exactly = 0) { controller.onHandoffRecoveryDispatched(any()) }
    }

    @Test
    fun aRevokedTerminalRetiresThePendingMessage() {
        answerTerminal(HandoffRecoveryState.REVOKED)
        handOffToPhone()
        assertFalse("a revoked recovery must not stay pending", stillPending())
        assertTrue(status(), status().contains("revocada"))
    }

    @Test
    fun aFailedTerminalRetiresThePendingMessage() {
        answerTerminal(HandoffRecoveryState.FAILED)
        handOffToPhone()
        assertFalse("a failed recovery must not stay pending", stillPending())
        assertTrue(status(), status().contains("fallida"))
    }

    @Test
    fun aDispatchedTerminalReportsTheDispatchWithoutCertifyingPlayback() {
        answerTerminal(HandoffRecoveryState.DISPATCHED)
        handOffToPhone()
        assertFalse("a dispatched recovery must not stay pending", stillPending())
        assertTrue(status(), status().contains("Play despachado"))
        assertTrue("a dispatch must not be presented as a playback certification",
            status().contains("no certificada"))
    }

    @Test
    fun anAbsentTerminalCannotLeaveAnIndefinitePendingMessage() {
        coEvery { controller.awaitHandoffRecoveryTerminal(TRANSACTION) } coAnswers { awaitCancellation() }
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { _, _ -> }
        testDispatcher.scheduler.runCurrent()
        assertTrue("the pending message must exist before the terminal", stillPending())
        testDispatcher.scheduler.advanceTimeBy(59_999L)
        assertTrue("the await must not be cut short before the declared bound", stillPending())
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse("a lost terminal must not stay pending", stillPending())
        assertTrue("the absence of a terminal must be stated", status().contains("sin resultado verificable"))
        assertEquals("the bound is the declared 60 s constant", 60_000L,
            testDispatcher.scheduler.currentTime)
    }

    @Test
    fun aCancelledAwaitRetiresThePendingMessage() {
        coEvery { controller.awaitHandoffRecoveryTerminal(TRANSACTION) } coAnswers {
            throw CancellationException("service recreated")
        }
        handOffToPhone()
        assertFalse("an interrupted await must not stay pending", stillPending())
        assertTrue(status(), status().contains("interrumpida"))
    }

    @Test
    fun aDispatchedTerminalCompletesTheOwningSelectionFence() {
        answerTerminal(HandoffRecoveryState.DISPATCHED)
        handOffToPhone()
        verify(exactly = 1) { controller.onHandoffRecoveryDispatched(SELECTION) }
    }

    @Test
    fun anUnknownTerminalNeverCompletesTheFence() {
        answerTerminal(HandoffRecoveryState.UNKNOWN)
        handOffToPhone()
        verify(exactly = 0) { controller.onHandoffRecoveryDispatched(any()) }
    }

    @Test
    fun aSubstitutedSelectionNeverCompletesTheFence() {
        answerTerminal(HandoffRecoveryState.DISPATCHED)
        selectionCurrent = false
        handOffToPhone()
        verify(exactly = 0) { controller.onHandoffRecoveryDispatched(any()) }
        assertFalse("a substituted selection must not keep a pending message", stillPending())
    }

    private companion object {
        const val REMOTE_ID = "remote_handoff_lifecycle"
        const val TRANSACTION = 51L
        const val SELECTION = 9L
    }
}
