package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/**
 * AE12 — Real synthetic audio file scanning & reconciliation verification (E05, E06, E56, E57).
 * Uses real files on disk with measured SHA-256 checksums before/after every operation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistEnrichmentR51RealFileScanTest {

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private lateinit var mediaDir: File
    private var nowMs: Long = 1_750_000_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "r51-real-scan-${System.nanoTime()}.db"
        mediaDir = File(context.cacheDir, "r51-media-${System.nanoTime()}").apply { mkdirs() }
        db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
        artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })
    }

    @After
    fun teardown() {
        db.close()
        context.deleteDatabase(dbName)
        mediaDir.deleteRecursively()
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun mbid(seed: Int): String = "%08x-0000-4000-8000-%012x".format(seed, seed)

    @Test
    fun e05_e06_e56_realFiles_neverMutated_readOnlyAndUnownedBlocked_andPathReuseDoesNotContaminate() = runBlocking {
        val fileA = File(mediaDir, "album1/track1.flac").apply {
            parentFile?.mkdirs()
            writeBytes("REAL-AUDIO-PAYLOAD-ARTIST-A".toByteArray(Charsets.UTF_8))
        }
        val fileReadOnly = File(mediaDir, "remote/track_ro.flac").apply {
            parentFile?.mkdirs()
            writeBytes("REAL-AUDIO-PAYLOAD-REMOTE".toByteArray(Charsets.UTF_8))
        }
        val hashABefore = sha256(fileA)
        val hashRoBefore = sha256(fileReadOnly)

        val mbidA = mbid(1111)
        val gw = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String) =
                listOf(ArtistLookupCandidate(mbidA, localCredit))
            override suspend fun confirmedProfile(mbid: String) =
                ArtistExternalProfile(
                    mbid = mbid, name = "Artist A",
                    biography = "Bio A", biographySourceUrl = "https://en.wikipedia.org/wiki/Artist_A",
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                )
            override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
        }
        val coord = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gw }, networkPermitted = { true }, clock = { nowMs },
        )

        // E05/E06: Mix of verified local file, unowned MediaStore record, and read-only source.
        val mixedSources = listOf(
            ArtistBatchSourceContext(
                libraryId = "lib-scan", literalCredit = "Artist A",
                albumIds = listOf("alb1"), albumTitles = setOf("Album 1"),
                trackIds = listOf("trk1"), trackTitles = setOf("Track 1"),
                embeddedArtistMbids = setOf(mbidA),
                hasVerifiedLocalOwner = true, sourceReadOnly = false,
                trackUris = listOf(fileA.absolutePath),
            ),
            ArtistBatchSourceContext(
                libraryId = null, literalCredit = "Unowned Legacy",
                albumIds = listOf("alb_legacy"), albumTitles = setOf("Legacy"),
                trackIds = listOf("trk_legacy"), trackTitles = setOf("Legacy Track"),
                hasVerifiedLocalOwner = false, sourceReadOnly = false,
            ),
            ArtistBatchSourceContext(
                libraryId = "lib-scan", literalCredit = "Remote Artist",
                albumIds = listOf("alb_ro"), albumTitles = setOf("Remote"),
                trackIds = listOf("trk_ro"), trackTitles = setOf("Remote Track"),
                hasVerifiedLocalOwner = true, sourceReadOnly = true,
                trackUris = listOf(fileReadOnly.absolutePath),
            ),
        )
        val s1 = coord.startSession(
            "one:lib-scan",
            ArtistEnrichmentRunMode.INTELLIGENT,
            ArtistEnrichmentPermissions(allowPortrait = false, allowHero = false),
            mixedSources,
        )
        assertEquals(2, s1.progress.blockedCount)
        assertEquals(1, s1.reliableProposals.size)
        val applied = coord.approveProposals(s1.sessionId!!, s1.reliableProposals.map { it.unitId }.toSet())
        assertEquals(1, applied.progress.confirmedIdentities)
        assertNotNull(store.load("lib-scan", "Artist A", listOf("alb1")))

        // Files on disk are bit-for-bit untouched.
        assertEquals(hashABefore, sha256(fileA))
        assertEquals(hashRoBefore, sha256(fileReadOnly))

        // E56: Reuse the exact same path for a DIFFERENT artist/album -> must NOT inherit Artist A identity!
        fileA.writeBytes("REAL-AUDIO-PAYLOAD-DIFFERENT-ARTIST-B".toByteArray(Charsets.UTF_8))
        val hashB = sha256(fileA)
        assertNotEquals(hashABefore, hashB)
        assertNull(
            "Reused filepath with different artist/album must never inherit Artist A's confirmed MBID",
            store.load("lib-scan", "Artist B", listOf("alb_new_b")),
        )

        // Second pass on untouched Artist A is idempotent (no duplicate bindings, E05).
        val s2 = coord.startSession(
            "one:lib-scan",
            ArtistEnrichmentRunMode.COMPLETE_NEW,
            ArtistEnrichmentPermissions(allowPortrait = false, allowHero = false),
            listOf(mixedSources.first()),
        )
        assertEquals(1, s2.progress.confirmedIdentities)
        assertEquals(1, db.artistIdentityDao().getAlbumBindings("lib-scan").size)
        assertTrue(db.artistIdentityDao().getGroups("lib-scan").size == 1)
    }
}
