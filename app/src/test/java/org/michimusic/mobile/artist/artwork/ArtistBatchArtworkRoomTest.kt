package org.michimusic.mobile.artist.artwork

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistAlbumCreditBindingRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.DurableArtistAssociationRecord
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Actual Room integration, not the isolated policy test. Execute in Android/Gradle CI. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistBatchArtworkRoomTest {
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistArtworkStore
    private val dao get() = db.artistEnrichmentDao()
    private val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val anchor = ArtistIdentityAnchor("lib", "artist", "group", mbid, "Q48284", "Artist")
    private val thumb = ArtworkSlot.ARTIST_THUMB
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java).build()
        store = RoomArtistArtworkStore(db, context, clock = { 5L })
    }
    @After fun cleanup() = db.close()
    private suspend fun seed(association: String = "group", qid: String = "Q48284", album: String = "album-a") {
        val identity = "identity-$association"
        dao.put(ArtistEnrichmentRecord(libraryId="lib", creditKey="artist", albumGroupKey=identity, confirmedMbid=mbid,
            profileJson="""{"mbid":"$mbid","wikidataQid":"$qid"}""", savedAtMs=1, staleAfterMs=1000,
            source="musicbrainz-manual-selection", biographySourceUrl=null, portraitSourceUrl=null,
            portraitLicense=null, portraitLicenseUrl=null, portraitAttribution=null))
        dao.putDurableAssociation(DurableArtistAssociationRecord("lib","artist",association,identity,1,1))
        dao.putAlbumCreditBinding(ArtistAlbumCreditBindingRecord("lib",album,"artist",association,"EXPLICIT",1))
    }
    private fun candidate(letter: String) = ArtistArtworkCandidate(
        source=ArtworkSource.COMMONS_P18, stableAssetId="commons:artist-$letter.jpg", confirmedMbid=mbid, verifiedQid="Q48284",
        canonicalSourcePage="https://commons.wikimedia.org/wiki/File:Artist_$letter.jpg", imageUrl="https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist_$letter.jpg",
        originalWidth=800, originalHeight=800, mimeType="image/jpeg", licenseId="CC BY-SA 2.0",
        licenseUrl="https://creativecommons.org/licenses/by-sa/2.0/", author="Author", attribution="Author",
        evidence=ArtworkEvidence.VERIFIED_QID_REFERENCE, rights=ArtworkRights.VERIFIED_ALLOWED)
    private fun bytes(letter: String) = DownloadedArtwork(relativePath="artist-artwork/$letter.jpg", sha256=letter.repeat(64),
        width=800, height=800, mimeType="image/jpeg")
    private suspend fun write(letter: String, expected: ArtistManualArtworkSnapshot = ArtistManualArtworkSnapshot(null,null),
        albums: List<String> = listOf("album-a"), slot: ArtworkSlot = thumb,
        root: org.michimusic.data.repository.MusicRootStamp = store.currentRootStamp()) =
        kotlinx.coroutines.withContext(org.michimusic.mobile.artist.ArtistBatchCommitAuthority({ true },
            org.michimusic.mobile.artist.ArtistBatchCommitTarget(anchor.libraryId, anchor.creditKey, albums.toSet(), root.sourceId, root.epoch), org.michimusic.mobile.artist.ArtistBatchCommitPurpose.ARTWORK)) {
            store.saveBatchGuarded(anchor,candidate(letter),slot,bytes(letter),ArtworkFocus(),albums,expected,root)
        }
    private suspend fun slot() = dao.artworkSelectionForExactSlot("lib","artist","group",thumb.name)
    @Test fun exactAbsentSlotAndBindingsCommit() = runBlocking {
        seed(); val saved=write("a"); assertEquals("sha256:${"a".repeat(64)}",slot()!!.assetId);assertEquals(saved.revision,slot()!!.revision)
    }
    @Test fun absentReceiptCannotReplaceConcurrentSelection() = runBlocking {
        seed();write("a");assertTrue(runCatching{write("b")}.isFailure);assertEquals("sha256:${"a".repeat(64)}",slot()!!.assetId)
    }
    @Test fun manualSelectionWinsEvenWithMatchingVersion() = runBlocking {
        seed();val manual=store.save(anchor,candidate("a"),thumb,bytes("a"),ArtworkFocus(),true)
        assertTrue(runCatching{write("b",ArtistManualArtworkSnapshot.from(manual))}.isFailure);assertTrue(slot()!!.manuallyChosen)
    }
    @Test fun mixedOrMissingAlbumBindingPreventsCommit() = runBlocking {
        seed();seed("other",album="album-b");assertTrue(runCatching{write("a",albums=listOf("album-a","album-b"))}.isFailure)
        assertTrue(runCatching{write("a",albums=listOf("album-a","album-c"))}.isFailure);assertNull(slot())
    }
    @Test fun changedQidAndRootCannotCommit() = runBlocking {
        seed(qid="Q1");assertTrue(runCatching{write("a")}.isFailure);seed();val root=store.currentRootStamp();
        assertTrue(runCatching{write("a",root=root.copy(epoch=root.epoch+1))}.isFailure);assertNull(slot())
    }
    @Test fun twoCompetingBatchWritesOnlyOneCommits() = runBlocking {
        seed();val results=coroutineScope{listOf(async{runCatching{write("a")}},async{runCatching{write("b")}}).map{it.await()}}
        assertEquals(1,results.count{it.isSuccess});assertNotNull(slot())
    }
    @Test fun slotDeletionInvalidatesPreviouslyCapturedVersion() = runBlocking {
        seed();val before=write("a");store.clear(anchor);assertTrue(runCatching{write("b",ArtistManualArtworkSnapshot.from(before))}.isFailure);assertNull(slot())
    }
}
