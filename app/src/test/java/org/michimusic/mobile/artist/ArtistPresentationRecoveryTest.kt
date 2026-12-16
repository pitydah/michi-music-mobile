package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.mobile.artist.artwork.*

class ArtistPresentationRecoveryTest {
    private val a = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val b = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val scopes = listOf(ArtistProfileScope("phone", "Artist", listOf("a")),
        ArtistProfileScope("nas", "Artist", listOf("b")))
    private fun profile(mbid: String = a, biography: String? = null, stale: Boolean = false) =
        PersistedArtistProfile(ArtistExternalProfile(mbid, "Artist", biography = biography), stale,
            associationGroupKey = "verified-association")
    private fun store(load: suspend (String) -> PersistedArtistProfile?) = object : ArtistEnrichmentSelectionStore {
        override suspend fun load(libraryId: String, credit: String, albumIds: List<String>) = load(libraryId)
        override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile): Unit = error("read-only")
        override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>): Unit = error("read-only")
    }
    private suspend fun confirmed() = resolveArtistProfileConsensus(scopes, store { profile() })
    private fun image(id: String, slot: ArtworkSlot = ArtworkSlot.ARTIST_HERO,
        mbid: String = a, manual: Boolean = false, revision: Long = 1L) =
        ArtistArtworkSelection(slot, "sha256:$id", mbid, "/private/$id.jpg", ArtworkFocus(), manual, revision)
    private fun artwork(load: suspend (ArtistIdentityAnchor) -> List<ArtistArtworkSelection>) = object : ArtistArtworkStore {
        override suspend fun load(anchor: ArtistIdentityAnchor) = load(anchor)
        override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? = error("read-only")
        override suspend fun save(anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate,
            slot: ArtworkSlot, downloaded: DownloadedArtwork, focus: ArtworkFocus,
            manuallyChosen: Boolean): ArtistArtworkSelection = error("read-only")
        override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus): Boolean = error("read-only")
        override suspend fun clear(anchor: ArtistIdentityAnchor): Unit = error("read-only")
        override suspend fun counts() = 0 to 0
    }

    @Test fun recoveredUnboundRowsNeverAuthorizeCombinedProfile() = runBlocking {
        for (pending in listOf(profile().copy(needsConfirmation = true), profile().copy(unboundAlbumIds = listOf("b")))) {
            val result = resolveArtistProfileConsensus(scopes, store { if (it == "nas") pending else profile() })
            assertEquals(ArtistProfileStatus.UNRESOLVED, result.status)
            assertNull(result.saved)
            assertTrue(result.confirmedAssociations.isEmpty())
        }
    }
    @Test fun invalidMbidNeverAuthorizesProfile() = runBlocking {
        assertEquals(ArtistProfileStatus.UNRESOLVED, resolveArtistProfileConsensus(scopes, store { profile("fake") }).status)
    }
    @Test fun ambiguousRoomAssociationIsConflictNotTransportError() = runBlocking {
        assertEquals(ArtistProfileStatus.CONFLICT, resolveArtistProfileConsensus(scopes, store { throw ArtistAssociationAmbiguousException() }).status)
    }
    @Test fun duplicateAlbumInputIsRejectedBeforeRoomRead() = runBlocking {
        val result = resolveArtistProfileConsensus(listOf(scopes.first().copy(albumIds = listOf("a", "a"))), store { error("not called") })
        assertEquals(ArtistProfileStatus.UNRESOLVED, result.status)
    }
    @Test fun persistedFactsBeatIdentityOnlyAndOrderDoesNotChangeSelection() = runBlocking {
        val records = store { if (it == "nas") profile(biography = "Local durable facts", stale = true)
            else profile(biography = "Uncommitted facts").copy(profilePersisted = false) }
        val first = resolveArtistProfileConsensus(scopes, records)
        val second = resolveArtistProfileConsensus(scopes.reversed(), records)
        assertEquals(first, second)
        assertEquals("Local durable facts", first.saved?.profile?.biography)
        assertTrue(first.saved?.stale == true)
    }
    @Test fun equalQualityIsDeterministicAcrossScopeOrder() = runBlocking {
        val records = store { profile(biography = it) }
        assertEquals(resolveArtistProfileConsensus(scopes, records), resolveArtistProfileConsensus(scopes.reversed(), records))
    }
    @Test fun missingSlotIsNotCorruptCache() = runBlocking {
        val result = readArtistArtworkConsensus(confirmed(), artwork { emptyList() }, ArtworkSlot.ARTIST_HERO)
        assertNull(result.selection); assertFalse(result.cacheError)
    }
    @Test fun corruptManualSlotCanRenderValidAlternateWithoutMutatingAnything() = runBlocking {
        val manual = image("manual", manual = true, revision = 9)
        val fallback = image("fallback", revision = 1)
        val result = readArtistArtworkConsensus(confirmed(), artwork { if (it.libraryId == "phone") listOf(manual) else listOf(fallback) },
            ArtworkSlot.ARTIST_HERO, verifySelection = { if (it == manual) it.copy(status = ArtworkLoadStatus.CACHE_ERROR) else it })
        assertEquals(fallback, result.selection); assertTrue(result.cacheError)
    }
    @Test fun cacheErrorDoesNotDiscardVerifiedAlternative() = runBlocking {
        val fallback = image("fallback")
        val result = readArtistArtworkConsensus(confirmed(), artwork { if (it.libraryId == "phone") error("disk read") else listOf(fallback) }, ArtworkSlot.ARTIST_HERO)
        assertEquals(fallback, result.selection); assertTrue(result.cacheError)
    }
    @Test fun manualPreferenceAppliesOnlyToTheRequestedSlotAndIdentity() = runBlocking {
        val manual = image("manual", manual = true)
        val automatic = image("automatic", revision = 100)
        val result = readArtistArtworkConsensus(confirmed(), artwork { if (it.libraryId == "phone") listOf(manual, image("thumb", ArtworkSlot.ARTIST_THUMB, manual = true, revision = 1000))
            else listOf(automatic, image("foreign", mbid = b, manual = true, revision = 1000)) }, ArtworkSlot.ARTIST_HERO)
        assertEquals(manual, result.selection); assertTrue(result.cacheError)
    }
    @Test fun verifierCannotSubstituteAssetOrRevision() = runBlocking {
        val result = readArtistArtworkConsensus(confirmed(), artwork { listOf(image("original")) }, ArtworkSlot.ARTIST_HERO,
            verifySelection = { it.copy(revision = it.revision + 1) })
        assertNull(result.selection); assertTrue(result.cacheError)
    }
    @Test fun conflictingManuallyConstructedConsensusCannotReadAnyArtwork() = runBlocking {
        val forged = ArtistProfileConsensus(ArtistProfileStatus.CONFIRMED, profile(), 2,
            listOf(ConfirmedArtistAssociation(scopes[0], profile()), ConfirmedArtistAssociation(scopes[1], profile(b))))
        var reads = 0
        val result = readArtistArtworkConsensus(forged, artwork { reads++; emptyList() }, ArtworkSlot.ARTIST_HERO)
        assertEquals(0, reads); assertNull(result.selection)
    }
    @Test fun cancellationPropagatesRatherThanBecomingMissingArtwork() = runBlocking {
        var cancelled = false
        try { readArtistArtworkConsensus(confirmed(), artwork { throw CancellationException("cancelled") }) }
        catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
    }
}
