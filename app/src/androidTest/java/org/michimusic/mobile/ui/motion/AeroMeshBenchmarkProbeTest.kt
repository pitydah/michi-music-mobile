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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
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
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.mobile.ui.theme.VisualPreferences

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
                AeroTheme(VisualPreferences()) {
                    Box(Modifier.fillMaxSize().testTag("aero_bench_host")) {
                        if (BuildConfig.AERO_DYNAMIC_MESH_ENABLED) {
                            AeroDynamicMeshBackground(
                                track = null,
                                playing = true,
                                modifier = Modifier.fillMaxSize().testTag("aero_bench_mesh"),
                            )
                        } else {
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
}
