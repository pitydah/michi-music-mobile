package org.michimusic.mobile.artist

import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.library.ArtistScopedCollection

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
