package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistVariantPresentationConsensusTest {
    private val id = "12345678-1234-4234-8234-123456789abc"
    private val other = "12345678-1234-4234-8234-123456789abd"
    private val scope = ArtistProfileScope("phone", "a-ha", listOf("a","b"), id)
    private fun profile(mbid: String = id) = PersistedArtistProfile(
        ArtistExternalProfile(mbid, "a-ha", biography = "Local facts"), false,
        associationGroupKey = "verified-association")
    private fun store(strict: suspend (ArtistProfileScope) -> PersistedArtistProfile?) = object : ArtistEnrichmentSelectionStore {
        override suspend fun loadConfirmedVariantPresentation(scope: ArtistProfileScope) = strict(scope)
        override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? = error("legacy reader not authorized")
        override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile): Unit = error("read-only")
        override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>): Unit = error("read-only")
    }
    @Test fun exactScopeAndBiographyRecover() = runBlocking {
        var reads=0
        val result=resolveArtistProfileConsensus(listOf(scope),store { assertEquals(scope,it); reads++; profile() })
        assertEquals(1,reads); assertEquals(ArtistProfileStatus.CONFIRMED,result.status)
        assertEquals("Local facts",result.saved?.profile?.biography)
    }
    @Test fun changedDurableIdentityCannotPaint() = runBlocking {
        val result=resolveArtistProfileConsensus(listOf(scope),store { profile(other) })
        assertEquals(ArtistProfileStatus.CONFLICT,result.status); assertNull(result.saved)
    }
    @Test fun missingDirectBindingsCannotFallbackToLegacy() = runBlocking {
        val result=resolveArtistProfileConsensus(listOf(scope),store { null })
        assertEquals(ArtistProfileStatus.MISSING,result.status); assertNull(result.saved)
    }
    @Test fun ambiguousBindingsCannotPaint() = runBlocking {
        val result=resolveArtistProfileConsensus(listOf(scope),store { throw ArtistAssociationAmbiguousException() })
        assertEquals(ArtistProfileStatus.CONFLICT,result.status); assertNull(result.saved)
    }
    @Test fun recoveredUnboundUnionCannotPaint() = runBlocking {
        val result=resolveArtistProfileConsensus(listOf(scope),store { profile().copy(unboundAlbumIds=listOf("b")) })
        assertEquals(ArtistProfileStatus.UNRESOLVED,result.status); assertNull(result.saved)
    }
    @Test fun exactBindingPolicyRejectsMixedMissingAndDuplicate() {
        assertTrue(artistBatchDirectBindingsMatch(listOf("a","b"),listOf("a" to "x","b" to "x"),"x"))
        assertFalse(artistBatchDirectBindingsMatch(listOf("a","b"),listOf("a" to "x","b" to "y"),"x"))
        assertFalse(artistBatchDirectBindingsMatch(listOf("a","b"),listOf("a" to "x"),"x"))
        assertFalse(artistBatchDirectBindingsMatch(listOf("a","b"),listOf("a" to "x","a" to "x"),"x"))
    }
}
