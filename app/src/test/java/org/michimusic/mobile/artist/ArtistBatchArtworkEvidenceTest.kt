package org.michimusic.mobile.artist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.mobile.artist.artwork.*

class ArtistBatchArtworkEvidenceTest {
    private val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val other = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val anchor = ArtistIdentityAnchor("lib", "artist", "group", mbid, "Q48284", "Artist")
    private val thumb = ArtworkSlot.ARTIST_THUMB
    private val hero = ArtworkSlot.ARTIST_HERO
    private fun stamp(slot: ArtworkSlot, manual: Boolean = false): ArtistArtworkSlotStamp {
        val hash = "a".repeat(64)
        val id = "sha256:$hash"
        val asset = ArtistArtworkAssetRecord(id, mbid, anchor.verifiedQid, "COMMONS_P18",
            "https://commons.wikimedia.org/wiki/File:Artist.jpg", "https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist.jpg",
            "artist-artwork/$hash.jpg", hash, "image/jpeg", 800, 800, "CC BY-SA 2.0",
            "https://creativecommons.org/licenses/by-sa/2.0/", "Author", "VERIFIED_QID_REFERENCE", 1)
        val link = ArtistArtworkLinkRecord(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, slot.name,
            mbid, id, anchor.verifiedQid, asset.source, asset.sourcePageUrl, asset.imageUrl,
            asset.licenseId, asset.licenseUrl, "Author", asset.evidence, 1)
        val row = ArtistArtworkSelectionRecord(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey,
            slot.name, id, mbid, .5f, .5f, manual, 1, 1)
        val selection = ArtistArtworkSelection(slot, id, mbid, "/private/image", ArtworkFocus(), manual, 1)
        return ArtistArtworkSlotStamp(anchor, slot, row, asset, link, ArtistArtworkFileStamp(123, 10), selection)
    }
    private fun absent(slot: ArtworkSlot) = ArtistArtworkSlotStamp(anchor, slot, null, null, null)
    private class Store(var stamps: List<ArtistArtworkSlotStamp>?, var selections: List<ArtistArtworkSelection> = emptyList()): ArtistArtworkStore {
        var legacyReads = 0
        var scopedReads = 0
        override suspend fun readBatchArtworkStamps(anchor: ArtistIdentityAnchor): List<ArtistArtworkSlotStamp>? { scopedReads++; return stamps }
        override suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection> { legacyReads++; return selections }
        override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? = null
        override suspend fun save(anchor: ArtistIdentityAnchor,candidate: ArtistArtworkCandidate,slot: ArtworkSlot,downloaded: DownloadedArtwork,focus: ArtworkFocus,manuallyChosen: Boolean): ArtistArtworkSelection = error("write prohibited")
        override suspend fun updateFocus(anchor: ArtistIdentityAnchor,slot: ArtworkSlot,focus: ArtworkFocus): Boolean = error("write prohibited")
        override suspend fun clear(anchor: ArtistIdentityAnchor): Unit = error("write prohibited")
        override suspend fun counts() = 0 to 0
    }
    @Test fun exactTwoSlotSnapshotPreservesManualAndIndependentFocus() = runBlocking {
        val store = Store(listOf(stamp(thumb, true), stamp(hero)))
        val evidence = readArtistBatchArtworkEvidence(store, anchor)
        assertEquals(1, store.scopedReads); assertEquals(0, store.legacyReads)
        assertTrue(evidence.selections.first().manuallyChosen); assertFalse(evidence.selections.last().manuallyChosen)
        assertEquals(listOf(thumb, hero), evidence.selections.map { it.slot })
    }
    @Test fun absenceRemainsAbsenceWithoutLegacyRead() = runBlocking {
        val store = Store(listOf(absent(thumb), stamp(hero)))
        assertEquals(listOf(hero), readArtistBatchArtworkEvidence(store, anchor).selections.map { it.slot })
        assertEquals(0, store.legacyReads)
    }
    @Test fun foreignReplacementIsNotAbsentAndNeverFallsBack() = runBlocking {
        val s = stamp(thumb)
        val store = Store(listOf(s.copy(row = s.row!!.copy(confirmedMbid = other), presentation = null), absent(hero)))
        assertTrue(runCatching { readArtistBatchArtworkEvidence(store, anchor) }.exceptionOrNull() is ArtistBatchArtworkInconsistent)
        assertEquals(0, store.legacyReads)
    }
    @Test fun wrongOwnerOrIncompleteSnapshotRejected() = runBlocking {
        for (stamps in listOf(listOf(stamp(thumb)), listOf(stamp(thumb), stamp(thumb)),
            listOf(stamp(thumb).copy(anchor = anchor.copy(libraryId = "foreign")), stamp(hero)))) {
            val store = Store(stamps)
            assertTrue(runCatching { readArtistBatchArtworkEvidence(store, anchor) }.isFailure)
            assertEquals(0, store.legacyReads)
        }
    }
    @Test fun sameRevisionProvenanceChangeInvalidatesEvidence() = runBlocking {
        val s = stamp(thumb); val store = Store(listOf(s, absent(hero)))
        val first = readArtistBatchArtworkEvidence(store, anchor)
        store.stamps = listOf(s.copy(link = s.link!!.copy(attribution = "New author")), absent(hero))
        val second = readArtistBatchArtworkEvidence(store, anchor)
        assertEquals(first.selections, second.selections); assertFalse(first == second)
    }
    @Test fun fileStampChangeInvalidatesEvenUnchangedSelection() = runBlocking {
        val s = stamp(thumb); val store = Store(listOf(s, absent(hero)))
        val first = readArtistBatchArtworkEvidence(store, anchor)
        store.stamps = listOf(s.copy(file = s.file!!.copy(modifiedAtMs = 20)), absent(hero))
        assertFalse(first == readArtistBatchArtworkEvidence(store, anchor))
    }
    @Test fun malformedReadyWithoutFileCannotBeVerified() = runBlocking {
        val store = Store(listOf(stamp(thumb).copy(file = null), absent(hero)))
        assertTrue(runCatching { readArtistBatchArtworkEvidence(store, anchor) }.isFailure)
    }
    @Test fun legacyReaderKeepsUncachedContractAndStableSlotOrder() = runBlocking {
        val store = Store(null, listOf(stamp(hero).presentation!!, stamp(thumb).presentation!!))
        val first = readArtistBatchArtworkEvidence(store, anchor)
        store.selections = store.selections.reversed()
        assertEquals(first, readArtistBatchArtworkEvidence(store, anchor)); assertEquals(2, store.legacyReads)
    }
    @Test fun verifierCanRejectButCannotReplaceOrPromote() = runBlocking {
        val evidence = readArtistBatchArtworkEvidence(Store(listOf(stamp(thumb, true), absent(hero))), anchor)
        val checked = verifyArtistBatchArtworkEvidence(evidence, { it.copy(status = ArtworkLoadStatus.CACHE_ERROR) }, {})
        assertTrue(checked.single().manuallyChosen); assertEquals(ArtworkLoadStatus.CACHE_ERROR, checked.single().status)
        assertTrue(runCatching { verifyArtistBatchArtworkEvidence(evidence, { it.copy(assetId = "other") }, {}) }.isFailure)
        val damaged = ArtistBatchArtworkEvidence(checked, null)
        assertTrue(runCatching { verifyArtistBatchArtworkEvidence(damaged, { it.copy(status = ArtworkLoadStatus.READY) }, {}) }.isFailure)
    }
}
