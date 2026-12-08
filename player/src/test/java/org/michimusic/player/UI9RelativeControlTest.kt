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
class UI9RelativeControlTest {
    private val a = Track(id = "a", title = "A", filepath = "content://a")
    private val b = Track(id = "b", title = "B", filepath = "content://b")
    private val entries = ui9SelectionEntries(listOf(a, b, a))
    private val items = ui9SelectionItems(entries)
    private fun engine(initial: Int = 0): Player = mockk<Player>(relaxed = true).also { p ->
        var index = initial
        every { p.mediaItemCount } returns items.size
        every { p.currentMediaItemIndex } answers { index }
        every { p.currentMediaItem } answers { items[index] }
        every { p.playerError } returns null
        for (i in items.indices) every { p.getMediaItemAt(i) } returns items[i]
        every { p.nextMediaItemIndex } returns 2 // shuffled order, duplicate song
        every { p.previousMediaItemIndex } returns 1
        every { p.seekToDefaultPosition(any()) } answers { index = firstArg() }
    }
    @Test fun shuffledDestinationUsesExactDuplicateOccurrence() {
        val p = engine(); val epoch = UI9QueueRequestEpoch()
        val result = ui9SkipEngineRelative(p, epoch, entries, 0, true, { true }) {}
        assertEquals(UI9LocalControlResult.CONFIRMED, result.result)
        assertEquals(entries[2].entryId, result.occurrence)
        verify(exactly = 1) { p.seekToDefaultPosition(2) }
    }
    @Test fun staleActiveIndexDoesNotDispatch() {
        val p = engine(1)
        assertEquals(UI9LocalControlResult.REJECTED, ui9SkipEngineRelative(p, UI9QueueRequestEpoch(), entries, 0, true, { true }) {}.result)
        verify(exactly = 0) { p.seekToDefaultPosition(any()) }
    }
    @Test fun reentrantGenerationBeforeDispatchRejects() {
        val p = engine(); val epoch = UI9QueueRequestEpoch()
        val result = ui9SkipEngineRelative(p, epoch, entries, 0, true, { true }) { epoch.beginReplacement() }
        assertEquals(UI9LocalControlResult.REJECTED, result.result)
        verify(exactly = 0) { p.seekToDefaultPosition(any()) }
    }
    @Test fun missingReadbackIsOnlyAccepted() {
        val p = engine(); every { p.seekToDefaultPosition(any()) } answers { Unit }
        val result = ui9SkipEngineRelative(p, UI9QueueRequestEpoch(), entries, 0, true, { true }) {}
        assertEquals(UI9LocalControlResult.ACCEPTED, result.result); assertNull(result.occurrence)
    }
    @Test fun previousUsesEngineOrderAndUnavailableBoundaryRejects() {
        val p = engine(2)
        assertEquals(entries[1].entryId, ui9SkipEngineRelative(p, UI9QueueRequestEpoch(), entries, 2, false, { true }) {}.occurrence)
        every { p.nextMediaItemIndex } returns -1
        assertEquals(UI9LocalControlResult.REJECTED, ui9SkipEngineRelative(p, UI9QueueRequestEpoch(), entries, 1, true, { true }) {}.result)
    }
    @Test fun sameOccurrenceRestartIsNotConfirmedByUnchangedIndex() {
        val p = engine(); every { p.nextMediaItemIndex } returns 0
        val result = ui9SkipEngineRelative(p, UI9QueueRequestEpoch(), entries, 0, true, { true }) {}
        assertEquals(UI9LocalControlResult.ACCEPTED, result.result); assertNull(result.occurrence)
        verify(exactly = 1) { p.seekToDefaultPosition(0) }
    }
    @Test fun preDispatchHookFailureDoesNotSendSeek() {
        val p = engine()
        val result = ui9SkipEngineRelative(p, UI9QueueRequestEpoch(), entries, 0, true, { true }) { error("before") }
        assertEquals(UI9LocalControlResult.REJECTED, result.result)
        verify(exactly = 0) { p.seekToDefaultPosition(any()) }
    }
    @Test fun exceptionAfterDispatchIsNeverDefiniteRejection() {
        val p = engine(); every { p.seekToDefaultPosition(any()) } throws IllegalStateException("uncertain")
        assertEquals(UI9LocalControlResult.ACCEPTED, ui9SkipEngineRelative(p, UI9QueueRequestEpoch(), entries, 0, true, { true }) {}.result)
    }
}
