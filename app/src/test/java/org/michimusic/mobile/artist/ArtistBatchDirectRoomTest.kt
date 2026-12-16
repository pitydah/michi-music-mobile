package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistAlbumCreditBindingRecord
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.DurableArtistAssociationRecord
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Room/KSP integration; not part of the isolated JVM harness. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistBatchDirectRoomTest {
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private val dao get() = db.artistEnrichmentDao()
    private val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val scope = ArtistProfileScope("lib", "Artist", listOf("a", "b"), mbid)
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java).build()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { 5L })
    }
    @After fun cleanup() = db.close()
    private suspend fun seed(association: String, albums: List<String>, library: String = "lib") {
        dao.put(ArtistEnrichmentRecord(libraryId=library, creditKey="artist", albumGroupKey=association, confirmedMbid=mbid,
            profileJson="""{"mbid":"$mbid","name":"Artist"}""", savedAtMs=1, staleAfterMs=1000,
            source="musicbrainz-manual-selection", biographySourceUrl=null, portraitSourceUrl=null,
            portraitLicense=null, portraitLicenseUrl=null, portraitAttribution=null))
        dao.putDurableAssociation(DurableArtistAssociationRecord(library,"artist",association,association,1,1))
        for (album in albums) dao.putAlbumCreditBinding(ArtistAlbumCreditBindingRecord(library,album,"artist",association,"EXPLICIT",1))
    }
    @Test fun directAndLegacyAgreeForCompleteBindings() = runBlocking {
        seed("assoc", listOf("a","b"));val actual=store.loadDirectBatchProfile(scope)
        assertNotNull(actual);assertEquals(store.load("lib","Artist",listOf("a","b")),actual)
    }
    @Test fun missingOrForeignBindingsNeverFillLocalCoverage() = runBlocking {
        seed("assoc", listOf("a"));seed("remote",listOf("b"),"other");assertNull(store.loadDirectBatchProfile(scope))
    }
    @Test fun mixedBindingsWithSameMbidStillConflict() = runBlocking {
        seed("assoc",listOf("a"));seed("other",listOf("b"));assertTrue(runCatching{store.loadDirectBatchProfile(scope)}.isFailure)
    }
    @Test fun conflictingSingletonResolutionCannotBeIgnored() = runBlocking {
        seed("assoc",listOf("a","b"));val fingerprint=scopedArtistCreditKey("lib","Artist",listOf("b"))!!.second
        dao.putAssociationResolution(ArtistAssociationResolutionRecord("lib","artist",fingerprint,"foreign",mbid,"USER_EXPLICIT",1))
        assertTrue(runCatching{store.loadDirectBatchProfile(scope)}.isFailure)
    }
    @Test fun unrelatedExactResolutionDoesNotBlockCurrentMembership() = runBlocking {
        seed("assoc",listOf("a","b"));val fingerprint=scopedArtistCreditKey("lib","Artist",listOf("unrelated"))!!.second
        dao.putAssociationResolution(ArtistAssociationResolutionRecord("lib","artist",fingerprint,"foreign",mbid,"USER_EXPLICIT",1))
        assertNotNull(store.loadDirectBatchProfile(scope))
    }

    @Test fun researchAbsenceIgnoresOtherOwnersButRejectsInvisibleLocalIdentity() = runBlocking {
        assertTrue(store.isResearchCreditUnconfirmed("lib","Artist",listOf("a","b")))
        seed("remote",listOf("a"),"other")
        assertTrue(store.isResearchCreditUnconfirmed("lib","Artist",listOf("a","b")))
        seed("local",listOf("invisible"))
        assertFalse(store.isResearchCreditUnconfirmed("lib","Artist",listOf("a","b")))
    }
    @Test fun researchAbsenceRejectsOrphanResolutionAndInvalidScope() = runBlocking {
        val fingerprint=scopedArtistCreditKey("lib","Artist",listOf("unrelated"))!!.second
        dao.putAssociationResolution(ArtistAssociationResolutionRecord("lib","artist",fingerprint,"foreign",mbid,"USER_EXPLICIT",1))
        assertFalse(store.isResearchCreditUnconfirmed("lib","Artist",listOf("a","b")))
        assertFalse(store.isResearchCreditUnconfirmed("SCOPE_ALL","Artist",listOf("a")))
        assertFalse(store.isResearchCreditUnconfirmed("lib","Other",listOf("a","a")))
    }
}
