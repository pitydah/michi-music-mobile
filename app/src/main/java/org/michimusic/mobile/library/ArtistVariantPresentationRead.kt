package org.michimusic.mobile.library

import org.michimusic.core.models.LibraryScope
import org.michimusic.mobile.artist.ArtistExactMembershipSnapshot
import org.michimusic.mobile.artist.ArtistExactTrackMember
import org.michimusic.mobile.artist.ArtistProfileScope
import org.michimusic.mobile.artist.confirmedVariantPresentationScope
import org.michimusic.mobile.artist.exactArtistTrackIdentity

/** One or a freshly proven unique owner of the entire All projection may read a union.
 * No write authority is minted; All never becomes the owner. */
internal fun artistVariantPresentationScope(
    snapshot: ArtistExactMembershipSnapshot,
    scoped: ArtistScopedCollection,
    completeAlbums: Map<String, List<org.michimusic.data.repository.LocalMediaRepository.LocalAlbum>> =
        artistCompleteLiteralAlbums(scoped),
    memberships: ArtistIdentityMemberships? = null,
    epoch: ArtistContextEpoch? = null,
): ArtistProfileScope? {
    val owner = when (val scope = scoped.scope) {
        is LibraryScope.One -> scope.libraryId
        is LibraryScope.All -> epoch?.let { memberships?.uniqueCollectionLibraryId(it) }
        else -> null
    } ?: return null
    if (!scoped.ready || scoped.identityLibraryId != owner) return null
    // An All ticket has no owner; only a verified exact catalogue plus the fresh
    // collection proof may project it into the actual owner for this read.
    val owned = if (snapshot.libraryId == null && scoped.scope is LibraryScope.All)
        snapshot.copy(libraryId = owner) else snapshot
    if (owned.libraryId != owner) return null
    val completeMembers = snapshot.mergedCredits.associateWith { credit ->
        completeAlbums[credit].orEmpty().flatMap { group ->
            group.tracks.map { track ->
                ArtistExactTrackMember(group.album.id, credit, exactArtistTrackIdentity(track))
            }
        }
    }
    return confirmedVariantPresentationScope(owned, owner, completeMembers)
}
