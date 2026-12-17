@file:OptIn(coil3.annotation.DelicateCoilApi::class)

package org.michimusic.mobile.ui.components

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.motion.AeroArtworkPaletteLoader
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.VisualPreferences

/**
 * MPX-01 R2 G8b candidate absolute runtime measurements on the emulator.
 * Baseline APK comparable to f248242d is not retained and MASTER ONLY forbids
 * parallel worktrees/branches, so no baseline comparison or improvement claim
 * is fabricated. This records 3 candidate series of the protocol workloads:
 * 10 s warm-up, 60 s playback ticks, 20 open/close cycles and 30 artwork changes,
 * with frame p50/p95/jank and process PSS.
 */
@RunWith(AndroidJUnit4::class)
class MpxG8bCandidateBenchmarkTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val outRoot by lazy { File(context.getExternalFilesDir(null), "mpx-r3-g8b").apply { mkdirs() } }
    private val report by lazy {
        File(outRoot, "candidate-absolute.tsv").also { file ->
            if (!file.exists()) {
                val dm = context.resources.displayMetrics
                file.writeText(
                    "series\tscenario\tframes\tp50ms\tp95ms\tjankyFrames\tjankRate\tpssKb\t" +
                        "initialPssKb\tapi\tmodel\tdensity\trefreshHz\tfontScale\twarmupMs\tdurationMs\t" +
                        "gpu\tnotes\n",
                )
            }
        }
    }
    private val artworkSuccesses = AtomicInteger()
    private val artworkErrors = AtomicInteger()
    private val sampleProbe = AtomicInteger()
    private lateinit var coverUris: List<String>

    @After
    fun tearDown() {
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = null
        SingletonImageLoader.reset()
    }

    private fun prepareArtwork() {
        val loader = ImageLoader.Builder(context)
            .eventListener(object : EventListener() {
                override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                    artworkSuccesses.incrementAndGet()
                }
                override fun onError(request: ImageRequest, result: ErrorResult) {
                    artworkErrors.incrementAndGet()
                }
            })
            .build()
        SingletonImageLoader.setUnsafe(loader)
        val dir = File(context.cacheDir, "mpx-g8b-covers").apply { mkdirs() }
        coverUris = (0 until 30).map { index ->
            val file = File(dir, "cover-$index.png")
            if (!file.exists()) {
                val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val paint = Paint()
                for (y in 0 until 96) {
                    paint.color = Color.rgb(
                        (0x30 + index * 37 + y / 6) and 0xFF,
                        (0x20 + index * 53 + y / 8) and 0xFF,
                        (0x40 + index * 71 + y / 5) and 0xFF,
                    )
                    canvas.drawRect(0f, y.toFloat(), 96f, (y + 1).toFloat(), paint)
                }
                FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            Uri.fromFile(file).toString()
        }
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = { sampleProbe.incrementAndGet() }
    }

    private val trackA = Track(
        id = "g8b-track-a", title = "G8b Track", artist = "Michi Artist", album = "G8b Album",
        duration = 200_000L,
    )

    private fun presentation(track: Track, position: Long = 43_000L, duration: Long = 200_000L) =
        ActivePlaybackPresentation(
            currentTrack = track, isPlaying = true, position = position, duration = duration,
            queue = listOf(track), queueIndex = 0, repeatMode = 0, shuffleMode = 0,
            endpoint = PlaybackEndpoint.LocalPhone, isRemoteActive = false, isStreamReceiver = false,
            endpointDescription = "Este teléfono", occurrenceId = "entry-a",
        )

    private fun pssKb(): Int {
        val am = context.getSystemService(ActivityManager::class.java)
        val infos = am.getProcessMemoryInfo(intArrayOf(Process.myPid()))
        return infos.firstOrNull()?.totalPss ?: -1
    }

    private fun percentile(sorted: List<Long>, fraction: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = ((sorted.size - 1) * fraction).toInt().coerceIn(0, sorted.size - 1)
        return sorted[idx] / 1_000_000.0
    }

    @Test
    fun candidateAbsoluteThreeSeriesProtocol() {
        assumeTrue(
            "MPX G8b benchmark is an explicit local/emulator measurement",
            InstrumentationRegistry.getArguments().getString("mpxG8b") == "1",
        )
        prepareArtwork()
        val a = trackA.copy(coverId = coverUris.first())
        val basePresentation = presentation(a)
        val key = miniPlayerStableModel(basePresentation).identityKey
        val sample = androidx.compose.runtime.mutableStateOf(mpxTemporalSample(key, 43_000L, 200_000L))
        var currentPresentation by mutableStateOf(basePresentation)
        var nowPlaying by mutableStateOf(false)
        var widthDp by mutableStateOf(360)

        rule.setContent {
            MichiTheme(visualPreferences = VisualPreferences(reducedMotion = true)) {
                CompositionLocalProvider(LocalDensity provides Density(context.resources.displayMetrics.density, 1f)) {
                    Box(
                        Modifier.fillMaxSize().background(SurfaceObsidian).testTag("g8b_root"),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(Modifier.width(widthDp.dp)) {
                            MiniPlayerContent(
                                presentation = currentPresentation,
                                visible = !nowPlaying,
                                onClick = { nowPlaying = true },
                                temporalSample = sample,
                            )
                            if (nowPlaying) {
                                Box(
                                    Modifier.fillMaxSize().testTag("g8b_nowplaying")
                                        .clickable { nowPlaying = false },
                                )
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        val initialDeadline = SystemClock.uptimeMillis() + 15_000L
        while (artworkSuccesses.get() < 1 && SystemClock.uptimeMillis() < initialDeadline) {
            rule.waitForIdle()
            SystemClock.sleep(20L)
        }
        val initialPss = pssKb()

        val timings = ArrayList<Long>()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val ns = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (ns > 0L) synchronized(timings) { timings.add(ns) }
        }
        val handler = Handler(Looper.getMainLooper())
        rule.activity.window.addOnFrameMetricsAvailableListener(listener, handler)
        val displayHz = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.displays?.firstOrNull()?.refreshRate ?: 60f
        val dm = context.resources.displayMetrics
        try {
            repeat(3) { seriesIndex ->
                val series = seriesIndex + 1
                // 10 s warm-up outside the sample.
                val warmStart = SystemClock.uptimeMillis()
                var pos = 0L
                while (SystemClock.uptimeMillis() - warmStart < 10_000L) {
                    pos = (pos + 250L) % 200_000L
                    val next = mpxTemporalSample(key, pos, 200_000L)
                    rule.runOnUiThread { sample.value = next }
                    rule.waitForIdle()
                    SystemClock.sleep(250L)
                }
                rule.waitForIdle()

                // 60 s playback ticks.
                synchronized(timings) { timings.clear() }
                val playStart = SystemClock.uptimeMillis()
                while (SystemClock.uptimeMillis() - playStart < 60_000L) {
                    pos = (pos + 250L) % 200_000L
                    val next = mpxTemporalSample(key, pos, 200_000L)
                    rule.runOnUiThread { sample.value = next }
                    rule.waitForIdle()
                    SystemClock.sleep(250L)
                }
                rule.waitForIdle()
                record(series, "playback_60s", timings, playStart, 10_000L, initialPss, "240 ticks")
                val pssAfterPlayback = pssKb()

                // 20 open/close cycles.
                synchronized(timings) { timings.clear() }
                val navStart = SystemClock.uptimeMillis()
                repeat(20) {
                    rule.runOnUiThread { nowPlaying = true }
                    rule.waitForIdle()
                    rule.runOnUiThread { nowPlaying = false }
                    rule.waitForIdle()
                }
                record(series, "nav_20_cycles", timings, navStart, 0L, initialPss, "pssAfterPlayback=$pssAfterPlayback")

                // 30 artwork changes.
                synchronized(timings) { timings.clear() }
                val artStart = SystemClock.uptimeMillis()
                for (change in 0 until 30) {
                    val uri = coverUris[change]
                    val track = trackA.copy(
                        id = "g8b-art-$series-$change", title = "G8b Art $change", coverId = uri,
                    )
                    val nextPresentation = presentation(track, position = 0L)
                    val nextKey = miniPlayerStableModel(nextPresentation).identityKey
                    val before = artworkSuccesses.get()
                    rule.runOnUiThread {
                        currentPresentation = nextPresentation
                        sample.value = mpxTemporalSample(nextKey, 0L, 200_000L)
                    }
                    rule.waitForIdle()
                    val deadline = SystemClock.uptimeMillis() + 5_000L
                    while (artworkSuccesses.get() <= before && SystemClock.uptimeMillis() < deadline) {
                        SystemClock.sleep(20L)
                        rule.waitForIdle()
                    }
                }
                record(series, "artwork_30_changes", timings, artStart, 0L, initialPss,
                    "artworkSuccesses=${artworkSuccesses.get()} errors=${artworkErrors.get()} " +
                    "sampleProbeTotal=${sampleProbe.get()}")
            }
        } finally {
            rule.activity.window.removeOnFrameMetricsAvailableListener(listener)
        }
        val text = File(outRoot, "candidate-absolute.tsv").readText()
        assertTrue("candidate report has rows", text.lines().size >= 10)
    }

    private fun record(
        series: Int,
        scenario: String,
        timings: List<Long>,
        startMs: Long,
        warmupMs: Long,
        initialPss: Int,
        notes: String,
    ) {
        val copy = synchronized(timings) { timings.toList() }
        val sorted = copy.sorted()
        val thresholdNs = (1_000_000_000.0 / (context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.displays?.firstOrNull()?.refreshRate?.takeIf { it > 1f } ?: 60f)).toLong()
        val janky = copy.count { it > thresholdNs }
        val dm = context.resources.displayMetrics
        val hz = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.displays?.firstOrNull()?.refreshRate ?: 60f
        val gpu = runCatching {
            val props = Class.forName("android.os.SystemProperties")
            val get = props.getMethod("get", String::class.java)
            val egl = get.invoke(null, "ro.hardware.egl") as? String
            listOfNotNull(egl?.takeIf { it.isNotBlank() }, Build.HARDWARE).joinToString("/")
        }.getOrDefault(Build.HARDWARE)
        report.appendText(
            "$series\t$scenario\t${copy.size}\t${"%.2f".format(percentile(sorted, 0.50))}\t" +
                "${"%.2f".format(percentile(sorted, 0.95))}\t$janky\t" +
                "${"%.4f".format(if (copy.isEmpty()) 0.0 else janky.toDouble() / copy.size)}\t${pssKb()}\t" +
                "$initialPss\t${Build.VERSION.SDK_INT}\t${Build.MODEL}\t${dm.density}\t" +
                "${"%.1f".format(hz)}\t${context.resources.configuration.fontScale}\t$warmupMs\t" +
                "${SystemClock.uptimeMillis() - startMs}\t$gpu\tcomposeBom=2025.05.00 media3=1.9.0 $notes\n",
        )
    }
}
