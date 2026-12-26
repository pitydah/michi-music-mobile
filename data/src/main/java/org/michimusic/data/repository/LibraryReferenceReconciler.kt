package org.michimusic.data.repository

import kotlinx.coroutines.flow.first
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track

/**
 * Non-destructive library integrity & stale-reference auditor/reconciler (OMEGA R2.1 S05).
 *
 * Guarantees:
 * - Never deletes user audio files, covers, or legitimate CUE/playlist occurrences.
 * - Refuses to prune favorites or playlists when the authoritative catalog snapshot is empty.
 * - Reuses `GhostTrackProvenanceDiagnostics` as the single duplicate/staging classifier.
 */
object LibraryReferenceReconciler {

    data class StalePlaylistEntry(
        val playlistId: String,
        val playlistName: String,
        val totalReferences: Int,
        val staleTrackIds: List<String>,
        val staleOccurrenceCount: Int = staleTrackIds.size,
    )

    data class FavoriteReconciliationOutcome(
        val keptCount: Int,
        val staleRemovedCount: Int,
        val skippedReason: String? = null,
    )

    data class LibraryIntegrityReport(
        val totalTracks: Int,
        val ghostReport: GhostTrackProvenanceDiagnostics.Report,
        val staleFavoriteIds: List<String>,
        val stalePlaylists: List<StalePlaylistEntry>,
        val reconciliationWarning: String? = null,
    ) {
        val exactDuplicateCount: Int get() = ghostReport.exactDuplicateCount
        val legitimateVariantCount: Int get() = ghostReport.legitimateVariantCount
        val stagingArtifactCount: Int get() = ghostReport.stagingArtifactCount
        val stalePlaylistRefCount: Int get() = stalePlaylists.sumOf { it.staleOccurrenceCount }
    }

    suspend fun audit(
        tracks: List<Track>,
        favoritesRepository: FavoritesRepository? = null,
        playlistRepository: PlaylistRepository? = null,
        reconciliationWarning: String? = null,
    ): LibraryIntegrityReport {
        val liveIds = tracks.map { it.id.trim() }.filter { it.isNotEmpty() }.toSet()
        val ghostReport = GhostTrackProvenanceDiagnostics.diagnose(tracks)
        val staleFavs = if (favoritesRepository != null && liveIds.isNotEmpty()) {
            favoritesRepository.observeFavoriteTrackIds().first()
                .filter { it.isNotBlank() && it !in liveIds }
                .sorted()
        } else {
            emptyList()
        }
        val stalePlaylists = if (playlistRepository != null && liveIds.isNotEmpty()) {
            auditStalePlaylistReferences(playlistRepository.getAllPlaylists(), liveIds)
        } else {
            emptyList()
        }
        return LibraryIntegrityReport(
            totalTracks = tracks.size,
            ghostReport = ghostReport,
            staleFavoriteIds = staleFavs,
            stalePlaylists = stalePlaylists,
            reconciliationWarning = reconciliationWarning,
        )
    }

    fun auditStalePlaylistReferences(
        playlists: List<Playlist>,
        liveTrackIds: Set<String>,
    ): List<StalePlaylistEntry> {
        val validLiveIds = liveTrackIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (validLiveIds.isEmpty()) return emptyList()
        return playlists.mapNotNull { playlist ->
            val staleOccurrences = playlist.trackIds.map { it.trim() }.filter { it.isNotEmpty() && it !in validLiveIds }
            if (staleOccurrences.isEmpty()) null
            else StalePlaylistEntry(
                playlistId = playlist.id,
                playlistName = playlist.name,
                totalReferences = playlist.trackIds.size,
                staleTrackIds = staleOccurrences.distinct(),
                staleOccurrenceCount = staleOccurrences.size,
            )
        }
    }

    /**
     * Removes only favorite IDs proven absent from a non-empty authoritative full catalog snapshot.
     * Never deletes favorites when `isFullCatalog == false` or `liveCatalogTracks.isEmpty()`.
     */
    suspend fun reconcileStaleFavorites(
        favoritesRepository: FavoritesRepository,
        liveCatalogTracks: List<Track>,
        isFullCatalog: Boolean,
    ): FavoriteReconciliationOutcome {
        val current = favoritesRepository.observeFavoriteTrackIds().first()
        if (!isFullCatalog) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Snapshot parcial; favoritos intactos.",
            )
        }
        if (liveCatalogTracks.isEmpty()) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Catálogo vacío; favoritos protegidos.",
            )
        }
        val liveIds = liveCatalogTracks.map { it.id.trim() }.filter { it.isNotEmpty() }.toSet()
        if (liveIds.isEmpty()) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Catálogo sin IDs válidos; favoritos protegidos.",
            )
        }
        val stale = current.filter { it.isNotBlank() && it.trim() !in liveIds }
        stale.forEach { favoritesRepository.removeFavorite(it) }
        return FavoriteReconciliationOutcome(
            keptCount = current.size - stale.size,
            staleRemovedCount = stale.size,
        )
    }

    fun formatRedactedSummary(report: LibraryIntegrityReport): String = buildString {
        appendLine("Michi Library Integrity Report")
        appendLine("tracks_total=${report.totalTracks}")
        appendLine("exact_duplicates=${report.exactDuplicateCount}")
        appendLine("legitimate_variants=${report.legitimateVariantCount}")
        appendLine("test_staging_artifacts=${report.stagingArtifactCount}")
        appendLine("stale_favorites=${report.staleFavoriteIds.size}")
        appendLine("stale_playlist_refs=${report.stalePlaylistRefCount}")
        report.reconciliationWarning?.takeIf { it.isNotBlank() }?.let { raw ->
            val sanitized = raw.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex("\\s+"), " ").trim().take(120)
            if (sanitized.isNotEmpty()) appendLine("reconciliation_warning=$sanitized")
        }
    }.trimEnd()
}
