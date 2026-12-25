package org.michimusic.mobile.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.cache.toTrack
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MichiTestFixtureSession
import org.michimusic.mobile.MainActivity
import org.michimusic.mobile.MichiTestFixtureCleanup
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.ui.theme.VisualPreferencesRepository
import org.michimusic.player.MichiPlaybackService

/**
 * MW-T13 R1.3 A04: Production-host integration test using the real MainActivity,
 * MichiNavHost, MichiMiniPlayerChrome, NowPlayingScreen, PlaybackSessionManager,
 * and Media3 service (zero MockK) across 36 complete open/verify/return cycles
 * spanning Home, Library, and Playlists in both paused and playing states,
 * two distinct tracks plus a duplicate occurrence, artwork/text coordinate taps,
 * and gesture separation checks.
 */
@RunWith(AndroidJUnit4::class)
class MiniPlayerHostNowPlayingIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var context: Context
    private lateinit var trackDao: TrackDao
    private lateinit var prefsRepo: VisualPreferencesRepository
    private lateinit var originalPrefs: Map<String, *>
    private val sourceId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
    private var uriA: Uri? = null
    private var uriB: Uri? = null
    private lateinit var trackA: Track
    private lateinit var trackB: Track

    private val ledgerKey = "a04_host_uris"
    private val stagingFolder = "Music/MPXHost"

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        context = instrumentation.targetContext
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName, "android.permission.READ_MEDIA_AUDIO",
            )
        }
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName, "android.permission.READ_EXTERNAL_STORAGE",
            )
        }
        prefsRepo = GlobalContext.get().get()
        trackDao = GlobalContext.get().get()
        originalPrefs = HashMap(context.getSharedPreferences("michi_settings", Context.MODE_PRIVATE).all)
        prefsRepo.setReducedMotion(true)

        val onboarding = context.getSharedPreferences("michi_first_run", Context.MODE_PRIVATE)
        onboarding.edit()
            .putBoolean("completed_v1", true)
            .putInt("step_v1", 4)
            .putString("library_v1", "PHONE")
            .putString("audio_v1", "ANDROID")
            .commit()

        MichiTestFixtureCleanup.cleanup(context, ledgerKey, stagingFolder)
        MichiTestFixtureSession.allowStagingFolder(stagingFolder)

        val rawAudio = instrumentation.context.assets.open("mpx-host-silence.mp3").use { it.readBytes() }
        val (uA, tA) = insertFixture(
            title = "A04 Alpha Track",
            artist = "A04 Artist Alpha",
            album = "A04 Album Alpha",
            audio = rawAudio,
        )
        val (uB, tB) = insertFixture(
            title = "A04 Beta Track",
            artist = "A04 Artist Beta",
            album = "A04 Album Beta",
            audio = rawAudio,
        )
        uriA = uA
        uriB = uB
        trackA = tA
        trackB = tB

        runBlocking {
            runCatching { GlobalContext.get().get<LocalMediaRepository>().invalidateCache() }
        }
        compose.activityRule.scenario.recreate()
        compose.waitUntil(60_000) {
            compose.onAllNodesWithTag("nav_tab_home").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("nav_tab_library").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @After
    fun tearDown() {
        runCatching {
            prefsRepo.setReducedMotion(originalPrefs["reduced_motion"] as? Boolean ?: false)
        }
        if (::trackDao.isInitialized) {
            runCatching {
                runBlocking {
                    if (::trackA.isInitialized) {
                        trackDao.getTrackBySource(sourceId, trackA.id)?.let { trackDao.delete(it) }
                    }
                    if (::trackB.isInitialized) {
                        trackDao.getTrackBySource(sourceId, trackB.id)?.let { trackDao.delete(it) }
                    }
                }
            }
        }
        if (::context.isInitialized) {
            MichiTestFixtureCleanup.cleanup(context, ledgerKey, stagingFolder, uriA)
            MichiTestFixtureCleanup.cleanup(context, ledgerKey, stagingFolder, uriB)
        }
        MichiTestFixtureSession.revokeStagingFolder(stagingFolder)
        if (::context.isInitialized) {
            runCatching { context.stopService(Intent(context, MichiPlaybackService::class.java)) }
        }
    }

    @Test
    fun thirtySixRealProductionHostCyclesAcrossTabsStatesOccurrencesAndGestures() {
        val sessionManager = GlobalContext.get().get<PlaybackSessionManager>()
        // Navigate to Library and load real scanned Track entries from LocalMediaRepository
        // so LibraryProvider.resolveForPlayback receives authentic catalog size/hash/revision.
        val localRepo = GlobalContext.get().get<LocalMediaRepository>()
        compose.onNodeWithTag("nav_tab_library").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("library_songs_list").fetchSemanticsNodes().isNotEmpty()
        }
        var scannedA: Track? = null
        var scannedB: Track? = null
        var lastCount = -1
        try {
            compose.waitUntil(30_000) {
                val loaded = runBlocking { localRepo.loadTracks() }
                lastCount = loaded.size
                scannedA = loaded.firstOrNull { it.id == trackA.id }
                scannedB = loaded.firstOrNull { it.id == trackB.id }
                scannedA != null && scannedB != null
            }
        } catch (t: Throwable) {
            val ids = runBlocking { localRepo.loadTracks().map { "${it.id}:${it.title}" } }
            throw AssertionError(
                "Fixtures not found in LocalMediaRepository (count=$lastCount, want=${trackA.id},${trackB.id}, got=$ids)",
                t,
            )
        }
        val realA = requireNotNull(scannedA)
        val realB = requireNotNull(scannedB)
        // Queue [A, B, A] gives distinct queue occurrences for A#1 (0), B (1), and A#2 (2).
        val queue = listOf(realA, realB, realA)
        compose.runOnIdle { sessionManager.playQueue(queue, startIndex = 0) }
        try {
            compose.waitUntil(30_000) {
                compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("mini_player_open").fetchSemanticsNodes().isNotEmpty() &&
                    sessionManager.ui9CapturePlaybackPresentation().presentation.currentTrack != null
            }
        } catch (t: Throwable) {
            val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
            val barCount = compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().size
            val openCount = compose.onAllNodesWithTag("mini_player_open").fetchSemanticsNodes().size
            val status = sessionManager.sessionState.value.statusMessage
            throw AssertionError(
                "Initial MiniPlayer never appeared: bar=$barCount open=$openCount " +
                    "currentTrack=${pres.currentTrack?.id} endpoint=${pres.endpoint.id} " +
                    "isPlaying=${pres.isPlaying} status=$status",
                t,
            )
        }

        val tabs = listOf("home", "library", "playlist")
        var firstTrackAOccurrence: String? = null
        for (cycle in 0 until 36) {
            val tab = tabs[cycle % tabs.size]
            val targetIdx = cycle / 12 // 0 -> A#1, 1 -> B, 2 -> A#2
            val expectedTrack = queue[targetIdx]
            val wantPlaying = (cycle / 3) % 2 == 1

            compose.onNodeWithTag("nav_tab_$tab").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("mini_player_open").fetchSemanticsNodes().isNotEmpty()
            }

            if (cycle == 0 || cycle % 12 == 0) {
                compose.runOnIdle { sessionManager.playQueue(queue, startIndex = targetIdx) }
                compose.waitUntil(15_000) {
                    val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
                    pres.currentTrack?.id == expectedTrack.id && pres.queueIndex == targetIdx
                }
            }
            compose.runOnIdle {
                val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
                if (wantPlaying) {
                    if (pres.currentTrack?.id != expectedTrack.id ||
                        pres.queueIndex != targetIdx ||
                        (pres.duration > 2_000L && pres.position > pres.duration - 1_500L)
                    ) {
                        sessionManager.playQueue(queue, startIndex = targetIdx)
                    } else {
                        sessionManager.play()
                    }
                } else {
                    sessionManager.pause()
                }
            }
            compose.waitUntil(10_000) {
                val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
                pres.currentTrack?.id == expectedTrack.id &&
                    pres.queueIndex == targetIdx &&
                    pres.isPlaying == wantPlaying
            }
            compose.waitForIdle()

            val before = sessionManager.ui9CapturePlaybackPresentation()
            if (cycle == 0) {
                val occ0 = requireNotNull(before.presentation.occurrenceId) {
                    "A#1 must expose non-null occurrenceId"
                }
                val entry0 = requireNotNull(before.signalQueueEntryId) {
                    "A#1 must expose non-null signalQueueEntryId"
                }
                assertTrue("A#1 occurrenceId must be non-blank", occ0.isNotBlank())
                assertTrue("A#1 signalQueueEntryId must be non-blank", entry0.isNotBlank())
                firstTrackAOccurrence = "$occ0|$entry0"
            }
            if (targetIdx == 2) {
                val firstOcc = requireNotNull(firstTrackAOccurrence) {
                    "Missing A#1 baseline occurrence tokens"
                }
                val currentOcc = requireNotNull(before.presentation.occurrenceId) {
                    "A#2 must expose non-null occurrenceId"
                }
                val currentEntry = requireNotNull(before.signalQueueEntryId) {
                    "A#2 must expose non-null signalQueueEntryId"
                }
                assertTrue("A#2 occurrenceId must be non-blank", currentOcc.isNotBlank())
                assertTrue("A#2 signalQueueEntryId must be non-blank", currentEntry.isNotBlank())
                assertEquals("Duplicate queue entry A#2 must sit at queueIndex 2", 2, before.presentation.queueIndex)
                val (firstOccId, firstEntryId) = firstOcc.split("|")
                assertNotEquals("A#2 occurrenceId must differ from A#1", firstOccId, currentOcc)
                assertNotEquals("A#2 signalQueueEntryId must differ from A#1", firstEntryId, currentEntry)
            }
            compose.onNodeWithTag("mini_player_open").performTouchInput {
                val tx = if (cycle % 2 == 0) width * 0.12f else width * 0.55f
                click(Offset(tx, height * 0.50f))
            }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            compose.onNodeWithTag("now_playing_screen").assertIsDisplayed()
            assertTrue(
                "Cycle $cycle must display title '${expectedTrack.title}'",
                compose.onAllNodesWithText(expectedTrack.title, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )
            assertTrue(
                "Cycle $cycle must display artist '${expectedTrack.artist}'",
                compose.onAllNodesWithText(expectedTrack.artist, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )
            val after = sessionManager.ui9CapturePlaybackPresentation()
            assertEquals("Cycle $cycle track ID mutated on open", before.presentation.currentTrack?.id, after.presentation.currentTrack?.id)
            assertEquals("Cycle $cycle queueIndex mutated on open", before.presentation.queueIndex, after.presentation.queueIndex)
            assertEquals("Cycle $cycle occurrenceId mutated on open", before.presentation.occurrenceId, after.presentation.occurrenceId)
            assertEquals("Cycle $cycle signalQueueEntryId mutated on open", before.signalQueueEntryId, after.signalQueueEntryId)
            assertEquals("Cycle $cycle play/pause mutated on open", before.presentation.isPlaying, after.presentation.isPlaying)

            // Exactly one Back must dismiss NowPlaying and return to the originating tab (no duplicate nav).
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("nav_tab_$tab").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
        }

        // 1. Horizontal drag on mini_player_open must NEVER open NowPlaying.
        compose.onNodeWithTag("mini_player_open").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertTrue(
            "Horizontal drag must not open NowPlaying",
            compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isEmpty(),
        )

        // 2. Transport Play/Pause must toggle playback WITHOUT opening NowPlaying.
        val beforePlayPause = sessionManager.ui9CapturePlaybackPresentation().presentation.isPlaying
        compose.onNodeWithTag("mini_player_play_pause").performClick()
        compose.waitUntil(10_000) {
            sessionManager.ui9CapturePlaybackPresentation().presentation.isPlaying != beforePlayPause
        }
        assertTrue(
            "Play/Pause tap must not open NowPlaying",
            compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isEmpty(),
        )

        // 3. Transport Next from index 0 ([A, B, A]) must advance to B WITHOUT opening NowPlaying.
        // Cycle 35 leaves the queue on realA at index 2 (A#2); wait for a coherent, Next-capable
        // snapshot and idle Compose tree so key(actionIdentity) cannot cancel the tap mid-transition.
        val prevOccurrenceAt2 = sessionManager.ui9CapturePlaybackPresentation().presentation.occurrenceId
        compose.runOnIdle { sessionManager.playQueue(queue, startIndex = 0) }
        compose.waitUntil(15_000) {
            val capture = sessionManager.ui9CapturePlaybackPresentation()
            val pres = capture.presentation
            val target = if (capture.coherent) {
                org.michimusic.mobile.playback.ui9TransportTarget(capture.epoch, pres)
            } else {
                null
            }
            val caps = org.michimusic.mobile.playback.ui9TransportCapabilities(pres, target)
            pres.currentTrack?.id == realA.id &&
                pres.queueIndex == 0 &&
                pres.isPlaying &&
                !pres.occurrenceId.isNullOrBlank() &&
                pres.occurrenceId != prevOccurrenceAt2 &&
                capture.coherent &&
                caps.canNext
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_next").performClick()
        try {
            compose.waitUntil(15_000) {
                val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
                pres.currentTrack?.id == realB.id && pres.queueIndex == 1
            }
        } catch (t: Throwable) {
            val capture = sessionManager.ui9CapturePlaybackPresentation()
            val pres = capture.presentation
            throw AssertionError(
                "Next tap did not advance A#1 -> B: coherent=${capture.coherent} " +
                    "track=${pres.currentTrack?.id} idx=${pres.queueIndex} " +
                    "occ=${pres.occurrenceId} isPlaying=${pres.isPlaying} " +
                    "status=${sessionManager.sessionState.value.statusMessage}",
                t,
            )
        }
        assertTrue(
            "Next tap must not open NowPlaying",
            compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isEmpty(),
        )

        // 4. Seek gesture inside NowPlaying must unconditionally exist, advance position,
        //    and NOT dismiss or duplicate-navigate.
        compose.runOnIdle { sessionManager.playQueue(queue, startIndex = 0) }
        try {
            compose.waitUntil(10_000) {
                val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
                pres.currentTrack?.id == realA.id && pres.queueIndex == 0 && pres.duration >= 5_000L
            }
        } catch (t: Throwable) {
            val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
            throw AssertionError(
                "Seek setup did not load realA with duration>=5s: track=${pres.currentTrack?.id} " +
                    "duration=${pres.duration} pos=${pres.position} playing=${pres.isPlaying}",
                t,
            )
        }
        compose.runOnIdle {
            sessionManager.pause()
            sessionManager.seekTo(0L)
        }
        compose.waitUntil(10_000) {
            val pres = sessionManager.ui9CapturePlaybackPresentation().presentation
            pres.currentTrack?.id == realA.id && !pres.isPlaying && pres.position <= 1_500L
        }
        compose.onNodeWithTag("mini_player_open").performTouchInput { click(Offset(width * 0.55f, height * 0.50f)) }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        // Real horizontal drag scrub (down -> moveTo -> up) on production now_playing_seeker.
        val beforeDragPos = sessionManager.ui9CapturePlaybackPresentation().presentation.position
        compose.onNodeWithTag("now_playing_seeker").assertIsDisplayed().performTouchInput {
            val y = height * 0.50f
            down(Offset(width * 0.15f, y))
            moveTo(Offset(width * 0.35f, y))
            moveTo(Offset(width * 0.55f, y))
            moveTo(Offset(width * 0.70f, y))
            up()
        }
        try {
            compose.waitUntil(10_000) {
                sessionManager.ui9CapturePlaybackPresentation().presentation.position > beforeDragPos + 2_000L
            }
        } catch (t: Throwable) {
            val afterPos = sessionManager.ui9CapturePlaybackPresentation().presentation.position
            throw AssertionError("Drag seek did not advance position (before=$beforeDragPos, after=$afterPos)", t)
        }
        // Resume playback after paused drag seek, then verify it actually advances >2s.
        compose.runOnIdle { sessionManager.play() }
        compose.waitUntil(10_000) {
            sessionManager.ui9CapturePlaybackPresentation().presentation.isPlaying
        }
        val postSeekAnchor = sessionManager.ui9CapturePlaybackPresentation().presentation.position
        compose.waitUntil(10_000) {
            sessionManager.ui9CapturePlaybackPresentation().presentation.position > postSeekAnchor + 2_000L
        }
        compose.waitForIdle()
        compose.onNodeWithTag("now_playing_screen").assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun insertFixture(
        title: String,
        artist: String,
        album: String,
        audio: ByteArray,
    ): Pair<Uri, Track> {
        val tagged = id3(title = title, artist = artist, album = album, audio = audio)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "a04-${UUID.randomUUID()}.mp3")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, stagingFolder)
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(
            MichiTestFixtureCleanup.insertAndRegister(
                context = context,
                ledgerKey = ledgerKey,
                collectionUri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                values = values,
                stagingFolder = stagingFolder,
            ),
        ) { "Failed to atomically insert and register fixture URI in $ledgerKey ledger" }
        context.contentResolver.openFileDescriptor(uri, "rwt")!!.use { pfd ->
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).use {
                it.write(tagged)
                it.flush()
                it.fd.sync()
            }
        }
        values.clear()
        values.put(MediaStore.Audio.Media.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        val track = Track(
            id = "local_${uri.lastPathSegment!!.toLong()}",
            title = title,
            artist = artist,
            album = album,
            duration = 10_000L,
            source = TrackSource.LOCAL,
            sourceId = sourceId,
            filepath = uri.toString(),
        )
        return uri to track
    }

    private fun id3(
        title: String,
        artist: String,
        album: String,
        audio: ByteArray,
    ): ByteArray {
        fun frame(id: String, body: ByteArray): ByteArray =
            id.toByteArray(StandardCharsets.US_ASCII) + byteArrayOf(
                ((body.size ushr 24) and 0xFF).toByte(),
                ((body.size ushr 16) and 0xFF).toByte(),
                ((body.size ushr 8) and 0xFF).toByte(),
                (body.size and 0xFF).toByte(), 0, 0,
            ) + body
        fun textFrame(id: String, value: String): ByteArray =
            frame(id, byteArrayOf(0) + value.toByteArray(StandardCharsets.ISO_8859_1))
        val frames = textFrame("TIT2", title) + textFrame("TPE1", artist) + textFrame("TALB", album)
        val header = ByteArrayOutputStream().apply {
            write("ID3".toByteArray(StandardCharsets.US_ASCII))
            write(byteArrayOf(3, 0, 0))
            write(
                byteArrayOf(
                    ((frames.size ushr 21) and 0x7f).toByte(),
                    ((frames.size ushr 14) and 0x7f).toByte(),
                    ((frames.size ushr 7) and 0x7f).toByte(),
                    (frames.size and 0x7f).toByte(),
                ),
            )
        }.toByteArray()
        return header + frames + audio
    }
}
