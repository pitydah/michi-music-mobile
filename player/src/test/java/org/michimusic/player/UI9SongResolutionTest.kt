package org.michimusic.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9SongResolutionTest {
    private val a = Track(id = "ui9-shared", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")

    private suspend fun provider(vararg tracks: Track): LibraryProvider = LibraryProvider(
        ApplicationProvider.getApplicationContext<Context>(),
        object : LocalMediaRepository() {
            override suspend fun loadTracks(): List<Track> = tracks.toList()
        },
    ).also { it.refresh() }

    private fun request(track: Track, uri: String = track.filepath): MediaItem = MediaItem.Builder()
        .setMediaId(LibraryProvider.buildSongId(track.id))
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(uri)).build())
        .setMediaMetadata(PlaybackMediaMetadata.build(track))
        .build()

    @Test fun sameIdResolvesRequestedOwnerEvenWithoutLocalConfiguration() = runTest {
        val resolved = provider(a, b).resolveForPlayback(listOf(request(b)))
        assertEquals("B", resolved.single().mediaMetadata.title.toString())
        assertEquals(b.filepath, resolved.single().localConfiguration?.uri.toString())
    }

    @Test fun incompatibleUriDoesNotFallBackToOtherOwner() = runTest {
        assertTrue(provider(a, b).resolveForPlayback(listOf(request(b, a.filepath))).isEmpty())
    }

    @Test fun missingUriWithoutOwnerCannotGuessBetweenSources() = runTest {
        val bare = MediaItem.Builder().setMediaId(LibraryProvider.buildSongId(a.id)).build()
        assertTrue(provider(a, b).resolveForPlayback(listOf(bare)).isEmpty())
    }

    @Test fun repeatedExactTrackKeepsBothOccurrencesAndOrder() = runTest {
        val resolved = provider(a, b).resolveForPlayback(listOf(request(b), request(a), request(b)))
        assertEquals(listOf(b.filepath, a.filepath, b.filepath), resolved.map { it.localConfiguration?.uri.toString() })
    }

    @Test fun conflictingTransportUrisAreRejected() = runTest {
        val conflicting = request(b).buildUpon().setUri(a.filepath).build()
        assertTrue(provider(a, b).resolveForPlayback(listOf(conflicting)).isEmpty())
    }

    @Test fun contextualSongDoesNotExpandFolder() = runTest {
        val one = a.copy(id = "ui9-one", album = "UI9 album", artist = "UI9 artist", coverId = "ui9-cover")
        val two = one.copy(id = "ui9-two", title = "Second", filepath = "content://ui9/two")
        val catalog = provider(one, two)
        val albumId = catalog.getChildren(LibraryProvider.ALBUMS).single().mediaId
        val songId = "$albumId/song/${two.id}"
        val contextual = MediaItem.Builder().setMediaId(songId).build()
        val resolved = catalog.resolveForPlayback(listOf(contextual))
        assertEquals(songId, resolved.single().mediaId)
        assertEquals(two.filepath, resolved.single().localConfiguration?.uri.toString())
    }

    @Test fun resolvedQueueItemPreservesOccurrenceTokenThroughResolutionAndRevalidation() = runTest {
        val entry = ui9SelectionEntries(listOf(a)).single()
        val catalog = provider(a)
        val resolved = catalog.resolveForPlayback(ui9SelectionItems(listOf(entry))).single()
        val extras = resolved.mediaMetadata.extras
        assertEquals(entry.entryId, extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID))
        assertEquals(
            entry.entryId,
            SignalTruthQueueEntryPolicy.verifiedEntryId(
                LibraryProvider.extractSongId(resolved.mediaId),
                extras?.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),
                extras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
                extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID),
            ),
        )
        val receipt = requireNotNull(catalog.revalidateForCommit(listOf(resolved)))
        val rebuilt = receipt.items.single()
        assertEquals(entry.entryId,
            rebuilt.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID))
        assertEquals(entry.entryId, rebuilt.requestMetadata.extras?.getString("michi_queue_occurrence"))
    }

    @Test fun verifiedServiceMetadataUsesTheExactResolvedFile() = runTest {
        val catalog = provider(a, b)
        val item = catalog.resolveForPlayback(listOf(request(b))).single()
        assertEquals(b, catalog.resolveVerifiedTrack(item))
        val conflicting = item.buildUpon().setUri(a.filepath).build()
        assertEquals(null, catalog.resolveVerifiedTrack(conflicting))
    }

    @Test fun serviceMetadataWithoutCompleteIdentityIsNotGuessed() = runTest {
        val catalog = provider(a, b)
        val bare = MediaItem.Builder().setMediaId(LibraryProvider.buildSongId(a.id))
            .setUri(a.filepath).build()
        assertEquals(null, catalog.resolveVerifiedTrack(bare))
    }

    @Test fun mixedValidAndMissingSongRejectsTheEntireBatch() = runTest {
        val missing = a.copy(id = "missing", filepath = "content://ui9/missing")
        val catalog = provider(a, b)
        assertTrue(catalog.resolveForPlayback(listOf(request(a), request(missing), request(b))).isEmpty())
        assertTrue(catalog.resolveForPlayback(listOf(request(a), MediaItem.Builder().setMediaId("unknown").build())).isEmpty())
    }

    @Test fun liveAuthorityRejectsStaleSafAndUsesCurrentIndex() = runTest {
        val old = a.copy(sourceId = "safroot_a")
        val new = old.copy(filepath = "content://ui9/renamed")
        var visible = listOf(old)
        var rows = listOf(old)
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = listOf(old)
            }, currentLocalCatalog = { visible }, requireIndexedAuthority = true,
            indexedLookup = { rows }).also { it.refresh() }
        assertEquals(old.filepath, catalog.resolveForPlayback(listOf(request(old))).single().localConfiguration?.uri.toString())
        rows = listOf(new)
        assertTrue(catalog.resolveForPlayback(listOf(request(old))).isEmpty())
        visible = listOf(new)
        assertEquals(new.filepath, catalog.resolveForPlayback(listOf(request(new))).single().localConfiguration?.uri.toString())
        visible = emptyList()
        assertTrue(catalog.resolveForPlayback(listOf(request(new))).isEmpty())
    }

    @Test fun catalogChangeDuringIndexedReadRejectsWholeSelection() = runTest {
        var visible = listOf(a.copy(sourceId = ""))
        val expected = visible.single()
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = listOf(expected)
            }, currentLocalCatalog = { visible }, requireIndexedAuthority = true,
            indexedLookup = { visible = emptyList(); emptyList() }).also { it.refresh() }
        assertTrue(catalog.resolveForPlayback(listOf(request(expected))).isEmpty())
    }

    @Test fun batchLookupDeduplicatesIdsAndBoundsBindParameters() = runTest {
        val tracks = (0 until 801).map { a.copy(id = "id-$it", sourceId = "", filepath = "content://ui9/$it") }
        val batches = mutableListOf<List<String>>()
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = tracks
            }, currentLocalCatalog = { tracks }, requireIndexedAuthority = true,
            indexedLookup = { ids -> batches.add(ids); emptyList() }).also { it.refresh() }
        val requests = (tracks + tracks.first()).map { request(it) }
        assertEquals(requests.size, catalog.resolveForPlayback(requests).size)
        assertEquals(listOf(400, 400, 1), batches.map { it.size })
    }

    @Test fun revalidationRejectsRenameBetweenResolutionAndCommit() = runTest {
        val old = a.copy(sourceId = "safroot_a")
        var rows = listOf(old)
        var visible = listOf(old)
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = listOf(old)
            }, currentLocalCatalog = { visible }, requireIndexedAuthority = true,
            indexedLookup = { rows }, localReferenceCurrent = { it === visible }).also { it.refresh() }
        val resolved = catalog.resolveForPlayback(listOf(request(old)))
        assertEquals(1, resolved.size)
        rows = listOf(old.copy(filepath = "content://ui9/renamed"))
        assertEquals(null, catalog.revalidateForCommit(resolved))
    }

    @Test fun commitReceiptRevokesEvenIfReplacementHasSameContent() = runTest {
        val old = a.copy(sourceId = "")
        var visible = listOf(old)
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = listOf(old)
            }, currentLocalCatalog = { visible }, requireIndexedAuthority = true,
            indexedLookup = { emptyList() }, localReferenceCurrent = { it === visible }).also { it.refresh() }
        val resolved = catalog.resolveForPlayback(listOf(request(old), request(old)))
        val receipt = requireNotNull(catalog.revalidateForCommit(resolved))
        assertTrue(receipt.isCurrent())
        assertEquals(resolved.map(::ui9Occurrence), receipt.items.map(::ui9Occurrence))
        visible = listOf(old)
        assertTrue(!receipt.isCurrent())
    }

    @Test fun resolverRetainsTransportOccurrenceAndAssignsDistinctMissingTokens() = runTest {
        val catalog = provider(a, b)
        val token = java.util.UUID.randomUUID().toString()
        val identified = request(b).buildUpon()
            .setRequestMetadata(ui9RequestMetadata(b.filepath, token)).build()
        val result = catalog.resolveForPlayback(listOf(identified, request(b), request(b)))
        assertEquals(3, result.size)
        assertEquals(token, ui9Occurrence(result.first()))
        assertEquals(3, result.mapNotNull(::ui9Occurrence).toSet().size)
        assertEquals(b.filepath, result.first().requestMetadata.mediaUri.toString())
        assertTrue(catalog.resolveForPlayback(listOf(identified, identified)).isEmpty())
    }
    @Test fun secondCatalogReadRejectsReplacementAtSameUri() = runTest {
        val old = a.copy(sourceId = "safroot_a", size = 100L, contentHash = "hash-a")
        var rows = listOf(old)
        val visible = listOf(old)
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = visible
            }, currentLocalCatalog = { visible }, requireIndexedAuthority = true,
            indexedLookup = { rows }, localReferenceCurrent = { it === visible }).also { it.refresh() }
        val resolved = catalog.resolveForPlayback(listOf(request(old)))
        assertEquals(1, resolved.size)
        assertTrue(catalog.revalidateForCommit(resolved) != null)
        rows = listOf(old.copy(contentHash = "hash-b"))
        assertEquals(null, catalog.revalidateForCommit(resolved))
    }
    @Test fun secondCatalogReadRejectsChangedRoomRevisionWithSameFileFacts() = runTest {
        val old = a.copy(sourceId = "safroot_a", size = 100L, contentHash = "hash-a")
        var rows = listOf(old.copy(playbackCatalogRevision = 7L))
        val visible = listOf(old)
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = visible
            }, currentLocalCatalog = { visible }, requireIndexedAuthority = true,
            indexedLookup = { rows }, localReferenceCurrent = { it === visible }).also { it.refresh() }
        val resolved = catalog.resolveForPlayback(listOf(request(old)))
        assertEquals(7L, ui9ItemIndexRevision(resolved.single()))
        assertTrue(catalog.revalidateForCommit(resolved) != null)
        rows = listOf(old.copy(playbackCatalogRevision = 8L))
        assertEquals(null, catalog.revalidateForCommit(resolved))
        assertEquals(null, catalog.resolveVerifiedTrack(resolved.single()))
        assertEquals(8L, ui9ItemIndexRevision(catalog.resolveForPlayback(listOf(request(old))).single()))
    }
    @Test fun explicitUriCannotDisambiguateTwoRowsOfSameOwner() = runTest {
        val other = a.copy(filepath = "content://ui9/contradiction")
        assertTrue(provider(a, other).resolveForPlayback(listOf(request(a))).isEmpty())
    }
    @Test fun legacyBareIdDoesNotRetargetWhenVisibleOwnerDisappears() = runTest {
        val old = a.copy(sourceId = "safroot_a")
        var visible = listOf(old)
        var rows = listOf(old)
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = listOf(old)
            }, currentLocalCatalog = { visible }, requireIndexedAuthority = true,
            indexedLookup = { rows }).also { it.refresh() }
        val bare = MediaItem.Builder().setMediaId(LibraryProvider.buildSongId(old.id)).build()
        assertEquals(old.filepath, catalog.resolveForPlayback(listOf(bare)).single().localConfiguration?.uri.toString())
        visible = emptyList()
        rows = listOf(old.copy(sourceId = "peer", source = org.michimusic.core.models.TrackSource.STREAMING,
            filepath = "https://peer/other"))
        assertTrue(catalog.resolveForPlayback(listOf(bare)).isEmpty())
    }
    @Test fun malformedOwnerExtraDoesNotBecomeWildcard() = runTest {
        val malformed = request(a).buildUpon().setMediaMetadata(PlaybackMediaMetadata.build(a).buildUpon()
            .setExtras(android.os.Bundle().apply { putLong(PlaybackMediaMetadata.EXTRA_SOURCE_ID, 4L) }).build()).build()
        assertTrue(provider(a).resolveForPlayback(listOf(malformed)).isEmpty())
    }
    @Test fun conflictingCatalogRevisionsWithSameIdAndUriAreAmbiguous() = runTest {
        val old = a.copy(size = 10L, contentHash = "old")
        val other = old.copy(contentHash = "new")
        assertTrue(provider(old, other).resolveForPlayback(listOf(request(old))).isEmpty())
    }
    @Test fun explicitRequestWithStaleRevisionCannotSelectReplacement() = runTest {
        val old = a.copy(size = 10L, contentHash = "old")
        val replacement = old.copy(contentHash = "new")
        assertTrue(provider(replacement).resolveForPlayback(listOf(request(old))).isEmpty())
    }
    @Test fun serviceMetadataDoesNotBorrowReplacementFactsAtSameUri() = runTest {
        val old = a.copy(size = 10L, contentHash = "old")
        val item = provider(old).resolveForPlayback(listOf(request(old))).single()
        assertEquals(null, provider(old.copy(contentHash = "new")).resolveVerifiedTrack(item))
    }
    @Test fun selectedAccessProbeRejectsWithoutOpeningOtherQueueEntries() = runTest {
        val examined = mutableListOf<String>()
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = listOf(a,b)
            }, selectedFileReadable = { examined.add(it.filepath); false }).also { it.refresh() }
        val resolved = catalog.resolveForPlayback(listOf(request(a), request(b)))
        assertEquals(2, resolved.size)
        assertEquals(null, catalog.revalidateForCommit(resolved, 1))
        assertEquals(listOf(b.filepath), examined)
    }
    @Test fun selectedAccessProbeAllowsExactOccurrenceWithoutScanningQueue() = runTest {
        val examined = mutableListOf<String>()
        val catalog = LibraryProvider(ApplicationProvider.getApplicationContext<Context>(),
            object : LocalMediaRepository() {
                override suspend fun loadTracks(): List<Track> = listOf(a,b)
            }, selectedFileReadable = { examined.add(it.filepath); true }).also { it.refresh() }
        val resolved = catalog.resolveForPlayback(listOf(request(a), request(b), request(a)))
        val receipt = requireNotNull(catalog.revalidateForCommit(resolved, 2))
        assertEquals(3, receipt.items.size)
        assertEquals(listOf(a.filepath), examined)
    }

}
