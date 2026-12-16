package org.michimusic.mobile.artist

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistContextResolutionTest {
    private val stamp = ArtistContextSnapshot("root", 1, 2, 3, "artist-card")
    private val a = ArtistContextOccurrence("album-a", "track-a")
    private val b = ArtistContextOccurrence("album-b", "track-b")
    private val foreign = ArtistContextOccurrence("album-z", "track-z")
    private fun read(id: String, vararg rows: ArtistContextOccurrence, snapshot: ArtistContextSnapshot = stamp) =
        ArtistContextLibraryRead(id, snapshot, rows.toSet())
    private fun resolve(
        vararg reads: ArtistContextLibraryRead,
        rows: Set<ArtistContextOccurrence> = setOf(a, b),
        libraries: Set<String> = setOf("local", "remote"),
        observed: ArtistContextSnapshot = stamp,
        state: ArtistContextReadState = ArtistContextReadState.READY,
    ) = ArtistContextResolver.resolve(stamp, observed, rows, libraries, reads.toList(), state)

    @Test fun unrelatedRemoteMusicDoesNotBlockUniqueLocalArtist() {
        assertEquals(ArtistContextResolution.Unique("local", setOf(a, b)),
            resolve(read("local", a, b), read("remote", foreign)))
    }
    @Test fun singleLibraryRequiresActualCoverage() {
        assertEquals(ArtistContextResolution.Incomplete,
            resolve(read("local", a), libraries = setOf("local")))
        assertEquals(ArtistContextResolution.Unique("local", setOf(a, b)),
            resolve(read("local", a, b), libraries = setOf("local")))
    }
    @Test fun disjointOwnersRequireContextualChoice() {
        assertEquals(ArtistContextResolution.Multiple(mapOf("local" to setOf(a), "remote" to setOf(b))),
            resolve(read("local", a), read("remote", b)))
    }
    @Test fun identicalOccurrencesInTwoLibrariesDoNotPickArbitraryOwner() {
        assertEquals(ArtistContextResolution.Multiple(mapOf("local" to setOf(a, b), "remote" to setOf(a, b))),
            resolve(read("local", a, b), read("remote", a, b)))
    }
    @Test fun absentOrDuplicateLibraryReadCannotAuthorize() {
        assertEquals(ArtistContextResolution.Incomplete, resolve(read("local", a, b)))
        assertEquals(ArtistContextResolution.Incomplete, resolve(read("local", a, b), read("local", a, b)))
    }
    @Test fun unregisteredOccurrenceIsNotAssignedByName() {
        assertEquals(ArtistContextResolution.Incomplete, resolve(read("local", a), read("remote", foreign)))
    }
    @Test fun identicalTrackIdInDifferentAlbumCannotProveMembership() {
        assertEquals(ArtistContextResolution.Incomplete,
            resolve(read("local", a, b.copy(albumId = "other")), read("remote", foreign)))
    }
    @Test fun loadingFailureAndEmptyAreDifferentStates() {
        assertEquals(ArtistContextResolution.Loading, resolve(state = ArtistContextReadState.LOADING))
        assertEquals(ArtistContextResolution.ReadFailed, resolve(state = ArtistContextReadState.FAILED))
        assertEquals(ArtistContextResolution.Missing, resolve(rows = emptySet()))
    }
    @Test fun rootCatalogueEntryAndScopeChangesInvalidateOldEvidence() {
        for (old in listOf(stamp.copy(rootSourceId = "other"), stamp.copy(rootEpoch = 0),
            stamp.copy(catalogueRevision = 1), stamp.copy(scopeGeneration = 2), stamp.copy(entryKey = "other"))) {
            assertEquals(ArtistContextResolution.Stale, resolve(observed = old))
            assertEquals(ArtistContextResolution.Stale,
                resolve(read("local", a, b, snapshot = old), read("remote", foreign)))
        }
    }
    @Test fun aggregateSentinelAndBlankOccurrenceAreNeverOwners() {
        assertEquals(ArtistContextResolution.Incomplete,
            resolve(read("SCOPE_ALL", a, b), libraries = setOf("SCOPE_ALL")))
        assertEquals(ArtistContextResolution.Incomplete,
            resolve(read("local", a, b), read("remote", foreign), rows = setOf(a, b.copy(trackId = ""))))
    }
}
