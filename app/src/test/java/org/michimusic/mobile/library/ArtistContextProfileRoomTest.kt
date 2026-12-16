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
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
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

/** Actual Room/KSP and two-database boundary; prepared, not certified by JVM fakes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistContextProfileRoomTest {
    private lateinit var music: MichiDatabase
    private lateinit var artist: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var receipt: ArtistDestinationReceipt
    private val dao get() = artist.artistEnrichmentDao()
    private val id = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val scope = ArtistProfileScope("lib", "Artist", listOf("a"), id)
    private val visible = listOf(LocalAlbum(Album("a", "First", "Artist", trackCount = 1),
        listOf(Track("t1", "One", artist = "Artist", album = "First", albumId = "a", duration = 100, filepath = "content://tracks/1"))))
    private var now = 5L
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        music = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java).build()
        artist = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java).build()
        val prefs = MusicRootPreferences(context)
        store = RoomArtistEnrichmentSelectionStore(artist, clock = { now }, rootStampProvider = { prefs.currentRootStamp() })
        val root = prefs.currentRootStamp()
        val d = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t1")))
        receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(
            ArtistContextSnapshot(root.sourceId, root.epoch, 1, 1, "literal:Artist"), listOf(d)), d, "Artist")
    }
    @After fun cleanup() { artist.close(); music.close() }
    private suspend fun seed(): ArtistContextProfileSnapshot {
        music.libraryDao().insertLibrary(LibraryEntity("lib", "Test", "USER_CUSTOM"))
        val t = visible.single().tracks.single()
        music.trackIdentityDao().insertIdentity(TrackIdentityEntity(t.id, t.title, t.artist, t.album, t.duration))
        music.trackLocationDao().insertLocation(TrackLocationEntity("loc-${t.id}", t.id, "SAF", t.filepath))
        music.libraryMembershipDao().addMembership(LibraryTrackCrossRef("lib", t.id))
        store.confirmNewIdentity("lib", "Artist", listOf("a"), id)
        return requireNotNull(store.readContextProfile(scope))
    }
    private fun factory() = ArtistRoomBatchCommitLeaseFactory(music, visible) { it == receipt }
    private fun engine() = ArtistContextProfileRefresh(receipt, store, factory(), { true }, {}, certified = true)
    @Test fun confirmedProfileChangesWithoutChangingIdentityOrBindings() = runBlocking {
        val before = seed(); val ticket = engine().prepare(before.saved)
        val replacement = before.saved.profile.copy(name = "Artist verified")
        now = 10L; ticket.commit(replacement)
        val after = requireNotNull(store.readContextProfile(scope))
        assertEquals(replacement, after.saved.profile); assertTrue(after.saved.profilePersisted)
        assertEquals(before.association, after.association); assertEquals(before.bindings, after.bindings)
        assertEquals(10L, after.identity.savedAtMs)
    }
    @Test fun concurrentSameContentRevisionCannotBeOverwritten() = runBlocking {
        val before = seed(); val ticket = engine().prepare(before.saved)
        val concurrent = before.identity.copy(savedAtMs = 8L)
        dao.put(concurrent)
        assertTrue(runCatching { ticket.commit(before.saved.profile.copy(name = "Late")) }.isFailure)
        assertEquals(concurrent, requireNotNull(store.readContextProfile(scope)).identity)
    }
    @Test fun catalogueMutationAfterCaptureRejectsCommit() = runBlocking {
        val before = seed(); val ticket = engine().prepare(before.saved)
        music.libraryMembershipDao().removeMembership("lib", "t1")
        assertTrue(runCatching { ticket.commit(before.saved.profile.copy(name = "Late")) }.isFailure)
        assertEquals(before, store.readContextProfile(scope))
    }
    @Test fun foreignPurposeAndMissingLeaseCannotUpdateContextProfile() = runBlocking {
        val before = seed(); val stamp = receipt.plan.snapshot
        val replacement = before.saved.profile.copy(name = "Late")
        assertTrue(runCatching { store.commitContextProfile(scope, stamp.rootSourceId, stamp.rootEpoch, before, replacement) }.isFailure)
        val lease = requireNotNull(factory().capture(receipt)).restricted(ArtistBatchCommitPurpose.PROFILE) { true }
        assertTrue(runCatching { lease.commit { store.commitContextProfile(scope, stamp.rootSourceId, stamp.rootEpoch, before, replacement) } }.isFailure)
        assertEquals(before, store.readContextProfile(scope))
    }
    @Test fun conflictingExactResolutionAfterCaptureRejectsCommit() = runBlocking {
        val before = seed(); val ticket = engine().prepare(before.saved)
        val fingerprint = scopedArtistCreditKey("lib", "Artist", listOf("a"))!!.second
        dao.putAssociationResolution(ArtistAssociationResolutionRecord("lib", "artist", fingerprint, "foreign", id, "USER_EXPLICIT", 6L))
        assertTrue(runCatching { ticket.commit(before.saved.profile.copy(name = "Late")) }.isFailure)
        assertEquals(before.identity, dao.get("lib", "artist", before.identity.albumGroupKey))
    }
}
