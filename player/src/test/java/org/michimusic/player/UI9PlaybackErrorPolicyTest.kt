package org.michimusic.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9PlaybackErrorPolicyTest {
    private fun error(code: Int) = PlaybackException("test failure", null, code)

    @Test fun missingFilePausesWithoutReplacingOrRestartingTheSelectedOccurrence() {
        val player = mockk<Player>(relaxed = true)
        val failure = error(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        every { player.playerError } returns failure
        every { player.hasNextMediaItem() } returns true
        assertTrue(pauseOnCurrentPlaybackError(player, failure))
        verify(exactly = 1) { player.pause() }
        verify(exactly = 0) { player.seekToNextMediaItem() }
        verify(exactly = 0) { player.prepare() }
        verify(exactly = 0) { player.play() }
    }

    @Test fun outputFailureAlsoPausesWithoutAdvancing() {
        val player = mockk<Player>(relaxed = true)
        val failure = error(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)
        every { player.playerError } returns failure
        assertTrue(pauseOnCurrentPlaybackError(player, failure))
        verify(exactly = 1) { player.pause() }
        verify(exactly = 0) { player.seekToNextMediaItem() }
    }

    @Test fun oldErrorCannotPauseANewSelectionEvenWhenErrorCodeMatches() {
        val player = mockk<Player>(relaxed = true)
        val old = error(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        every { player.playerError } returns error(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        assertFalse(pauseOnCurrentPlaybackError(player, old))
        every { player.playerError } returns null
        assertFalse(pauseOnCurrentPlaybackError(player, old))
        verify(exactly = 0) { player.pause() }
        verify(exactly = 0) { player.seekToNextMediaItem() }
    }
}
