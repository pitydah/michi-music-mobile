package org.michimusic.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.repository.LibraryReferenceReconciler.ReferenceAuditAuthority
import org.michimusic.data.repository.LibraryReferenceReconciler.ReferenceAuditStatus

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

    private fun completeSnapshot(
        tracks: List<Track>,
        nowMs: Long = 10_000L,
        hiddenIds: Set<String> = emptySet(),
    ): LibraryDiagnosticSnapshot = LibraryDiagnosticSnapshot(
        origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
        ownerLibraryId = "lib_device_local",
        sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
        rootStamp = MusicRootStamp("device_music_root", 1L),
        isDefaultRoot = true,
        coverage = DiagnosticCoverage.COMPLETE,
        includesHiddenRows = true,
        capturedAtMs = nowMs,
        rawRows = tracks.mapIndexed { idx, track ->
            val hidden = track.id in hiddenIds
            DiagnosticRawRow(
                rowIndex = idx,
                origin = DiagnosticOrigin.MEDIASTORE_PRIMARY,
                ownerLibraryId = "lib_device_local",
                sourceId = DEFAULT_LOCAL_CATALOG_SOURCE,
                trackId = track.id,
                uri = track.filepath,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.duration,
                relativePath = "Music/",
                bucketDisplayName = "Music",
                discardReason = if (hidden) DiagnosticDiscardReason.USER_EXCLUDED else DiagnosticDiscardReason.NONE,
                visibleInCatalog = !hidden,
                accessState = DiagnosticAccessState.OBSERVED,
                track = track,
            )
        },
        visibleTrackCount = tracks.count { it.id !in hiddenIds },
    )

    @Test
    fun `legacy boolean reconcileStaleFavorites denies deletion even when isFullCatalog is true`() = runBlocking {
        val favs = FakeFavoritesRepository(setOf("t1", "gone"))
        val partial = LibraryReferenceReconciler.reconcileStaleFavorites(
            favoritesRepository = favs,
            liveCatalogTracks = listOf(Track(id = "t1", title = "A", artist = "X", source = TrackSource.LOCAL)),
            isFullCatalog = false,
        )
        assertEquals(0, partial.staleRemovedCount)
        assertTrue(favs.isFavorite("gone"))

        val legacyTrue = LibraryReferenceReconciler.reconcileStaleFavorites(
            favoritesRepository = favs,
            liveCatalogTracks = listOf(Track(id = "t1", title = "A", artist = "X", source = TrackSource.LOCAL, filepath = "content://media/1")),
            isFullCatalog = true,
        )
        assertEquals(0, legacyTrue.staleRemovedCount)
        assertEquals(2, legacyTrue.keptCount)
        assertTrue(favs.isFavorite("gone"))
    }

    @Test
    fun `reconcileStaleFavoritesWithAuthority removes only verified absent favorites and guards staleness`() = runBlocking {
        val favs = FakeFavoritesRepository(setOf("local_1", "local_hidden", "saf_9", "local_gone"))
        val snap = completeSnapshot(
            tracks = listOf(
                Track(id = "local_1", title = "A", artist = "X", source = TrackSource.LOCAL, filepath = "content://media/1"),
                Track(id = "local_hidden", title = "H", artist = "X", source = TrackSource.LOCAL, filepath = "content://media/2"),
            ),
            nowMs = 10_000L,
            hiddenIds = setOf("local_hidden"),
        )
        val partialAuthority = ReferenceAuditAuthority(
            ownerLibraryId = snap.ownerLibraryId,
            sourceId = snap.sourceId,
            origin = snap.origin,
            rootStamp = snap.rootStamp,
            coverage = snap.coverage,
            includesHiddenRows = true,
            coversAllFavoriteSources = false,
            capturedAtMs = 10_000L,
        )
        assertEquals(
            0,
            LibraryReferenceReconciler.reconcileStaleFavoritesWithAuthority(
                favs, snap, partialAuthority, nowMs = 11_000L, stillCurrent = { true },
            ).staleRemovedCount,
        )
        assertTrue(favs.isFavorite("local_gone"))

        val expired = partialAuthority.copy(coversAllFavoriteSources = true)
        assertEquals(
            0,
            LibraryReferenceReconciler.reconcileStaleFavoritesWithAuthority(
                favs, snap, expired, nowMs = 99_999L, stillCurrent = { true },
            ).staleRemovedCount,
        )
        assertTrue(favs.isFavorite("local_gone"))

        val valid = partialAuthority.copy(coversAllFavoriteSources = true)
        val outcome = LibraryReferenceReconciler.reconcileStaleFavoritesWithAuthority(
            favs, snap, valid, nowMs = 11_000L, stillCurrent = { true },
        )
        assertEquals(1, outcome.staleRemovedCount)
        assertEquals(3, outcome.keptCount)
        assertTrue(favs.isFavorite("local_1"))
        assertTrue(favs.isFavorite("local_hidden"))
        assertTrue(favs.isFavorite("saf_9"))
        assertFalse(favs.isFavorite("local_gone"))
    }

    @Test
    fun `auditSnapshot classifies all reference certainty states and preserves ABA playlist occurrences`() = runBlocking {
        val t1 = Track(id = "local_1", title = "A", artist = "X", source = TrackSource.LOCAL, filepath = "content://media/1")
        val tHidden = Track(id = "local_h", title = "H", artist = "X", source = TrackSource.LOCAL, filepath = "content://media/2")
        val snap = completeSnapshot(listOf(t1, tHidden), hiddenIds = setOf("local_h"))
        val favs = FakeFavoritesRepository(setOf("local_1", "local_h", "saf_foreign", "local_gone", "   "))
        val playlists = object : PlaylistRepository(
            playlistDao = null,
            trackDao = io.mockk.mockk(relaxed = true),
            localMediaRepository = io.mockk.mockk(relaxed = true),
        ) {
            override suspend fun getAllPlaylists(): List<Playlist> = listOf(
                Playlist(id = "p1", name = "Mix", trackIds = listOf("local_1", "local_gone", "local_1", "local_gone")),
            )
        }
        val report = LibraryReferenceReconciler.auditSnapshot(
            snapshot = snap,
            favoritesRepository = favs,
            playlistRepository = playlists,
            coversAllFavoriteSources = false,
        )
        val byId = report.favoriteStatuses.associateBy { it.trackId }
        assertEquals(ReferenceAuditStatus.PRESENTE, byId["local_1"]?.status)
        assertEquals(ReferenceAuditStatus.OCULTA_EXCLUIDA_USUARIO, byId["local_h"]?.status)
        assertEquals(ReferenceAuditStatus.FUERA_DEL_ALCANCE, byId["saf_foreign"]?.status)
        assertEquals(ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA, byId["local_gone"]?.status)
        assertEquals(ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA, byId["   "]?.status)
        assertEquals(0, report.verifiedAbsentFavoriteCount)

        val pl = report.stalePlaylists.single()
        assertEquals(4, pl.totalReferences)
        assertEquals(2, pl.distinctReferenceCount)
        assertEquals(2, pl.presentOccurrenceCount)
        assertEquals(2, pl.unverifiableOccurrenceCount)
    }

    @Test
    fun `legacy list audit treats missing ids as unverifiable and redacts sensitive warning strings`() = runBlocking {
        val t = Track(id = "t1", title = "Song", artist = "Art", source = TrackSource.LOCAL, filepath = "content://media/1")
        val report = LibraryReferenceReconciler.audit(
            tracks = listOf(t, t.copy()),
            favoritesRepository = FakeFavoritesRepository(setOf("t1", "stale-1")),
            reconciliationWarning = "Fallo en /storage/emulated/0/Music/secret.mp3 content://media/1 Bearer tok123\n(IllegalStateException)",
        )
        assertEquals(2, report.totalTracks)
        assertEquals(1, report.exactDuplicateCount)
        assertEquals(0, report.verifiedAbsentFavoriteCount)
        assertEquals(1, report.unverifiableFavoriteCount)
        val summary = LibraryReferenceReconciler.formatRedactedSummary(report)
        assertTrue(summary.contains("exact_duplicates=1"))
        assertTrue(summary.contains("favorites_unverifiable=1"))
        assertFalse(summary.contains("/storage/"))
        assertFalse(summary.contains("secret.mp3"))
        assertFalse(summary.contains("content://"))
        assertFalse(summary.contains("tok123"))
        assertTrue(summary.contains("reconciliation_warning=[redacted-warning]"))
    }
}
