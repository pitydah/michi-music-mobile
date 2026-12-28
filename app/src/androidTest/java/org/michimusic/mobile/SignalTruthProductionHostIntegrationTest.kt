package org.michimusic.mobile

import android.animation.ValueAnimator
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.michimusic.core.diagnostics.SignalTruthDiagnosticsExporter
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MichiTestFixtureSession
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.VisualPreferencesRepository
import org.michimusic.player.MichiPlaybackService
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.SignalTruthTracker

/**
 * R4.7 / PHYS-QA01: Production-host integration tests running on the real Koin graph,
 * MainActivity, MichiPlaybackService, PlaybackSessionManager, renderer, MiniPlayer,
 * and NowPlayingScreen (zero mocks).
 */
@RunWith(AndroidJUnit4::class)
class SignalTruthProductionHostIntegrationTest {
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

    private val ledgerKey = "r47_prod_host_uris"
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
        prefsRepo.setSeekerStyle(AeroSeekerStyle.WAVY)
        // Start with reducedMotion=true so Compose navigation through MainActivity/NowPlaying
        // never blocks on the continuous ambient Aero Dynamic Mesh; live motion checks flip it false below.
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

        val wavA = buildStereoSineWav(sampleRate = 48_000, durationSeconds = 30, freqHz = 440.0)
        val wavB = buildStereoSineWav(sampleRate = 48_000, durationSeconds = 30, freqHz = 660.0)
        val (uA, tA) = insertWavFixture("R47 Host Alpha", "R47 Artist", "R47 Album", wavA)
        val (uB, tB) = insertWavFixture("R47 Host Beta", "R47 Artist", "R47 Album", wavB)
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
            (originalPrefs["aero_seeker_style"] as? String)?.let { raw ->
                AeroSeekerStyle.entries.firstOrNull { it.name == raw }?.let(prefsRepo::setSeekerStyle)
            }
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
            runCatching { context.stopService(Intent(context, MichiPlaybackService::class.java)) }
        }
        MichiTestFixtureSession.revokeStagingFolder(stagingFolder)
    }

    private fun awaitScannedTracks(): Pair<Track, Track> {
        val localRepo = GlobalContext.get().get<LocalMediaRepository>()
        var foundA: Track? = null
        var foundB: Track? = null
        compose.waitUntil(30_000) {
            val loaded = runBlocking { localRepo.loadTracks() }
            foundA = loaded.firstOrNull { it.id == trackA.id }
            foundB = loaded.firstOrNull { it.id == trackB.id }
            foundA != null && foundB != null
        }
        return requireNotNull(foundA) to requireNotNull(foundB)
    }

    @Test
    fun r47_productionHostKoinServiceReceivesRealPostDspMetrologyAndSurvivesRecreate() {
        val koinTracker = GlobalContext.get().get<SignalTruthTracker>()
        assertSame(
            "PlayerDependencies.signalTruthTracker must be the Koin singleton",
            koinTracker,
            PlayerDependencies.signalTruthTracker,
        )

        val (realA, realB) = awaitScannedTracks()
        val sessionManager = GlobalContext.get().get<PlaybackSessionManager>()
        compose.runOnIdle { sessionManager.playQueue(listOf(realA, realB), startIndex = 0) }

        // Wait for real MichiPlaybackService + renderer + post-DSP PCM receipts (NOT synthetic unit input).
        compose.waitUntil(25_000) {
            val obs = koinTracker.observation.value
            obs.dspStatus.postDspPcmObserved &&
                obs.dspStatus.postDspFramesProcessed > 0L &&
                obs.dspStatus.postDspTruePeakLevelState == SignalLevelState.VALOR_FINITO
        }
        val firstObs = koinTracker.observation.value
        assertTrue("Expected positive post-DSP frames", firstObs.dspStatus.postDspFramesProcessed > 0L)
        assertTrue(
            "Expected finite True Peak dBTP",
            firstObs.dspStatus.postDspTruePeakSegmentDbtp?.isFinite() == true ||
                firstObs.dspStatus.postDspTruePeakWindowDbtp?.isFinite() == true,
        )

        // R45-AUD05: Mid-export track/occurrence change must fail closed and return null.
        val occBefore = PlayerDependencies.playbackEvidenceOccurrence.value
        val rejected = SignalTruthDiagnosticsExporter.createLocalReportIfStable(
            observation = firstObs,
            nowElapsedMs = android.os.SystemClock.elapsedRealtime(),
            visibleQueueEntryId = occBefore.queueEntryId,
            visibleTrackId = firstObs.trackIdentity,
            visibleSourceId = firstObs.trackSourceId,
            occurrenceBefore = occBefore,
            readCurrentOccurrence = {
                SignalTruthPlaybackOccurrence(
                    sessionId = occBefore.sessionId,
                    mediaEpoch = occBefore.mediaEpoch + 1L,
                    queueEntryId = "q-changed",
                    trackId = realB.id,
                    sourceId = realB.sourceId,
                )
            },
        )
        assertNull("Export must return null when occurrence changes mid-capture", rejected)

        // Pause, seek, and advance to Track B.
        compose.runOnIdle { sessionManager.pause() }
        compose.waitUntil(10_000) { !sessionManager.ui9CapturePlaybackPresentation().presentation.isPlaying }
        compose.runOnIdle { sessionManager.skipNext() }
        compose.runOnIdle { sessionManager.play() }
        compose.waitUntil(25_000) {
            val obs = koinTracker.observation.value
            obs.trackIdentity == realB.id &&
                obs.dspStatus.postDspPcmObserved &&
                obs.dspStatus.postDspFramesProcessed > 0L
        }

        // Stop service and restart playback to verify detach/reattach keeps live metrology intact.
        context.stopService(Intent(context, MichiPlaybackService::class.java))
        Thread.sleep(500L)
        compose.runOnIdle { sessionManager.playQueue(listOf(realA), startIndex = 0) }
        compose.waitUntil(30_000) {
            val obs = koinTracker.observation.value
            obs.trackIdentity == realA.id &&
                obs.dspStatus.postDspPcmObserved &&
                obs.dspStatus.postDspFramesProcessed > 0L &&
                obs.dspStatus.postDspTruePeakLevelState == SignalLevelState.VALOR_FINITO
        }
    }

    private fun awaitPlayingState(
        sessionManager: PlaybackSessionManager,
        expected: Boolean,
        timeoutMs: Long = 10_000L,
    ) {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (sessionManager.ui9CapturePlaybackPresentation().presentation.isPlaying == expected) return
            Thread.sleep(50L)
        }
        assertEquals(
            "Timed out waiting for isPlaying=$expected",
            expected,
            sessionManager.ui9CapturePlaybackPresentation().presentation.isPlaying,
        )
    }

    private fun captureSeeker(): Bitmap =
        compose.onNodeWithTag("now_playing_seeker").captureToImage().asAndroidBitmap()

    @Test
    fun r47_productionNowPlayingHostWavyStaticAndCrestTravel() {
        val (realA, _) = awaitScannedTracks()
        val sessionManager = GlobalContext.get().get<PlaybackSessionManager>()
        compose.runOnIdle { sessionManager.playQueue(listOf(realA), startIndex = 0) }
        compose.waitUntil(25_000) {
            compose.onAllNodesWithTag("mini_player_open").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("now_playing_seeker").fetchSemanticsNodes().isNotEmpty()
        }

        // Pause and seek to 50% (15 s of 30 s) so ROI [12%..40%] sits strictly inside the played sine wave.
        compose.runOnIdle {
            sessionManager.pause()
            sessionManager.seekTo(15_000L)
        }
        awaitPlayingState(sessionManager, expected = false)
        compose.waitForIdle()
        val hasSignalFooter = compose.onAllNodesWithTag("m60_now_playing_signal_footer")
            .fetchSemanticsNodes().isNotEmpty()

        compose.mainClock.autoAdvance = false
        try {
            // 1a. Paused + reducedMotion=true -> completely static (always runs, incl. CI).
            compose.mainClock.advanceTimeBy(64L)
            val pausedRmA = captureSeeker()
            compose.mainClock.advanceTimeBy(400L)
            val pausedRmB = captureSeeker()
            val pausedRmDiff = interiorDiff(pausedRmA, pausedRmB)
            assertEquals("Paused NowPlaying Wavy with reducedMotion=true must stay static", 0, pausedRmDiff)

            // 1b. Paused + reducedMotion=false -> crest x-position stays frozen (immune to ambient mesh behind seeker).
            compose.runOnUiThread { prefsRepo.setReducedMotion(false) }
            compose.mainClock.advanceTimeBy(128L)
            val pausedA = captureSeeker()
            compose.mainClock.advanceTimeBy(400L)
            val pausedB = captureSeeker()
            val pCrestA = interiorCrestCenterX(pausedA)
            val pCrestB = interiorCrestCenterX(pausedB)
            val pausedCrestShift = if (pCrestA >= 0f && pCrestB >= 0f) abs(pCrestB - pCrestA) else 0f
            assertTrue(
                "Paused NowPlaying Wavy crest must remain frozen (< 1 px), got $pausedCrestShift (a=$pCrestA, b=$pCrestB)",
                pausedCrestShift < 1.0f,
            )

            // Positive crest travel check requires system animators enabled.
            val animScale = runCatching {
                android.provider.Settings.Global.getFloat(
                    context.contentResolver,
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                )
            }.getOrDefault(1f)
            val animatorsEnabled = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
            assumeTrue(
                "Requires system animator_duration_scale > 0 and ValueAnimator.areAnimatorsEnabled()",
                animScale > 0f && animatorsEnabled,
            )

            // 2. Playing with animations enabled -> crest travel inside single-wavelength band [14%..27%].
            compose.runOnUiThread { sessionManager.play() }
            awaitPlayingState(sessionManager, expected = true)
            compose.mainClock.advanceTimeBy(128L)
            val f0 = captureSeeker()
            compose.mainClock.advanceTimeBy(300L)
            val f1 = captureSeeker()
            val playingDiff = interiorDiff(f0, f1)
            val crest0 = interiorCrestCenterX(f0)
            val crest1 = interiorCrestCenterX(f1)
            val playingCrestShift = if (crest0 >= 0f && crest1 >= 0f) abs(crest1 - crest0) else 0f
            assertTrue("Expected NowPlaying Wavy interior diff > 20, got $playingDiff", playingDiff > 20)
            assertTrue(
                "Expected NowPlaying Wavy horizontal crest shift >= 2 px, got $playingCrestShift (c0=$crest0, c1=$crest1)",
                playingCrestShift >= 2f,
            )

            // 3. Open & close Signal Truth modal sheet (or return from MiniPlayer) -> crest travel resumes.
            if (hasSignalFooter) {
                compose.onNodeWithTag("m60_now_playing_signal_footer")
                    .performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.25f, height * 0.5f)) }
                compose.mainClock.advanceTimeBy(300L)
                val closeNodes = compose.onAllNodesWithTag("signal_truth_close").fetchSemanticsNodes()
                if (closeNodes.isNotEmpty()) {
                    compose.onNodeWithTag("signal_truth_close").performClick()
                    compose.mainClock.advanceTimeBy(250L)
                } else if (compose.onAllNodesWithTag("now_playing_seeker").fetchSemanticsNodes().isEmpty()) {
                    compose.onNodeWithTag("mini_player_open").performClick()
                    compose.mainClock.advanceTimeBy(250L)
                }
            }
            val r0 = captureSeeker()
            compose.mainClock.advanceTimeBy(300L)
            val r1 = captureSeeker()
            val resumedDiff = interiorDiff(r0, r1)
            val rCrest0 = interiorCrestCenterX(r0)
            val rCrest1 = interiorCrestCenterX(r1)
            val resumedCrestShift = if (rCrest0 >= 0f && rCrest1 >= 0f) abs(rCrest1 - rCrest0) else 0f
            assertTrue("Expected resumed NowPlaying Wavy interior diff > 20, got $resumedDiff", resumedDiff > 20)
            assertTrue(
                "Expected resumed NowPlaying Wavy crest shift >= 2 px, got $resumedCrestShift (c0=$rCrest0, c1=$rCrest1)",
                resumedCrestShift >= 2f,
            )

            // 4. Dynamic reducedMotion=true while playing must freeze the interior band.
            compose.runOnUiThread { prefsRepo.setReducedMotion(true) }
            compose.mainClock.advanceTimeBy(128L)
            val rm0 = captureSeeker()
            compose.mainClock.advanceTimeBy(400L)
            val rm1 = captureSeeker()
            val reducedDiff = interiorDiff(rm0, rm1)
            assertEquals("reducedMotion=true must freeze NowPlaying Wavy", 0, reducedDiff)

            android.util.Log.i(
                "R47_HOST_WAVY",
                "pausedRm=$pausedRmDiff pausedCrestShiftPx=$pausedCrestShift playingDiff=$playingDiff playingCrestShiftPx=$playingCrestShift resumedDiff=$resumedDiff resumedCrestShiftPx=$resumedCrestShift reducedMotion=$reducedDiff",
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun interiorDiff(a: Bitmap, b: Bitmap): Int {
        val x0 = (a.width * 0.12f).toInt().coerceIn(0, a.width - 1)
        val x1 = (a.width * 0.40f).toInt().coerceIn(x0 + 1, a.width)
        var diff = 0
        for (y in 0 until minOf(a.height, b.height)) {
            for (x in x0 until x1) {
                val p1 = a.getPixel(x, y)
                val p2 = b.getPixel(x, y)
                if (abs(android.graphics.Color.red(p1) - android.graphics.Color.red(p2)) > 4 ||
                    abs(android.graphics.Color.green(p1) - android.graphics.Color.green(p2)) > 4 ||
                    abs(android.graphics.Color.blue(p1) - android.graphics.Color.blue(p2)) > 4
                ) {
                    diff++
                }
            }
        }
        return diff
    }

    /**
     * Tracks the single highest-chroma played-wave crest peak inside a ~1-wavelength
     * interior slice [14%..27%] (excluding left endpoint, thumb at 50%, and right tail)
     * so horizontal crest travel (~18–22 px per 300 ms) is measured cleanly without
     * averaging multiple symmetric crests or ambient background mesh.
     */
    private fun interiorCrestCenterX(bmp: Bitmap): Float {
        val x0 = (bmp.width * 0.14f).toInt().coerceIn(0, bmp.width - 1)
        val x1 = (bmp.width * 0.27f).toInt().coerceIn(x0 + 1, bmp.width)
        val yTop = (bmp.height * 0.15f).toInt().coerceIn(0, bmp.height - 1)
        val yMid = (bmp.height * 0.50f).toInt().coerceIn(yTop + 1, bmp.height)
        var bestY = yMid
        var peakXs = 0.0
        var peakCount = 0
        for (x in x0 until x1) {
            var colTopWaveY = -1
            for (y in yTop until yMid) {
                val px = bmp.getPixel(x, y)
                val r = android.graphics.Color.red(px)
                val g = android.graphics.Color.green(px)
                val b = android.graphics.Color.blue(px)
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                if (luma > 110.0) {
                    colTopWaveY = y
                    break
                }
            }
            if (colTopWaveY >= 0) {
                when {
                    colTopWaveY < bestY -> {
                        bestY = colTopWaveY
                        peakXs = x.toDouble()
                        peakCount = 1
                    }
                    colTopWaveY == bestY -> {
                        peakXs += x.toDouble()
                        peakCount++
                    }
                }
            }
        }
        return if (peakCount > 0) (peakXs / peakCount).toFloat() else -1f
    }

    private fun insertWavFixture(
        title: String,
        artist: String,
        album: String,
        wavBytes: ByteArray,
    ): Pair<Uri, Track> {
        val unique = UUID.randomUUID().toString().take(8)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "r47_${unique}.wav")
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/x-wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, stagingFolder)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(
            MichiTestFixtureCleanup.insertAndRegister(
                context = context,
                ledgerKey = ledgerKey,
                collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                values = values,
                stagingFolder = stagingFolder,
            ),
        ) { "Failed to insert WAV fixture in $ledgerKey" }
        context.contentResolver.openFileDescriptor(uri, "rwt")!!.use { pfd ->
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).use {
                it.write(wavBytes)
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
            duration = 30_000L,
            format = "wav",
            sampleRate = 48_000,
            channels = 2,
            source = TrackSource.LOCAL,
            sourceId = sourceId,
            filepath = uri.toString(),
        )
        return uri to track
    }

    private fun buildStereoSineWav(sampleRate: Int, durationSeconds: Int, freqHz: Double): ByteArray {
        val numSamples = sampleRate * durationSeconds
        val dataSize = numSamples * 2 * 2 // stereo 16-bit
        val out = ByteArrayOutputStream(44 + dataSize)
        fun leInt(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
        }
        fun leShort(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
        }
        out.write("RIFF".toByteArray(StandardCharsets.US_ASCII))
        leInt(36 + dataSize)
        out.write("WAVEfmt ".toByteArray(StandardCharsets.US_ASCII))
        leInt(16); leShort(1); leShort(2); leInt(sampleRate)
        leInt(sampleRate * 4); leShort(4); leShort(16)
        out.write("data".toByteArray(StandardCharsets.US_ASCII))
        leInt(dataSize)
        val amp = 0.25 * 32767.0
        for (i in 0 until numSamples) {
            val s = (amp * sin(2.0 * PI * freqHz * i / sampleRate)).toInt().coerceIn(-32768, 32767)
            leShort(s); leShort(s)
        }
        return out.toByteArray()
    }
}
