package org.michimusic.player

import android.content.Context
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlayerControllerTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var controller: PlayerController
    private lateinit var context: Context

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        // ExoPlayer can be instantiated in Robolectric
        controller = PlayerController(context)
    }

    @After
    fun teardown() {
        controller.release()
        Dispatchers.resetMain()
    }

    @Test
    fun `playQueue updates state and sets media items`() {
        val tracks = listOf(
            Track(id = "1", title = "T1", artist = "A", filepath = "http://fake.url/1.mp3", duration = 10000L),
            Track(id = "2", title = "T2", artist = "A", filepath = "http://fake.url/2.mp3", duration = 20000L)
        )
        
        controller.playQueue(tracks, 0)
        
        val state = controller.state.value
        assertEquals(2, state.queue.size)
        assertEquals("1", state.currentTrack?.id)
        // Signal Truth: isPlaying must NOT be optimistically set to true before player confirmation
        assertEquals(PlaybackStatus.Buffering, state.playbackStatus)
        assertEquals(0, state.queueIndex)
    }

    @Test
    fun `addToQueue appends track to queue`() {
        val track1 = Track(id = "1", title = "T1", filepath = "http://fake.url/1.mp3")
        controller.playQueue(listOf(track1))
        
        val track2 = Track(id = "2", title = "T2", filepath = "http://fake.url/2.mp3")
        controller.addToQueue(track2)
        
        val state = controller.state.value
        assertEquals(2, state.queue.size)
        assertEquals("2", state.queue[1].id)
    }

    @Test
    fun `clearQueue removes all tracks`() {
        val track1 = Track(id = "1", title = "T1", filepath = "http://fake.url/1.mp3")
        controller.playQueue(listOf(track1))
        
        controller.clearQueue()
        
        val state = controller.state.value
        assertEquals(0, state.queue.size)
        assertEquals(null, state.currentTrack)
    }

    @Test
    fun `setRepeatMode updates exoplayer repeat mode`() {
        controller.setRepeatMode(Player.REPEAT_MODE_ALL)
        
        // ExoPlayer state is synchronous in Robolectric thread
        assertEquals(Player.REPEAT_MODE_ALL, controller.getExoPlayer().repeatMode)
    }

    @Test
    fun `toggleShuffle updates exoplayer shuffle mode`() {
        val initial = controller.getExoPlayer().shuffleModeEnabled
        controller.toggleShuffle()
        assertEquals(!initial, controller.getExoPlayer().shuffleModeEnabled)
    }

    @Test
    fun `playNext inserts track directly after current index`() {
        val track1 = Track(id = "1", title = "T1", filepath = "http://fake.url/1.mp3")
        val track2 = Track(id = "2", title = "T2", filepath = "http://fake.url/2.mp3")
        val trackNext = Track(id = "3", title = "T3", filepath = "http://fake.url/3.mp3")

        controller.playQueue(listOf(track1, track2), startIndex = 0)
        controller.playNext(trackNext)

        val state = controller.state.value
        assertEquals(3, state.queue.size)
        assertEquals("3", state.queue[1].id)
        assertEquals("2", state.queue[2].id)
    }

    @Test
    fun `moveQueueItem swaps positions accurately in queue`() {
        val track1 = Track(id = "1", title = "T1", filepath = "http://fake.url/1.mp3")
        val track2 = Track(id = "2", title = "T2", filepath = "http://fake.url/2.mp3")
        val track3 = Track(id = "3", title = "T3", filepath = "http://fake.url/3.mp3")

        controller.playQueue(listOf(track1, track2, track3), startIndex = 0)
        controller.moveQueueItem(0, 2)

        val state = controller.state.value
        assertEquals(listOf("2", "3", "1"), state.queue.map { it.id })
    }

    @Test
    fun `moveQueueItem boundary tests with invalid indices or single item do not alter queue`() {
        val track1 = Track(id = "1", title = "T1", filepath = "http://fake.url/1.mp3")
        controller.playQueue(listOf(track1), startIndex = 0)

        // Invalid moves on single item queue
        controller.moveQueueItem(0, 0)
        controller.moveQueueItem(0, 1)
        controller.moveQueueItem(-1, 0)

        assertEquals(1, controller.state.value.queue.size)
        assertEquals("1", controller.state.value.queue.first().id)
    }

    @Test
    fun `playNext with empty queue creates single track queue at index 0`() {
        val track1 = Track(id = "1", title = "T1", filepath = "http://fake.url/1.mp3")
        controller.playNext(track1)

        val state = controller.state.value
        assertEquals(1, state.queue.size)
        assertEquals("1", state.queue.first().id)
    }

    @Test
    fun `timeline synchronization updates state queue when player items are modified directly`() {
        val track1 = Track(id = "1", title = "T1", filepath = "http://fake.url/1.mp3")
        val track2 = Track(id = "2", title = "T2", filepath = "http://fake.url/2.mp3")
        controller.playQueue(listOf(track1, track2))

        val exo = controller.getExoPlayer()
        assertEquals(2, exo.mediaItemCount)

        // Directly remove media item from ExoPlayer to verify onTimelineChanged sync
        exo.removeMediaItem(0)
        assertEquals(1, controller.state.value.queue.size)
        assertEquals("2", controller.state.value.queue.first().id)
    }

    @Test
    fun `timeline synchronization preserves duplicate track entries without collapsing`() {
        val trackA1 = Track(id = "repeat_id", title = "Song A", filepath = "http://fake.url/a.mp3")
        val trackB = Track(id = "other_id", title = "Song B", filepath = "http://fake.url/b.mp3")
        val trackA2 = Track(id = "repeat_id", title = "Song A", filepath = "http://fake.url/a.mp3")

        controller.playQueue(listOf(trackA1, trackB, trackA2))

        val state = controller.state.value
        assertEquals(3, state.queue.size)
        assertEquals(listOf("repeat_id", "other_id", "repeat_id"), state.queue.map { it.id })

        val exo = controller.getExoPlayer()
        assertEquals(3, exo.mediaItemCount)
        val original = controller.state.value.queueEntries.map { it.entryId }

        // Move the second occurrence of A before the first, then move B to the front.
        exo.moveMediaItem(2, 0)
        assertEquals(listOf(original[2], original[0], original[1]), controller.state.value.queueEntries.map { it.entryId })
        exo.moveMediaItem(2, 0)
        assertEquals(3, controller.state.value.queue.size)
        assertEquals(listOf("other_id", "repeat_id", "repeat_id"), controller.state.value.queue.map { it.id })
        assertEquals(listOf(original[1], original[2], original[0]), controller.state.value.queueEntries.map { it.entryId })
    }

    @Test
    fun `adversarial out of order callbacks between identical configs in PlayerController maintains accurate generation and track attachment`() {
        val mockUsb = io.mockk.mockk<UsbDacManager>(relaxed = true)
        val routeObserver = DefaultAudioRouteObserver()
        io.mockk.every { mockUsb.getAudioRouteObserver() } returns routeObserver
        io.mockk.every { mockUsb.preferredDeviceFlow } returns
            kotlinx.coroutines.flow.MutableStateFlow<android.media.AudioDeviceInfo?>(null)

        val tracker = SignalTruthTracker()
        tracker.setPlaybackActive(true)

        val playerCtrl = PlayerController(
            context = context,
            usbDacManager = mockUsb,
            signalTruthTracker = tracker,
        )

        try {
            val track1 = io.mockk.mockk<android.media.AudioTrack>(relaxed = true)
            val track2 = io.mockk.mockk<android.media.AudioTrack>(relaxed = true)

            io.mockk.every { track1.state } returns android.media.AudioTrack.STATE_INITIALIZED
            io.mockk.every { track2.state } returns android.media.AudioTrack.STATE_INITIALIZED

            val configA = androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig(
                /* encoding = */ androidx.media3.common.C.ENCODING_PCM_16BIT,
                /* sampleRate = */ 48000,
                /* channelConfig = */ android.media.AudioFormat.CHANNEL_OUT_STEREO,
                /* tunneling = */ false,
                /* offload = */ false,
                /* bufferSize = */ 4096,
            )

            // Track 1 is created with generation 1
            val gen1 = playerCtrl.registerCreatedAudioTrack(track1, configA)
            assertEquals(1L, gen1)
            assertEquals(track1, routeObserver.activeObservedAudioTrack)

            // Track 2 is created with generation 2 (same exact configA!)
            val gen2 = playerCtrl.registerCreatedAudioTrack(track2, configA)
            assertEquals(2L, gen2)
            assertEquals(track2, routeObserver.activeObservedAudioTrack)

            // Initialization callbacks arrive (track 1 first, then track 2)
            playerCtrl.audioRendererEventListener.onAudioTrackInitialized(configA)
            playerCtrl.audioRendererEventListener.onAudioTrackInitialized(configA)

            // Provider-owned lifecycle: config-only callbacks must not publish
            // a second physical identity to SignalTruthTracker.
            assertEquals(null, tracker.observation.value.outputConfig)

            // Now track 1 finishes releasing in background executor (its state becomes STATE_UNINITIALIZED)
            io.mockk.every { track1.state } returns android.media.AudioTrack.STATE_UNINITIALIZED
            io.mockk.every { track2.state } returns android.media.AudioTrack.STATE_INITIALIZED

            // Callback for track 1 release arrives:
            playerCtrl.audioRendererEventListener.onAudioTrackReleased(configA)

            // RouteObserver MUST NOT detach track 2 because track 1 was the released one!
            assertEquals(track2, routeObserver.activeObservedAudioTrack)
            assertEquals(null, tracker.observation.value.outputConfig)

            // When track 2 eventually releases:
            io.mockk.every { track2.state } returns android.media.AudioTrack.STATE_UNINITIALIZED
            playerCtrl.audioRendererEventListener.onAudioTrackReleased(configA)

            // Provider-owned lifecycle: a config-only release cannot detach it.
            assertEquals(track2, routeObserver.activeObservedAudioTrack)
        } finally {
            playerCtrl.release()
        }
    }

    @Test
    fun `exclusive lab transition alone never reports the request as handled`() {
        val mockUsb = io.mockk.mockk<UsbDacManager>(relaxed = true)
        io.mockk.every { mockUsb.getAudioRouteObserver() } returns DefaultAudioRouteObserver()
        io.mockk.every { mockUsb.preferredDeviceFlow } returns
            kotlinx.coroutines.flow.MutableStateFlow<android.media.AudioDeviceInfo?>(null)
        io.mockk.every { mockUsb.isRecoveryRequired } returns false
        io.mockk.every { mockUsb.manualStallRouteGeneration } returns 0L

        val playerCtrl = PlayerController(context = context, usbDacManager = mockUsb)
        try {
            playerCtrl.playQueue(listOf(Track(id = "m17-lab", title = "MW-UI9-17 lab",
                filepath = "http://fake.url/m17-lab.mp3", duration = 10_000L)), 0)
            val field = playerCtrl.javaClass.getDeclaredField("exclusiveLabTransition")
            field.isAccessible = true
            field.setBoolean(playerCtrl, true)
            assertEquals(
                LocalPlayAdmission.Rejected,
                playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON),
            )
        } finally {
            playerCtrl.release()
        }
    }

    @Test
    fun `in-flight usb resume without a pending boundary never reports handled`() {
        val mockUsb = io.mockk.mockk<UsbDacManager>(relaxed = true)
        io.mockk.every { mockUsb.getAudioRouteObserver() } returns DefaultAudioRouteObserver()
        io.mockk.every { mockUsb.preferredDeviceFlow } returns
            kotlinx.coroutines.flow.MutableStateFlow<android.media.AudioDeviceInfo?>(null)
        io.mockk.every { mockUsb.isRecoveryRequired } returns false
        io.mockk.every { mockUsb.manualStallRouteGeneration } returns 0L

        val playerCtrl = PlayerController(context = context, usbDacManager = mockUsb)
        try {
            playerCtrl.playQueue(listOf(Track(id = "m17-usb", title = "MW-UI9-17 usb",
                filepath = "http://fake.url/m17-usb.mp3", duration = 10_000L)), 0)
            val field = playerCtrl.javaClass.getDeclaredField("usbResumeInProgress")
            field.isAccessible = true
            field.setBoolean(playerCtrl, true)
            assertEquals(
                LocalPlayAdmission.Rejected,
                playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON),
            )
        } finally {
            playerCtrl.release()
        }
    }

    @Test
    fun `sensitive recovery refusal is rejected instead of reported as handled`() {
        val mockUsb = io.mockk.mockk<UsbDacManager>(relaxed = true)
        io.mockk.every { mockUsb.getAudioRouteObserver() } returns DefaultAudioRouteObserver()
        io.mockk.every { mockUsb.preferredDeviceFlow } returns
            kotlinx.coroutines.flow.MutableStateFlow<android.media.AudioDeviceInfo?>(null)
        io.mockk.every { mockUsb.isRecoveryRequired } returns false
        io.mockk.every { mockUsb.manualStallRouteGeneration } returns 0L

        val playerCtrl = PlayerController(context = context, usbDacManager = mockUsb)
        try {
            val track = Track(
                id = "m11-red",
                title = "MW-UI9-11 RED",
                filepath = "http://fake.url/m11-red.mp3",
                duration = 10_000L,
            )
            playerCtrl.playQueue(listOf(track), 0)

            io.mockk.every { mockUsb.isRecoveryRequired } returns true
            io.mockk.every { mockUsb.speakerRecoveryPendingDeviceId } returns null
            io.mockk.every { mockUsb.recoverToSpeakerAfterManualPlay() } returns false

            assertEquals(
                LocalPlayAdmission.Rejected,
                playerCtrl.admitLocalPlay(PlayCommandOrigin.IN_APP_UI_BUTTON),
            )
        } finally {
            playerCtrl.release()
        }
    }
}
