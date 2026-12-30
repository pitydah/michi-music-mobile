package org.michimusic.mobile.artist

import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.library.ArtistScopedCollection

/**
 * R5.1.5 P01: Result of building a strictly bounded source list for Comparator search.
 * Never widens to the full catalogue when any requested occurrence is missing or stale.
 */
internal sealed interface ScopedArtistBatchSourcesResult {
    data class Ready(val sources: List<ArtistBatchSourceContext>) : ScopedArtistBatchSourcesResult
    data class Invalid(val reasonEs: String) : ScopedArtistBatchSourcesResult
}

/**
 * R514-AUD04: Shared production inventory builder extracted from `ArtistBatchCenterHost`.
 * Used identically by the Compose UI and the end-to-end scanner lab androidTest so there is
 * zero divergence between production batch planning and E2E verification.
 */
internal fun buildRealArtistBatchSources(
    plan: ArtistBatchPlan?,
    pages: List<ArtistBatchPlan>,
    scoped: ArtistScopedCollection,
): List<ArtistBatchSourceContext> {
    val allTasks = pages.flatMap { it.tasks }.ifEmpty { plan?.tasks.orEmpty() }
    if (allTasks.isEmpty()) return emptyList()
    val albumsById = scoped.albums.associateBy { it.album.id }
    return allTasks.map { task ->
        val receipt = task.receipt
        val libId = receipt?.destination?.libraryId ?: task.key.libraryId
        val albumIds = receipt?.destination?.albumIds.orEmpty()
        val groups = albumIds.mapNotNull { albumsById[it] }
        val matchingTracks = groups.flatMap { g ->
            g.tracks.filter {
                it.artist.trim().ifBlank { g.album.artist.trim() } == task.key.credit
            }
        }
        ArtistBatchSourceContext(
            libraryId = libId,
            literalCredit = task.key.credit,
            albumIds = albumIds,
            albumTitles = groups.map { it.album.title }.filter { it.isNotBlank() }.toSet(),
            trackIds = receipt?.destination?.trackIds?.toList()
                ?: matchingTracks.map { it.id }.distinct(),
            trackTitles = matchingTracks.map { it.title }.filter { it.isNotBlank() }.toSet(),
            trackDurationsMs = matchingTracks.map { it.duration },
            hasVerifiedLocalOwner = libId != null && receipt != null,
            sourceReadOnly = matchingTracks.isNotEmpty() &&
                matchingTracks.all { it.source != TrackSource.LOCAL },
            trackUris = matchingTracks.map { it.filepath }.filter { it.isNotBlank() }.distinct(),
        )
    }
}

/**
 * R5.1.5 P01: Strictly scoped source builder for MusicBrainz search launched from the Comparator.
 * Validates every requested `(libraryId, literalCredit, albumId, trackId)` occurrence against live
 * `scoped.albums` and `pages`/`plan` receipts. Returns [ScopedArtistBatchSourcesResult.Invalid]
 * if any occurrence disappeared, changed owner, or became ambiguous.
 */
internal fun buildScopedArtistBatchSources(
    plan: ArtistBatchPlan?,
    pages: List<ArtistBatchPlan>,
    scoped: ArtistScopedCollection,
    libraryId: String?,
    literalCredits: List<String>,
    exactAlbumIdsByCredit: Map<String, Set<String>>? = null,
    exactTrackIdsByCredit: Map<String, Set<String>>? = null,
): ScopedArtistBatchSourcesResult {
    val invalidMsg = "La biblioteca cambió. Vuelve a revisar estos artistas."
    val cleanLib = libraryId?.trim()?.takeIf { it.isNotEmpty() && it != "SCOPE_ALL" }
        ?: return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
    val cleanCredits = literalCredits.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (cleanCredits.isEmpty()) return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
    val allTasks = pages.flatMap { it.tasks }.ifEmpty { plan?.tasks.orEmpty() }
    if (allTasks.isEmpty()) return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
    val albumsById = scoped.albums.associateBy { it.album.id }
    val out = mutableListOf<ArtistBatchSourceContext>()
    for (credit in cleanCredits) {
        val matchingTasks = allTasks.filter { task ->
            val receiptLib = task.receipt?.destination?.libraryId ?: task.key.libraryId
            receiptLib == cleanLib && task.key.credit.trim() == credit
        }
        val task = matchingTasks.singleOrNull()
            ?: return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        val receipt = task.receipt ?: return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        if (receipt.destination.libraryId != cleanLib) {
            return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        }
        val receiptOccurrences = receipt.destination.occurrences
        if (receiptOccurrences.isEmpty()) {
            return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        }
        val expectedAlbums = exactAlbumIdsByCredit?.get(credit)?.filter { it.isNotBlank() }?.toSet()
        val expectedTracks = exactTrackIdsByCredit?.get(credit)?.filter { it.isNotBlank() }?.toSet()
        val selectedOccurrences = receiptOccurrences.filter { occ ->
            (expectedAlbums == null || occ.albumId in expectedAlbums) &&
                (expectedTracks == null || occ.trackId in expectedTracks)
        }.toSet()
        if (selectedOccurrences.isEmpty()) {
            return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        }
        if (expectedAlbums != null && !selectedOccurrences.map { it.albumId }.toSet().containsAll(expectedAlbums)) {
            return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        }
        if (expectedTracks != null && !selectedOccurrences.map { it.trackId }.toSet().containsAll(expectedTracks)) {
            return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        }
        val targetAlbumIds = selectedOccurrences.map { it.albumId }.distinct().sorted()
        val groups = targetAlbumIds.mapNotNull { albumsById[it] }
        if (groups.size != targetAlbumIds.size) {
            return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        }
        val targetTrackIds = selectedOccurrences.map { it.trackId }.distinct().sorted()
        val targetTrackSet = targetTrackIds.toSet()
        val matchingTracks = groups.flatMap { g ->
            g.tracks.filter {
                it.id in targetTrackSet &&
                    it.artist.trim().ifBlank { g.album.artist.trim() } == credit
            }
        }.distinctBy { it.id }
        if (matchingTracks.size != targetTrackSet.size) {
            return ScopedArtistBatchSourcesResult.Invalid(invalidMsg)
        }
        out += ArtistBatchSourceContext(
            libraryId = cleanLib,
            literalCredit = credit,
            albumIds = targetAlbumIds,
            albumTitles = groups.map { it.album.title }.filter { it.isNotBlank() }.toSet(),
            trackIds = targetTrackIds,
            trackTitles = matchingTracks.map { it.title }.filter { it.isNotBlank() }.toSet(),
            trackDurationsMs = matchingTracks.map { it.duration },
            hasVerifiedLocalOwner = true,
            sourceReadOnly = matchingTracks.isNotEmpty() &&
                matchingTracks.all { it.source != TrackSource.LOCAL },
            trackUris = matchingTracks.map { it.filepath }.filter { it.isNotBlank() }.distinct(),
        )
    }
    return ScopedArtistBatchSourcesResult.Ready(out)
}
