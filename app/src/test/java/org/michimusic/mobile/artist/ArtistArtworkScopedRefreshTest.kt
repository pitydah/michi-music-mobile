package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.mobile.artist.artwork.*

class ArtistArtworkScopedRefreshTest {
    private val id = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val other = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val slot = ArtworkSlot.ARTIST_THUMB
    private fun consensus(credit: String = "Artist", library: String = "phone", mbid: String = id): ArtistProfileConsensus {
        val profile = PersistedArtistProfile(ArtistExternalProfile(mbid, credit, wikidataQid = "Q48284"),
            false, associationGroupKey = "group-$credit")
        val scope = ArtistProfileScope(library, credit, listOf("album-$credit"))
        return ArtistProfileConsensus(ArtistProfileStatus.CONFIRMED, profile, 1,
            listOf(ConfirmedArtistAssociation(scope, profile)))
    }
    private fun stamp(anchor: ArtistIdentityAnchor, target: ArtworkSlot = slot, revision: Long = 1,
        manuallyChosen: Boolean = false): ArtistArtworkSlotStamp {
        val hash = "a".repeat(64)
        val assetId = "sha256:$hash"
        val row = ArtistArtworkSelectionRecord(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey,
            target.name, assetId, anchor.confirmedMbid, .5f, .5f, manuallyChosen, revision, revision)
        val asset = ArtistArtworkAssetRecord(assetId, anchor.confirmedMbid, anchor.verifiedQid,
            "COMMONS_P18", "https://commons.wikimedia.org/wiki/File:Artist.jpg",
            "https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist.jpg", "artist-artwork/$hash.jpg",
            hash, "image/jpeg", 800, 800, "CC BY-SA 2.0", "https://creativecommons.org/licenses/by-sa/2.0/",
            "Author", "VERIFIED_QID_REFERENCE", 1)
        val link = ArtistArtworkLinkRecord(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey,
            target.name, anchor.confirmedMbid, assetId, anchor.verifiedQid, asset.source,
            asset.sourcePageUrl, asset.imageUrl, asset.licenseId, asset.licenseUrl, asset.attribution,
            asset.evidence, 1)
        return ArtistArtworkSlotStamp(anchor, target, row, asset, link, ArtistArtworkFileStamp(100, 1),
            ArtistArtworkSelection(target, assetId, anchor.confirmedMbid, "/private/$hash.jpg",
                ArtworkFocus(.5f, .5f), manuallyChosen, revision))
    }
    private class Store : ArtistArtworkStore {
        var reads = 0
        var legacyReads = 0
        var read: suspend (List<ArtistIdentityAnchor>, ArtworkSlot) -> List<ArtistArtworkSlotStamp>? = { _, _ -> null }
        var legacy: suspend (ArtistIdentityAnchor) -> List<ArtistArtworkSelection> = { error("legacy reader not authorized") }
        override suspend fun readPresentationArtworkStamps(anchors: List<ArtistIdentityAnchor>, slot: ArtworkSlot): List<ArtistArtworkSlotStamp>? {
            reads++
            return read(anchors, slot)
        }
        override suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection> { legacyReads++; return legacy(anchor) }
        override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? = error("not used")
        override suspend fun save(anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate, slot: ArtworkSlot,
            downloaded: DownloadedArtwork, focus: ArtworkFocus, manuallyChosen: Boolean): ArtistArtworkSelection = error("read-only")
        override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus): Boolean = error("read-only")
        override suspend fun clear(anchor: ArtistIdentityAnchor): Unit = error("read-only")
        override suspend fun counts() = 0 to 0
    }
    private fun store() = Store().apply { read = { anchors, target -> anchors.map { stamp(it, target) } } }
    private class Counts { var clears = 0; var verifies = 0 }
    private suspend fun refresh(store: Store, counts: Counts, previous: ArtistArtworkPresentationState = ArtistArtworkPresentationState(),
        identity: ArtistProfileConsensus = consensus(), target: ArtworkSlot = slot,
        verify: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection = { it }) =
        refreshArtistArtworkPresentation(identity, store, target, previous, { counts.clears++ }, { counts.verifies++; verify(it) })

    @Test fun initialSnapshotUsesNoLegacyLoad() = runBlocking {
        val store = store(); val counts = Counts(); val state = refresh(store, counts)
        assertNotNull(state.read.selection); assertEquals(2, store.reads); assertEquals(0, store.legacyReads)
        assertEquals(1, counts.clears); assertEquals(1, counts.verifies)
    }
    @Test fun unrelatedInvalidationDoesNotReverifyOrClear() = runBlocking {
        val store = store(); val counts = Counts(); val previous = refresh(store, counts)
        val state = refresh(store, counts, previous)
        assertSame(previous, state); assertEquals(3, store.reads); assertEquals(1, counts.verifies); assertEquals(1, counts.clears)
    }
    @Test fun changedFocusRevokesBeforeVerificationAndUsesNewFocus() = runBlocking {
        val store = store(); val counts = Counts(); val previous = refresh(store, counts)
        store.read = { anchors, target -> anchors.map { a -> stamp(a, target).let { old ->
            old.copy(row = old.row!!.copy(focusX = .2f), presentation = old.presentation!!.copy(focus = ArtworkFocus(.2f,.5f)))
        } } }
        val state = refresh(store, counts, previous, verify = { assertEquals(2, counts.clears); it })
        assertEquals(ArtworkFocus(.2f,.5f), state.read.selection?.focus); assertEquals(2, counts.verifies)
    }
    @Test fun heroAndThumbAreNotInterchangeable() = runBlocking {
        val store = store(); val counts = Counts(); val thumb = refresh(store, counts)
        val hero = refresh(store, counts, thumb, target = ArtworkSlot.ARTIST_HERO)
        assertEquals(ArtworkSlot.ARTIST_HERO, hero.read.selection?.slot); assertEquals(2, counts.verifies)
    }
    @Test fun selectionDeletionClearsWithoutHashingAnotherImage() = runBlocking {
        val store = store(); val counts = Counts(); val previous = refresh(store, counts)
        store.read = { anchors, target -> anchors.map { ArtistArtworkSlotStamp(it,target,null,null,null) } }
        val state = refresh(store, counts, previous)
        assertNull(state.read.selection); assertFalse(state.read.cacheError); assertEquals(2, counts.clears); assertEquals(1, counts.verifies)
    }
    @Test fun licenseOrAssetMetadataChangeRevalidatesEvenWithSameRevision() = runBlocking {
        val store = store(); val counts = Counts(); val previous = refresh(store, counts)
        store.read = { anchors,target -> anchors.map { stamp(it,target).let { s -> s.copy(link = s.link!!.copy(attribution = "Updated")) } } }
        val state = refresh(store, counts, previous)
        assertNotNull(state.read.selection); assertEquals(2, counts.verifies)
    }
    @Test fun missingPrivateFileIsNotTreatedAsStableVerifiedPhoto() = runBlocking {
        val store = store(); val counts = Counts(); val previous = refresh(store, counts)
        store.read = { anchors,target -> anchors.map { stamp(it,target).let { s -> s.copy(file=null,
            presentation=s.presentation!!.copy(localImagePath=null,status=ArtworkLoadStatus.CACHE_ERROR)) } } }
        val state = refresh(store, counts, previous)
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(2, counts.clears)
    }
    @Test fun fileStatChangeIsAReverificationSignalNotProofOfIntegrity() = runBlocking {
        val store = store(); val counts = Counts(); val previous = refresh(store, counts)
        store.read = { anchors,target -> anchors.map { stamp(it,target).copy(file=ArtistArtworkFileStamp(100,2)) } }
        val state=refresh(store,counts,previous,verify={it.copy(status=ArtworkLoadStatus.CACHE_ERROR)})
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(2, counts.verifies)
    }
    @Test fun foreignReplacementAtSameSlotDoesNotPaint() = runBlocking {
        val store = store(); val counts = Counts(); val previous=refresh(store,counts)
        store.read = { anchors,target -> anchors.map { stamp(it,target).let { s -> s.copy(row=s.row!!.copy(confirmedMbid=other)) } } }
        val state=refresh(store,counts,previous)
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(1,counts.verifies); assertEquals(2,counts.clears)
    }
    @Test fun wrongOwnerOrMbidCannotReuseSnapshot() = runBlocking {
        val store = store(); val counts = Counts(); val previous=refresh(store,counts)
        val stale=previous.stamps!!; store.read = { _,_ -> stale }
        val state=refresh(store,counts,previous,identity=consensus(library="nas",mbid=other))
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(1,counts.verifies)
    }
    @Test fun sharedBytesStillNeedScopedLinkButNotGlobalAssetMbid() = runBlocking {
        val store = store(); val counts = Counts()
        store.read={anchors,target -> anchors.map { stamp(it,target).let { s -> s.copy(asset=s.asset!!.copy(confirmedMbid=other)) } } }
        assertNotNull(refresh(store,counts).read.selection)
        store.read={anchors,target -> anchors.map { stamp(it,target).let { s -> s.copy(link=s.link!!.copy(confirmedMbid=other)) } } }
        assertNull(refresh(store,counts).read.selection)
    }
    @Test fun missingIdentityDoesNotReadArtwork() = runBlocking {
        val store = store(); val counts=Counts(); val previous=refresh(store,counts)
        val before=store.reads
        val result=refresh(store,counts,previous,identity=ArtistProfileConsensus(ArtistProfileStatus.MISSING))
        assertNull(result.read.selection); assertEquals(before,store.reads); assertEquals(2,counts.clears)
    }
    @Test fun concurrentMutationDuringVerificationCannotPublishOldResult() = runBlocking {
        val store=store(); val counts=Counts(); var version=1L
        store.read={anchors,target -> anchors.map { stamp(it,target,version) } }
        val state=refresh(store,counts,verify={version++;it})
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(2,store.reads)
    }
    @Test fun observerReadErrorRevokesPreviousPhoto() = runBlocking {
        val store=store(); val counts=Counts(); val previous=refresh(store,counts)
        store.read={_,_->error("Room failure")}
        val state=refresh(store,counts,previous)
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(2,counts.clears)
    }
    @Test fun cancelledReadDoesNotPublishOrInvokeLateCallback() = runBlocking {
        val store=store(); val counts=Counts(); val entered=CompletableDeferred<Unit>(); val wait=CompletableDeferred<Unit>()
        store.read={_,_->entered.complete(Unit); wait.await(); error("must not resume")}
        val job=async { refresh(store,counts) }; entered.await(); job.cancelAndJoin()
        assertTrue(job.isCancelled); assertEquals(0,counts.clears); assertEquals(0,counts.verifies)
    }
    @Test fun unsupportedSnapshotNeverRetainsOldHint() = runBlocking {
        val store=store(); val counts=Counts(); val previous=refresh(store,counts)
        store.read={_,_->null};store.legacy={listOf(stamp(it).presentation!!)}
        val next=refresh(store,counts,previous); val again=refresh(store,counts,next)
        assertNotNull(again.read.selection); assertNull(again.stamps); assertEquals(2,store.legacyReads); assertEquals(3,counts.clears)
    }
    @Test fun readyCandidateWithoutScopedLinkCannotBeTrusted() = runBlocking {
        val store = store(); val counts = Counts()
        store.read = { anchors, target -> anchors.map { stamp(it, target).copy(link = null) } }
        val state = refresh(store, counts)
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(0, counts.verifies)
    }
    @Test fun localSnapshotTimeoutClearsPreviouslyVerifiedResource() = runBlocking {
        val store = store(); val counts = Counts(); val previous = refresh(store, counts)
        store.read = { _, _ -> kotlinx.coroutines.delay(4_000); error("unreachable") }
        val state = refresh(store, counts, previous)
        assertNull(state.read.selection); assertTrue(state.read.cacheError); assertEquals(2, counts.clears)
    }
    @Test fun failedVerificationIsRetriedOnUnchangedRows() = runBlocking {
        val store=store();val counts=Counts();val bad=refresh(store,counts,verify={it.copy(status=ArtworkLoadStatus.CACHE_ERROR)})
        assertTrue(bad.read.cacheError);assertNotNull(refresh(store,counts,bad).read.selection);assertEquals(2,counts.verifies)
    }
    @Test fun oneChangedSlotInHundredVisibleArtistsRequiresOnlyOneNewVerification() = runBlocking {
        val store=store();val counts=Counts();val identities=(1..100).map { consensus("Artist-$it") }
        val before=identities.map { refresh(store,counts,identity=it) }
        val startReads=store.reads;val startVerifies=counts.verifies;val startClears=counts.clears
        val changed=artistArtworkConsensusAnchors(identities[42])!!.single()
        store.read={anchors,target -> anchors.map { stamp(it,target,if(it==changed)2L else 1L) } }
        val after=identities.mapIndexed { i,identity -> refresh(store,counts,before[i],identity) }
        assertEquals(101,store.reads-startReads); assertEquals(1,counts.verifies-startVerifies);assertEquals(1,counts.clears-startClears)
        assertEquals(0,store.legacyReads); assertEquals(99,after.zip(before).count { (a,b) -> a===b })
    }
    @Test fun concurrentRefreshesNeverExceedSharedReadBudget() = runBlocking {
        var active=0; var peak=0; var verified=0
        val results=(0 until 16).map { index -> async {
            val local=store().apply { read={ anchors,target ->
                active++; peak=maxOf(peak,active)
                try { kotlinx.coroutines.delay(3); anchors.map { stamp(it,target) } }
                finally { active-- }
            } }
            refresh(local,Counts(),identity=consensus(credit="Artist-$index"),verify={ candidate ->
                active++; peak=maxOf(peak,active)
                try { kotlinx.coroutines.delay(3); verified++; candidate } finally { active-- }
            })
        } }.map { it.await() }
        assertEquals(16,verified);assertTrue(results.all { it.read.selection!=null })
        assertEquals(4,peak);assertEquals(0,active)
    }
}
