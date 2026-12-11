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
class UI9ServiceEvidenceTest {
    private val a = Track(id = "same", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")
    private val entries = ui9SelectionEntries(listOf(a, b, a))
    private val items = ui9SelectionItems(entries)
    private fun player(index: Int = 1, queue: List<MediaItem> = items): Player = mockk<Player>(relaxed = true).also { p ->
        every { p.mediaItemCount } returns queue.size
        every { p.currentMediaItemIndex } returns index
        every { p.currentMediaItem } returns queue.getOrNull(index)
        every { p.getMediaItemAt(any()) } answers { queue[firstArg<Int>()] }
        every { p.playerError } returns null
        every { p.playWhenReady } returns false
        every { p.currentPosition } returns 0L
        every { p.playbackState } returns Player.STATE_READY
        every { p.isPlaying } returns true
    }
    @Test fun historyRejectsPreparingAndPausedPlayer() {
        val p = player()
        every { p.playbackState } returns Player.STATE_BUFFERING
        assertNull(ui9HistoryEvidence(p))
        every { p.playbackState } returns Player.STATE_READY
        every { p.isPlaying } returns false
        assertNull(ui9HistoryEvidence(p))
    }
    @Test fun historyRejectsDuplicatedOccurrenceInOtherSlot() {
        val p = player(0, listOf(items[0], items[1], items[0]))
        assertNull(ui9HistoryEvidence(p))
    }
    @Test fun historyRejectsConflictingActualItem() {
        val p = player()
        every { p.currentMediaItem } returns items[0]
        assertNull(ui9HistoryEvidence(p))
    }
    @Test fun historyUsesExactSourceAndSeparateOccurrences() {
        val first = ui9HistoryEvidence(player(0))!!
        val second = ui9HistoryEvidence(player(1))!!
        val repeated = ui9HistoryEvidence(player(2))!!
        assertEquals("root-b", second.identity.sourceId)
        val gate = UI9HistoryAdmission()
        assertTrue(gate.admit(first, 100L))
        assertFalse(gate.admit(first, 101L))
        assertTrue(gate.admit(second, 102L))
        assertTrue(gate.admit(repeated, 103L))
    }
    @Test fun handoffResumesOnlyExactPreparedOccurrence() {
        val p = player()
        assertTrue(ui9ResumePreparedQueue(p, UI9PreparedHandoff(1, entries, 1, 0L), origin = PlayCommandOrigin.IN_APP_UI_BUTTON) { true })
        verify(exactly = 1) { p.play() }
    }
    @Test fun handoffRejectsChangedPosition() {
        val p = player()
        every { p.currentPosition } returns 5_000L
        assertFalse(ui9ResumePreparedQueue(p, UI9PreparedHandoff(1, entries, 1, 0L), origin = PlayCommandOrigin.IN_APP_UI_BUTTON) { true })
        verify(exactly = 0) { p.play() }
    }
    @Test fun handoffRejectsChangedQueueOrAuthority() {
        val p = player(queue = listOf(items[2], items[1], items[0]))
        assertFalse(ui9ResumePreparedQueue(p, UI9PreparedHandoff(1, entries, 1, 0L), origin = PlayCommandOrigin.IN_APP_UI_BUTTON) { true })
        val intact = player()
        assertFalse(ui9ResumePreparedQueue(intact, UI9PreparedHandoff(1, entries, 1, 0L), origin = PlayCommandOrigin.IN_APP_UI_BUTTON) { false })
        verify(exactly = 0) { p.play() }
        verify(exactly = 0) { intact.play() }
    }
    @Test fun historyRejectsChangedCatalogEvidenceAtSameOccurrenceAndUri() {
        val p = player(0)
        val replacement = a.copy(size = a.size + 1L, contentHash = "replacement")
        val changed = items[0].buildUpon().setMediaMetadata(PlaybackMediaMetadata.build(replacement)).build()
        every { p.currentMediaItem } returns changed
        assertNull(ui9HistoryEvidence(p))
    }
    @Test fun historyRejectsContradictoryDurableClockAtSameOccurrence() {
        val p = player(0)
        val changed = items[0].buildUpon().setMediaMetadata(PlaybackMediaMetadata.build(a.copy(playbackCatalogRevision = 1L))).build()
        every { p.currentMediaItem } returns changed
        assertNull(ui9HistoryEvidence(p))
    }
    @Test fun historyRejectsMissingRevisionInsteadOfGuessing() {
        val p = player(0)
        val metadata = items[0].mediaMetadata
        val extras = android.os.Bundle(metadata.extras!!).apply { remove(PlaybackMediaMetadata.EXTRA_CATALOG_REVISION) }
        val missing = items[0].buildUpon().setMediaMetadata(metadata.buildUpon().setExtras(extras).build()).build()
        every { p.currentMediaItem } returns missing
        assertNull(ui9HistoryEvidence(p))
    }
    @Test fun preparedHandoffRejectsSameUriChangedRevision() {
        val changed = items.toMutableList().apply {
            this[1] = this[1].buildUpon().setMediaMetadata(PlaybackMediaMetadata.build(b.copy(contentHash = "changed"))).build()
        }
        val p = player(queue = changed)
        assertFalse(ui9ResumePreparedQueue(p, UI9PreparedHandoff(1, entries, 1, 0L), origin = PlayCommandOrigin.IN_APP_UI_BUTTON) { true })
        verify(exactly = 0) { p.play() }
    }
    @Test fun commitVectorIncludesRevisionAndRejectsLegacyMissingEvidence() {
        val original = items[0]
        val changed = original.buildUpon().setMediaMetadata(PlaybackMediaMetadata.build(a.copy(contentHash = "changed"))).build()
        assertNotEquals(ui9CommitIdentities(listOf(original)), ui9CommitIdentities(listOf(changed)))
        val meta = original.mediaMetadata
        val extras = android.os.Bundle(meta.extras!!).apply { remove(PlaybackMediaMetadata.EXTRA_CATALOG_REVISION) }
        val missing = original.buildUpon().setMediaMetadata(meta.buildUpon().setExtras(extras).build()).build()
        assertNull(ui9CommitIdentities(listOf(missing)))
    }
}
