package org.michimusic.mobile.playback

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.michimusic.player.UsbDacManager

/**
 * FB-02: the terminal result of a pending sensitive recovery belongs to one
 * exact consumption context. A new selection (including the same track or a
 * different occurrence), a remote authority handoff or a route-generation change
 * must invalidate the report instead of attributing the terminal to newer intent.
 *
 * Selection identity is the production signal: every new queue choice advances
 * the controller selection epoch. The queue itself is not snapshotted because
 * Media3 reconciles the prepared handoff queue after admission.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UI9HandoffRecoveryConsumptionTest {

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
        every { controller.resumePreparedHandoffResult(any()) } returns pendingResume()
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

    private fun pendingResume() =
        AudioController.HandoffResumeResult(true, playDispatched = false,
            recoveryPending = true, transactionId = TRANSACTION, selectionGeneration = SELECTION)

    private fun handOffToPhone() {
        manager.handoffTo(PlaybackEndpoint.LocalPhone) { _, _ -> }
        testDispatcher.scheduler.advanceUntilIdle()
    }

    private fun answerTerminalWith(mutate: () -> Unit) {
        coEvery { controller.awaitHandoffRecoveryTerminal(TRANSACTION) } coAnswers {
            mutate()
            HandoffRecoveryState.DISPATCHED
        }
    }

    private fun reportedDispatched() =
        manager.sessionState.value.statusMessage?.contains("Play despachado") == true

    private fun stillPending() =
        manager.sessionState.value.statusMessage?.contains("pendiente") == true

    @Test
    fun aNewSelectionCannotConsumeTheOldTerminal() {
        answerTerminalWith { selectionCurrent = false }
        handOffToPhone()
        assertFalse("an old terminal must not describe a newer selection", reportedDispatched())
        assertFalse("the pending message must not remain indefinitely", stillPending())
    }

    @Test
    fun aRouteGenerationChangeCannotConsumeTheOldTerminal() {
        val usb = mockk<UsbDacManager>(relaxed = true)
        var generation = 3L
        every { usb.manualStallRouteGeneration } answers { generation }
        PlayerDependencies.usbDacManager = usb
        answerTerminalWith { generation = 7L }
        handOffToPhone()
        assertFalse("a changed route generation must invalidate the old terminal",
            reportedDispatched())
        assertFalse("the pending message must not remain indefinitely", stillPending())
    }

    @Test
    fun aRemoteAuthorityHandoffCannotConsumeTheOldTerminal() {
        answerTerminalWith { manager.attachRemote(remoteEndpoint()) { _, _ -> } }
        handOffToPhone()
        assertFalse("a remote authority handoff must invalidate the old terminal",
            reportedDispatched())
        assertFalse("the pending message must not remain indefinitely", stillPending())
    }

    @Test
    fun anUnknownTerminalIsResolvedWithoutClaimingPlayback() {
        coEvery { controller.awaitHandoffRecoveryTerminal(TRANSACTION) } returns
            HandoffRecoveryState.UNKNOWN
        handOffToPhone()
        assertFalse("an unknown terminal must never claim a Play", reportedDispatched())
        assertFalse("an unknown terminal must not leave the pending message", stillPending())
        assertTrue("the resolution must state the absence of a verifiable result",
            manager.sessionState.value.statusMessage?.contains("sin resultado verificable") == true)
    }

    @Test
    fun anUnchangedContextStillReportsTheTruthfulTerminal() {
        answerTerminalWith { }
        handOffToPhone()
        assertTrue("an unchanged consumption context must still report the terminal",
            reportedDispatched())
    }

    @Test
    fun selectingTheLocalEndpointPublishesTheLocalAuthoritySynchronously() {
        PlayerDependencies.publishOutputAuthority(REMOTE_ID, false)
        manager.selectLocalEndpoint()
        // No dispatcher advance: the resume in the same turn must see a local owner.
        assertEquals("local_phone", PlayerDependencies.outputAuthority.value.endpointId)
        assertTrue(PlayerDependencies.outputAuthority.value.isLocal)
    }

    private companion object {
        const val REMOTE_ID = "remote_recovery_consumption"
        const val TRANSACTION = 41L
        const val SELECTION = 7L
    }
}
