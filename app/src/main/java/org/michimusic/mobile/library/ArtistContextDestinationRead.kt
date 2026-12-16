package org.michimusic.mobile.library

import org.michimusic.core.models.LibraryScope
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistContextAlbum
import org.michimusic.mobile.artist.ArtistContextDestinationPolicy
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistContextResolution
import org.michimusic.mobile.artist.ArtistDestinationPlan
import org.michimusic.mobile.artist.ArtistDestinationReceipt
import org.michimusic.mobile.artist.exactArtistTrackIdentity

/** Check the whole literal credit, including guests appearing elsewhere in the aggregate.
 * A read ticket may represent only part of that credit; it must not become an album key. */
internal fun planArtistContextDestinations(
    credit: String,
    entryKey: String,
    aggregate: ArtistScopedCollection,
    visible: List<LocalAlbum>,
    memberships: ArtistIdentityMemberships,
    epoch: ArtistContextEpoch,
): ArtistDestinationPlan {
    if (aggregate.errorMessage != null) return ArtistDestinationPlan.Blocked(org.michimusic.mobile.artist.ArtistDestinationBlock.READ_FAILED)
    if (!aggregate.ready) return ArtistDestinationPlan.Blocked(org.michimusic.mobile.artist.ArtistDestinationBlock.LOADING)
    val fullCredit = aggregate.albums.filter { group ->
        group.album.artist == credit || group.tracks.any { it.artist.ifBlank { group.album.artist } == credit }
    }
    val one = aggregate.scope as? LibraryScope.One
    if (one != null && aggregate.identityLibraryId != one.libraryId)
        return ArtistDestinationPlan.Blocked(org.michimusic.mobile.artist.ArtistDestinationBlock.NO_MEMBERSHIP)
    val whole = fullCredit.all { it.album.artist == credit && it.tracks.all { track -> track.artist.ifBlank { credit } == credit } } &&
        artistContextAlbumShape(fullCredit) == artistContextAlbumShape(visible) &&
        (one == null || artistCompleteLiteralAlbums(aggregate)[credit]?.let {
            artistContextAlbumShape(it) == artistContextAlbumShape(visible)
        } == true)
    val rows = visible.map { ArtistContextAlbum(it.album.id, it.album.artist, it.tracks.map { track -> track.id }) }
    val resolution = if (one == null) memberships.resolveContext(credit, entryKey, epoch)
        else ArtistContextResolution.Unique(one.libraryId, rows.flatMap { a ->
            a.trackIds.map { ArtistContextOccurrence(a.albumId, it) }
        }.toSet())
    return ArtistContextDestinationPolicy.plan(epoch.forEntry(entryKey), credit, rows, whole, resolution)
}

/** Stable in-process shape: includes exact source/track/path, never serialized to a route. */
internal data class ArtistContextAlbumShape(val albumId: String, val credit: String, val tracks: List<Pair<String, String>>)
internal fun artistContextAlbumShape(albums: List<LocalAlbum>): List<ArtistContextAlbumShape> = albums.map { group ->
    ArtistContextAlbumShape(group.album.id, group.album.artist, group.tracks.map { track ->
        track.artist.ifBlank { group.album.artist } to exactArtistTrackIdentity(track)
    }.sortedWith(compareBy({ it.first }, { it.second })))
}.sortedWith(compareBy({ it.albumId }, { it.credit }))

/** Read the real ONE projection independently; never pass aggregate URIs to its panel. */
internal fun artistContextDestinationAlbums(receipt: ArtistDestinationReceipt, projection: ArtistScopedCollection): List<LocalAlbum>? {
    val destination = receipt.destination
    if (!receipt.permits(destination.libraryId, receipt.credit, destination.albumIds) ||
        !projection.ready || projection.errorMessage != null || projection.identityLibraryId != destination.libraryId ||
        projection.scope != LibraryScope.One(destination.libraryId)) return null
    val albumIds = destination.albumIds.toSet()
    val targetTracks = destination.trackIds
    val trackCounts = projection.albums.asSequence().flatMap { it.tracks.asSequence() }
        .map { it.id }.filter { it in targetTracks }.groupingBy { it }.eachCount()
    if (trackCounts.keys != targetTracks || trackCounts.values.any { it != 1 }) return null
    val albums = projection.albums.filter { group ->
        group.album.id in albumIds || group.album.artist == receipt.credit ||
            group.tracks.any { it.artist.ifBlank { group.album.artist } == receipt.credit }
    }
    if (albums.size != destination.albumIds.size || albums.map { it.album.id }.toSet() != destination.albumIds.toSet() ||
        albums.any { it.album.artist != receipt.credit || it.tracks.isEmpty() ||
            it.tracks.any { track -> track.artist.ifBlank { it.album.artist } != receipt.credit } }) return null
    val rows = albums.flatMap { group -> group.tracks.map { ArtistContextOccurrence(group.album.id, it.id) } }
    if (rows.size != rows.toSet().size || rows.toSet() != destination.occurrences) return null
    return albums
}

/** Read scopes use exactly the same complete-album proof as the management destination. */
internal fun ArtistDestinationPlan.presentationScopes(credit: String): List<org.michimusic.mobile.artist.ArtistProfileScope> =
    (this as? ArtistDestinationPlan.Ready)?.destinations?.map {
        org.michimusic.mobile.artist.ArtistProfileScope(it.libraryId, credit, it.albumIds)
    }.orEmpty()

/** Excludes guest/partial/duplicate credit projections, even in a concrete library. */
internal fun artistCompleteLiteralAlbums(aggregate: ArtistScopedCollection): Map<String, List<LocalAlbum>> {
    if (!aggregate.ready) return emptyMap()
    val invalid = mutableSetOf<String>()
    val albumCounts = aggregate.albums.groupingBy { it.album.id }.eachCount()
    val trackCounts = aggregate.albums.flatMap { it.tracks }.groupingBy { it.id }.eachCount()
    for (group in aggregate.albums) {
        val credit = group.album.artist
        if (credit.isBlank() || group.album.id.isBlank() || albumCounts[group.album.id] != 1 ||
            group.tracks.isEmpty()) invalid += credit
        for (track in group.tracks) {
            val literal = track.artist.ifBlank { credit }
            if (literal != credit) { invalid += credit; invalid += literal }
            if (track.id.isBlank() || trackCounts[track.id] != 1) invalid += credit
        }
    }
    return aggregate.albums.groupBy { it.album.artist }.filterKeys { it !in invalid }
}

/** One index per mosaic, rather than filtering the entire catalogue for every card. */
internal fun artistAggregatePresentationScopes(
    aggregate: ArtistScopedCollection,
    memberships: ArtistIdentityMemberships,
    epoch: ArtistContextEpoch,
    completeAlbums: Map<String, List<LocalAlbum>> = artistCompleteLiteralAlbums(aggregate),
): Map<String, List<org.michimusic.mobile.artist.ArtistProfileScope>> {
    if (!aggregate.ready || aggregate.scope !is LibraryScope.All) return emptyMap()
    return completeAlbums.mapNotNull { (credit, groups) ->
        val key = "literal:$credit"
        val plan = ArtistContextDestinationPolicy.plan(epoch.forEntry(key), credit,
            groups.map { ArtistContextAlbum(it.album.id, it.album.artist, it.tracks.map { track -> track.id }) },
            true, memberships.resolveContext(credit, key, epoch))
        val scopes = plan.presentationScopes(credit)
        if (scopes.isEmpty()) null else credit to scopes
    }.toMap()
}
