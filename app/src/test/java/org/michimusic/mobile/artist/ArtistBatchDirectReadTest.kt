package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtistBatchDirectReadTest {
    private val saved = PersistedArtistProfile(ArtistExternalProfile("bd6d4f63-5cd0-4d78-a292-167997794c21", "A", biography = "Bio"), false, "assoc")
    private open class Legacy(val read: suspend (List<String>) -> PersistedArtistProfile?) : ArtistEnrichmentSelectionStore {
        var calls = 0
        override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? { calls++; return read(albumIds) }
        override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile): Unit = error("write prohibited")
        override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>): Unit = error("write prohibited")
    }
    private class Direct(val direct: suspend (ArtistProfileScope) -> PersistedArtistProfile?) : Legacy({ error("legacy forbidden") }), ArtistBatchDirectReadStore {
        var transactions = 0
        override suspend fun loadDirectBatchProfile(scope: ArtistProfileScope): PersistedArtistProfile? { transactions++; return direct(scope) }
    }
    private suspend fun match(store: ArtistEnrichmentSelectionStore, albums: List<String> = listOf("a", "b"), profile: PersistedArtistProfile = saved, guard: suspend () -> Unit = {}) =
        artistBatchAlbumsMatch(store, "phone", "A", albums, profile, guard)
    @Test fun directReadChecksEntireScopeAndExpectedIdentity() = runBlocking {
        val store = Direct { scope -> assertEquals(ArtistProfileScope("phone", "A", listOf("a", "b"), saved.profile.mbid), scope); saved }
        assertTrue(match(store)); assertEquals(1, store.transactions); assertEquals(0, store.calls)
    }
    @Test fun noFallbackAfterMissingDirectEvidence() = runBlocking { val store = Direct { null }; assertFalse(match(store)); assertEquals(0, store.calls) }
    @Test fun rejectsChangedAssociationEvenWithSameMbid() = runBlocking { assertFalse(match(Direct { saved.copy(associationGroupKey = "other") })) }
    @Test fun rejectsChangedProfileAndFreshness() = runBlocking {
        assertFalse(match(Direct { saved.copy(profile = saved.profile.copy(biography = "Changed")) }))
        assertFalse(match(Direct { saved.copy(stale = true) }))
    }
    @Test fun rejectsPendingOrUnboundIdentity() = runBlocking { assertFalse(match(Direct { saved.copy(needsConfirmation = true) })); assertFalse(match(Direct { saved.copy(unboundAlbumIds = listOf("b")) })) }
    @Test fun invalidMembershipNeverReadsStore() = runBlocking {
        val store = Direct { error("must not read") }
        for (albums in listOf(emptyList(), listOf("a", "a"), listOf("a", ""), (1..513).map(Int::toString))) assertFalse(match(store, albums))
        assertFalse(match(store, profile = saved.copy(associationGroupKey = null)))
        assertFalse(artistBatchAlbumsMatch(store, "SCOPE_ALL", "A", listOf("a", "b"), saved) {})
        assertEquals(0, store.transactions)
    }
    @Test fun legacyChecksEveryAlbumAndRejectsMismatch() = runBlocking { val store = Legacy { if (it == listOf("b")) saved.copy(associationGroupKey = "other") else saved }; assertFalse(match(store)); assertEquals(2, store.calls) }
    @Test fun cancellationAfterDirectReadCannotPublish() = runBlocking { var calls = 0; var cancelled = false; val store = Direct { saved }; try { match(store, guard = { if (++calls == 2) throw CancellationException() }) } catch (_: CancellationException) { cancelled = true }; assertTrue(cancelled); assertEquals(1, store.transactions) }
    @Test fun repeatedProofIsNeverMemoized() = runBlocking { var current: PersistedArtistProfile? = saved; val store = Direct { current }; assertTrue(match(store)); current = null; assertFalse(match(store)); assertEquals(2, store.transactions) }
    @Test fun hundredAlbumsReduceLogicalBindingReadsFrom100To1() = runBlocking { val albums = (1..100).map(Int::toString); val legacy = Legacy { saved }; val direct = Direct { saved }; assertTrue(match(legacy, albums)); assertTrue(match(direct, albums)); assertEquals(100, legacy.calls); assertEquals(1, direct.transactions) }
    @Test fun exactDecisionsCannotOverrideDirectBindings() {
        val mbid = saved.profile.mbid
        assertTrue(artistBatchExactResolutionsMatch(listOf("f1", "f2"), listOf(Triple("f1", "assoc", mbid)), "assoc", "assoc", mbid))
        assertTrue(artistBatchExactResolutionsMatch(listOf("f1"), emptyList(), "assoc", "assoc", mbid))
        assertFalse(artistBatchExactResolutionsMatch(listOf("f1"), listOf(Triple("f1", "other", mbid)), "assoc", "assoc", mbid))
        assertFalse(artistBatchExactResolutionsMatch(listOf("f1"), listOf(Triple("f1", "assoc", mbid)), "assoc", "other", mbid))
        assertFalse(artistBatchExactResolutionsMatch(listOf("f1"), listOf(Triple("f1", "assoc", "0b8f1d56-75d5-4b34-a216-004f4c4b5720")), "assoc", "assoc", mbid))
        assertFalse(artistBatchExactResolutionsMatch(listOf("f1"), listOf(Triple("foreign", "assoc", mbid)), "assoc", "assoc", mbid))
        assertFalse(artistBatchExactResolutionsMatch(listOf("f1"), List(2) { Triple("f1", "assoc", mbid) }, "assoc", "assoc", mbid))
    }
    @Test fun finalProofDoesNotReadHistoricalAggregateAfterBindingRevocation() = runBlocking {
        var live: PersistedArtistProfile? = saved
        val store = Direct { live }
        assertTrue(match(store))
        live = null
        assertFalse(artistBatchFinalAssociationMatches(store, "phone", "A", listOf("a", "b"), saved) {})
        assertEquals(2, store.transactions); assertEquals(0, store.calls)
    }
    @Test fun legacyFinalReadChecksWholeProfile() = runBlocking {
        val store = Legacy { saved.copy(stale = true) }
        assertFalse(artistBatchFinalAssociationMatches(store, "phone", "A", listOf("a"), saved) {})
        assertEquals(1, store.calls)
    }
    @Test fun delimiterCannotEnterDirectProof() = runBlocking {
        val store = Direct { error("must not read") }
        assertFalse(match(store, listOf("a\u0000b")))
        assertEquals(0, store.transactions)
    }
    @Test fun singletonUsesDirectProofAndNeverFallsBack() = runBlocking {
        val valid = Direct { scope ->
            assertEquals(ArtistProfileScope("phone", "A", listOf("a"), saved.profile.mbid), scope)
            saved
        }
        assertTrue(match(valid, listOf("a"))); assertEquals(1, valid.transactions); assertEquals(0, valid.calls)
        val absent = Direct { null }
        assertFalse(match(absent, listOf("a"))); assertEquals(1, absent.transactions); assertEquals(0, absent.calls)
    }
    @Test fun singletonRejectsChangedProfileEvenWhenMbidMatches() = runBlocking {
        val store = Direct { saved.copy(profile = saved.profile.copy(biography = "New")) }
        assertFalse(match(store, listOf("a"))); assertEquals(0, store.calls)
    }
}
