package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistContextualSelectionStoreTest {
    private val artist = "Artist"
    private val id = "11111111-1111-4111-8111-111111111111"
    private val profile = ArtistExternalProfile(mbid = id, name = artist)
    private val destination = ArtistContextDestination("phone", setOf(ArtistContextOccurrence("a","t1"), ArtistContextOccurrence("b","t2")))
    private val plan = ArtistDestinationPlan.Ready(ArtistContextSnapshot("root",1,2,3,"card"),listOf(destination))
    private val receipt = ArtistDestinationReceipt(plan,destination,artist)
    private class Fake(private val profile: ArtistExternalProfile) : ArtistEnrichmentSelectionStore,
        ArtistIdentitySelectionStore, ArtistProfileRefreshStore, ArtistAtomicEnrichmentRemovalStore {
        var writes = 0
        var association = "association"
        var reads = 0
        var pending = false
        var unbound = emptyList<String>()
        var selectedAlbums: List<String> = emptyList()
        override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile {
            reads++
            return PersistedArtistProfile(profile,false,association,needsConfirmation = pending, unboundAlbumIds = unbound)
        }
        override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) { writes++ }
        override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) { writes++ }
        override suspend fun saveIdentity(libraryId: String, credit: String, albumIds: List<String>, mbid: String, associationGroupKey: String?): PersistedArtistProfile {
            writes++; selectedAlbums = albumIds
            return PersistedArtistProfile(profile,false,association)
        }
        override suspend fun refreshProfile(libraryId: String, credit: String, associationId: String, profile: ArtistExternalProfile) { writes++ }
        override suspend fun clearWithArtwork(libraryId: String, credit: String, albumIds: List<String>, associationGroupKey: String?, expectedMbid: String): ArtistDeletionCleanupStatus {
            writes++; return ArtistDeletionCleanupStatus.COMPLETE
        }
    }
    @Test fun semanticIdentityAndDeleteArePreservedForVerifiedDestination() = runBlocking {
        val fake = Fake(profile); var checks = 0
        val store = ArtistContextualSelectionStore(fake,receipt) { checks++ }
        store.saveIdentity("phone",artist,listOf("a","b"),id,null)
        assertEquals(listOf("a","b"),fake.selectedAlbums)
        assertEquals(ArtistDeletionCleanupStatus.COMPLETE,store.clearWithArtwork("phone",artist,listOf("a","b"),"association",id))
        assertEquals(2,fake.writes); assertEquals(2,checks)
    }
    @Test fun revokedDestinationNeverReachesSemanticWrite() = runBlocking {
        val fake = Fake(profile); var live = true
        val store = ArtistContextualSelectionStore(fake,receipt) { check(live) }
        store.saveIdentity("phone",artist,listOf("a","b"),id,null)
        live = false
        assertTrue(runCatching { store.clearWithArtwork("phone",artist,listOf("a","b"),"association",id) }.isFailure)
        assertEquals(1,fake.writes)
    }
    @Test fun wrongLibraryOrAlbumSetDoesNotEvenInvokeValidation() = runBlocking {
        val fake = Fake(profile); var checked = false
        val store = ArtistContextualSelectionStore(fake,receipt) { checked = true }
        assertTrue(runCatching { store.saveIdentity("nas",artist,listOf("a","b"),id,null) }.isFailure)
        assertTrue(runCatching { store.saveIdentity("phone",artist,listOf("a","other"),id,null) }.isFailure)
        assertTrue(runCatching { store.clear("phone",artist,listOf("a")) }.isFailure)
        assertFalse(checked); assertEquals(0,fake.writes)
    }
    @Test fun refreshChecksActualAssociationAndRevalidatesAfterRead() = runBlocking {
        val fake = Fake(profile); var checks = 0
        val store = ArtistContextualSelectionStore(fake,receipt) { checks++ }
        assertTrue(runCatching { store.refreshProfile("phone",artist,"foreign",profile) }.isFailure)
        assertEquals(0,fake.writes)
        store.refreshProfile("phone",artist,"association",profile)
        assertEquals(1,fake.writes); assertEquals(3,checks); assertEquals(2,fake.reads)
    }
    @Test fun revokedDuringAssociationReadBlocksRefresh() = runBlocking {
        val fake = Fake(profile); var checks = 0
        val store = ArtistContextualSelectionStore(fake,receipt) { check(++checks == 1) }
        assertTrue(runCatching { store.refreshProfile("phone",artist,"association",profile) }.isFailure)
        assertEquals(1,fake.reads); assertEquals(0,fake.writes)
    }
    @Test fun missingSemanticInterfaceDoesNotFallbackToGenericSave() = runBlocking {
        var writes = 0
        val fake = object : ArtistEnrichmentSelectionStore {
            override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? = null
            override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) { writes++ }
            override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) { writes++ }
        }
        val store = ArtistContextualSelectionStore(fake,receipt) {}
        assertTrue(runCatching { store.saveIdentity("phone",artist,listOf("a","b"),id,null) }.isFailure)
        assertEquals(0,writes)
    }
    @Test fun staleProfileReadCannotEscapeStoreAfterRevocation() = runBlocking {
        val fake = Fake(profile); var checks = 0
        val store = ArtistContextualSelectionStore(fake, receipt) { check(++checks == 1) }
        assertTrue(runCatching { store.load("phone", artist, listOf("a", "b")) }.isFailure)
        assertEquals(1, fake.reads)
    }
    @Test fun refreshCannotPromotePendingOrUnboundOrDifferentIdentity() = runBlocking {
        val fake = Fake(profile)
        val store = ArtistContextualSelectionStore(fake, receipt) {}
        fake.pending = true
        assertTrue(runCatching { store.refreshProfile("phone", artist, "association", profile) }.isFailure)
        fake.pending = false; fake.unbound = listOf("b")
        assertTrue(runCatching { store.refreshProfile("phone", artist, "association", profile) }.isFailure)
        fake.unbound = emptyList()
        assertTrue(runCatching { store.refreshProfile("phone", artist, "association", profile.copy(mbid = "22222222-2222-4222-8222-222222222222")) }.isFailure)
        assertEquals(0, fake.writes)
    }
}
