package org.michimusic.mobile.artist

/** A complete album-credit destination, not an external identity grant. */
internal data class ArtistContextDestination(
    val libraryId: String,
    val occurrences: Set<ArtistContextOccurrence>,
) {
    val albumIds: List<String> get() = occurrences.map { it.albumId }.distinct().sorted()
    val trackIds: Set<String> get() = occurrences.map { it.trackId }.toSet()
}

internal enum class ArtistDestinationBlock { LOADING, READ_FAILED, STALE, NO_MEMBERSHIP, PARTIAL_CREDIT, PARTIAL_ALBUM }

internal sealed interface ArtistDestinationPlan {
    data class Blocked(val reason: ArtistDestinationBlock) : ArtistDestinationPlan
    /** Multiple owners ALWAYS require a fresh, explicit choice, even for identical copies. */
    data class Ready(val snapshot: ArtistContextSnapshot, val destinations: List<ArtistContextDestination>) : ArtistDestinationPlan {
        fun structurallyValid(): Boolean {
            if (snapshot.rootSourceId.isBlank() || snapshot.entryKey.isBlank() ||
                snapshot.rootEpoch < 0 || snapshot.catalogueRevision < 0 || snapshot.scopeGeneration < 0 ||
                destinations.isEmpty() || destinations.map { it.libraryId }.distinct().size != destinations.size) return false
            val albums = mutableMapOf<String, Set<ArtistContextOccurrence>>()
            val trackAlbums = mutableMapOf<String, String>()
            for (dest in destinations) {
                if (dest.libraryId.isBlank() || dest.libraryId.trim() == "SCOPE_ALL" || dest.occurrences.isEmpty() ||
                    dest.occurrences.any { !it.isValid() } || dest.trackIds.size != dest.occurrences.size) return false
                for ((album, rows) in dest.occurrences.groupBy { it.albumId }) {
                    val set = rows.toSet()
                    if (albums.putIfAbsent(album, set)?.let { it != set } == true) return false
                    for (row in set) if (trackAlbums.putIfAbsent(row.trackId, album)?.let { it != album } == true) return false
                }
            }
            return true
        }
        fun select(explicit: ArtistContextDestination?): ArtistContextDestination? =
            if (destinations.size == 1 && explicit == null) destinations.single()
            else destinations.singleOrNull { it == explicit }
    }
}

/**
 * D04: derive destinations from the exact visible literal-credit projection and complete
 * independent library coverage. Current persistence owns album-credit rows, not partial
 * track subsets. Never promote guest, alias or partial-album reads into write permission.
 */
internal object ArtistContextDestinationPolicy {
    fun plan(
        snapshot: ArtistContextSnapshot,
        credit: String,
        visibleAlbums: List<ArtistContextAlbum>,
        wholeLiteralCredit: Boolean,
        resolution: ArtistContextResolution,
    ): ArtistDestinationPlan {
        fun blocked(reason: ArtistDestinationBlock) = ArtistDestinationPlan.Blocked(reason)
        if (snapshot.rootEpoch < 0 || snapshot.catalogueRevision < 0 || snapshot.scopeGeneration < 0)
            return blocked(ArtistDestinationBlock.STALE)
        if (!wholeLiteralCredit || credit.isBlank() || snapshot.entryKey.isBlank() || snapshot.rootSourceId.isBlank() ||
            visibleAlbums.isEmpty() || visibleAlbums.any { it.credit != credit || it.albumId.isBlank() ||
                it.trackIds.isEmpty() || it.trackIds.any { trackId ->
                    !ArtistContextOccurrence(it.albumId, trackId).isValid()
                } } ||
            visibleAlbums.map { it.albumId }.distinct().size != visibleAlbums.size
        ) return blocked(ArtistDestinationBlock.PARTIAL_CREDIT)
        val trackIds = visibleAlbums.flatMap { it.trackIds }
        if (trackIds.distinct().size != trackIds.size) return blocked(ArtistDestinationBlock.PARTIAL_CREDIT)
        val albumRows = visibleAlbums.associate { album ->
            album.albumId to album.trackIds.map { ArtistContextOccurrence(album.albumId, it) }.toSet()
        }
        val visible = albumRows.values.flatten().toSet()
        val owners = when (resolution) {
            ArtistContextResolution.Loading -> return blocked(ArtistDestinationBlock.LOADING)
            ArtistContextResolution.ReadFailed -> return blocked(ArtistDestinationBlock.READ_FAILED)
            ArtistContextResolution.Stale -> return blocked(ArtistDestinationBlock.STALE)
            ArtistContextResolution.Missing, ArtistContextResolution.Incomplete -> return blocked(ArtistDestinationBlock.NO_MEMBERSHIP)
            is ArtistContextResolution.Unique -> mapOf(resolution.libraryId to resolution.occurrences)
            is ArtistContextResolution.Multiple -> resolution.memberships
        }
        if (owners.isEmpty() || owners.any { (id, rows) -> id.isBlank() || id.trim() == "SCOPE_ALL" || rows.isEmpty() } ||
            owners.values.flatten().toSet() != visible
        ) return blocked(ArtistDestinationBlock.NO_MEMBERSHIP)
        // Every selected album must be represented in full, in that destination alone.
        if (owners.values.any { rows -> rows.groupBy { it.albumId }.any { (id, actual) ->
                actual.toSet() != albumRows[id]
            } }) return blocked(ArtistDestinationBlock.PARTIAL_ALBUM)
        return ArtistDestinationPlan.Ready(snapshot, owners.toSortedMap().map { (id, rows) ->
            ArtistContextDestination(id, rows.toSet())
        })
    }
}

/** Immutable destination receipt; fresh membership and epoch must still be checked at use. */
internal data class ArtistDestinationReceipt(
    val plan: ArtistDestinationPlan.Ready,
    val destination: ArtistContextDestination,
    val credit: String,
) {
    internal fun valid(): Boolean = credit.isNotBlank() && plan.structurallyValid() &&
        plan.select(destination) == destination

    fun isCurrent(current: ArtistDestinationPlan, selected: ArtistContextDestination?): Boolean =
        valid() && current == plan && plan.select(selected) == destination

    fun permits(libraryId: String, credit: String, albumIds: List<String>, allowSubset: Boolean = false): Boolean {
        if (!valid() || libraryId != destination.libraryId || credit != this.credit || albumIds.isEmpty() ||
            albumIds.distinct().size != albumIds.size) return false
        val requested = albumIds.toSet()
        return if (allowSubset) destination.albumIds.containsAll(requested) else requested == destination.albumIds.toSet()
    }

    fun permitsTrack(libraryId: String, trackId: String): Boolean =
        valid() && libraryId == destination.libraryId && trackId in destination.trackIds
}
