package org.michimusic.mobile.ui.motion

import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Collections
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.BuildConfig
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundMode
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.VisualPreferences
import org.michimusic.mobile.ui.components.AeroSignalRouteStrip
import org.michimusic.mobile.ui.components.GradientProgressBar
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import org.michimusic.mobile.ui.components.premium.MichiPlaybackControls
import org.michimusic.mobile.ui.components.premium.PlaybackControlUiState

/**
 * VIS-12 opt-in probe. It measures the real Android window frame metrics of the
 * same revision with `michi.dynamicMeshEnabled=true` and `false`.
 *
 * This is not a physical certification and does not substitute the UI9-45
 * benchmark matrix. The protocol doc binds the host-side CPU/GPU/battery
 * collection around this probe.
 */
@RunWith(AndroidJUnit4::class)
class AeroMeshBenchmarkProbeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun dynamicMeshFrameBudgetIsMeasuredAgainstTheStaticBaseline() {
        val arguments = InstrumentationRegistry.getArguments()
        Assume.assumeTrue(
            "VIS-12 probe is opt-in: pass -e michiAeroBench true",
            arguments.getString("michiAeroBench") == "true",
        )
        val seconds = arguments.getString("michiAeroBenchSeconds")?.toIntOrNull() ?: 8
        val mode = runCatching {
            AeroNowPlayingBackgroundMode.valueOf(
                arguments.getString("michiAeroBenchMode") ?: "ANIMATED")
        }.getOrDefault(AeroNowPlayingBackgroundMode.ANIMATED)
        val intensity = runCatching {
            AeroNowPlayingBackgroundIntensity.valueOf(
                arguments.getString("michiAeroBenchIntensity") ?: "BALANCED")
        }.getOrDefault(AeroNowPlayingBackgroundIntensity.BALANCED)
        val speed = runCatching {
            AeroNowPlayingBackgroundSpeed.valueOf(
                arguments.getString("michiAeroBenchSpeed") ?: "NORMAL")
        }.getOrDefault(AeroNowPlayingBackgroundSpeed.NORMAL)
        val preferences = VisualPreferences(
            nowPlayingBackgroundMode = mode,
            nowPlayingBackgroundIntensity = intensity,
            nowPlayingBackgroundSpeed = speed,
        )
        val host = arguments.getString("michiAeroBenchHost") ?: "isolated_canvas"
        val tag = arguments.getString("michiAeroBenchTag")
            ?: if (BuildConfig.AERO_DYNAMIC_MESH_ENABLED) "mesh_on" else "mesh_off"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val displayManager = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        val refreshRate = displayManager?.displays?.firstOrNull()?.refreshRate ?: -1f

