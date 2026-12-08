package org.michimusic.player

import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9EnginePresentationTest {
    private val entries = ui9SelectionEntries(listOf(Track(id="a", title="A", filepath="content://ui9/a"), Track(id="b", title="B", filepath="content://ui9/b")))
    private val items = ui9SelectionItems(entries)
    private fun engine(): Player = mockk<Player>(relaxed = true).also { p ->
        every { p.mediaItemCount } returns 2
        every { p.currentMediaItemIndex } returns 1
        every { p.currentMediaItem } returns items[1]
        every { p.getMediaItemAt(0) } returns items[0]
        every { p.getMediaItemAt(1) } returns items[1]
        every { p.playbackState } returns Player.STATE_READY
        every { p.isPlaying } returns true
        every { p.currentPosition } returns 123L
        every { p.duration } returns 8000L
        every { p.playerError } returns null
    }
    @Test fun presentationUsesEngineIndexPositionAndPlaying() {
        val observed = requireNotNull(ui9EnginePresentation(engine(), entries))
        assertEquals(entries[1].entryId, observed.entries[observed.index].entryId)
        assertEquals(123L, observed.position)
        assertEquals(8000L, observed.duration)
        assertTrue(observed.playing)
    }
    @Test fun conflictingActiveOccurrenceDoesNotPresentAnotherSong() {
        val p = engine()
        every { p.currentMediaItem } returns items[0]
        assertNull(ui9EnginePresentation(p, entries))
    }
    @Test fun bufferingWithContradictoryPlayingFlagIsNotPlaying() {
        val p = engine()
        every { p.playbackState } returns Player.STATE_BUFFERING
        val observed = requireNotNull(ui9EnginePresentation(p, entries))
        assertFalse(observed.playing)
        assertEquals(PlaybackStatus.Buffering, observed.status)
    }
    @Test fun pausedEngineDoesNotInheritOptimisticPlaying() {
        val p = engine()
        every { p.isPlaying } returns false
        val observed = requireNotNull(ui9EnginePresentation(p, entries))
        assertFalse(observed.playing)
        assertEquals(PlaybackStatus.Paused, observed.status)
    }
}
