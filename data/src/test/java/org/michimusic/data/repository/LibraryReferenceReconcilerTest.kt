package org.michimusic.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

class LibraryReferenceReconcilerTest {

    private class FakeFavoritesRepository(initial: Set<String>) : FavoritesRepository {
        private val flow = MutableStateFlow(initial)
        override fun observeFavoriteTrackIds(): Flow<Set<String>> = flow
        override suspend fun isFavorite(trackId: String): Boolean = trackId in flow.value
        override suspend fun toggleFavorite(trackId: String): Boolean {
            val next = if (trackId in flow.value) flow.value - trackId else flow.value + trackId
            flow.value = next
            return trackId in next
        }
        override suspend fun addFavorite(trackId: String) { flow.value = flow.value + trackId }
        override suspend fun removeFavorite(trackId: String) { flow.value = flow.value - trackId }
    }

    @Test
    fun `reconcileStaleFavorites refuses partial and empty catalogs`() = runBlocking {
        val favs = FakeFavoritesRepository(setOf("t1", "gone"))
        val partial = LibraryReferenceReconciler.reconcileStaleFavorites(
            favoritesRepository = favs,
            liveCatalogTracks = listOf(Track(id = "t1", title = "A", artist = "X", source = TrackSource.LOCAL)),
            isFullCatalog = false,
        )
        assertEquals(0, partial.staleRemovedCount)
        assertTrue(favs.isFavorite("gone"))

        val empty = LibraryReferenceReconciler.reconcileStaleFavorites(
            favoritesRepository = favs,
            liveCatalogTracks = emptyList(),
            isFullCatalog = true,
        )
        assertEquals(0, empty.staleRemovedCount)
        assertTrue(favs.isFavorite("gone"))
    }

    @Test
    fun `reconcileStaleFavorites removes only ids absent from full catalog and audits playlists`() = runBlocking {
        val favs = FakeFavoritesRepository(setOf("t1", "gone"))
        val live = listOf(Track(id = "t1", title = "A", artist = "X", source = TrackSource.LOCAL, filepath = "content://media/1"))

        val outcome = LibraryReferenceReconciler.reconcileStaleFavorites(favs, live, isFullCatalog = true)
        assertEquals(1, outcome.keptCount)
        assertEquals(1, outcome.staleRemovedCount)
        assertTrue(favs.isFavorite("t1"))
        assertTrue(!favs.isFavorite("gone"))

        val stalePlaylists = LibraryReferenceReconciler.auditStalePlaylistReferences(
            playlists = listOf(Playlist(id = "p1", name = "Mix", trackIds = listOf("t1", "missing-1", "missing-1", "t1"))),
            liveTrackIds = setOf("t1"),
        )
        assertEquals(1, stalePlaylists.size)
        assertEquals(listOf("missing-1"), stalePlaylists[0].staleTrackIds)
        assertEquals(2, stalePlaylists[0].staleOccurrenceCount)
    }

    @Test
    fun `reconcileStaleFavorites protects favorites when catalog only contains blank ids`() = runBlocking {
        val favs = FakeFavoritesRepository(setOf("t1", "t2"))
        val outcome = LibraryReferenceReconciler.reconcileStaleFavorites(
            favoritesRepository = favs,
            liveCatalogTracks = listOf(Track(id = "   ", title = "Bad", artist = "X", source = TrackSource.LOCAL)),
            isFullCatalog = true,
        )
        assertEquals(0, outcome.staleRemovedCount)
        assertEquals(2, outcome.keptCount)
        assertTrue(favs.isFavorite("t1") && favs.isFavorite("t2"))
    }

    @Test
    fun `audit combines ghost diagnostics and produces redacted summary`() = runBlocking {
        val t = Track(id = "t1", title = "Song", artist = "Art", source = TrackSource.LOCAL, filepath = "content://media/1")
        val report = LibraryReferenceReconciler.audit(
            tracks = listOf(t, t.copy()),
            favoritesRepository = FakeFavoritesRepository(setOf("t1", "stale-1")),
            reconciliationWarning = "Reconciliación local incompleta\n(IllegalStateException)",
        )
        assertEquals(2, report.totalTracks)
        assertEquals(1, report.exactDuplicateCount)
        assertEquals(listOf("stale-1"), report.staleFavoriteIds)
        val summary = LibraryReferenceReconciler.formatRedactedSummary(report)
        assertTrue(summary.contains("exact_duplicates=1"))
        assertTrue(summary.contains("stale_favorites=1"))
        assertTrue(summary.contains("reconciliation_warning=Reconciliación local incompleta (IllegalStateException)"))
    }
}
