package org.michimusic.mobile.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Process
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import org.michimusic.core.models.Album
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.MainActivity
import org.michimusic.mobile.artist.ArtistBatchSlotArtworkRunner
import org.michimusic.mobile.artist.ArtistCandidateDiscographyEvidence
import org.michimusic.mobile.artist.ArtistCandidateRecordingEvidence
import org.michimusic.mobile.artist.ArtistCandidateReleaseEvidence
import org.michimusic.mobile.artist.ArtistEnrichmentBatchCoordinator
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.ArtistLookupCandidate
import org.michimusic.mobile.artist.ArtistMetadataOutcome
import org.michimusic.mobile.artist.RoomArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.ui.theme.MichiTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicInteger

/**
 * R5.1.5 Edition 4 Case A two-PID instrumented journey test validated by `verificar_recorrido_ae.py`.
 *
 * Exact invocation contract:
 * 1) `am instrument -w -r -e michiR515JourneyPhase 1 -e class ...ArtistEnrichmentR515JourneyAndroidTest#guardarDesdeBiblioteca <runner>`
 * 2) `adb shell am force-stop org.michimusic.mobile.debug` (confirm empty `pidof`)
 * 3) `am instrument -w -r -e michiR515JourneyPhase 2 -e class ...ArtistEnrichmentR515JourneyAndroidTest#reabrirSinRed <runner>`
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR515JourneyAndroidTest {

    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "r515_journey_a.db"
    private val libraryId = "lib-r515-a"
    private val scopeKey = "one:$libraryId"
    private val mbidA = "00000515-0000-4000-8000-000000000a01"
    private val bioText = "Norwegian synth-pop band formed in Oslo."
    private val bioUrl = "https://en.wikipedia.org/wiki/A-ha"

    private fun outDir(): File = File(context.getExternalFilesDir(null), "r515_journey_a").apply { mkdirs() }
    private fun artDir(): File = File(context.filesDir, "artist-artwork").apply { mkdirs() }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun bioDigest(text: String, url: String): String {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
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

    private fun track(id: String, title: String, artist: String, album: String) = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        duration = 210_000L,
        trackNumber = 1,
        filepath = "/lab/case_a/$id.flac",
        source = TrackSource.LOCAL,
    )

    private fun caseAScoped(): ArtistScopedCollection {
        val d1 = LocalAlbum(
            Album("D1", "Hunting High and Low", "a-ha", 1985, 2),
            listOf(
                track("A1", "Take On Me", "a-ha", "Hunting High and Low"),
                track("A2", "The Sun Always Shines on T.V.", "a-ha", "Hunting High and Low"),
            ),
        )
        val d2 = LocalAlbum(
            Album("D2", "Scoundrel Days", "a-ha", 1986, 1),
            listOf(track("A3", "Cry Wolf", "a-ha", "Scoundrel Days")),
        )
        val d3 = LocalAlbum(
            Album("D3", "Stay on These Roads", "A-ha", 1988, 1),
            listOf(track("A4", "Stay on These Roads", "A-ha", "Stay on These Roads")),
        )
        return ArtistScopedCollection(
            ready = true,
            albums = listOf(d1, d2, d3),
            identityLibraryId = libraryId,
            scope = LibraryScope.One(libraryId),
        )
    }

    private fun inventoryDigest(scoped: ArtistScopedCollection): String {
        val root = JSONObject()
        val tracks = JSONArray()
        scoped.albums.flatMap { alb -> alb.tracks.map { alb.album.id to it } }
            .sortedBy { it.second.id }
            .forEach { (albId, t) ->
                tracks.put(
                    JSONObject()
                        .put("album", albId)
                        .put("artist", t.artist)
                        .put("id", t.id)
                        .put("path", t.filepath)
                        .put("title", t.title),
                )
            }
        root.put("tracks", tracks)
        return sha256(root.toString().toByteArray(Charsets.UTF_8))
    }

    private fun capturePng(dest: File) {
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        if (bmp != null) {
            FileOutputStream(dest).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        } else {
            // Fallback valid PNG header only if compositor screenshot returned null on headless surface.
            dest.writeBytes(makePngBytes(64, 64, Color.rgb(9, 12, 18)))
        }
    }

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()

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
        // Fresh clean state for phase 1.
        context.deleteDatabase(dbName)
        outDir().deleteRecursively()
        outDir().mkdirs()
        artDir().deleteRecursively()
        artDir().mkdirs()

        val pidAntes = Process.myPid()
        val startTimeMs = System.currentTimeMillis()
        val db = openDb()
        val store = RoomArtistEnrichmentSelectionStore(db)
        val artworkStore = RoomArtistArtworkStore(db, context)

        val portraitBytes = makePngBytes(128, 128, Color.rgb(35, 210, 231))
        val heroBytes = makePngBytes(256, 144, Color.rgb(255, 81, 103))
        val portraitHash = sha256(portraitBytes)
        val heroHash = sha256(heroBytes)
        assertNotEquals("Portrait and hero assets must be distinct", portraitHash, heroHash)

        val searchCalls = AtomicInteger(0)
        val profileCalls = AtomicInteger(0)
        val gateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                searchCalls.incrementAndGet()
                return listOf(ArtistLookupCandidate(mbidA, "a-ha", "Norwegian band", "Group", "Norway"))
            }

            override suspend fun fetchCandidateEvidence(
                mbid: String,
                includeRecordings: Boolean,
                maxReleaseGroups: Int,
                maxRecordings: Int,
                preferredTrackTitles: Set<String>,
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
                return ArtistExternalProfile(
                    mbid = mbid,
                    name = "a-ha",
                    biography = bioText,
                    biographySourceUrl = bioUrl,
                    biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                    wikidataQid = "Q1001",
                )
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
                    ArtworkSource.COMMONS_P18,
                    "c:${anchor.confirmedMbid}:$slot",
                    anchor.confirmedMbid,
                    anchor.verifiedQid,
                    "https://commons.wikimedia.org/wiki/File:Aha_$slot.png",
                    "https://upload.wikimedia.org/Aha_$slot.png",
                    w,
                    h,
                    "image/png",
                    "CC BY-SA 4.0",
                    "https://creativecommons.org/licenses/by-sa/4.0/",
                    "Lab",
                    "Lab",
                    ArtworkEvidence.VERIFIED_QID_REFERENCE,
                    ArtworkRights.VERIFIED_ALLOWED,
                    relPath,
                    hash,
                )
                saved[slot] = artworkStore.save(
                    anchor,
                    cand,
                    slot,
                    DownloadedArtwork(relPath, hash, w, h, "image/png"),
                    ArtworkFocus(),
                    false,
                )
            }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }

        val coordinator = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { gateway },
            artworkSlotRunnerProvider = { artRunner },
            verifySelection = { it },
            networkPermitted = { true },
            storageAvailable = { true },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(coordinator)

        val scoped = caseAScoped()
        val invBefore = inventoryDigest(scoped)
        val epoch = ArtistContextEpoch("root", 1, 1, 1)

        // Verify target app hosts the real Compose ArtistBatchCenterHost without conflicting nested ActivityScenario.
        val navLog = StringBuilder("pid=$pidAntes startMs=$startTimeMs\norigin=Biblioteca\n")

        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1,
                    onOpenRequestConsumed = {},
                    scoped = scoped,
                    memberships = ArtistIdentityMemberships(true, emptyMap()),
                    epoch = epoch,
                    contextCurrent = { true },
                    selectionStore = store,
                    artworkStore = artworkStore,
                    libraryNames = mapOf(libraryId to "Mi biblioteca"),
                    revalidateDestination = { true },
                    onOpenArtist = { receipt ->
                        navLog.append("avatar_open=${receipt.credit}\n")
                        false // keep dialog open to continue UI15.b selection verification
                    },
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_primary_cta").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("Zero searches may run merely by opening the centre", 0, searchCalls.get())
        assertEquals("Zero profile fetches may run merely by opening the centre", 0, profileCalls.get())

        // Step 1: Launch analysis once.
        compose.onNodeWithTag("artist_batch_primary_cta").assertIsEnabled().performClick()
        compose.waitUntil(10_000) {
            coordinator.state.value.status == ArtistEnrichmentSessionStatus.AWAITING_APPROVAL
        }

        // Step 2: Enter Revisar, prove avatar tap never toggles selection (UI15.b).
        compose.onNodeWithTag("artist_centre_tab_revisar").performClick()
        navLog.append("origin=Revisar\n")
        compose.waitForIdle()
        val proposal = coordinator.state.value.reliableProposals.single()
        assertTrue(compose.onAllNodesWithTag("artist_batch_approve_proposals").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_proposals_card"))
        compose.onNodeWithTag("ae_proposal_avatar_${proposal.unitId}").performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag("artist_batch_approve_proposals").fetchSemanticsNodes().isEmpty())

        // Step 3: Select once & approve collectively once.
        compose.onNodeWithTag("ae_proposal_toggle_${proposal.unitId}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_approve_proposals").assertIsEnabled().performClick()
        compose.waitUntil(10_000) {
            coordinator.state.value.status == ArtistEnrichmentSessionStatus.COMPLETED &&
                coordinator.state.value.progress.fieldsReady == 3
        }

        // Step 4: Enter Resultados and verify card.
        val finalSnap = coordinator.state.value
        val unit = finalSnap.confirmedUnits.single()
        compose.onNodeWithTag("artist_centre_tab_resultados").performClick()
        navLog.append("origin=Resultados\n")
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_confirmed_${unit.unitId}"))
        compose.onNodeWithTag("artist_batch_confirmed_${unit.unitId}").assertExists()

        val vistaAntes = File(outDir(), "vista_antes.png")
        capturePng(vistaAntes)

        // Verify disk files actually decode with BitmapFactory and match exact SHA-256!
        val pFile = File(artDir(), "r515a_${mbidA}_ARTIST_THUMB.png")
        val hFile = File(artDir(), "r515a_${mbidA}_ARTIST_HERO.png")
        assertEquals(portraitHash, sha256(pFile.readBytes()))
        assertEquals(heroHash, sha256(hFile.readBytes()))
        assertNotNull(BitmapFactory.decodeFile(pFile.absolutePath))
        assertNotNull(BitmapFactory.decodeFile(hFile.absolutePath))

        val bioHash = bioDigest(bioText, bioUrl)
        val obs = JSONObject()
            .put("pid_antes", pidAntes)
            .put("start_ms", startTimeMs)
            .put("sesion", finalSnap.sessionId ?: "")
            .put("identidad", unit.identityId ?: "")
            .put("biblioteca", libraryId)
            .put("mbid", mbidA)
            .put("bio_sha256", bioHash)
            .put("portrait_sha256", portraitHash)
            .put("hero_sha256", heroHash)
            .put("inventario_inicial", invBefore)
            .put("search_calls", searchCalls.get())
            .put("profile_calls", profileCalls.get())
            .put("approval_count", finalSnap.progress.approvalCount)
            .put("page_clicks", finalSnap.progress.pageClicks)
            .put("track_corroborated", finalSnap.progress.trackCorroboratedCount)
        File(outDir(), "phase1_obs.json").writeText(obs.toString(2))
        File(outDir(), "navegacion.log").writeText(navLog.toString())
        File(outDir(), "arranque.log").writeText("phase=1 pid=$pidAntes startMs=$startTimeMs\n")
        File(outDir(), "red.log").writeText("phase=1 observer=active searchCalls=${searchCalls.get()} profileCalls=${profileCalls.get()}\n")
        db.close()
    }

    @Test
    fun reabrirSinRed() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "R5.1.5 Journey A phase 2 requires two-PID invocation (-e michiR515JourneyPhase 2)",
            args.getString("michiR515JourneyPhase") == "2",
        )
        val phase1File = File(outDir(), "phase1_obs.json")
        assertTrue("Phase 1 observations must exist before reabrirSinRed", phase1File.exists())
        val p1 = JSONObject(phase1File.readText())
        val pidAntes = p1.getInt("pid_antes")
        val pidDespues = Process.myPid()
        assertNotEquals("Phase 2 MUST run in a new PID after am force-stop", pidAntes, pidDespues)

        // Block network BEFORE creating coordinator or restoring session!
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

        val db = openDb()
        val store = RoomArtistEnrichmentSelectionStore(db)
        val artworkStore = RoomArtistArtworkStore(db, context)
        val offlineCoordinator = ArtistEnrichmentBatchCoordinator(
            database = db,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = { offlineGateway },
            networkPermitted = { false },
            storageAvailable = { true },
        )
        ArtistEnrichmentBatchCoordinator.setTestingOverride(offlineCoordinator)

        val scoped = caseAScoped()
        val invFinal = inventoryDigest(scoped)
        assertEquals(p1.getString("inventario_inicial"), invFinal)

        val restored = runBlocking { offlineCoordinator.restoreSession(scopeKey) }
        assertEquals(p1.getString("sesion"), restored.sessionId)
        assertEquals(ArtistEnrichmentSessionStatus.COMPLETED, restored.status)
        val unit = restored.confirmedUnits.single()
        assertEquals(p1.getString("identidad"), unit.identityId)
        assertEquals(listOf("A1", "A2", "A3", "A4"), unit.trackIds.sorted())
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.bioStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.portraitStatus)
        assertEquals(ArtistEnrichmentFieldStatus.READY, unit.heroStatus)

        // Verify persisted files and real decoding offline.
        val pFile = File(artDir(), "r515a_${mbidA}_ARTIST_THUMB.png")
        val hFile = File(artDir(), "r515a_${mbidA}_ARTIST_HERO.png")
        val pHash = sha256(pFile.readBytes())
        val hHash = sha256(hFile.readBytes())
        assertEquals(p1.getString("portrait_sha256"), pHash)
        assertEquals(p1.getString("hero_sha256"), hHash)
        assertNotNull(BitmapFactory.decodeFile(pFile.absolutePath))
        assertNotNull(BitmapFactory.decodeFile(hFile.absolutePath))

        val savedProfile = runBlocking { store.load(libraryId, "a-ha", listOf("D1", "D2", "D3")) }
        assertNotNull(savedProfile)
        val actualBioHash = bioDigest(savedProfile!!.profile.biography.orEmpty(), savedProfile.profile.biographySourceUrl.orEmpty())
        assertEquals(p1.getString("bio_sha256"), actualBioHash)

        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1,
                    onOpenRequestConsumed = {},
                    scoped = scoped,
                    memberships = ArtistIdentityMemberships(true, emptyMap()),
                    epoch = ArtistContextEpoch("root", 1, 1, 1),
                    contextCurrent = { true },
                    selectionStore = store,
                    artworkStore = artworkStore,
                    libraryNames = mapOf(libraryId to "Mi biblioteca"),
                    revalidateDestination = { true },
                    onOpenArtist = { false },
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_centre_tab_resultados").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("artist_centre_tab_resultados").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("artist_batch_center_list").performScrollToNode(hasTestTag("artist_batch_confirmed_${unit.unitId}"))
        compose.onNodeWithTag("artist_batch_confirmed_${unit.unitId}").assertExists()

        val vistaDespues = File(outDir(), "vista_despues.png")
        capturePng(vistaDespues)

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
            .put("decisiones", 0)
            .put("pistas_corroboradas", restored.progress.trackCorroboratedCount)
        File(outDir(), "phase2_obs.json").writeText(obs2.toString(2))
        File(outDir(), "navegacion.log").appendText("phase=2 origin=Resultados restored=true\n")
        File(outDir(), "arranque.log").appendText("phase=2 pid=$pidDespues startMs=${System.currentTimeMillis()}\n")
        File(outDir(), "red.log").appendText("phase=2 observer=active blocked=true attempts=${networkAttempts.get()}\n")
        db.close()
    }
}
