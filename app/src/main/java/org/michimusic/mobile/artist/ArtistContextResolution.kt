package org.michimusic.mobile.artist

/** ARTFIX3: catalogue membership only, never MusicBrainz or write authority. */
internal data class ArtistContextOccurrence(val albumId: String, val trackId: String) {
    fun isValid(): Boolean = albumId.isNotBlank() && trackId.isNotBlank() &&
        '\u0000' !in albumId && '\u0000' !in trackId
}

/** A verified, composition-scoped read for one artist presentation entry. */
internal data class ArtistContextSnapshot(
    val rootSourceId: String,
    val rootEpoch: Long,
    val catalogueRevision: Long,
    val scopeGeneration: Long,
    val entryKey: String,
)

internal data class ArtistContextLibraryRead(
    val libraryId: String,
    val snapshot: ArtistContextSnapshot,
    val occurrences: Set<ArtistContextOccurrence>,
)

internal enum class ArtistContextReadState { LOADING, READY, FAILED }

internal sealed interface ArtistContextResolution {
    data object Loading : ArtistContextResolution
    data object ReadFailed : ArtistContextResolution
    data object Stale : ArtistContextResolution
    data object Missing : ArtistContextResolution
    data object Incomplete : ArtistContextResolution

    /** Destination candidate only: still requires existing exact identity/write gates. */
    data class Unique(val libraryId: String, val occurrences: Set<ArtistContextOccurrence>) : ArtistContextResolution

    /** Multiple owners (including disjoint subsets); do not change global scope. */
    data class Multiple(val memberships: Map<String, Set<ArtistContextOccurrence>>) : ArtistContextResolution
}

internal object ArtistContextResolver {
    fun resolve(
        current: ArtistContextSnapshot,
        observed: ArtistContextSnapshot,
        visibleOccurrences: Set<ArtistContextOccurrence>,
        expectedLibraryIds: Set<String>,
        reads: List<ArtistContextLibraryRead>,
        readState: ArtistContextReadState,
    ): ArtistContextResolution {
        if (current != observed || reads.any { it.snapshot != current }) return ArtistContextResolution.Stale
        if (readState == ArtistContextReadState.LOADING) return ArtistContextResolution.Loading
        if (readState == ArtistContextReadState.FAILED) return ArtistContextResolution.ReadFailed
        if (current.rootEpoch < 0 || current.catalogueRevision < 0 || current.scopeGeneration < 0 ||
            current.entryKey.isBlank() || current.rootSourceId.isBlank() ||
            expectedLibraryIds.any { it.isBlank() || it.trim() == "SCOPE_ALL" } ||
            visibleOccurrences.any { !it.isValid() } ||
            reads.any { read -> read.occurrences.any { !it.isValid() } }
        ) return ArtistContextResolution.Incomplete
        if (visibleOccurrences.isEmpty()) return ArtistContextResolution.Missing
        // An absent or duplicate source read cannot prove unique ownership.
        if (reads.size != expectedLibraryIds.size || reads.map { it.libraryId }.toSet() != expectedLibraryIds) {
            return ArtistContextResolution.Incomplete
        }
        val memberships = reads.mapNotNull { read ->
            val relevant = read.occurrences.intersect(visibleOccurrences)
            if (relevant.isEmpty()) null else read.libraryId to relevant
        }.toMap()
        if (memberships.values.flatten().toSet() != visibleOccurrences) return ArtistContextResolution.Incomplete
        return if (memberships.size == 1) {
            val (library, occurrences) = memberships.entries.single()
            ArtistContextResolution.Unique(library, occurrences.toSet())
        } else {
            ArtistContextResolution.Multiple(memberships.toSortedMap().mapValues { it.value.toSet() })
        }
    }
}
