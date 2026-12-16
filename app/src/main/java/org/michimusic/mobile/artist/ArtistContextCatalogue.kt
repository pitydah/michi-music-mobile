package org.michimusic.mobile.artist

/** Album ownership comes from the current catalogue projection, not from a name search. */
internal data class ArtistContextAlbum(
    val albumId: String,
    val credit: String,
    val trackIds: List<String>,
)

internal data class ArtistContextLibraryCatalogue(
    val libraryId: String,
    val albums: List<ArtistContextAlbum>,
    val registeredTrackIds: List<String>,
)

/** A read-only membership candidate. The existing identity and write gates still apply. */
internal data class ArtistContextCoverage(
    val visible: Set<ArtistContextOccurrence>,
    val byLibrary: Map<String, Set<ArtistContextOccurrence>>,
    val observedLibraryIds: Set<String>,
) {
    val uniqueLibraryId: String?
        get() = byLibrary.entries.singleOrNull()?.takeIf { it.value == visible }?.key

    fun resolve(current: ArtistContextSnapshot, observed: ArtistContextSnapshot): ArtistContextResolution =
        ArtistContextResolver.resolve(current, observed, visible, observedLibraryIds,
            observedLibraryIds.map { id -> ArtistContextLibraryRead(id, observed, byLibrary[id].orEmpty()) },
            ArtistContextReadState.READY)
}

internal data class ArtistContextCatalogueResult(
    val byCredit: Map<String, ArtistContextCoverage>,
    val unsupportedCredits: Set<String>,
)

/**
 * Join exact album/track occurrences against independently observed repository memberships.
 * Do not turn missing, duplicate or colliding source rows into a unique owner. Work is linear
 * in the number of catalogue occurrences (plus deterministic sorting in the UI adapter).
 */
internal object ArtistContextCatalogue {
    fun project(
        visibleAlbums: List<ArtistContextAlbum>,
        expectedLibraryIds: List<String>,
        libraries: List<ArtistContextLibraryCatalogue>,
    ): ArtistContextCatalogueResult? {
        val expected = expectedLibraryIds.toSet()
        if (expected.isEmpty() || expected.size != expectedLibraryIds.size ||
            expected.any { it.isBlank() || it == "SCOPE_ALL" } ||
            libraries.size != expected.size || libraries.map { it.libraryId }.toSet() != expected
        ) return null

        val visibleByCredit = linkedMapOf<String, MutableSet<ArtistContextOccurrence>>()
        val visibleOwner = mutableMapOf<ArtistContextOccurrence, String>()
        val unsupported = mutableSetOf<String>()
        val albumCounts = visibleAlbums.groupingBy { it.albumId }.eachCount()
        val trackCounts = visibleAlbums.flatMap { it.trackIds }.groupingBy { it }.eachCount()
        for (album in visibleAlbums) {
            val credit = album.credit
            val rows = visibleByCredit.getOrPut(credit) { linkedSetOf() }
            if (credit.isBlank() || album.albumId.isBlank() || albumCounts[album.albumId] != 1 ||
                album.trackIds.isEmpty() || album.trackIds.any { it.isBlank() || trackCounts[it] != 1 }
            ) unsupported += credit
            for (track in album.trackIds) {
                val occurrence = ArtistContextOccurrence(album.albumId, track)
                rows += occurrence
                visibleOwner[occurrence] = credit
            }
        }

        val memberships = mutableMapOf<String, MutableMap<String, MutableSet<ArtistContextOccurrence>>>()
        val visibleTrackCredits = visibleAlbums.flatMap { album -> album.trackIds.map { it to album.credit } }
            .groupBy({ it.first }, { it.second })
        for (library in libraries) {
            val registered = library.registeredTrackIds.toSet()
            if (registered.size != library.registeredTrackIds.size || registered.any(String::isBlank)) return null
            val albumIds = library.albums.groupingBy { it.albumId }.eachCount()
            val trackIds = library.albums.flatMap { it.trackIds }.groupingBy { it }.eachCount()
            val seenRegistered = mutableSetOf<String>()
            for (album in library.albums) {
                val malformed = album.albumId.isBlank() || albumIds[album.albumId] != 1 ||
                    album.trackIds.any { it.isBlank() || trackIds[it] != 1 || it !in registered }
                for (track in album.trackIds) {
                    if (track in registered) seenRegistered += track
                    val occurrence = ArtistContextOccurrence(album.albumId, track)
                    val credit = visibleOwner[occurrence]
                    if (malformed || credit == null || credit != album.credit) {
                        if (album.credit in visibleByCredit) unsupported += album.credit
                        // A track ID under another album/credit is inconsistent, not absence.
                        unsupported += visibleTrackCredits[track].orEmpty()
                        continue
                    }
                    memberships.getOrPut(credit) { linkedMapOf() }
                        .getOrPut(library.libraryId) { linkedSetOf() }.add(occurrence)
                }
            }
            // If a repository row was dropped by the projection, it cannot silently
            // disappear from the ownership test for an affected visible artist.
            (registered - seenRegistered).forEach { unsupported += visibleTrackCredits[it].orEmpty() }
        }
        val result = linkedMapOf<String, ArtistContextCoverage>()
        for ((credit, visible) in visibleByCredit) {
            val owners = memberships[credit].orEmpty()
            if (visible.isEmpty() || owners.values.flatten().toSet() != visible) unsupported += credit
            if (credit !in unsupported) result[credit] = ArtistContextCoverage(
                visible.toSet(), owners.mapValues { it.value.toSet() }.toSortedMap(), expected.toSet())
        }
        return ArtistContextCatalogueResult(result, unsupported)
    }
}
