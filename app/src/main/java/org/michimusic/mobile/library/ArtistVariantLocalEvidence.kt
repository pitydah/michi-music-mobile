package org.michimusic.mobile.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.michimusic.core.models.TrackSource
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistMembershipOccurrence
import org.michimusic.mobile.artist.ArtistTagProbe
import org.michimusic.mobile.artist.ArtistVariantTrackInput
import org.michimusic.mobile.artist.exactArtistTrackIdentity

/** Read only exact catalogued local files, never guessed paths or remote URIs. The
 * supplied catalogue and the requested rows remain in memory. The tag probe is bounded.
 * Missing/unreadable/remote rows remain explicit inputs with null tags, not dropped.
 */
internal suspend fun readArtistVariantLocalEvidence(
    rows: List<ArtistMembershipOccurrence>, albums: List<LocalAlbum>, probe: ArtistTagProbe,
    current: suspend () -> Boolean,
): List<ArtistVariantTrackInput> {
    require(rows.size in 1..24 && rows.map { it.albumId to it.trackIdentity }.distinct().size == rows.size)
    suspend fun guard() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException("Cambió el catálogo")
        currentCoroutineContext().ensureActive()
    }
    guard()
    val groups = albums.groupBy { it.album.id }
    data class Source(val key: ArtistContextOccurrence, val credit: String, val uri: String?)
    val sources = rows.map { row ->
        val group = requireNotNull(groups[row.albumId]?.singleOrNull()) { "Álbum ambiguo" }
        val track = requireNotNull(group.tracks.singleOrNull { track ->
            exactArtistTrackIdentity(track) == row.trackIdentity &&
                track.artist.ifBlank { group.album.artist }.trim() == row.literalCredit.trim()
        }) { "La pista cambió" }
        require(track.id.isNotBlank())
        Source(ArtistContextOccurrence(row.albumId, track.id), row.literalCredit,
            track.filepath.takeIf { track.source == TrackSource.LOCAL && it.startsWith("content://") })
    }
    require(sources.map { it.key.trackId }.distinct().size == sources.size)
    val uris = sources.mapNotNull { it.uri }
    require(uris.distinct().size == uris.size) { "Dos pistas comparten una ruta" }
    guard()
    val evidence = if (uris.isEmpty()) emptyMap() else {
        val read = probe.inspect(uris)
        guard()
        // A probe cannot manufacture a different URI or duplicate evidence.
        require(read.trackEvidence.all { it.uri in uris } && read.trackEvidence.map { it.uri }.distinct().size == read.trackEvidence.size)
        read.trackEvidence.associate { it.uri to it.tags }
    }
    guard()
    return sources.map { ArtistVariantTrackInput(it.key, it.credit, it.uri?.let(evidence::get)) }
}
