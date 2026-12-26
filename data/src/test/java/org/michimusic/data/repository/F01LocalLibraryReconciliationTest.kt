package org.michimusic.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.MichiDatabase
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class F01LocalLibraryReconciliationTest {

    private lateinit var db: MichiDatabase
    private lateinit var repo: DefaultMusicLibraryRepository

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java)
            .addCallback(MichiDatabase.METADATA_REVISION_CALLBACK)
            .allowMainThreadQueries()
            .build()
        repo = DefaultMusicLibraryRepository(
            libraryDao = db.libraryDao(),
            identityDao = db.trackIdentityDao(),
            locationDao = db.trackLocationDao(),
            membershipDao = db.libraryMembershipDao(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `fresh database seeds DEFAULT_DEVICE_LIBRARY_ID as Este telefono DEVICE_LOCAL`() = runBlocking {
        // Trigger DB open/onCreate
        val lib = db.libraryDao().getLibraryById(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID)
        assertNotNull("lib_device_local must be seeded on fresh v15 installs", lib)
        assertEquals("Este teléfono", lib?.name)
        assertEquals("DEVICE_LOCAL", lib?.type)
        assertEquals(false, lib?.isWritable)
    }

    @Test
    fun `reconcileLocalLibraryTracks registers scanned tracks idempotently for artist leases`() = runBlocking {
        val tracks = listOf(
            Track(id = "local_1", title = "Take On Me", artist = "a-ha", album = "Hunting High and Low", duration = 225_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/1", trackNumber = 1),
            Track(id = "local_2", title = "The Sun Always Shines", artist = "a-ha", album = "Hunting High and Low", duration = 306_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/2", trackNumber = 2),
            Track(id = "local_3", title = "Train of Thought", artist = "a-ha", album = "Hunting High and Low", duration = 254_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/3", trackNumber = 3),
            Track(id = "local_4", title = "I've Been Losing You", artist = "A-ha", album = "Scoundrel Days", duration = 264_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/external/audio/media/4", trackNumber = 1),
            Track(id = "remote_9", title = "Remote Only", artist = "a-ha", album = "Live", duration = 180_000L, source = TrackSource.STREAMING, sourceId = "srv-1", filepath = "https://example.invalid/9.flac"),
            Track(id = "", title = "Invalid Blank", artist = "a-ha", album = "Bad", duration = 10_000L, source = TrackSource.LOCAL, sourceId = "local", filepath = "content://media/99"),
        )

        val first = repo.reconcileLocalLibraryTracks(tracks)
        assertTrue(first.isSuccess)
        assertEquals(4, first.getOrThrow())

        // Idempotent second run keeps identical counts and does not delete existing memberships.
        val second = repo.reconcileLocalLibraryTracks(tracks)
        assertTrue(second.isSuccess)
        assertEquals(4, second.getOrThrow())

        val leaseRows = db.libraryMembershipDao().artistLeaseIdentityRows(
            libraryId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
            credit = "a-ha",
            albumTitles = listOf("Hunting High and Low", "Scoundrel Days"),
        )
        assertEquals(4, leaseRows.size)
        assertTrue(leaseRows.none { it.trackId == "remote_9" })
        assertEquals(
            listOf("local_1", "local_2", "local_3", "local_4"),
            leaseRows.map { it.trackId }.sorted(),
        )
    }

    @Test
    fun `reconcileLocalLibraryTracks preserves existing contentHash and identityScheme on rescan`() = runBlocking {
        // Seed an existing identity with verified hash and custom scheme.
        db.trackIdentityDao().insertIdentityIfAbsent(
            org.michimusic.data.cache.TrackIdentityEntity(
                trackId = "hashed_1",
                title = "Original Title",
                artist = "Artist",
                album = "Album",
                durationMs = 200_000L,
                albumTrackNumber = 1,
                contentHash = "sha256:deadbeef",
                identityScheme = "CONTENT_HASH_V2",
            ),
        )
        val rescanned = listOf(
            Track(
                id = "hashed_1",
                title = "Original Title",
                artist = "Artist",
                album = "Album",
                duration = 200_000L,
                source = TrackSource.LOCAL,
                sourceId = "local",
                filepath = "content://media/external/audio/media/999",
                trackNumber = 1,
            ),
        )
        val res = repo.reconcileLocalLibraryTracks(rescanned)
        assertTrue(res.isSuccess)
        val after = db.trackIdentityDao().getTrackIdentity("hashed_1")
        assertEquals("sha256:deadbeef", after?.contentHash)
        assertEquals("CONTENT_HASH_V2", after?.identityScheme)
    }

    @Test
    fun `full snapshot pruning stays strictly scoped to libraryId and origin and fails closed on mismatch`() = runBlocking {
        val localA = Track(id = "p_local_a", title = "A", artist = "Art", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/a")
        val localB = Track(id = "p_local_b", title = "B", artist = "Art", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/b")
        val safC = Track(id = "p_saf_c", title = "C", artist = "Art", source = TrackSource.LOCAL, sourceId = "saf_1", filepath = "content://saf/c")
        val otherLib = Track(id = "p_other_d", title = "D", artist = "Art", source = TrackSource.LOCAL, sourceId = "ms", filepath = "content://media/d")

        assertTrue(repo.reconcileLocalLibraryTracks(listOf(localA, localB), origin = "LOCAL").isSuccess)
        assertTrue(repo.reconcileLocalLibraryTracks(listOf(safC), origin = "SAF").isSuccess)
        assertTrue(repo.reconcileLocalLibraryTracks(listOf(otherLib), libraryId = "lib_other", origin = "LOCAL").isSuccess)

        // Mismatched, non-scanner origin, or empty-filtered full snapshot MUST fail closed without pruning.
        assertTrue(repo.reconcileLocalLibraryTracks(listOf(localA), origin = "LOCAL", isFullSnapshot = true, expectedOrigin = "SAF").isFailure)
        assertTrue(repo.reconcileLocalLibraryTracks(listOf(localA), origin = "LOCAL", isFullSnapshot = true, expectedOrigin = null).isFailure)
        assertTrue(repo.reconcileLocalLibraryTracks(listOf(localA), origin = "USER", isFullSnapshot = true, expectedOrigin = "USER").isFailure)
        assertTrue(repo.reconcileLocalLibraryTracks(listOf(localA.copy(filepath = "")), origin = "LOCAL", isFullSnapshot = true, expectedOrigin = "LOCAL").isFailure)
        assertFalse(MichiTestFixtureSession.matchesStagingFolder("Music/MPXHost/../MyRealMusic", "Music/MPXHost"))
        assertEquals(setOf("p_local_a", "p_local_b"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet())

        // Missing stillAuthorized guard MUST fail closed without pruning (R22-AUD-11).
        assertTrue(repo.reconcileLocalLibraryTracks(listOf(localA), origin = "LOCAL", isFullSnapshot = true, expectedOrigin = "LOCAL").isFailure)
        assertEquals(setOf("p_local_a", "p_local_b"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet())

        // Valid full LOCAL snapshot with stillAuthorized guard prunes ONLY stale p_local_b membership; keeps SAF, other library, identity & location.
        assertTrue(
            repo.reconcileLocalLibraryTracks(
                listOf(localA),
                origin = "LOCAL",
                isFullSnapshot = true,
                expectedOrigin = "LOCAL",
                stillAuthorized = { true },
            ).isSuccess,
        )
        assertEquals(setOf("p_local_a"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "LOCAL").toSet())
        assertEquals(setOf("p_saf_c"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID, "SAF").toSet())
        assertEquals(setOf("p_other_d"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin("lib_other", "LOCAL").toSet())
        assertTrue(db.trackIdentityDao().getTrackIdentity("p_local_b") != null)
    }
}
