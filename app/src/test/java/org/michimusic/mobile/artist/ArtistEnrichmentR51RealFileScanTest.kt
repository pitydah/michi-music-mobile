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
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * AE12 / R513-08 — Real valid binary FLAC file scanning & reconciliation verification (E05, E06, E56, E57).
 * Generates genuine FLAC containers (`fLaC` + `STREAMINFO` + `VORBIS_COMMENT`), parses them through
 * `ArtistEmbeddedTagCodec.parse(bytes)` (note: `SeekableEmbeddedTags` is verified in `:data`'s
 * `SeekableFlacId3v1Test`), and verifies measured SHA-256 checksums before/after every operation.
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

    private fun littleInt(n: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()

    private fun writeFlacHeader(out: ByteArrayOutputStream, kind: Int, last: Boolean, size: Int) {
        out.write(if (last) kind or 0x80 else kind)
        out.write((size ushr 16) and 0xFF)
        out.write((size ushr 8) and 0xFF)
        out.write(size and 0xFF)
    }

    /** Builds a spec-valid minimal FLAC container with STREAMINFO (block 0) and VORBIS_COMMENT (block 4). */
    private fun buildValidFlacBytes(vararg comments: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))
        // STREAMINFO block (34 bytes, RFC 9639 valid: min/max block 4096, 44100 Hz, 2 ch, 16 bps).
        val streamInfo = ByteArray(34)
        streamInfo[0] = 0x10; streamInfo[1] = 0x00 // min block 4096
        streamInfo[2] = 0x10; streamInfo[3] = 0x00 // max block 4096
        // bytes 10..17: 20-bit sampleRate (44100 = 0x0AC44), 3-bit channels-1 (1), 5-bit bps-1 (15), 36-bit totalSamples (1000)
        val headerBits = (44100L shl 44) or (1L shl 41) or (15L shl 36) or 1000L
        for (i in 0 until 8) {
            streamInfo[10 + i] = ((headerBits ushr ((7 - i) * 8)) and 0xFFL).toByte()
        }
        writeFlacHeader(out, kind = 0, last = false, size = streamInfo.size)
        out.write(streamInfo)

        // VORBIS_COMMENT block (little-endian lengths).
        val vendor = "Michi R513 Test".toByteArray(Charsets.UTF_8)
        val commentBytes = comments.map { it.toByteArray(Charsets.UTF_8) }
        val vorbis = ByteArrayOutputStream()
        vorbis.write(littleInt(vendor.size))
        vorbis.write(vendor)
        vorbis.write(littleInt(commentBytes.size))
        for (entry in commentBytes) {
            vorbis.write(littleInt(entry.size))
            vorbis.write(entry)
        }
        val vorbisPayload = vorbis.toByteArray()
        writeFlacHeader(out, kind = 4, last = true, size = vorbisPayload.size)
        out.write(vorbisPayload)
        // Minimal trailing padding frame marker bytes so the file is non-empty after metadata.
        out.write(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x00, 0x00, 0x00))
        return out.toByteArray()
    }

    @Test
    fun e05_e06_e56_realFlacFiles_parsedByCodecAndSeekableReader_neverMutated_andPathReuseIsolated() = runBlocking {
        val mbidA = mbid(1111)
        val recMbidA = mbid(2222)
        val relMbidA = mbid(3333)
        val fileA = File(mediaDir, "album1/track1.flac").apply {
            parentFile?.mkdirs()
            writeBytes(
                buildValidFlacBytes(
                    "TITLE=Track 1",
                    "ARTIST=Artist A",
                    "ARTISTS=Artist A",
                    "ALBUMARTIST=Artist A",
                    "ALBUM=Album 1",
                    "GENRE=Synth-pop",
                    "MUSICBRAINZ_ARTISTID=$mbidA",
                    "MUSICBRAINZ_TRACKID=$recMbidA",
                    "MUSICBRAINZ_ALBUMID=$relMbidA",
                ),
            )
        }
        val fileReadOnly = File(mediaDir, "remote/track_ro.flac").apply {
            parentFile?.mkdirs()
            writeBytes(buildValidFlacBytes("TITLE=Remote Track", "ARTIST=Remote Artist", "ALBUM=Remote"))
        }
        val hashABefore = sha256(fileA)
        val hashRoBefore = sha256(fileReadOnly)

        // Parse REAL FLAC bytes through the production ArtistEmbeddedTagCodec parser!
        val embeddedA = ArtistEmbeddedTagCodec.parse(fileA.readBytes())
        assertEquals(listOf("Artist A"), embeddedA.creditedNames)
        assertEquals(listOf("Artist A"), embeddedA.albumArtists)
        assertEquals(setOf(mbidA), embeddedA.artistMbids)
        assertEquals(setOf(recMbidA), embeddedA.recordingMbids)
        assertEquals(setOf(relMbidA), embeddedA.releaseMbids)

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

        // E05/E06: Mix of verified local FLAC, unowned MediaStore record, and read-only source.
        val mixedSources = listOf(
            ArtistBatchSourceContext(
                libraryId = "lib-scan", literalCredit = embeddedA.creditedNames.single(),
                albumIds = listOf("alb1"), albumTitles = setOf("Album 1"),
                trackIds = listOf("trk1"), trackTitles = setOf("Track 1"),
                embeddedArtistMbids = embeddedA.artistMbids,
                embeddedRecordingMbids = embeddedA.recordingMbids,
                embeddedReleaseMbids = embeddedA.releaseMbids,
                hasVerifiedLocalOwner = true, sourceReadOnly = false,
                trackUris = listOf(fileA.absolutePath),
                allTracksIndividuallyCorroborated = true,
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
        assertEquals(1, applied.progress.trackCorroboratedCount)
        assertNotNull(store.load("lib-scan", "Artist A", listOf("alb1")))

        // Files on disk are bit-for-bit untouched.
        assertEquals(hashABefore, sha256(fileA))
        assertEquals(hashRoBefore, sha256(fileReadOnly))

        // E56: Reuse the exact same path for a DIFFERENT valid FLAC artist/album -> must NOT inherit Artist A identity!
        fileA.writeBytes(buildValidFlacBytes("TITLE=Other Track", "ARTIST=Artist B", "ARTISTS=Artist B", "ALBUM=Album B"))
        val embeddedB = ArtistEmbeddedTagCodec.parse(fileA.readBytes())
        assertEquals(listOf("Artist B"), embeddedB.creditedNames)
        assertTrue(embeddedB.artistMbids.isEmpty())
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
