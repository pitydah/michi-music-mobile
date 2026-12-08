package org.michimusic.player

import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9EngineControlTest {
    private val track = Track(id = "same", title = "A", filepath = "content://ui9/a")
    private val entries = ui9SelectionEntries(listOf(track, track))
    private val items = ui9SelectionItems(entries)
    private fun engine(): Player = mockk<Player>(relaxed = true).also { p ->
        every { p.mediaItemCount } returns 2
        every { p.currentMediaItemIndex } returns 1
        every { p.currentMediaItem } returns items[1]
        every { p.getMediaItemAt(1) } returns items[1]
        every { p.duration } returns 1000L
        every { p.isCurrentMediaItemSeekable } returns true
    }
    @Test fun seekUsesExactOccurrenceAndNeverClamps() {
        val p = engine(); val epoch = UI9QueueRequestEpoch()
        assertFalse(ui9SeekEngineOccurrence(p, epoch, entries[0], 1, 2, 0) {})
        assertFalse(ui9SeekEngineOccurrence(p, epoch, entries[1], 1, 2, 1001) {})
        assertTrue(ui9SeekEngineOccurrence(p, epoch, entries[1], 1, 2, 400) {})
        verify(exactly = 1) { p.seekTo(400L) }
        verify(exactly = 1) { p.seekTo(any<Long>()) }
    }
    @Test fun reentrantReplacementPreventsSeek() {
        val p = engine(); val epoch = UI9QueueRequestEpoch()
        assertFalse(ui9SeekEngineOccurrence(p, epoch, entries[1], 1, 2, 0) { epoch.beginReplacement() })
        verify(exactly = 0) { p.seekTo(any<Long>()) }
    }
    @Test fun rapidRepeatReadsActualPlayerAndVerifiesEveryChange() {
        val p = engine(); val epoch = UI9QueueRequestEpoch(); var mode = 0
        every { p.repeatMode } answers { mode }
        every { p.repeatMode = any() } answers { mode = firstArg() }
        for (next in listOf(1, 2, 0)) {
            assertEquals(UI9LocalControlResult.CONFIRMED, ui9ApplyEngineMode(p, epoch, entries[1], 1, 2, UI9LocalMode.REPEAT_ONE_FIRST, null))
            assertEquals(next, mode)
        }
    }
    @Test fun modeSetterWithoutReadbackIsOnlyAccepted() {
        val p = engine(); val epoch = UI9QueueRequestEpoch()
        every { p.shuffleModeEnabled } returns false
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9ApplyEngineMode(p, epoch, entries[1], 1, 2, UI9LocalMode.SHUFFLE, null))
        assertEquals(UI9LocalControlResult.REJECTED, ui9ApplyEngineMode(p, epoch, entries[0], 1, 2, UI9LocalMode.SHUFFLE, null))
        verify(exactly = 1) { p.shuffleModeEnabled = true }
    }
}
