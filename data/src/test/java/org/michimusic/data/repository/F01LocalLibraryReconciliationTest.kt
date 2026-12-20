package org.michimusic.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
}
