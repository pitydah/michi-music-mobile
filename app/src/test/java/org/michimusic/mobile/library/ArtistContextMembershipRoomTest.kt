package org.michimusic.mobile.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Album
import org.michimusic.core.models.Track
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
import org.michimusic.data.cache.LibraryEntity
import org.michimusic.data.cache.LibraryTrackCrossRef
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackIdentityEntity
import org.michimusic.data.cache.TrackLocationEntity
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.mobile.artist.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Two real Room databases; prepared for the integration environment, not JVM-certified. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistContextMembershipRoomTest {
    private lateinit var music: MichiDatabase
    private lateinit var artist: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var receipt: ArtistDestinationReceipt
    private val dao get() = artist.artistEnrichmentDao()
    private val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val visible = listOf(
        LocalAlbum(Album("a", "First", "Artist", trackCount = 1),
            listOf(Track("t1", "One", artist = "Artist", album = "First", albumId = "a", duration = 100, filepath = "content://tracks/1"))),
        LocalAlbum(Album("b", "Second", "Artist", trackCount = 1),
            listOf(Track("t2", "Two", artist = "Artist", album = "Second", albumId = "b", duration = 100, filepath = "content://tracks/2"))),
    )
    private var now = 5L
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        music = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java).build()
        artist = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java).build()
        val prefs = MusicRootPreferences(context)
        store = RoomArtistEnrichmentSelectionStore(artist, clock = { now }, rootStampProvider = { prefs.currentRootStamp() })
        val root = prefs.currentRootStamp()
        val d = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1"), ArtistContextOccurrence("b", "t2")))
        receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(
            ArtistContextSnapshot(root.sourceId, root.epoch, 1, 1, "literal:Artist"), listOf(d)), d, "Artist")
    }
    @After fun cleanup() { artist.close(); music.close() }
    private suspend fun seed(): ArtistContextMembershipRequest {
        music.libraryDao().insertLibrary(LibraryEntity("lib", "Test", "USER_CUSTOM"))
        visible.flatMap { it.tracks }.forEach { t ->
            music.trackIdentityDao().insertIdentity(TrackIdentityEntity(t.id, t.title, t.artist, t.album, t.duration))
            music.trackLocationDao().insertLocation(TrackLocationEntity("loc-${t.id}", t.id, "SAF", t.filepath))
            music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib", t.id))
        }
        val saved = store.confirmNewIdentity("lib", "Artist", listOf("a"), mbid)
        return ArtistContextMembershipRequest("lib", "Artist", listOf("a", "b"), listOf("b"),
            requireNotNull(saved.associationGroupKey), mbid, ArtistContextMembershipMode.BIND_PENDING)
    }
    private fun factory() = ArtistRoomBatchCommitLeaseFactory(music, visible) { it == receipt }
    private fun engine() = ArtistContextMembershipMutator(receipt, store, factory(), { true }, {}, certified = true)
    private suspend fun prepare(r: ArtistContextMembershipRequest) = engine().prepare(r.libraryId, r.credit, r.selectedAlbums, r.associationId, r.mbid, r.mode)
    @Test fun bindPendingAlbumPreservesIdentityAndOtherBinding() = runBlocking {
        val r = seed(); val before = requireNotNull(store.readContextMembership(r)); val ticket = prepare(r)
        now = 10L; val saved = ticket.commit(); val after = requireNotNull(store.readContextMembership(r))
        assertEquals(before.identity, after.identity); assertEquals(before.association, after.association)
        assertEquals(before.bindings.single(), after.bindings.single { it.albumKey == "a" })
        assertEquals(10L, after.bindings.single { it.albumKey == "b" }.confirmedAtMs)
        assertFalse(saved.needsConfirmation); assertTrue(saved.unboundAlbumIds.isEmpty())
    }
    @Test fun reconfirmExistingBindingDoesNotClaimPendingAlbum() = runBlocking {
        val r = seed().copy(selectedAlbums = listOf("a"), mode = ArtistContextMembershipMode.RECONFIRM_ONE)
        val ticket = prepare(r); now = 10L; val saved = ticket.commit()
        val after = requireNotNull(store.readContextMembership(r)); assertEquals(listOf("a"), after.bindings.map { it.albumKey })
        assertEquals(10L, after.bindings.single().confirmedAtMs); assertEquals(listOf("b"), saved.unboundAlbumIds)
    }
    @Test fun concurrentIdentityRevisionCannotBeOverwritten() = runBlocking {
        val r = seed(); val before = requireNotNull(store.readContextMembership(r)); val ticket = prepare(r)
        dao.put(before.identity.copy(savedAtMs = 8L)); now = 10L
        assertTrue(runCatching { ticket.commit() }.isFailure)
        assertNull(dao.getAlbumCreditBinding("lib", "b", "artist"))
        assertEquals(8L, dao.get("lib", "artist", before.identity.albumGroupKey)!!.savedAtMs)
    }
    @Test fun catalogueMutationAfterCaptureRejectsBinding() = runBlocking {
        val r = seed(); val before = requireNotNull(store.readContextMembership(r)); val ticket = prepare(r)
        music.libraryMembershipDao().removeMembership("lib", "t2")
        assertTrue(runCatching { ticket.commit() }.isFailure); assertEquals(before, store.readContextMembership(r))
    }
    @Test fun exactDecisionAppearingAfterCaptureRejectsBinding() = runBlocking {
        val r = seed(); val ticket = prepare(r)
        val fingerprint = scopedArtistCreditKey("lib", "Artist", listOf("b"))!!.second
        dao.putAssociationResolution(ArtistAssociationResolutionRecord("lib", "artist", fingerprint, "foreign", mbid, "USER_EXPLICIT", 6L))
        assertTrue(runCatching { ticket.commit() }.isFailure)
        assertNull(dao.getAlbumCreditBinding("lib", "b", "artist"))
    }
    @Test fun missingOrForeignLeaseCannotBind() = runBlocking {
        val r = seed(); val before = requireNotNull(store.readContextMembership(r)); val stamp = receipt.plan.snapshot
        assertTrue(runCatching { store.commitContextMembership(r, stamp.rootSourceId, stamp.rootEpoch, before) }.isFailure)
        val lease = requireNotNull(factory().capture(receipt)).restricted(ArtistBatchCommitPurpose.CONTEXT_PROFILE) { true }
        assertTrue(runCatching { lease.commit { store.commitContextMembership(r, stamp.rootSourceId, stamp.rootEpoch, before) } }.isFailure)
        assertEquals(before, store.readContextMembership(r))
    }
}
