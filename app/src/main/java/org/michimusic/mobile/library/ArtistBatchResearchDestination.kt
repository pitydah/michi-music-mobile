package org.michimusic.mobile.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.michimusic.core.models.LibraryScope
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.ArtistDestinationReceipt
import org.michimusic.mobile.artist.variantCreditKey
import org.michimusic.core.models.TrackSource

/** Fresh ONE projection for a read-only provider lookup. Never rely on cached Compose
 * memberships alone. Does not confer a write lease or claim cross-DB atomicity. */
internal suspend fun verifyArtistResearchDestination(
    receipt: ArtistDestinationReceipt, localAlbums: List<LocalAlbum>, repository: MusicLibraryRepository,
): Boolean = try {
    withTimeoutOrNull(12_000L) {
        val library = receipt.destination.libraryId
        val libraries = repository.observeLibraries().first()
        if (libraries.count { it.id == library } != 1) return@withTimeoutOrNull false
        val one = LibraryScope.One(library)
        val rows = repository.observeTracks(one).first()
        if (rows.map { it.identity.id }.distinct().size != rows.size) return@withTimeoutOrNull false
        val projection = resolveArtistScopedCollection(localAlbums, one, libraries, rows)
        val selected = artistContextDestinationAlbums(receipt, projection) ?: return@withTimeoutOrNull false
        val complete = artistCompleteLiteralAlbums(projection)[receipt.credit] ?: return@withTimeoutOrNull false
        artistContextAlbumShape(selected) == artistContextAlbumShape(complete)
    } == true
} catch (cancelled: CancellationException) { throw cancelled }
catch (_: Exception) { false }

/** Single-candidate corroboration uses an independent owner projection, never the
 * aggregate display's paths. Same-key variants/guests require A05, not this route. */
internal suspend fun readIndividualCandidateAlbums(receipt: ArtistDestinationReceipt,
    localAlbums: List<LocalAlbum>, repository: MusicLibraryRepository): List<LocalAlbum>? = withTimeoutOrNull(12_000L) {
    val library = receipt.destination.libraryId
    val libraries = repository.observeLibraries().first()
    if (libraries.count { it.id == library } != 1) return@withTimeoutOrNull null
    val one = LibraryScope.One(library)
    val rows = repository.observeTracks(one).first()
    if (rows.map { it.identity.id }.distinct().size != rows.size) return@withTimeoutOrNull null
    val projection = resolveArtistScopedCollection(localAlbums, one, libraries, rows)
    val selected = artistContextDestinationAlbums(receipt, projection) ?: return@withTimeoutOrNull null
    val complete = artistCompleteLiteralAlbums(projection)[receipt.credit] ?: return@withTimeoutOrNull null
    val key = variantCreditKey(receipt.credit)
    val family = projection.albums.filter { g -> variantCreditKey(g.album.artist) == key ||
        g.tracks.any { variantCreditKey(it.artist.ifBlank { g.album.artist }) == key } }
    if (artistContextAlbumShape(selected) != artistContextAlbumShape(complete) ||
        artistContextAlbumShape(selected) != artistContextAlbumShape(family) ||
        selected.any { g -> g.tracks.any { t -> t.source != TrackSource.LOCAL || !t.filepath.startsWith("content://") ||
            t.artist != g.album.artist || t.album != g.album.title } }) return@withTimeoutOrNull null
    selected
}