        val frameTotals = Collections.synchronizedList(mutableListOf<Double>())
        val frameGpu = Collections.synchronizedList(mutableListOf<Double>())
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0
            frameTotals += total
            val gpu = metrics.getMetric(FrameMetrics.GPU_DURATION)
            frameGpu += if (gpu >= 0) gpu / 1_000_000.0 else Double.NaN
        }
        val vsyncTimes = Collections.synchronizedList(mutableListOf<Long>())
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val choreographerRef = java.util.concurrent.atomic.AtomicReference<Choreographer>()
        val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                vsyncTimes += frameTimeNanos
                if (!stop.get()) choreographerRef.get().postFrameCallback(this)
            }
        }

        var pssBefore = 0L
        var nativeBefore = 0L
        var pssAfter = 0L
        var nativeAfter = 0L
        val handler = Handler(Looper.getMainLooper())
        rule.activityRule.scenario.onActivity { activity ->
            activity.window.addOnFrameMetricsAvailableListener(listener, handler)
            val choreographer = Choreographer.getInstance()
            choreographerRef.set(choreographer)
            choreographer.postFrameCallback(frameCallback)
            pssBefore = Debug.getPss()
            nativeBefore = Debug.getNativeHeapAllocatedSize()
            activity.setContent {
                AeroTheme(preferences) {
                    Box(
                        Modifier.fillMaxSize().background(SurfaceObsidian)
                            .testTag("aero_bench_host"),
                    ) {
                        if (aeroNowPlayingBackgroundMounted(preferences)) {
                            AeroDynamicMeshBackground(
                                track = null,
                                playing = true,
                                modifier = Modifier.fillMaxSize().testTag("aero_bench_mesh"),
                            )
                        }
                        if (host == "nowplaying_fixture") {
                            NowPlayingBenchmarkFixture(
                                playing = true,
                                preferences = preferences,
                            )
                        } else if (!aeroNowPlayingBackgroundMounted(preferences)) {
                            Box(Modifier.fillMaxSize().background(Color(0xFF090B11)))
                        }
                    }
                }
            }
        }

        try {
            val deadline = SystemClock.uptimeMillis() + seconds * 1_000L
            while (SystemClock.uptimeMillis() < deadline) {
                Thread.sleep(100)
            }
        } finally {
            stop.set(true)
            rule.activityRule.scenario.onActivity { activity ->
                activity.window.removeOnFrameMetricsAvailableListener(listener)
                pssAfter = Debug.getPss()
                nativeAfter = Debug.getNativeHeapAllocatedSize()
            }
        }

        val windowMetrics = synchronized(frameTotals) { frameTotals.toList() }.sorted()
        val gpus = synchronized(frameGpu) { frameGpu.toList() }.filter { it.isFinite() }.sorted()
        val vsyncs = synchronized(vsyncTimes) { vsyncTimes.toList() }.sorted()
        val intervals = vsyncs.zipWithNext { previous, next -> (next - previous) / 1_000_000.0 }
            .filter { it > 0.0 }
        assertTrue("no Choreographer frames were delivered (${vsyncs.size} timestamps)", intervals.size > 30)
        val p50 = percentile(intervals, 0.50)
        val p95 = percentile(intervals, 0.95)
        val p99 = percentile(intervals, 0.99)
        val max = intervals.last()
        val jank60 = intervals.count { it > 16.67 } * 100.0 / intervals.size
        val jank90 = intervals.count { it > 11.11 } * 100.0 / intervals.size
        val jank120 = intervals.count { it > 8.33 } * 100.0 / intervals.size
        val gpuP50 = if (gpus.isEmpty()) -1.0 else percentile(gpus, 0.50)
        val gpuP95 = if (gpus.isEmpty()) -1.0 else percentile(gpus, 0.95)

        val report = """
            {
              "tag": "$tag",
              "sdk": ${Build.VERSION.SDK_INT},
              "build_dynamic_mesh_enabled": ${BuildConfig.AERO_DYNAMIC_MESH_ENABLED},
              "background_mode": "${mode.name}",
              "background_intensity": "${intensity.name}",
              "background_speed": "${speed.name}",
              "host": "$host",
              "refresh_hz": $refreshRate,
              "frame_source": "Choreographer",
              "frames": ${intervals.size},
              "window_frame_metrics": ${windowMetrics.size},
              "p50_ms": ${String.format(Locale.US, "%.3f", p50)},
              "p95_ms": ${String.format(Locale.US, "%.3f", p95)},
              "p99_ms": ${String.format(Locale.US, "%.3f", p99)},
              "max_ms": ${String.format(Locale.US, "%.3f", max)},
              "jank_60hz_pct": ${String.format(Locale.US, "%.2f", jank60)},
              "jank_90hz_pct": ${String.format(Locale.US, "%.2f", jank90)},
              "jank_120hz_pct": ${String.format(Locale.US, "%.2f", jank120)},
              "gpu_p50_ms": ${String.format(Locale.US, "%.3f", gpuP50)},
              "gpu_p95_ms": ${String.format(Locale.US, "%.3f", gpuP95)},
              "pss_before_kb": $pssBefore,
              "pss_after_kb": $pssAfter,
              "native_before_bytes": $nativeBefore,
              "native_after_bytes": $nativeAfter
            }
        """.trimIndent()
        val directory = File(context.filesDir, "aero-bench").apply { mkdirs() }
        File(directory, "$tag.json").writeText(report)
        println("AERO_BENCH $report")
    }

    private fun percentile(values: List<Double>, fraction: Double): Double {
        if (values.isEmpty()) return 0.0
        val index = ((values.size - 1) * fraction).toInt().coerceIn(0, values.lastIndex)
        return values[index]
    }
    @androidx.compose.runtime.Composable
    private fun NowPlayingBenchmarkFixture(
        playing: Boolean,
        preferences: VisualPreferences,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MichiIconAction(
                    icon = Icons.Filled.MoreVert,
                    contentDescription = "Cerrar",
                    onClick = {},
                    iconSize = 24.dp,
                    minTargetSize = 48.dp,
                )
                Text("Michi Control", color = Color.White, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier.fillMaxWidth(0.62f).aspectRatio(1f)
                    .background(Color(0xFF211A30)),
            )
            Spacer(Modifier.height(8.dp))
            Text("Benchmark track", color = Color.White, fontSize = 22.sp)
            Text("Fixture artist", color = Color(0xCCFFFFFF), fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            GradientProgressBar(
                currentValue = 50f,
                maxValue = 100f,
                onSeek = {},
                modifier = Modifier.fillMaxWidth(),
                testTag = "aero_bench_seeker",
            )
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("1:00", color = Color(0xCCFFFFFF), fontSize = 11.sp)
                Text("2:00", color = Color(0xCCFFFFFF), fontSize = 11.sp)
            }
            Spacer(Modifier.height(4.dp))
            MichiPlaybackControls(
                state = PlaybackControlUiState(
                    isPlaying = playing,
                    canSkipPrevious = true,
                    canSkipNext = true,
                    canPlayPause = true,
                    isShuffleEnabled = false,
                    repeatMode = 0,
                    isLoading = false,
                ),
                onPlayPause = {},
                onSkipPrevious = {},
                onSkipNext = {},
                onToggleShuffle = {},
                onCycleRepeat = {},
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                listOf("Cola", "Temporizador", "Ecualizador", "Opciones", "Cerrar")
                    .forEachIndexed { index, label ->
                        MichiIconAction(
                            icon = if (index == 1) Icons.Filled.Timer else
                                if (index == 2) Icons.Filled.Equalizer else Icons.Filled.MoreVert,
                            contentDescription = label,
                            onClick = {},
                            iconSize = 22.dp,
                            minTargetSize = 48.dp,
                        )
                    }
            }
            Spacer(Modifier.height(8.dp))
            AeroSignalRouteStrip(
                signalLabel = "FLAC · 44,1 kHz · 16 bit",
                signalDescription = "PCM interno no observado; la salida física no está verificada.",
                destination = "Este teléfono",
                onSignalClick = {},
                onDestinationClick = {},
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

}
