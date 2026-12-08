package org.michimusic.player

import androidx.media3.common.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9QueueIdentityTest {
    private val a = Track(id = "shared", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")
    private fun entry(track: Track, index: Int) = QueueEntry(track = track, position = index)
    private fun item(entry: QueueEntry): MediaItem = MediaItem.Builder()
        .setMediaId(LibraryProvider.buildSongId(entry.track.id))
        .setRequestMetadata(ui9RequestMetadata(entry.track.filepath, entry.entryId))
        .setMediaMetadata(PlaybackMediaMetadata.build(entry.track)).build()

    @Test fun reorderedEqualIdsAndRepeatedFilesKeepExactOccurrenceAndOwner() {
        val first = entry(a, 0).copy(locationId = "location-first")
        val middle = entry(b, 1)
        val last = entry(a, 2).copy(locationId = "location-last")
        val result = ui9ReconcileEntries(listOf(item(last), item(middle), item(first)), listOf(first, middle, last))!!
        assertEquals(listOf(last.entryId, middle.entryId, first.entryId), result.map { it.entryId })
        assertEquals(listOf("location-last", null, "location-first"), result.map { it.locationId })
        assertEquals(listOf(a, b, a), result.map { it.track })
        assertEquals(listOf(0, 1, 2), result.map { it.position })
    }

    @Test fun reusedTokenCannotChangeFileOrOwner() {
        val original = entry(a, 0)
        val substituted = original.copy(track = b)
        assertNull(ui9ReconcileEntries(listOf(item(substituted)), listOf(original)))
        assertFalse(ui9EntryMatches(original, item(substituted)))
    }

    @Test fun noTokenOrDuplicateTokenDoesNotGuess() {
        val original = entry(a, 0)
        val missing = item(original).buildUpon().setRequestMetadata(ui9RequestMetadata(a.filepath)).build()
        assertNull(ui9ReconcileEntries(listOf(missing), listOf(original)))
        assertNull(ui9ReconcileEntries(listOf(item(original), item(original)), listOf(original)))
    }

    @Test fun controllerIpcHintMustAgreeWithLocalUriIfPresent() {
        val original = entry(a, 0)
        assertTrue(ui9EntryMatches(original, item(original)))
        assertFalse(ui9EntryMatches(original, item(original).buildUpon().setUri(b.filepath).build()))
        assertFalse(ui9EntryMatches(original, item(original.copy(entryId = UUID.randomUUID().toString()))))
    }

    @Test fun unknownOccurrenceRebuildsOnlyItsOwnMetadataWithoutReusingPriorLocation() {
        val original = entry(a, 0).copy(locationId = "old-location")
        val fresh = entry(b, 0)
        val result = ui9ReconcileEntries(listOf(item(fresh)), listOf(original))!!.single()
        assertEquals(fresh.entryId, result.entryId)
        assertEquals(b.sourceId, result.track.sourceId)
        assertEquals(b.filepath, result.track.filepath)
        assertEquals(b.title, result.track.title)
        assertNull(result.locationId)
    }
    @Test fun sameOccurrenceWithChangedSizeOrDigestIsRejected() {
        val original = entry(a.copy(size = 100L, contentHash = "old"), 0)
        assertFalse(ui9EntryMatches(original, item(original.copy(track = original.track.copy(size = 101L)))))
        assertNull(ui9ReconcileEntries(listOf(item(original.copy(track = original.track.copy(contentHash = "new")))), listOf(original)))
    }
    @Test fun reconstructedEntryRetainsObservedRevisionWithoutRawHash() {
        val original = entry(a.copy(size = 100L, contentHash = "old"), 0)
        val observed = ui9ReconcileEntries(listOf(item(original)), emptyList())!!.single()
        assertEquals(ui9ItemCatalogRevision(item(original)), observed.catalogRevision)
        assertEquals("", observed.track.contentHash)
        assertTrue(ui9EntryMatches(observed, item(original)))
        assertFalse(ui9EntryMatches(observed, item(original.copy(track = original.track.copy(contentHash = "new")))))
    }
    @Test fun conflictingPriorCandidateIsNotDeduplicatedAway() {
        val original = entry(a.copy(size = 100L), 0)
        assertNull(ui9ReconcileEntries(listOf(item(original)), listOf(original, original.copy(track = original.track.copy(size = 101L)))))
        assertEquals(original.entryId, ui9ReconcileEntries(listOf(item(original)), listOf(original, original))!!.single().entryId)
    }
    @Test fun observedRevisionCannotAuthorizeContradictoryRichTrack() {
        val original = entry(a.copy(size = 100L), 0)
        val observed = ui9ReconcileEntries(listOf(item(original)), listOf(original))!!.single()
        assertFalse(ui9EntryMatches(observed.copy(track = observed.track.copy(size = 101L)), item(original)))
    }
    @Test fun firstRejectedObservationCannotReviveAfterUiClearsRows() {
        val original = entry(a.copy(size = 100L), 0)
        val changed = item(original.copy(track = original.track.copy(size = 101L))).buildUpon()
            .setUri(original.track.filepath).build()
        val ledger = UI9OccurrenceLedger<UI9CommitIdentity>()
        assertNull(ui9ReconcileObservedEntries(listOf(changed), listOf(original), ledger))
        assertNull(ui9ReconcileObservedEntries(listOf(changed), emptyList(), ledger))
    }
    @Test fun malformedExplicitOccurrenceIsNotReissued() {
        val original = entry(a, 0)
        val malformed = item(original).buildUpon().setRequestMetadata(ui9RequestMetadata(a.filepath, "invalid")).build()
        assertNull(ui9ResolvedOccurrence(malformed))
        val absent = item(original).buildUpon().setRequestMetadata(ui9RequestMetadata(a.filepath)).build()
        assertTrue(ui9ResolvedOccurrence(absent) != null)
        assertEquals(original.entryId, ui9ResolvedOccurrence(item(original)))
    }
    @Test fun observedIndexClockCannotChangeUnderSameOccurrence() {
        val original = entry(a.copy(playbackCatalogRevision = 7L), 0)
        val observed = ui9ReconcileEntries(listOf(item(original)), listOf(original))!!.single()
        assertEquals(7L, observed.track.playbackCatalogRevision)
        assertFalse(ui9EntryMatches(observed, item(original.copy(track = original.track.copy(playbackCatalogRevision = 8L)))))
        assertFalse(ui9EntryMatches(observed, item(original.copy(track = original.track.copy(playbackCatalogRevision = null)))))
    }
    @Test fun copyingObservedTrackCannotChangeFrozenIndexClock() {
        val original = entry(a.copy(playbackCatalogRevision = 7L), 0)
        val observed = ui9ReconcileEntries(listOf(item(original)), listOf(original))!!.single()
        val changed = observed.copy(track = observed.track.copy(playbackCatalogRevision = 8L))
        assertFalse(ui9EntryMatches(changed, item(changed)))
    }
    @Test fun absentObservedClockCannotBeUpgradedBySameOccurrence() {
        val original = entry(a, 0)
        val observed = ui9ReconcileEntries(listOf(item(original)), listOf(original))!!.single()
        val changed = item(original.copy(track = a.copy(playbackCatalogRevision = 0L)))
        assertFalse(ui9EntryMatches(observed, changed))
        // A fresh user request is not yet a service observation.
        assertTrue(ui9EntryMatches(original, changed))
    }
    @Test fun malformedOrMissingIndexClockIsNotObservedEvidence() {
        val original = entry(a, 0)
        val valid = item(original)
        val extras = android.os.Bundle(valid.mediaMetadata.extras!!)
        extras.putString(PlaybackMediaMetadata.EXTRA_INDEX_REVISION, "0")
        val bad = valid.buildUpon().setMediaMetadata(valid.mediaMetadata.buildUpon().setExtras(extras).build()).build()
        assertFalse(ui9EntryMatches(original, bad))
        extras.remove(PlaybackMediaMetadata.EXTRA_INDEX_REVISION)
        val missing = valid.buildUpon().setMediaMetadata(valid.mediaMetadata.buildUpon().setExtras(extras).build()).build()
        assertFalse(ui9EntryMatches(original, missing))
    }
    @Test fun coverComesFromObservedItemNotFormerCandidate() {
        val prior = entry(a.copy(coverId = "content://ui9/old"), 0)
        val changed = prior.copy(track = prior.track.copy(coverId = "content://ui9/new"))
        val result = ui9ReconcileEntries(listOf(item(changed)), listOf(prior))!!.single()
        assertEquals("content://ui9/new", result.track.coverId)
        assertEquals(prior.entryId, result.entryId)
    }

    @Test fun absentObservedMetadataDoesNotResurrectFormerCandidateFields() {
        val prior = entry(a.copy(title = "old", artist = "old artist", album = "old album", duration = 5000L), 0)
        val original = item(prior)
        val metadata = androidx.media3.common.MediaMetadata.Builder()
            .setExtras(original.mediaMetadata.extras).build()
        val changed = original.buildUpon().setMediaMetadata(metadata).build()
        val track = ui9ReconcileEntries(listOf(changed), listOf(prior))!!.single().track
        assertEquals("", track.title)
        assertEquals("", track.artist)
        assertEquals("", track.album)
        assertEquals(0L, track.duration)
    }
    @Test fun observedCoverRemovalDoesNotResurrectOldModel() {
        val prior = entry(a.copy(coverId = "content://ui9/old"), 0)
        val changed = prior.copy(track = prior.track.copy(coverId = ""))
        assertEquals("", ui9ReconcileEntries(listOf(item(changed)), listOf(prior))!!.single().track.coverId)
    }
}
