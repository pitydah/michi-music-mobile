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
class UI9EnginePositionReceiptTest {
    private val a = Track(id = "a", title = "A", filepath = "content://ui9/a")
    private val b = Track(id = "b", title = "B", filepath = "content://ui9/b")
    private val entries = ui9SelectionEntries(listOf(a, a, b))
    private val items = ui9SelectionItems(entries)
    private inner class Engine {
        var index = 0
        var position = 100L
        var count = 0
        var execute = true
        var after: () -> Unit = {}
        var engineItems = items
        val player = mockk<Player>(relaxed = true).also { p ->
            every { p.currentMediaItemIndex } answers { index }
            every { p.currentMediaItem } answers { engineItems[index] }
            every { p.mediaItemCount } answers { engineItems.size }
            every { p.getMediaItemAt(any()) } answers { engineItems[firstArg<Int>()] }
            every { p.playerError } returns null
            every { p.currentPosition } answers { position }
            every { p.duration } returns 1000L
            every { p.isCurrentMediaItemSeekable } returns true
            every { p.seekTo(any<Long>()) } answers {
                count++
                if (execute) position = firstArg<Long>()
                after()
            }
            every { p.seekTo(any<Int>(), any<Long>()) } answers {
                count++
                if (execute) { index = firstArg<Int>(); position = secondArg<Long>() }
                after()
            }
        }
        val epoch = UI9QueueRequestEpoch()
        fun seek(target: Long = 500L, before: () -> Unit = {}) =
            ui9SeekEngineVerified(player, epoch, entries, 0, target, { true }, before)
        fun jump(target: Int = 1, before: () -> Unit = {}) =
            ui9JumpEngineVerified(player, epoch, entries, 0, target, { true }, before)
    }
    @Test fun exactChangedSeekConfirms() {
        val e = Engine(); assertEquals(UI9LocalControlResult.CONFIRMED, e.seek()); assertEquals(1, e.count)
    }
    @Test fun samePositionDoesNotConfirm() {
        val e = Engine(); assertEquals(UI9LocalControlResult.ACCEPTED, e.seek(100))
    }
    @Test fun maskedSeekDoesNotConfirm() {
        val e = Engine(); e.execute = false; assertEquals(UI9LocalControlResult.ACCEPTED, e.seek())
    }
    @Test fun newIntentBeforeSeekRejectsWithoutDispatch() {
        val e = Engine(); assertEquals(UI9LocalControlResult.REJECTED, e.seek { e.epoch.advance() }); assertEquals(0, e.count)
    }
    @Test fun newIntentAfterSeekLeavesUncertainty() {
        val e = Engine(); e.after = { e.epoch.advance() }; assertEquals(UI9LocalControlResult.ACCEPTED, e.seek())
    }
    @Test fun postDispatchExceptionIsNotRejection() {
        val e = Engine(); e.after = { throw IllegalStateException("test") }; assertEquals(UI9LocalControlResult.ACCEPTED, e.seek())
    }
    @Test fun duplicatedSongJumpsToExactOccurrence() {
        val e = Engine(); val receipt = e.jump(); assertEquals(UI9LocalControlResult.CONFIRMED, receipt.result)
        assertEquals(entries[1].entryId, receipt.occurrence)
    }
    @Test fun currentIndexIsNotEvidenceOfRestart() {
        val e = Engine(); assertEquals(UI9LocalControlResult.ACCEPTED, e.jump(0).result)
    }
    @Test fun changedVectorBeforeJumpPreventsDispatch() {
        val e = Engine(); assertEquals(UI9LocalControlResult.REJECTED, e.jump { e.engineItems = items.reversed() }.result)
        assertEquals(0, e.count)
    }
    @Test fun changedVectorAfterJumpIsUnconfirmed() {
        val e = Engine(); e.after = { e.engineItems = items.reversed() }
        assertEquals(UI9LocalControlResult.ACCEPTED, e.jump().result)
    }
}
