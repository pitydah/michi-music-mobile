package org.michimusic.player

import androidx.media3.common.MediaItem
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
class UI9EngineQueueMutationTest {
    private val song = Track(id = "a", title = "A", filepath = "content://ui9/a")
    private val entries = ui9SelectionEntries(listOf(song, song, song.copy(id = "b", filepath = "content://ui9/b")))
    private val items = ui9SelectionItems(entries)
    private fun engine(initial: List<MediaItem> = items): Player {
        val player = mockk<Player>(relaxed = true)
        var queue = initial.toMutableList()
        var index = 0
        every { player.mediaItemCount } answers { queue.size }
        every { player.currentMediaItemIndex } answers { index }
        every { player.currentMediaItem } answers { queue.getOrNull(index) }
        every { player.getMediaItemAt(any()) } answers { queue[firstArg<Int>()] }
        every { player.moveMediaItem(any(), any()) } answers { queue.add(secondArg<Int>(), queue.removeAt(firstArg<Int>())) }
        every { player.removeMediaItem(any()) } answers { queue.removeAt(firstArg<Int>()); Unit }
        every { player.seekTo(any<Int>(), any<Long>()) } answers { index = firstArg() }
        return player
    }
    @Test fun moveAndRemoveCheckExactOccurrences() {
        val player = engine()
        val epoch = UI9QueueRequestEpoch()
        assertTrue(ui9MutateEngine(player, epoch, entries, UI9QueueMutation.Move(1, 2)) {})
        assertFalse(ui9MutateEngine(player, epoch, entries, UI9QueueMutation.Remove(1)) {})
        val changed = listOf(entries[0], entries[2], entries[1])
        assertTrue(ui9MutateEngine(player, epoch, changed, UI9QueueMutation.Remove(2)) {})
        verify(exactly = 1) { player.removeMediaItem(2) }
        verify(exactly = 0) { player.removeMediaItem(1) }
    }
    @Test fun staleVectorAndPendingReplacementRejectBeforeDispatch() {
        val player = engine(listOf(items[1], items[0], items[2]))
        val epoch = UI9QueueRequestEpoch()
        assertFalse(ui9MutateEngine(player, epoch, entries, UI9QueueMutation.Jump(1)) {})
        epoch.beginReplacement()
        assertFalse(ui9MutateEngine(player, epoch, listOf(entries[1], entries[0], entries[2]), UI9QueueMutation.Jump(1)) {})
        verify(exactly = 0) { player.seekTo(any<Int>(), any<Long>()) }
    }
    @Test fun reusedOccurrenceWithNewRevisionCannotAuthorizeJump() {
        val changed = ui9SelectionItems(listOf(entries[1].copy(track = entries[1].track.copy(size = 123L)))).single()
        val player = engine(listOf(items[0], changed, items[2]))
        assertFalse(ui9MutateEngine(player, UI9QueueRequestEpoch(), entries, UI9QueueMutation.Jump(1)) {})
        verify(exactly = 0) { player.seekTo(any<Int>(), any<Long>()) }
    }
    @Test fun reentrantRevocationPreventsMutation() {
        val player = engine()
        val epoch = UI9QueueRequestEpoch()
        assertFalse(ui9MutateEngine(player, epoch, entries, UI9QueueMutation.Jump(1)) { epoch.beginReplacement() })
        verify(exactly = 0) { player.seekTo(any<Int>(), any<Long>()) }
    }
}
