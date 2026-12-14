package org.michimusic.player

import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PLAY05: the user toggle is relative to the real `playWhenReady` intent and the
 * buffering/ready state, not to the lagging `isPlaying` mirror.
 *
 * [Wave2UserTogglePolicy] is the decision table; the Robolectric half proves
 * [AudioController.shouldPauseForUserToggle] actually delegates to it with the
 * controller's intent fields instead of inventing a second rule.
 */
class Wave2UserTogglePolicyTest {

    @Test
    fun aRenderingPlayerIsAlwaysCancellable() {
        assertTrue(Wave2UserTogglePolicy.shouldPause(
            isPlaying = true, playWhenReady = false, buffering = false,
            ready = false, usbRecovery = false, freshStallTicket = false))
        assertTrue(Wave2UserTogglePolicy.shouldPause(
            isPlaying = true, playWhenReady = true, buffering = true,
            ready = false, usbRecovery = true, freshStallTicket = true))
    }

    @Test
    fun aReadyPlayIntentPausesEvenBeforeTheFirstFrame() {
        assertTrue(Wave2UserTogglePolicy.shouldPause(
            isPlaying = false, playWhenReady = true, buffering = false,
            ready = true, usbRecovery = false, freshStallTicket = false))
    }

    @Test
    fun aBufferingIntentIsCancellableUnlessAStallRetryOwnsIt() {
        assertTrue(Wave2UserTogglePolicy.shouldPause(
            isPlaying = false, playWhenReady = true, buffering = true,
            ready = false, usbRecovery = false, freshStallTicket = false))
        assertFalse(Wave2UserTogglePolicy.shouldPause(
            isPlaying = false, playWhenReady = true, buffering = true,
            ready = false, usbRecovery = false, freshStallTicket = true))
        assertFalse(Wave2UserTogglePolicy.shouldPause(
            isPlaying = false, playWhenReady = true, buffering = true,
            ready = false, usbRecovery = true, freshStallTicket = false))
    }

    @Test
    fun anAbsentPlayIntentDoesNotPause() {
        assertFalse(Wave2UserTogglePolicy.shouldPause(
            isPlaying = false, playWhenReady = false, buffering = true,
            ready = false, usbRecovery = false, freshStallTicket = false))
        assertFalse(Wave2UserTogglePolicy.shouldPause(
            isPlaying = false, playWhenReady = false, buffering = false,
            ready = false, usbRecovery = false, freshStallTicket = false))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AudioControllerToggleContractTest {

    private lateinit var controller: AudioController
    private lateinit var mediaController: MediaController
    private var previousUsbManager: UsbDacManager? = null

    @Before
    fun setUp() {
        previousUsbManager = PlayerDependencies.usbDacManager
        PlayerDependencies.usbDacManager = null
        mediaController = mockk(relaxed = true)
        controller = controllerWith(mediaController)
    }

    @After
    fun tearDown() {
        PlayerDependencies.usbDacManager = previousUsbManager
    }

    private fun controllerWith(controller: MediaController): AudioController {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val audioController = AudioController(context, CoroutineScope(Dispatchers.Unconfined))
        val field = AudioController::class.java.getDeclaredField("mediaController")
        field.isAccessible = true
        field.set(audioController, mediaController)
        return audioController
    }

    private fun stub(isPlaying: Boolean, playWhenReady: Boolean, playbackState: Int) {
        every { mediaController.isPlaying } returns isPlaying
        every { mediaController.playWhenReady } returns playWhenReady
        every { mediaController.playbackState } returns playbackState
    }

    @Test
    fun bufferingWithAPlayIntentIsCancellableWithoutWaitingForRendering() {
        stub(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_BUFFERING)
        assertTrue(controller.shouldPauseForUserToggle())
    }

    @Test
    fun aReadyPlayIntentIsCancellableBeforeTheFirstRenderedFrame() {
        stub(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_READY)
        assertTrue(controller.shouldPauseForUserToggle())
    }

    @Test
    fun aRenderingPlayerIsCancellable() {
        stub(isPlaying = true, playWhenReady = false, playbackState = Player.STATE_READY)
        assertTrue(controller.shouldPauseForUserToggle())
    }

    @Test
    fun anIdlePlayerWithoutAPlayIntentStartsPlaybackInsteadOfPausing() {
        stub(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_IDLE)
        assertFalse(controller.shouldPauseForUserToggle())
    }
}
