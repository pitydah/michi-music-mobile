package org.michimusic.mobile.artist

import android.content.Context
import android.os.Process
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import java.io.File
import java.security.MessageDigest

/**
 * R513-09 — Genuine two-PID Android process-death test (real `am force-stop` between phases).
 *
 * Run phase 1:
 *   am instrument -w -e class ...ArtistEnrichmentR513ProcessKillAndroidTest#phase1_persistBeforeProcessKill ...
 * Kill app process externally:
 *   adb shell am force-stop org.michimusic.mobile.debug
 * Run phase 2 (new Linux PID verified by `Process.myPid() != phase1Pid`):
 *   am instrument -w -e michiProcessKillPhase2 true -e class ...ArtistEnrichmentR513ProcessKillAndroidTest#phase2_verifyAfterProcessKill ...
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR513ProcessKillAndroidTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "r513_process_kill.db"
    private val scopeKey = "one:lib-pk"
    private val mbidA = "00000999-0000-4000-8000-000000000999"

    private fun sentinelFile(): File = File(context.filesDir, "r513_pk_sentinel.txt")
    private fun artFile(): File = File(File(context.filesDir, "artist-artwork").apply { mkdirs() }, "r513_pk_thumb.png")

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    @Test
    fun phase1_persistBeforeProcessKill() = runBlocking {
        // Opt-in guard so default CI suites do not leave sentinel files around unless invoked explicitly.
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("michiProcessKillPhase1") == "true")

        context.deleteDatabase(dbName)
        sentinelFile().delete()
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        )
        val imageFile = artFile().apply { writeBytes(pngBytes) }
        val expectedSha = sha256(imageFile)

        val db = openDb()
        try {
            val store = RoomArtistEnrichmentSelectionStore(db)
            val artStore = RoomArtistArtworkStore(db, context)
            val gw = object : ArtistEnrichmentGateway {
                override suspend fun findCandidates(localCredit: String) =
                    listOf(ArtistLookupCandidate(mbidA, localCredit))
                override suspend fun confirmedProfile(mbid: String) =
                    ArtistExternalProfile(
                        mbid, "Kill Test Band",
                        biography = "Persisted bio across force-stop.",
                        biographySourceUrl = "https://en.wikipedia.org/wiki/Kill_Test_Band",
                        biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                        wikidataQid = "Q999",
                    )
                override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) = confirmedProfile(mbid)
            }
            val artRunner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
                validate()
                val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
                for (slot in requested) {
                    val rel = "artist-artwork/${imageFile.name}"
                    val cand = ArtistArtworkCandidate(
                        ArtworkSource.COMMONS_P18, "commons:pk:$slot", anchor.confirmedMbid, anchor.verifiedQid,
                        "https://commons.wikimedia.org/wiki/File:PK.png", "https://upload.wikimedia.org/PK.png",
                        800, 800, "image/png", "CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/",
                        "Author", "Author", ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, rel, expectedSha,
                    )
                    saved[slot] = artStore.save(anchor, cand, slot, DownloadedArtwork(rel, expectedSha, 800, 800, "image/png"), ArtworkFocus(), false)
                }
                ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
            }
            val coord = ArtistEnrichmentBatchCoordinator(
                database = db, selectionStore = store, artworkStore = artStore,
                gatewayProvider = { gw }, artworkSlotRunnerProvider = { artRunner },
                verifySelection = { it }, networkPermitted = { true }, storageAvailable = { true },
            )
            val awaiting = coord.startSession(
                scopeKey,
                ArtistEnrichmentRunMode.INTELLIGENT,
                ArtistEnrichmentPermissions(allowBiography = true, allowPortrait = true, allowHero = false),
                listOf(ArtistBatchSourceContext("lib-pk", "Kill Test Band", listOf("alb_pk"), setOf("PK"), listOf("t1"), setOf("S1"), embeddedArtistMbids = setOf(mbidA))),
            )
            val done = coord.approveProposals(awaiting.sessionId!!, awaiting.reliableProposals.map { it.unitId }.toSet())
            assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, done.status)
            assertEquals(1, done.progress.confirmedIdentities)
            assertEquals(2, done.progress.fieldsReady)

            val pid = Process.myPid()
            sentinelFile().writeText("${done.sessionId}\n$pid\n$expectedSha\n${imageFile.absolutePath}")
        } finally {
            db.close()
        }
    }

    @Test
    fun phase2_verifyAfterProcessKill() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("michiProcessKillPhase2") == "true")

        val sentinel = sentinelFile()
        assertTrue("Sentinel file from phase 1 must exist", sentinel.exists())
        val lines = sentinel.readLines()
        assertEquals(4, lines.size)
        val phase1SessionId = lines[0]
        val phase1Pid = lines[1].toInt()
        val expectedSha = lines[2]
        val imagePath = lines[3]

        val currentPid = Process.myPid()
        assertNotEquals("Phase 2 MUST run in a brand-new Android PID after am force-stop", phase1Pid, currentPid)

        val db = openDb()
        try {
            val store = RoomArtistEnrichmentSelectionStore(db)
            val artStore = RoomArtistArtworkStore(db, context)
            val offlineGw = object : ArtistEnrichmentGateway {
                override suspend fun findCandidates(localCredit: String) = error("Must remain offline on cold restore")
                override suspend fun confirmedProfile(mbid: String) = error("Must remain offline on cold restore")
            }
            val coord = ArtistEnrichmentBatchCoordinator(
                database = db, selectionStore = store, artworkStore = artStore,
                gatewayProvider = { offlineGw }, networkPermitted = { false },
            )
            val restored = coord.restoreSession(scopeKey)
            assertEquals(phase1SessionId, restored.sessionId)
            assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, restored.status)
            val unit = restored.confirmedUnits.single()
            assertEquals(mbidA, unit.proposedMbid)
            assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)
            assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)

            val imgFile = File(imagePath)
            assertTrue("Persisted PNG file must survive process death", imgFile.exists())
            assertEquals(expectedSha, sha256(imgFile))

            val savedProfile = store.load("lib-pk", "Kill Test Band", listOf("alb_pk"))
            assertNotNull(savedProfile)
            assertEquals("Persisted bio across force-stop.", savedProfile?.profile?.biography)
        } finally {
            db.close()
            sentinel.delete()
            File(imagePath).delete()
            context.deleteDatabase(dbName)
        }
    }
}
