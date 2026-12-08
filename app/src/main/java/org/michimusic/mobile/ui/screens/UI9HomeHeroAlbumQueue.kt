package org.michimusic.mobile.ui.screens

import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ui9ActionFileEvidence

/** The entire ordered rendered vector is evidence, not just the first cover URI. */
internal fun ui9HomeHeroAlbumQueue(item: HomeHeroItem, tracks: List<Track>): List<Track>? {
    if (item.kind != HomeHeroKind.ALBUM || item.trackIds.isEmpty() ||
        item.trackEvidence.size != item.trackIds.size ||
        item.trackEvidence.map { it.identity.id } != item.trackIds) return null
    val candidates = tracks.groupBy(::ui9ActionFileEvidence)
    val queue = item.trackEvidence.map { candidates[it]?.singleOrNull() ?: return null }
    if (queue.any { it.id.isBlank() || it.filepath.isBlank() } || item.fallbackMediaUri.isNullOrBlank() ||
        queue.first().filepath != item.fallbackMediaUri) return null
    return queue
}

internal fun ui9HomeHeroTrackIndex(item: HomeHeroItem, tracks: List<Track>): Int? {
    if (item.kind != HomeHeroKind.TRACK || item.trackIds != listOf(item.sourceId)) return null
    val evidence = item.trackEvidence.singleOrNull() ?: return null
    if (evidence.identity.id != item.sourceId || evidence.identity.uri.isBlank() ||
        item.fallbackMediaUri != evidence.identity.uri) return null
    return tracks.indices.filter { ui9ActionFileEvidence(tracks[it]) == evidence }.singleOrNull()
}

/** The legacy playlist route has no owner parameter: do not navigate an ambiguous ID. */
internal fun ui9HomeHeroPlaylistCurrent(item: HomeHeroItem, playlists: List<Playlist>): Boolean =
    item.kind == HomeHeroKind.PLAYLIST && item.sourceId.isNotBlank() && item.playlistOwner != null &&
        playlists.singleOrNull { it.id == item.sourceId }?.sourceId == item.playlistOwner
