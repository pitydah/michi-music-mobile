package org.michimusic.mobile.artist

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistContextCatalogueTest {
    private val a = ArtistContextAlbum("album-a", "Artist A", listOf("a1", "a2"))
    private val b = ArtistContextAlbum("album-b", "Artist B", listOf("b1"))
    private val stamp = ArtistContextSnapshot("root", 1, 2, 3, "a-card")
    private fun library(id: String, vararg albums: ArtistContextAlbum) =
        ArtistContextLibraryCatalogue(id, albums.toList(), albums.flatMap { it.trackIds })
    private fun project(vararg reads: ArtistContextLibraryCatalogue,
        visible: List<ArtistContextAlbum> = listOf(a,b), ids: List<String> = listOf("local","remote")) =
        ArtistContextCatalogue.project(visible, ids, reads.toList())

    @Test fun unrelatedRemoteArtistDoesNotBlockLocalCredit() {
        val result = checkNotNull(project(library("local",a), library("remote",b)))
        assertEquals("local",result.byCredit.getValue(a.credit).uniqueLibraryId)
        assertEquals("remote",result.byCredit.getValue(b.credit).uniqueLibraryId)
        assertEquals(setOf("local","remote"),result.byCredit.getValue(a.credit).observedLibraryIds)
        assertEquals(ArtistContextResolution.Unique("local",setOf(ArtistContextOccurrence(a.albumId,"a1"),
            ArtistContextOccurrence(a.albumId,"a2"))),result.byCredit.getValue(a.credit).resolve(stamp,stamp))
    }
    @Test fun singleLibraryIsObservedAndValidated() {
        val result = checkNotNull(project(library("local",a,b),ids=listOf("local")))
        assertEquals("local",result.byCredit.getValue(a.credit).uniqueLibraryId)
    }
    @Test fun identicalMembershipInTwoLibrariesDoesNotSelectOne() {
        val result = checkNotNull(project(library("local",a,b),library("remote",a)))
        assertEquals(null,result.byCredit.getValue(a.credit).uniqueLibraryId)
        assertEquals(setOf("local","remote"),result.byCredit.getValue(a.credit).byLibrary.keys)
    }
    @Test fun splitMembershipPreservesBothOwners() {
        val result = checkNotNull(project(library("local",a.copy(trackIds=listOf("a1")),b),
            library("remote",a.copy(trackIds=listOf("a2")))))
        assertEquals(null,result.byCredit.getValue(a.credit).uniqueLibraryId)
        assertEquals(2,result.byCredit.getValue(a.credit).visible.size)
    }
    @Test fun orphanTrackBlocksOnlyAffectedCredit() {
        val result = checkNotNull(project(library("local",a.copy(trackIds=listOf("a1"))),library("remote",b)))
        assertEquals(setOf(a.credit),result.unsupportedCredits)
        assertEquals(setOf(b.credit),result.byCredit.keys)
    }
    @Test fun albumMismatchNeverMatchesByTrackIdAlone() {
        val result = checkNotNull(project(library("local",a.copy(albumId="wrong")),library("remote",b)))
        assertEquals(setOf(a.credit),result.unsupportedCredits)
    }
    @Test fun creditMismatchCannotInheritIdentity() {
        val result = checkNotNull(project(library("local",a.copy(credit="Other")),library("remote",b)))
        assertEquals(setOf(a.credit),result.unsupportedCredits)
    }
    @Test fun duplicateVisibleAlbumOrTrackIsNotDeduplicatedIntoAuthority() {
        val duplicateAlbum = checkNotNull(project(library("local",a),library("remote",b),visible=listOf(a,a,b)))
        assertEquals(setOf(a.credit),duplicateAlbum.unsupportedCredits)
        val duplicateTrack = checkNotNull(project(library("local",a),library("remote",b),visible=listOf(a,b.copy(trackIds=listOf("a1")))))
        assertEquals(setOf(a.credit,b.credit),duplicateTrack.unsupportedCredits)
    }
    @Test fun missingOrDuplicateLibrarySnapshotFailsClosed() {
        assertEquals(null,project(library("local",a,b)))
        assertEquals(null,project(library("local",a),library("local",b)))
        assertEquals(null,project(library("local",a),library("remote",b),ids=listOf("local","remote","remote")))
    }
    @Test fun duplicateRegisteredIdentityFailsClosed() {
        assertEquals(null,project(library("local",a).copy(registeredTrackIds=listOf("a1","a1","a2")),library("remote",b)))
    }
    @Test fun projectionCannotExpandAnAlbumBeyondVisibleCatalogue() {
        val result = checkNotNull(project(library("local",a.copy(trackIds=listOf("a1","a2","extra"))),library("remote",b)))
        assertEquals(setOf(a.credit),result.unsupportedCredits)
        assertEquals(setOf(b.credit),result.byCredit.keys)
    }
    @Test fun staleEpochCannotResolveCoverage() {
        val coverage = checkNotNull(project(library("local",a),library("remote",b))).byCredit.getValue(a.credit)
        assertEquals(ArtistContextResolution.Stale,coverage.resolve(stamp.copy(scopeGeneration=4),stamp))
    }
    @Test fun droppedRegisteredTrackCannotBeHiddenByAnotherOwner() {
        val result = checkNotNull(project(library("local",a),library("remote",b).copy(registeredTrackIds=listOf("b1","a1"))))
        assertEquals(setOf(a.credit),result.unsupportedCredits)
    }
}
