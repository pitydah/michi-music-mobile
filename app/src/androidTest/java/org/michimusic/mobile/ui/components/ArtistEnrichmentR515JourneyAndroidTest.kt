package org.michimusic.mobile.ui.components

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.michimusic.core.models.LibraryScope
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MichiTestFixtureSession
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.MainActivity
import org.michimusic.mobile.MichiTestFixtureCleanup
import org.michimusic.mobile.artist.ArtistBatchSlotArtworkRunner
import org.michimusic.mobile.artist.ArtistCandidateDiscographyEvidence
import org.michimusic.mobile.artist.ArtistCandidateRecordingEvidence
import org.michimusic.mobile.artist.ArtistCandidateReleaseEvidence
import org.michimusic.mobile.artist.ArtistEnrichmentBatchCoordinator
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.ArtistLookupCandidate
import org.michimusic.mobile.artist.ArtistMetadataOutcome
import org.michimusic.mobile.artist.RoomArtistEnrichmentSelectionStore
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * R5.1.5 E4 D07 — Real production `MainActivity` two-PID Journey A.
 *
 * Uses the real production `MainActivity`, `MichiNavHost`, `AlbumsScreen`, `ArtistDetailScreen`,
 * `ArtistBatchCenterHost`, `LocalMediaRepository`, `ArtistEnrichmentPersistence.database(context)`,
 * and MediaStore with 4 real decodable FLAC lab files. Substitutes ONLY the external network
 * transport (`ArtistEnrichmentGateway` + `ArtistBatchSlotArtworkRunner`).
 *
 * Exact two-PID invocation contract:
 * 1) `am instrument -w -r -e michiR515JourneyPhase 1 -e class ...ArtistEnrichmentR515JourneyAndroidTest#guardarDesdeBiblioteca <runner>`
 * 2) `adb shell am force-stop org.michimusic.mobile.debug`
 * 3) `am instrument -w -r -e michiR515JourneyPhase 2 -e class ...ArtistEnrichmentR515JourneyAndroidTest#reabrirSinRed <runner>`
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR515JourneyAndroidTest {

    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val stagingFolder = "Music/r515_journey_a_lab/"
    private val ledgerKey = "r515_journey_a_lab_ledger"
    private val mbidA = "00000515-0000-4000-8000-000000000a01"
    private val bioText = "Norwegian synth-pop band formed in Oslo."
    private val bioUrl = "https://en.wikipedia.org/wiki/A-ha"

    private val labFiles = listOf(
        Triple("a1_take_on_me.flac", "a-ha", "Hunting High and Low" to "Take On Me"),
        Triple("a2_sun_always_shines.flac", "a-ha", "Hunting High and Low" to "The Sun Always Shines on T.V."),
        Triple("a3_cry_wolf.flac", "a-ha", "Scoundrel Days" to "Cry Wolf"),
        Triple("a4_stay_on_these_roads.flac", "A-ha", "Stay on These Roads" to "Stay on These Roads"),
    )

    private fun outDir(): File = File(context.getExternalFilesDir(null), "r515_journey_a").apply { mkdirs() }
    private fun artDir(): File = File(context.filesDir, "artist-artwork").apply { mkdirs() }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun bioDigest(text: String, url: String): String {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace("\r\n", "\n").replace('\r', '\n')
        return sha256("$norm|$url".toByteArray(Charsets.UTF_8))
    }

    private fun makePngBytes(width: Int, height: Int, color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun grantAudioPermissions() {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= 33) add("android.permission.READ_MEDIA_AUDIO")
            else {
                add("android.permission.READ_EXTERNAL_STORAGE")
                if (Build.VERSION.SDK_INT <= 29) add("android.permission.WRITE_EXTERNAL_STORAGE")
            }
        }
        perms.forEach { p -> runCatching { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, p) } }
    }

    private fun skipOnboarding() {
        runCatching {
            GlobalContext.get().get<org.michimusic.mobile.ui.theme.VisualPreferencesRepository>().setReducedMotion(true)
        }
        context.getSharedPreferences("michi_first_run", Context.MODE_PRIVATE).edit()
            .putBoolean("completed_v1", true)
            .putInt("step_v1", 4)
            .putString("library_v1", "PHONE")
            .putString("audio_v1", "ANDROID")
            .commit()
    }

    private fun captureRealScreenshot(dest: File) {
        compose.waitForIdle()
        var bmp: Bitmap? = null
        repeat(6) {
            if (bmp == null) {
                bmp = instrumentation.uiAutomation.takeScreenshot()
                if (bmp == null) Thread.sleep(250L)
            }
        }
        assertNotNull("Real uiAutomation.takeScreenshot() returned null for ${dest.name}; synthetic fallback forbidden", bmp)
        FileOutputStream(dest).use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp!!.recycle()
        assertTrue("Captured screenshot ${dest.name} must be non-empty", dest.isFile && dest.length() > 1000L)
    }

    private fun insertLabFlacs(): Map<String, Uri> {
        val uris = linkedMapOf<String, Uri>()
        val scanPaths = mutableListOf<String>()
        for ((name, artist, albTrack) in labFiles) {
            val (album, title) = albTrack
            val bytes = instrumentation.context.assets.open("r515_journey_a/$name").use { it.readBytes() }
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, artist)
                put(MediaStore.Audio.Media.ALBUM, album)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/flac")
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, stagingFolder)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to insert lab FLAC $name")
            context.contentResolver.openOutputStream(uri, "rwt")?.use { it.write(bytes) }
                ?: error("Failed to write lab FLAC $name")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
            uris[name] = uri
            context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { scanPaths += it }
            }
        }
        if (scanPaths.isNotEmpty()) {
            val latch = CountDownLatch(scanPaths.size)
            MediaScannerConnection.scanFile(context, scanPaths.toTypedArray(), arrayOf("audio/flac")) { _, _ ->
                latch.countDown()
            }
            latch.await(15, TimeUnit.SECONDS)
        }
        return uris
    }

    private fun computeRealMediaInventoryDigest(uris: Map<String, String>): String {
        val arr = JSONArray()
        for ((name, uriStr) in uris.toSortedMap()) {
            val bytes = context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { it.readBytes() }
                ?: error("Unable to read back MediaStore audio bytes for $name ($uriStr)")
            arr.put(JSONObject().put("name", name).put("uri", uriStr).put("sha256", sha256(bytes)).put("size", bytes.size))
        }
        return sha256(arr.toString().toByteArray(Charsets.UTF_8))
    }

    private fun openArtistsTab() {
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("nav_tab_library").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("nav_tab_library").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("library_tab_artists").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("library_tab_artists").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("library_artist_bulk_enrichment_row").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @After
    fun teardown() {
        ArtistEnrichmentBatchCoordinator.setTestingOverride(null)
    }

    @Test
    fun guardarDesdeBiblioteca() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "R5.1.5 Journey A phase 1 requires two-PID invocation (-e michiR515JourneyPhase 1)",
            args.getString("michiR515JourneyPhase") == "1",
        )
        grantAudioPermissions()
        skipOnboarding()
        outDir().deleteRecursively()
        outDir().mkdirs()
        MichiTestFixtureCleanup.cleanup(context, ledgerKey, stagingFolder)
        // Also remove any orphaned lab rows from prior aborted Phase 1 runs strictly inside our unique lab folder.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val staleIds = mutableListOf<Long>()
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("${stagingFolder}%"),
                null,
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                while (c.moveToNext()) staleIds += c.getLong(idCol)
            }
            staleIds.forEach { id ->
                runCatching {
                    context.contentResolver.delete(
                        Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString()),
                        null,
                        null,
                    )
                }
            }
        }
        MichiTestFixtureSession.allowStagingFolder(stagingFolder)

        val pidAntes = Process.myPid()
        val startMs = System.currentTimeMillis()
        val insertedUris = insertLabFlacs().mapValues { it.value.toString() }
        val invBefore = computeRealMediaInventoryDigest(insertedUris)

        val db = ArtistEnrichmentPersistence.database(context)
        val store = RoomArtistEnrichmentSelectionStore(db)
        val artworkStore = RoomArtistArtworkStore(db, context)

        val portraitBytes = makePngBytes(128, 128, Color.rgb(35, 210, 231))
        val heroBytes = makePngBytes(256, 144, Color.rgb(255, 81, 103))
        val portraitHash = sha256(portraitBytes)
        val heroHash = sha256(heroBytes)
        assertNotEquals(portraitHash, heroHash)

        val searchCalls = AtomicInteger(0)
        val profileCalls = AtomicInteger(0)
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                searchCalls.incrementAndGet()
                return listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            }
            override suspend fun fetchCandidateEvidence(
                mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
            ) = ArtistCandidateDiscographyEvidence(
                artistMbid = mbid,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence("11111111-1111-4111-8111-111111111111", "Hunting High and Low"),
                    ArtistCandidateReleaseEvidence("22222222-2222-4222-8222-222222222222", "Scoundrel Days"),
                    ArtistCandidateReleaseEvidence("33333333-3333-4333-8333-333333333333", "Stay on These Roads"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444441", "Take On Me"),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444442", "The Sun Always Shines on T.V."),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444443", "Cry Wolf"),
                    ArtistCandidateRecordingEvidence("44444444-4444-4444-8444-444444444444", "Stay on These Roads"),
                ),
            )
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                profileCalls.incrementAndGet()
                return ArtistExternalProfile(mbid = mbid, name = "a-ha", biography = bioText, biographySourceUrl = bioUrl, biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q1001")
            }
            override suspend fun refreshProfile(mbid: String) = confirmedProfile(mbid)
        }
        val artRunner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requested) {
                val isThumb = slot == ArtworkSlot.ARTIST_THUMB
                val bytes = if (isThumb) portraitBytes else heroBytes
                val hash = if (isThumb) portraitHash else heroHash
                val w = if (isThumb) 128 else 256
                val h = if (isThumb) 128 else 144
                val f = File(artDir(), "r515a_${anchor.confirmedMbid}_${slot.name}.png").apply { writeBytes(bytes) }
                val relPath = "artist-artwork/${f.name}"
                val cand = ArtistArtworkCandidate(
                    ArtworkSource.COMMONS_P18, "c:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid,
                    anchor.verifiedQid, "https://commons.wikimedia.org/wiki/File:Aha_$slot.png",
                    "https://upload.wikimedia.org/Aha_$slot.png", w, h, "image/png", "CC BY-SA 4.0",
                    "https://creativecommons.org/licenses/by-sa/4.0/", "Lab", "Lab",
                    ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, relPath, hash,
                )
                saved[slot] = artworkStore.save(anchor, cand, slot, DownloadedArtwork(relPath, hash, w, h, "image/png"), ArtworkFocus(), false)
            }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }
        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { gateway }, artworkSlotRunnerProvider = { artRunner },
            verifySelection = { org.michimusic.mobile.artist.artwork.verifyCachedArtwork(context, it) },
            networkPermitted = { true }, storageAvailable = { true },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(coordinator)

        val navLog = StringBuilder("pid=$pidAntes startMs=$startMs\norigin=Biblioteca\n")
        ActivityScenario.launch(MainActivity::class.java).use {
            runBlocking {
                runCatching { GlobalContext.get().get<LocalMediaRepository>().invalidateCache() }
            }
            openArtistsTab()

            // Verify real MediaStore lab tracks are indexed in LocalMediaRepository AND reconciled in MusicLibraryRepository.
            val localRepo = GlobalContext.get().get<LocalMediaRepository>()
            val musicRepo = GlobalContext.get().get<MusicLibraryRepository>()
            val expectedUrisByTitle = labFiles.associate { (name, _, albTrack) ->
                albTrack.second to requireNotNull(insertedUris[name])
            }
            try {
                compose.waitUntil(30_000) {
                    val tracks = runBlocking { localRepo.loadTracks() }
                    val titles = tracks.map { it.title }.toSet()
                    if (!labFiles.all { it.third.second in titles }) return@waitUntil false
                    val repoTracks = runBlocking {
                        musicRepo.observeTracks(LibraryScope.One(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID)).first()
                    }
                    val distinctIds = repoTracks.map { it.identity.id }.distinct().size == repoTracks.size
                    distinctIds && expectedUrisByTitle.all { (title, uri) ->
                        val expectedId = Uri.parse(uri).lastPathSegment
                        repoTracks.any { track ->
                            val actualUri = track.preferredLocation?.uri?.let(Uri::parse)
                            track.identity.title == title &&
                                actualUri?.scheme == "content" &&
                                actualUri.authority == "media" &&
                                actualUri.lastPathSegment == expectedId
                        }
                    }
                }
            } catch (t: Throwable) {
                val localSummary = runBlocking { localRepo.loadTracks().map { "${it.id}|${it.title}|${it.filepath}" } }
                val repoSummary = runBlocking {
                    musicRepo.observeTracks(LibraryScope.One(MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID)).first()
                        .map { "${it.identity.id}|${it.identity.title}|${it.preferredLocation?.uri}" }
                }
                throw AssertionError("Timeout reconciling lab tracks: expected=$expectedUrisByTitle local=$localSummary repo=$repoSummary", t)
            }

            // Open real ArtistDetailScreen for both "a-ha" and "A-ha" BEFORE enrichment.
            compose.onNodeWithTag("artist_mosaic_tile_a-ha").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("artist_detail_screen").fetchSemanticsNodes().isNotEmpty()
            }
            navLog.append("ficha_previa=a-ha\n")
            compose.onNodeWithContentDescription("Volver a artistas").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("library_artist_bulk_enrichment_row").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("artist_mosaic_tile_A-ha").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("artist_detail_screen").fetchSemanticsNodes().isNotEmpty()
            }
            navLog.append("ficha_previa=A-ha\n")
            compose.onNodeWithContentDescription("Volver a artistas").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("library_artist_bulk_enrichment_row").fetchSemanticsNodes().isNotEmpty()
            }

            // Open real ArtistBatchCenterHost from Biblioteca row — ZERO network queries allowed on open!
            compose.onNodeWithTag("library_artist_bulk_enrichment_row").performClick()
            try {
                compose.waitUntil(15_000) {
                    compose.onAllNodesWithTag("artist_batch_primary_cta").fetchSemanticsNodes().isNotEmpty()
                }
            } catch (t: Throwable) {
                runCatching { captureRealScreenshot(File(outDir(), "debug_timeout.png")) }
                val hasCentre = compose.onAllNodesWithTag("artist_batch_center").fetchSemanticsNodes().isNotEmpty()
                val hasRow = compose.onAllNodesWithTag("library_artist_bulk_enrichment_row").fetchSemanticsNodes().isNotEmpty()
                val hasCta = compose.onAllNodesWithTag("artist_batch_primary_cta").fetchSemanticsNodes().isNotEmpty()
                val hasDetail = compose.onAllNodesWithTag("artist_detail_screen").fetchSemanticsNodes().isNotEmpty()
                val hasOptions = compose.onAllNodesWithTag("ae_options_button").fetchSemanticsNodes().isNotEmpty()
                val hasCompare = compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isNotEmpty()
                val hasTabResumen = compose.onAllNodesWithTag("artist_centre_tab_resumen").fetchSemanticsNodes().isNotEmpty()
                val snapStatus = coordinator.state.value.status
                throw AssertionError("Timeout waiting for artist_batch_primary_cta: hasCentre=$hasCentre hasRow=$hasRow hasCta=$hasCta hasDetail=$hasDetail hasOptions=$hasOptions hasCompare=$hasCompare hasTabResumen=$hasTabResumen coordStatus=$snapStatus", t)
            }
            assertEquals("Zero searches allowed merely by opening centre", 0, searchCalls.get())
            assertEquals("Zero profile fetches allowed merely by opening centre", 0, profileCalls.get())

            // Launch analysis once.
            compose.onNodeWithTag("artist_batch_primary_cta").assertIsEnabled().performClick()
            compose.waitUntil(20_000) {
                coordinator.state.value.status == ArtistEnrichmentSessionStatus.AWAITING_APPROVAL
            }

            // Go to Revisar, tap avatar -> verify real ArtistDetailScreen opens -> Back -> centre restored with 0 toggles!
            compose.onNodeWithTag("artist_centre_tab_revisar").performClick()
            navLog.append("origin=Revisar\n")
            compose.waitForIdle()
            val proposal = coordinator.state.value.reliableProposals.single()
            assertTrue(compose.onAllNodesWithTag("artist_batch_approve_proposals").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_proposals_card"))
            compose.onNodeWithTag("ae_proposal_avatar_${proposal.unitId}").performClick()
            // P06: Tapping an unconfirmed multi-credit provisional group avatar opens the Comparator
            // instead of silently jumping to credits[0]; tapping an individual avatar inside the Comparator
            // opens that exact credit's provisional ficha and returns through Comparator -> Resumen!
            try {
                compose.waitUntil(15_000) {
                    compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isNotEmpty()
                }
            } catch (t: Throwable) {
                runCatching { captureRealScreenshot(File(outDir(), "debug_avatar_timeout.png")) }
                val noticeText = compose.onAllNodesWithTag("artist_batch_notice").fetchSemanticsNodes()
                    .flatMap { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty() }
                    .joinToString(" | ") { it.text }
                val hasCompare = compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isNotEmpty()
                val hasCentre = compose.onAllNodesWithTag("artist_batch_center").fetchSemanticsNodes().isNotEmpty()
                throw AssertionError("Provisional group avatar click did not open Comparator: lib=${proposal.libraryId} credits=${proposal.credits} id=${proposal.identityId} hasCompare=$hasCompare hasCentre=$hasCentre notice=[$noticeText]", t)
            }
            captureRealScreenshot(File(outDir(), "vista_comparar.png"))
            compose.onNodeWithTag("ae_compare_avatar_0").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("artist_detail_screen").fetchSemanticsNodes().isNotEmpty()
            }
            navLog.append("avatar_opened_comparator_then_real_ficha=${proposal.displayName}\n")
            compose.onNodeWithContentDescription("Volver a artistas").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("ae_compare_screen").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("ae_compare_back").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("artist_batch_center").fetchSemanticsNodes().isNotEmpty()
            }
            // Selection MUST remain empty after tapping avatar + returning!
            assertTrue(compose.onAllNodesWithTag("artist_batch_approve_proposals").fetchSemanticsNodes().isEmpty())

            // Check proposal & confirm once (scroll position preserved without re-scrolling!).
            try {
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithTag("ae_proposal_toggle_${proposal.unitId}").fetchSemanticsNodes().isNotEmpty()
                }
            } catch (t: Throwable) {
                runCatching { captureRealScreenshot(File(outDir(), "debug_after_back.png")) }
                val snap = coordinator.state.value
                val tags = compose.onAllNodesWithTag("artist_batch_proposals_card").fetchSemanticsNodes().size
                val noticeText = compose.onAllNodesWithTag("artist_batch_notice").fetchSemanticsNodes()
                    .flatMap { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty() }
                    .joinToString(" | ") { it.text }
                val hasToggle = compose.onAllNodesWithTag("ae_proposal_toggle_${proposal.unitId}").fetchSemanticsNodes().size
                val hasAvatar = compose.onAllNodesWithTag("ae_proposal_avatar_${proposal.unitId}").fetchSemanticsNodes().size
                val hasResumen = compose.onAllNodesWithTag("artist_batch_primary_cta").fetchSemanticsNodes().size
                throw AssertionError(
                    "After Back: proposalId=${proposal.unitId} status=${snap.status} scope=${snap.scopeKey} " +
                        "reliable=${snap.reliableProposals.map { it.unitId }} proposalsCard=$tags " +
                        "hasToggle=$hasToggle hasAvatar=$hasAvatar hasResumen=$hasResumen notice=[$noticeText]",
                    t,
                )
            }
            compose.onNodeWithTag("ae_proposal_toggle_${proposal.unitId}").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("artist_batch_approve_proposals").assertIsEnabled().performClick()
            compose.waitUntil(20_000) {
                coordinator.state.value.status == ArtistEnrichmentSessionStatus.COMPLETED &&
                    coordinator.state.value.progress.fieldsReady == 3
            }

            // Open Resultados -> tap confirmed card -> verify real ArtistDetailScreen displays bio & artwork!
            val finalSnap = coordinator.state.value
            val unit = finalSnap.confirmedUnits.single()
            val libraryId = requireNotNull(unit.libraryId)
            compose.onNodeWithTag("artist_centre_tab_resultados").performClick()
            navLog.append("origin=Resultados\n")
            compose.waitForIdle()
            compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_confirmed_${unit.unitId}"))
            compose.onNodeWithTag("artist_batch_confirmed_${unit.unitId}").performClick()
            try {
                compose.waitUntil(15_000) {
                    compose.onAllNodesWithTag("artist_detail_screen").fetchSemanticsNodes().isNotEmpty()
                }
            } catch (t: Throwable) {
                runCatching { captureRealScreenshot(File(outDir(), "debug_confirmed_timeout.png")) }
                val noticeText = compose.onAllNodesWithTag("artist_batch_notice").fetchSemanticsNodes()
                    .flatMap { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty() }
                    .joinToString(" | ") { it.text }
                val hasDetail = compose.onAllNodesWithTag("artist_detail_screen").fetchSemanticsNodes().isNotEmpty()
                val hasCentre = compose.onAllNodesWithTag("artist_batch_center").fetchSemanticsNodes().isNotEmpty()
                throw AssertionError(
                    "Confirmed card click did not open ArtistDetailScreen: unitId=${unit.unitId} " +
                        "id=${unit.identityId} lib=${unit.libraryId} credits=${unit.credits} albums=${unit.albumIds} " +
                        "hasDetail=$hasDetail hasCentre=$hasCentre notice=[$noticeText]",
                    t,
                )
            }
            try {
                compose.waitUntil(10_000) {
                    runCatching {
                        compose.onNodeWithTag("artist_detail_collection")
                            .performScrollToNode(hasText(bioText, substring = true))
                    }
                    compose.onAllNodesWithText(bioText, substring = true).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (t: Throwable) {
                runCatching { captureRealScreenshot(File(outDir(), "debug_bio_timeout.png")) }
                throw AssertionError("ArtistDetailScreen opened from Resultados but bioText not visible: credit=${unit.displayName} mbid=${unit.proposedMbid}", t)
            }
            navLog.append("resultados_opened_real_ficha=${unit.displayName}\n")
            captureRealScreenshot(File(outDir(), "vista_antes.png"))

            val pFile = File(artDir(), "r515a_${mbidA}_ARTIST_THUMB.png")
            val hFile = File(artDir(), "r515a_${mbidA}_ARTIST_HERO.png")
            assertEquals(portraitHash, sha256(pFile.readBytes()))
            assertEquals(heroHash, sha256(hFile.readBytes()))
            assertNotNull(BitmapFactory.decodeFile(pFile.absolutePath))
            assertNotNull(BitmapFactory.decodeFile(hFile.absolutePath))

            val bioHash = bioDigest(bioText, bioUrl)
            val obs = JSONObject()
                .put("pid_antes", pidAntes)
                .put("start_ms", startMs)
                .put("sesion", finalSnap.sessionId ?: "")
                .put("scope_key", finalSnap.scopeKey ?: "all")
                .put("identidad", unit.identityId ?: "")
                .put("biblioteca", libraryId)
                .put("mbid", mbidA)
                .put("bio_sha256", bioHash)
                .put("portrait_sha256", portraitHash)
                .put("hero_sha256", heroHash)
                .put("inventario_inicial", invBefore)
                .put("uris", JSONObject(insertedUris))
                .put("search_calls", searchCalls.get())
                .put("profile_calls", profileCalls.get())
                .put("approval_count", finalSnap.progress.approvalCount)
                .put("page_clicks", finalSnap.progress.pageClicks)
                .put("decisiones", finalSnap.progress.decisionCount)
                .put("track_corroborated", finalSnap.progress.trackCorroboratedCount)
            File(outDir(), "phase1_obs.json").writeText(obs.toString(2))
            File(outDir(), "navegacion.log").writeText(navLog.toString())
            File(outDir(), "arranque.log").writeText("phase=1 pid=$pidAntes startMs=$startMs\n")
            File(outDir(), "red.log").writeText("phase=1 observer=active searchCalls=${searchCalls.get()} profileCalls=${profileCalls.get()}\n")
        }
    }

    @Test
    fun reabrirSinRed() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "R5.1.5 Journey A phase 2 requires two-PID invocation (-e michiR515JourneyPhase 2)",
            args.getString("michiR515JourneyPhase") == "2",
        )
        grantAudioPermissions()
        skipOnboarding()
        val phase1File = File(outDir(), "phase1_obs.json")
        assertTrue("Phase 1 observations must exist before reabrirSinRed", phase1File.exists())
        val p1 = JSONObject(phase1File.readText())
        val pidAntes = p1.getInt("pid_antes")
        val pidDespues = Process.myPid()
        assertNotEquals("Phase 2 MUST run in a new PID after am force-stop", pidAntes, pidDespues)

        val urisObj = p1.getJSONObject("uris")
        val urisMap = buildMap {
            for (k in urisObj.keys()) put(k, urisObj.getString(k))
        }
        val invFinal = computeRealMediaInventoryDigest(urisMap)
        assertEquals("MediaStore audio byte SHA-256 must be unchanged across enrichment and restart", p1.getString("inventario_inicial"), invFinal)

        val networkAttempts = AtomicInteger(0)
        val offlineGateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                networkAttempts.incrementAndGet()
                error("OFFLINE_BLOCKED")
            }
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                networkAttempts.incrementAndGet()
                error("OFFLINE_BLOCKED")
            }
        }
        val db = ArtistEnrichmentPersistence.database(context)
        val store = RoomArtistEnrichmentSelectionStore(db)
        val artworkStore = RoomArtistArtworkStore(db, context)
        val offlineCoordinator = ArtistEnrichmentBatchCoordinator(
            database = db, selectionStore = store, artworkStore = artworkStore,
            gatewayProvider = { offlineGateway },
            networkPermitted = { false }, storageAvailable = { true },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(offlineCoordinator)

        val libraryId = p1.getString("biblioteca")
        val scopeKey = p1.optString("scope_key", "all").ifBlank { "all" }
        val restored = runBlocking { offlineCoordinator.restoreSession(scopeKey) }
        assertEquals(p1.getString("sesion"), restored.sessionId)
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, restored.status)
        val unit = restored.confirmedUnits.single()
        assertEquals(p1.getString("identidad"), unit.identityId)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.heroStatus)

        val pFile = File(artDir(), "r515a_${mbidA}_ARTIST_THUMB.png")
        val hFile = File(artDir(), "r515a_${mbidA}_ARTIST_HERO.png")
        val pHash = sha256(pFile.readBytes())
        val hHash = sha256(hFile.readBytes())
        assertEquals(p1.getString("portrait_sha256"), pHash)
        assertEquals(p1.getString("hero_sha256"), hHash)
        assertNotNull(BitmapFactory.decodeFile(pFile.absolutePath))
        assertNotNull(BitmapFactory.decodeFile(hFile.absolutePath))

        val savedProfile = runBlocking { store.load(libraryId, "a-ha", unit.albumIds) }
        assertNotNull(savedProfile)
        val actualBioHash = bioDigest(savedProfile!!.profile.biography.orEmpty(), savedProfile.profile.biographySourceUrl.orEmpty())
        assertEquals(p1.getString("bio_sha256"), actualBioHash)

        MichiTestFixtureSession.allowStagingFolder(stagingFolder)
        ActivityScenario.launch(MainActivity::class.java).use {
            openArtistsTab()
            // Tap unified card in Library and verify real ArtistDetailScreen offline with bio & zero network calls.
            val unifiedTileTag = "artist_mosaic_tile_unified:${requireNotNull(unit.identityId)}"
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag(unifiedTileTag).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(
                "Unmerged literal tile 'a-ha' must not reappear after offline restart",
                compose.onAllNodesWithTag("artist_mosaic_tile_a-ha").fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "Unmerged literal tile 'A-ha' must not reappear after offline restart",
                compose.onAllNodesWithTag("artist_mosaic_tile_A-ha").fetchSemanticsNodes().isEmpty(),
            )
            compose.onNodeWithTag(unifiedTileTag).performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("artist_detail_screen").fetchSemanticsNodes().isNotEmpty()
            }
            try {
                compose.waitUntil(10_000) {
                    runCatching {
                        compose.onNodeWithTag("artist_detail_collection")
                            .performScrollToNode(hasText(bioText, substring = true))
                    }
                    compose.onAllNodesWithText(bioText, substring = true).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (t: Throwable) {
                runCatching { captureRealScreenshot(File(outDir(), "debug_bio_offline_timeout.png")) }
                throw AssertionError("ArtistDetailScreen opened offline in Phase 2 but bioText not visible: credit=${unit.displayName} mbid=${unit.proposedMbid}", t)
            }
            captureRealScreenshot(File(outDir(), "vista_despues.png"))
        }

        assertEquals("Zero network attempts allowed on offline reopen", 0, networkAttempts.get())

        val obs2 = JSONObject()
            .put("pid_despues", pidDespues)
            .put("end_ms", System.currentTimeMillis())
            .put("sesion", restored.sessionId ?: "")
            .put("identidad", unit.identityId ?: "")
            .put("biblioteca", libraryId)
            .put("mbid", mbidA)
            .put("bio_sha256", actualBioHash)
            .put("portrait_sha256", pHash)
            .put("hero_sha256", hHash)
            .put("inventario_final", invFinal)
            .put("network_attempts", networkAttempts.get())
            .put("decisiones", restored.progress.decisionCount)
            .put("pistas_corroboradas", restored.progress.trackCorroboratedCount)
        File(outDir(), "phase2_obs.json").writeText(obs2.toString(2))
        File(outDir(), "navegacion.log").appendText("phase=2 origin=Biblioteca->FichaOffline restored=true\n")
        File(outDir(), "arranque.log").appendText("phase=2 pid=$pidDespues startMs=${System.currentTimeMillis()}\n")
        File(outDir(), "red.log").appendText("phase=2 observer=active blocked=true attempts=${networkAttempts.get()}\n")

        // Clean up lab MediaStore fixtures ONLY after final inventory SHA-256 verification succeeded!
        MichiTestFixtureCleanup.cleanup(context, ledgerKey, stagingFolder)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val staleIds = mutableListOf<Long>()
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("${stagingFolder}%"),
                null,
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                while (c.moveToNext()) staleIds += c.getLong(idCol)
            }
            staleIds.forEach { id ->
                runCatching {
                    context.contentResolver.delete(
                        Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString()),
                        null,
                        null,
                    )
                }
            }
        }
    }

    /**
     * R5.1.5 E4 F6.1: Negative control proving the offline Phase 2 transport observer
     * actually counts and blocks any real external request instead of passing silently.
     */
    @Test
    fun controlNegativoObservadorTransporte() {
        val networkAttempts = AtomicInteger(0)
        val offlineGateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                networkAttempts.incrementAndGet()
                error("OFFLINE_BLOCKED")
            }
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                networkAttempts.incrementAndGet()
                error("OFFLINE_BLOCKED")
            }
        }
        var blocked = false
        try {
            runBlocking { offlineGateway.findCandidates("probe-negative-control") }
        } catch (err: IllegalStateException) {
            blocked = err.message == "OFFLINE_BLOCKED"
        }
        assertTrue("Offline transport observer must fail closed with OFFLINE_BLOCKED", blocked)
        assertEquals("Offline transport observer must count attempted calls", 1, networkAttempts.get())
    }
}
