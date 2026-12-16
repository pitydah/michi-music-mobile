package org.michimusic.mobile.library

import org.michimusic.core.models.LibraryScope
import org.michimusic.mobile.artist.ArtistBatchCredit
import org.michimusic.mobile.artist.ArtistBatchPlanner
import org.michimusic.mobile.artist.ArtistBatchPlanning
import org.michimusic.mobile.artist.ArtistBatchStamp
import org.michimusic.mobile.artist.ArtistContextAlbum
import org.michimusic.mobile.artist.ArtistContextDestinationPolicy
import org.michimusic.mobile.artist.ArtistContextOccurrence
import org.michimusic.mobile.artist.ArtistContextResolution
import org.michimusic.mobile.artist.ArtistDestinationBlock
import org.michimusic.mobile.artist.ArtistDestinationPlan

/** Enumerates original literal credits, NOT the visually merged mosaic. A complete
 * independent aggregate membership read is mandatory; guests stay review-only.
 * Concrete library membership comes from the repository's ONE projection. The
 * eventual foreground host must re-read each destination and exact track shape.
 */
internal fun planArtistBatchCatalogue(
    scoped: ArtistScopedCollection,
    memberships: ArtistIdentityMemberships,
    epoch: ArtistContextEpoch,
): ArtistBatchPlanning {
    if (!scoped.ready || scoped.errorMessage != null) return ArtistBatchPlanning.NotReady
    val one = scoped.scope as? LibraryScope.One
    if (one != null && scoped.identityLibraryId != one.libraryId) return ArtistBatchPlanning.NotReady
    if (one == null && (!memberships.ready || memberships.error || memberships.observedEpoch != epoch))
        return ArtistBatchPlanning.NotReady
    val stamp = ArtistBatchStamp(epoch.rootSourceId, epoch.rootEpoch, epoch.catalogueRevision,
        epoch.selectionEpoch, one?.let { "one:${it.libraryId}" } ?: "all")
    val literalCredits = scoped.albums.flatMap { group ->
        listOf(group.album.artist) + group.tracks.map { it.artist.ifBlank { group.album.artist } }
    }.filter { it.isNotBlank() }.distinct()
    val complete = artistCompleteLiteralAlbums(scoped)
    val plans = literalCredits.map { credit ->
        val groups = complete[credit].orEmpty()
        val key = "literal:$credit"
        val plan = if (groups.isEmpty()) ArtistDestinationPlan.Blocked(ArtistDestinationBlock.PARTIAL_CREDIT)
        else if (one == null) {
            // Reuse D04 exact independent coverage without global scope changes.
            ArtistContextDestinationPolicy.plan(epoch.forEntry(key), credit,
                groups.map { ArtistContextAlbum(it.album.id, it.album.artist, it.tracks.map { track -> track.id }) },
                true, memberships.resolveContext(credit, key, epoch))
        } else {
            val rows = groups.flatMap { group -> group.tracks.map { ArtistContextOccurrence(group.album.id, it.id) } }.toSet()
            ArtistContextDestinationPolicy.plan(epoch.forEntry(key), credit,
                groups.map { ArtistContextAlbum(it.album.id, it.album.artist, it.tracks.map { track -> track.id }) },
                true, ArtistContextResolution.Unique(one.libraryId, rows))
        }
        ArtistBatchCredit(credit, plan)
    }
    return ArtistBatchPlanner.prepare(stamp, plans, paged = true)
}
