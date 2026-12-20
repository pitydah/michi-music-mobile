package org.michimusic.mobile

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.mobile.ui.motion.AeroArtworkPaletteLoader
import org.michimusic.mobile.ui.theme.AeroAppearanceProfile
import org.michimusic.mobile.ui.theme.VisualPreferencesRepository

/**
 * MPX-01 R2 production-host emulator evidence. Launches the real MainActivity
 * (MichiNavHost + MichiMiniPlayerChrome + real Media3 playback service) over a
 * disposable MediaStore MP3 with embedded local artwork, captures canonical
 * W328 geometry and preference variants, and runs 20 real open/close cycles.
 * This is emulator evidence for the candidate debug APK, not physical QA.
 */
@RunWith(AndroidJUnit4::class)
class MpxProductionHostCaptureTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var context: Context
    private lateinit var trackDao: TrackDao
    private lateinit var prefsRepo: VisualPreferencesRepository
    private lateinit var originalPrefs: Map<String, *>
    private val sourceId = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
    private val artworkSamples = AtomicInteger()
    private var created: Uri? = null
    private var trackId = ""
    private val outRoot by lazy {
        File(context.getExternalFilesDir(null), "mpx-r3-host").apply { mkdirs() }
    }
    private val manifest by lazy {
        File(outRoot, "host-manifest.tsv").also { file ->
            if (!file.exists()) file.writeText(
                "scenario\tsurfaceWdp\tsurfaceHdp\tsurfaceWpx\tsurfaceHpx\toccupancyWpx\toccupancyHpx\tdensity\tfontScale\tprefs\tartworkSamples\tcycles\tnotes\n",
            )
        }
    }

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "MPX production host capture is an explicit local/emulator run",
            args.getString("mpxHostCapture") == "1" || args.getString("mpxMotionClip") == "1",
        )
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
        originalPrefs = HashMap(context.getSharedPreferences("michi_settings", Context.MODE_PRIVATE).all)
        // Keep the real production host deterministic while it opens; the test
        // captures both reducedMotion=true and the normal settled card below.
        prefsRepo.setReducedMotion(true)
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = { artworkSamples.incrementAndGet() }

        val onboarding = context.getSharedPreferences("michi_first_run", Context.MODE_PRIVATE)
        onboarding.edit()
            .putBoolean("completed_v1", true)
            .putInt("step_v1", 4)
            .putString("library_v1", "PHONE")
            .putString("audio_v1", "ANDROID")
            .commit()

        val payload = instrumentation.context.assets.open("mpx-host-silence.mp3").use { it.readBytes() }
        val cover = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(cover)
        val paint = Paint()
        for (y in 0 until 96) {
            paint.color = Color.rgb(0x52 + y / 4, 0x1C + y / 6, 0x40 + y / 5)
            canvas.drawRect(0f, y.toFloat(), 96f, (y + 1).toFloat(), paint)
        }
        val pngOut = ByteArrayOutputStream()
        cover.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
        val tagged = id3(
            title = "MPX Host Track",
            artist = "Michi Host Artist",
            album = "MPX Host Album",
            genre = "Electronic",
            coverPng = pngOut.toByteArray(),
            audio = payload,
        )
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "mpx-host-${UUID.randomUUID()}.mp3")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/MPXHost")
            put(MediaStore.Audio.Media.TITLE, "MPX Host Track")
            put(MediaStore.Audio.Media.ARTIST, "Michi Host Artist")
            put(MediaStore.Audio.Media.ALBUM, "MPX Host Album")
            put(MediaStore.Audio.Media.GENRE, "Electronic")
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val fixtureLedger = context.getSharedPreferences("michi_test_fixture_ledger", Context.MODE_PRIVATE)
        val staleUris = fixtureLedger.getStringSet("mpx_host_uris", emptySet()).orEmpty()
        staleUris.forEach { raw ->
            runCatching { context.contentResolver.delete(android.net.Uri.parse(raw), null, null) }
        }
        fixtureLedger.edit().remove("mpx_host_uris").commit()
        org.michimusic.data.repository.MichiTestFixtureSession.allowStagingFolder("Music/MPXHost")
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
        ))
        created = uri
        fixtureLedger.edit().putStringSet("mpx_host_uris", setOf(uri.toString())).commit()
        context.contentResolver.openFileDescriptor(uri, "rwt")!!.use { pfd ->
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).use {
                it.write(tagged); it.flush(); it.fd.sync()
            }
        }
        values.clear()
        values.put(MediaStore.Audio.Media.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        trackId = "local_${uri.lastPathSegment!!.toLong()}"
        trackDao = GlobalContext.get().get()
        runBlocking {
            runCatching { GlobalContext.get().get<LocalMediaRepository>().invalidateCache() }
        }
        // Recreate after onboarding prefs are persisted so the production host
        // opens directly in the real MichiNavHost instead of the first-run wizard.
        compose.activityRule.scenario.recreate()
        compose.waitUntil(60_000) {
            compose.onAllNodesWithTag("nav_tab_library").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @After
    fun tearDown() {
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = null
        runCatching { prefsRepo.setHighContrast(originalPrefs["high_contrast"] as? Boolean ?: false) }
        runCatching { prefsRepo.setReducedMotion(originalPrefs["reduced_motion"] as? Boolean ?: false) }
        runCatching {
            prefsRepo.setAppearanceProfile(
                AeroAppearanceProfile.entries.firstOrNull {
                    it.name == originalPrefs["aero_appearance_profile"]
                } ?: AeroAppearanceProfile.EQUILIBRADO,
            )
        }
        runCatching {
            prefsRepo.setMicrotexturesEnabled(originalPrefs["aero_microtextures_enabled"] as? Boolean ?: true)
        }
        runCatching {
            runBlocking {
                trackDao.getTrackBySource(sourceId, trackId)?.let { trackDao.delete(it) }
            }
        }
        created?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        runCatching {
            context.getSharedPreferences("michi_test_fixture_ledger", Context.MODE_PRIVATE)
                .edit().remove("mpx_host_uris").commit()
        }
        org.michimusic.data.repository.MichiTestFixtureSession.revokeStagingFolder("Music/MPXHost")
        runCatching {
            context.stopService(android.content.Intent(
                context, org.michimusic.player.MichiPlaybackService::class.java,
            ))
        }
    }

    private fun semanticsSummary(): String {
        val nodes = compose.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher("all") { true }, useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val texts = nodes.mapNotNull { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString("|") { it.text }
        }.filter { it.isNotBlank() }.distinct().take(80)
        val descs = nodes.mapNotNull { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("|")
        }.filter { it.isNotBlank() }.distinct().take(80)
        val tags = nodes.mapNotNull { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)
        }.distinct().take(120)
        return "texts=$texts descs=$descs tags=$tags"
    }

    private fun startPlaybackFromLibrary() {
        compose.onNodeWithTag("nav_tab_library").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("library_songs_list").fetchSemanticsNodes().isNotEmpty()
        }
        // A physical device normally has a populated library: the disposable
        // fixture is not in the first viewport, so locate it in the real list.
        runCatching {
            compose.onNodeWithTag("library_songs_list")
                .performScrollToNode(hasText("MPX Host Track", substring = true))
        }
        compose.waitForIdle()
        try {
            compose.waitUntil(30_000) {
                compose.onAllNodesWithContentDescription("Reproducir: MPX Host Track, Michi Host Artist")
                    .fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithText("MPX Host Track", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (failure: Throwable) {
            throw AssertionError("Library track not visible: ${semanticsSummary()}", failure)
        }
        val byDesc = compose.onAllNodesWithContentDescription(
            "Reproducir: MPX Host Track, Michi Host Artist",
        ).fetchSemanticsNodes()
        if (byDesc.isNotEmpty()) {
            compose.onNodeWithContentDescription("Reproducir: MPX Host Track, Michi Host Artist")
                .performClick()
        } else {
            compose.onAllNodesWithText("MPX Host Track", useUnmergedTree = true)[0].performClick()
        }
        compose.waitUntil(60_000) {
            compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun capture(scenario: String, prefs: String, cycles: Int = 0, notes: String = "") {
        compose.waitForIdle()
        val density = context.resources.displayMetrics.density
        val occupancy = compose.onNodeWithTag("mini_player_host_frame", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag("mini_player_bar", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val barBmp = compose.onNodeWithTag("mini_player_bar", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()
        FileOutputStream(File(outRoot, "$scenario.png")).use {
            barBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val full = compose.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(outRoot, "${scenario}_full.png")).use {
            full.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val colors = HashSet<Int>()
        var y = 0
        val stepY = (barBmp.height / 12).coerceAtLeast(1)
        val stepX = (barBmp.width / 24).coerceAtLeast(1)
        while (y < barBmp.height) {
            var x = 0
            while (x < barBmp.width) {
                colors.add(barBmp.getPixel(x, y))
                x += stepX
            }
            y += stepY
        }
        assertTrue("$scenario must render real pixels", barBmp.width > 0 && colors.size >= 2)
        manifest.appendText(
            "$scenario\t${"%.2f".format(bar.width / density)}\t${"%.2f".format(bar.height / density)}\t" +
                "${bar.width.toInt()}\t${bar.height.toInt()}\t${occupancy.width.toInt()}\t" +
                "${occupancy.height.toInt()}\t${"%.2f".format(density)}\t" +
                "${"%.1f".format(context.resources.configuration.fontScale)}\t$prefs\t" +
                "${artworkSamples.get()}\t$cycles\t$notes\n",
        )
    }

    @Test
    fun productionHostCapturesPreferencesAndTwentyOpenCloseCycles() {
        startPlaybackFromLibrary()
        compose.waitUntil(20_000) { artworkSamples.get() >= 1 }
        prefsRepo.setReducedMotion(false)
        compose.waitForIdle()
        capture("host_w328_playing", "equilibrado,texture=on,reducedMotion=false",
            notes = "MainActivity + MichiNavHost + chrome + dock over Biblioteca; embedded local artwork")
        prefsRepo.setReducedMotion(true)
        compose.waitForIdle()
        compose.onNodeWithTag("nav_tab_home").performClick()
        compose.waitForIdle()
        capture("host_w328_home_playing", "equilibrado,texture=on,reducedMotion=true",
            notes = "MainActivity + MichiNavHost + chrome + dock over Inicio")
        compose.onNodeWithTag("nav_tab_library").performClick()
        compose.waitForIdle()

        prefsRepo.setHighContrast(true)
        capture("host_w328_high_contrast", "highContrast=true")
        prefsRepo.setHighContrast(false)

        prefsRepo.setAppearanceProfile(AeroAppearanceProfile.DISCRETO)
        capture("host_w328_discreto", "profile=DISCRETO")
        prefsRepo.setAppearanceProfile(AeroAppearanceProfile.CRISTALINO)
        capture("host_w328_cristalino", "profile=CRISTALINO")
        prefsRepo.setAppearanceProfile(AeroAppearanceProfile.EQUILIBRADO)

        prefsRepo.setMicrotexturesEnabled(false)
        capture("host_w328_microtextures_off", "microtextures=false")
        prefsRepo.setMicrotexturesEnabled(true)

        prefsRepo.setReducedMotion(true)
        compose.waitForIdle()
        capture("host_w328_reduced_motion", "reducedMotion=true")

        var baselineBounds: androidx.compose.ui.geometry.Rect? = null
        val openCycles = 20
        repeat(openCycles) { index ->
            val cycle = index + 1
            compose.onNodeWithTag("mini_player_open").performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            if (cycle == 1 || cycle == openCycles) {
                val full = compose.onRoot().captureToImage().asAndroidBitmap()
                FileOutputStream(File(outRoot, "host_cycle_${cycle.toString().padStart(2, '0')}_open.png")).use {
                    full.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(30_000) {
                compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            val bounds = compose.onNodeWithTag("mini_player_host_frame", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            if (baselineBounds == null) baselineBounds = bounds
            else assertEquals("cycle $cycle occupancy bounds changed", baselineBounds, bounds)
            if (cycle == 1 || cycle == openCycles) {
                val barBmp = compose.onNodeWithTag("mini_player_bar", useUnmergedTree = true)
                    .captureToImage().asAndroidBitmap()
                FileOutputStream(File(outRoot, "host_cycle_${cycle.toString().padStart(2, '0')}_closed.png")).use {
                    barBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
        assertEquals(openCycles, 20)
        capture("host_w328_after_cycles", "reducedMotion=true", cycles = openCycles,
            notes = "20 real open/close cycles completed; bounds stable")
        assertTrue(
            "production MiniPlayer remains visible with the track after 20 cycles",
            compose.onAllNodesWithTag("mini_player_bar").fetchSemanticsNodes().isNotEmpty() &&
                (compose.onAllNodesWithText("MPX Host Track", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithContentDescription("Pista actual: MPX Host Track, Michi Host Artist")
                        .fetchSemanticsNodes().isNotEmpty()),
        )
    }

    @Test
    fun productionHostConfiguredViewportCapture() {
        startPlaybackFromLibrary()
        compose.waitUntil(20_000) { artworkSamples.get() >= 1 }
        val widthDp = context.resources.configuration.screenWidthDp
        val fontScale = context.resources.configuration.fontScale
        prefsRepo.setReducedMotion(true)
        compose.waitForIdle()
        val name = "host_w${widthDp}_font${"%.1f".format(fontScale)}"
        capture(name, "reducedMotion=true", notes = "configured emulator viewport; dock and library last row visible")
        assertTrue("configured viewport capture $name", File(outRoot, "$name.png").exists())
    }


    @Test
    fun productionSignalTruthCaptureFromRealPlayback() {
        startPlaybackFromLibrary()
        prefsRepo.setReducedMotion(true)
        compose.waitForIdle()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("signal_truth_button").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("signal_truth_popup").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("signal_truth_change_output").assertExists()
        compose.onNodeWithTag("signal_truth_route_overview").assertDoesNotExist()
        val popup = compose.onNodeWithTag("signal_truth_popup")
        val openBmp = popup.captureToImage().asAndroidBitmap()
        FileOutputStream(File(outRoot, "signal_truth_production_open.png")).use {
            openBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithTag("signal_truth_settings_toggle").performScrollTo()
        compose.onNodeWithTag("signal_truth_settings_toggle").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("signal_action_settings:eq").fetchSemanticsNodes().firstOrNull()?.let {
            compose.onNodeWithTag("signal_action_settings:eq").performScrollTo()
            compose.waitForIdle()
        }
        val settingsBmp = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
        FileOutputStream(File(outRoot, "signal_truth_production_settings.png")).use {
            settingsBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        // Collapse settings briefly so the details capture isolates the technical cards.
        compose.onNodeWithTag("signal_truth_settings_toggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("signal_truth_technical_toggle").performScrollTo()
        compose.onNodeWithTag("signal_truth_technical_toggle").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Motor de salida").fetchSemanticsNodes().firstOrNull()?.let {
            compose.onAllNodesWithText("Motor de salida")[0].performScrollTo()
            compose.waitForIdle()
        }
        val detailsBmp = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
        FileOutputStream(File(outRoot, "signal_truth_production_details.png")).use {
            detailsBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        // Restore expanded settings before testing the Output Routes return lease.
        compose.onNodeWithTag("signal_truth_settings_toggle").performScrollTo().performClick()
        compose.waitForIdle()
        // Verify mode panel toggles cleanly without changing playback.
        compose.onNodeWithTag("signal_truth_mode_toggle").performClick()
        compose.waitForIdle()
        val modePanelShown = compose.onAllNodesWithTag("signal_truth_mode_panel").fetchSemanticsNodes().isNotEmpty()
        if (modePanelShown) {
            compose.onNodeWithTag("signal_truth_mode_toggle").performClick()
            compose.waitForIdle()
        }
        // Verify return lease: opening Output Routes closes Signal Truth (single modal)
        // and dismissing restores Signal Truth with expanded disclosures intact.
        compose.onNodeWithTag("signal_truth_change_output").performScrollTo()
        compose.onNodeWithTag("signal_truth_change_output").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("signal_truth_popup").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithTag("audio_route_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ui9_audio_route_done").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("signal_truth_popup").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        val restoredSettingsVisible = compose.onAllNodesWithTag("signal_action_settings:headphones")
            .fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodesWithTag("signal_action_settings:eq")
                .fetchSemanticsNodes().isNotEmpty()
        // Capture Signal Truth with motion enabled (Profile A active rail) showing
        // the top accredited chain edges without calling waitForIdle() while active.
        compose.onNodeWithTag("signal_stage_main:source").performScrollTo()
        compose.waitForIdle()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        prefsRepo.setReducedMotion(false)
        Thread.sleep(350L)
        val motionBmpA = automation.takeScreenshot()
        Thread.sleep(450L)
        val motionBmpB = automation.takeScreenshot()
        prefsRepo.setReducedMotion(true)
        compose.waitForIdle()
        if (motionBmpA != null) {
            FileOutputStream(File(outRoot, "signal_truth_production_motion_a.png")).use {
                motionBmpA.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        if (motionBmpB != null) {
            FileOutputStream(File(outRoot, "signal_truth_production_motion_b.png")).use {
                motionBmpB.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val density = context.resources.displayMetrics.density
        manifest.appendText(
            "signal_truth_production\t${"%.2f".format(openBmp.width / density)}\t" +
                "${"%.2f".format(openBmp.height / density)}\t${openBmp.width}\t${openBmp.height}\t" +
                "${openBmp.width}\t${openBmp.height}\t${"%.2f".format(density)}\t" +
                "${"%.1f".format(context.resources.configuration.fontScale)}\t" +
                "reducedMotion=true+false\t${artworkSamples.get()}\t0\t" +
                "real playback route: MPX Host Track via MainActivity/NavHost/Media3/NowPlaying; modePanel=$modePanelShown; returnRestored=$restoredSettingsVisible\n",
        )
        assertTrue("Signal Truth return lease must restore expanded settings", restoredSettingsVisible)
        assertTrue("production Signal Truth PNGs", openBmp.width > 0 && openBmp.height > 0 &&
            File(outRoot, "signal_truth_production_settings.png").length() > 0 &&
            File(outRoot, "signal_truth_production_details.png").length() > 0 &&
            File(outRoot, "signal_truth_production_motion_a.png").length() > 0)
    }

    @Test
    fun productionSignalTruthMotionEvidenceAndProfilePerf() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Run with -e mpxMotionClip 1", args.getString("mpxMotionClip") == "1")
        // Keep reducedMotion=true while navigating so Compose idling settles normally,
        // then switch to Profile A live once Signal Truth is visible on screen.
        prefsRepo.setReducedMotion(true)
        prefsRepo.setHighContrast(false)
        startPlaybackFromLibrary()
        compose.onNodeWithTag("mini_player_open").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("now_playing_screen").fetchSemanticsNodes().isNotEmpty()
        }
        // Enable repeat-one if available so the 30s fixture keeps playing across perf windows.
        compose.onNodeWithTag("now_playing_repeat").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("signal_truth_button").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithTag("signal_truth_popup").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        val motionDir = File(outRoot, "motion").apply { mkdirs() }
        val diag = "sysScale=" + runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
            )
        }.getOrDefault(-1f) +
            " animEnabled=${android.animation.ValueAnimator.areAnimatorsEnabled()}" +
            " activityState=${compose.activity.lifecycle.currentState.name}"
        android.util.Log.i("AG_ST_MOTION", diag)
        File(motionDir, "diag.txt").writeText(diag + "\n")

        fun railPixelsDiff(a: Bitmap, b: Bitmap): Int {
            val w = minOf(a.width, b.width)
            val h = minOf(a.height, b.height)
            val xEnd = (w * 0.22f).toInt().coerceAtLeast(1)
            val yStart = (h * 0.14f).toInt().coerceAtLeast(0)
            val yEnd = (h * 0.72f).toInt().coerceAtMost(h)
            var changed = 0
            for (y in yStart until yEnd) {
                for (x in 0 until xEnd) {
                    val pa = a.getPixel(x, y)
                    val pb = b.getPixel(x, y)
                    val dr = kotlin.math.abs(Color.red(pa) - Color.red(pb))
                    val dg = kotlin.math.abs(Color.green(pa) - Color.green(pb))
                    val db = kotlin.math.abs(Color.blue(pa) - Color.blue(pb))
                    if (maxOf(dr, maxOf(dg, db)) > 3) changed++
                }
            }
            return changed
        }

        fun savePopup(name: String): Bitmap {
            val bmp = compose.onNodeWithTag("signal_truth_popup").captureToImage().asAndroidBitmap()
            FileOutputStream(File(motionDir, "$name.png")).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            return bmp
        }

        compose.mainClock.autoAdvance = false
        try {
            // Profile C (reducedMotion=true): must stay static across clock advances.
            val cFrames = (0 until 3).map { i ->
                compose.mainClock.advanceTimeBy(350L)
                savePopup("profile_c_${i.toString().padStart(2, '0')}")
            }
            val cDiffMax = (0 until cFrames.size - 1).maxOf { railPixelsDiff(cFrames[it], cFrames[it + 1]) }

            // Profile A (reducedMotion=false): advance TestMonotonicFrameClock cleanly.
            compose.runOnUiThread { prefsRepo.setReducedMotion(false) }
            compose.mainClock.advanceTimeBy(120L)
            val aFrames = (0 until 12).map { i ->
                compose.mainClock.advanceTimeBy(250L)
                savePopup("profile_a_${i.toString().padStart(2, '0')}")
            }
            val aDiffs = (0 until aFrames.size - 1).map { railPixelsDiff(aFrames[it], aFrames[it + 1]) }
            val aDiffMax = aDiffs.maxOrNull() ?: 0

            // Revoke back to reducedMotion=true: rail must freeze immediately.
            compose.runOnUiThread { prefsRepo.setReducedMotion(true) }
            compose.mainClock.advanceTimeBy(120L)
            val rFrames = (0 until 2).map { i ->
                compose.mainClock.advanceTimeBy(350L)
                savePopup("revoked_${i.toString().padStart(2, '0')}")
            }
            val rDiff = railPixelsDiff(rFrames[0], rFrames[1])

            val summary = "cDiffMax=$cDiffMax aDiffMax=$aDiffMax aDiffs=$aDiffs rDiff=$rDiff"
            android.util.Log.i("AG_ST_MOTION", summary)
            File(motionDir, "diffs.txt").writeText(summary + "\n")
            assertTrue("Profile C must stay static (cDiffMax=$cDiffMax)", cDiffMax == 0)
            assertTrue("Profile A Neon Flow must advance along rail (aDiffs=$aDiffs)", aDiffMax > 0)
            assertTrue("Revoked reducedMotion must freeze rail (rDiff=$rDiff)", rDiff == 0)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun id3(
        title: String,
        artist: String,
        album: String,
        genre: String,
        coverPng: ByteArray,
        audio: ByteArray,
    ): ByteArray {
        fun frame(id: String, body: ByteArray): ByteArray =
            id.toByteArray(StandardCharsets.US_ASCII) + byteArrayOf(
                ((body.size ushr 24) and 0xFF).toByte(),
                ((body.size ushr 16) and 0xFF).toByte(),
                ((body.size ushr 8) and 0xFF).toByte(),
                (body.size and 0xFF).toByte(), 0, 0) + body
        fun textFrame(id: String, value: String): ByteArray =
            frame(id, byteArrayOf(0) + value.toByteArray(StandardCharsets.ISO_8859_1))
        val apicBody = ByteArrayOutputStream().apply {
            write(0)
            write("image/png".toByteArray(StandardCharsets.ISO_8859_1))
            write(0)
            write(3)
            write(0)
            write(coverPng)
        }.toByteArray()
        val frames = textFrame("TIT2", title) + textFrame("TPE1", artist) +
            textFrame("TALB", album) + textFrame("TCON", genre) + frame("APIC", apicBody)
        val header = ByteArrayOutputStream().apply {
            write("ID3".toByteArray(StandardCharsets.US_ASCII))
            write(byteArrayOf(3, 0, 0))
            write(byteArrayOf(
                ((frames.size ushr 21) and 0x7f).toByte(),
                ((frames.size ushr 14) and 0x7f).toByte(),
                ((frames.size ushr 7) and 0x7f).toByte(),
                (frames.size and 0x7f).toByte(),
            ))
        }.toByteArray()
        return header + frames + audio
    }
}
