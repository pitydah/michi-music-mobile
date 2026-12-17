package org.michimusic.mobile.ui.motion

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import org.michimusic.mobile.ui.theme.AeroTheme
import org.michimusic.mobile.ui.theme.VisualPreferences
import androidx.compose.material3.Text
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Run on emulator by OpenCode, never as a Drive-side Android test. */
class AeroMotionComposeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val generatedArtwork = mutableListOf<File>()

    @After
    fun removeGeneratedArtwork() {
        // Compose's test clock is process-wide; never leak a frozen clock to the next test.
        rule.mainClock.autoAdvance = true
        generatedArtwork.forEach(File::delete)
        generatedArtwork.clear()
    }

    @Test fun sourceTextChangesWithoutInventingConnectionState() {
        val observed = mutableStateOf("Sin conexión")
        rule.setContent {
            AeroTheme(VisualPreferences(reducedMotion = true)) {
                AeroObservedText(value = observed.value, color = Color.White, style = TextStyle.Default)
            }
        }
        rule.onNodeWithText("Sin conexión").assertExists()
        rule.runOnIdle { observed.value = "Controlando Michi Desktop" }
        rule.onNodeWithText("Controlando Michi Desktop").assertExists()
    }

    @Test fun pendingBannerDisappearsWhenAuthorityClearsIt() {
        val pending = mutableStateOf(true)
        rule.setContent {
            AeroTheme(VisualPreferences(reducedMotion = true)) {
                AeroPendingReveal(visible = pending.value) { Text("Orden pendiente") }
            }
        }
        rule.onNodeWithText("Orden pendiente").assertExists()
        rule.runOnIdle { pending.value = false }
        rule.onNodeWithText("Orden pendiente").assertDoesNotExist()
    }

    @Test fun dynamicMeshFallsBackWithoutAnArtworkOrPlaybackSession() {
        // The canvas must mount without a local track or bitmap decoder; drawing
        // the canonical Aero fallback must never require playback services.
        val preferences = mutableStateOf(VisualPreferences(reducedMotion = true))
        rule.setContent {
            AeroTheme(preferences.value) {
                AeroDynamicMeshBackground(
                    track = null,
                    playing = false,
                    modifier = Modifier.width(180.dp).height(280.dp),
                )
            }
        }
        rule.onNodeWithTag("aero_dynamic_mesh_background").assertExists()
        rule.runOnIdle {
            preferences.value = VisualPreferences(reducedMotion = true, highContrast = true)
        }
        rule.onNodeWithTag("aero_dynamic_mesh_background").assertExists()
    }

    @Test fun dynamicMeshUsesTheLatestLocalArtworkPalette() {
        val firstArtwork = createArtwork("mesh-first", intArrayOf(
            android.graphics.Color.rgb(220, 40, 70),
            android.graphics.Color.rgb(40, 210, 110),
            android.graphics.Color.rgb(50, 90, 220),
        ))
        val latestArtwork = createArtwork("mesh-latest", intArrayOf(
            android.graphics.Color.rgb(190, 45, 210),
            android.graphics.Color.rgb(35, 200, 210),
            android.graphics.Color.rgb(220, 180, 40),
        ))
        val track = mutableStateOf<Track?>(null)
        val palette = java.util.concurrent.atomic.AtomicReference(AeroDefaultDynamicPalette)
        rule.setContent {
            AeroTheme(VisualPreferences(reducedMotion = true)) {
                AeroDynamicMeshBackground(
                    track = track.value,
                    playing = true,
                    modifier = Modifier.width(180.dp).height(280.dp),
                    onPaletteResolved = { palette.set(it) },
                )
            }
        }

        val fallback = palette.get()
        rule.runOnIdle {
            track.value = localTrack("first", firstArtwork)
        }
        rule.waitUntil(timeoutMillis = 5_000) { palette.get() != fallback }
        val first = palette.get()
        assertNotEquals(fallback, first)

        rule.runOnIdle {
            track.value = localTrack("intermediate", firstArtwork)
            track.value = localTrack("latest", latestArtwork)
        }
        rule.waitUntil(timeoutMillis = 5_000) { palette.get() != first }
        val latest = palette.get()
        assertNotEquals(first, latest)

        // Re-selecting the latest identity must resolve to the same cached colors,
        // never a stale palette from the superseded request.
        rule.runOnIdle { track.value = null }
        rule.runOnIdle { track.value = localTrack("latest-again", latestArtwork) }
        rule.waitUntil(timeoutMillis = 5_000) { palette.get() == latest }
        assertEquals(latest, palette.get())
    }

    @Test fun dynamicMeshMovesOnlyDuringActiveForegroundPlayback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        assumeFalse("Low-RAM devices intentionally freeze Dynamic Mesh", activityManager.isLowRamDevice)
        assumeFalse("Power Save intentionally freezes Dynamic Mesh", powerManager.isPowerSaveMode)

        val playing = mutableStateOf(true)
        val preferences = mutableStateOf(VisualPreferences())
        val lifecycleOwner = TestLifecycleOwner()
        // The rendered phase is the single source of mesh motion. Pixel capture
        // of a moving SwiftShader surface is unstable on CI and was killing the
        // emulator; observe the exact phase the Canvas draws instead.
        val phase = java.util.concurrent.atomic.AtomicReference(0f)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                AeroTheme(preferences.value) {
                    AeroDynamicMeshBackground(
                        track = null,
                        playing = playing.value,
                        modifier = Modifier.width(180.dp).height(280.dp),
                        onFramePhase = { phase.set(it) },
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()

        val activeStart = currentPhase(phase)
        rule.mainClock.advanceTimeBy(625)
        val activeEnd = currentPhase(phase)
        assertNotEquals("Active foreground playback must drift", activeStart, activeEnd)

        rule.runOnIdle { playing.value = false }
        rule.mainClock.advanceTimeByFrame()
        val pausedStart = currentPhase(phase)
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals("Pause must preserve the mesh phase", pausedStart, currentPhase(phase))

        rule.runOnIdle {
            playing.value = true
            lifecycleOwner.registry.currentState = Lifecycle.State.CREATED
        }
        rule.mainClock.advanceTimeByFrame()
        val backgroundStart = currentPhase(phase)
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals("Background lifecycle must suspend drift", backgroundStart, currentPhase(phase))

        rule.runOnIdle { lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED }
        rule.mainClock.advanceTimeByFrame()
        val resumedStart = currentPhase(phase)
        rule.mainClock.advanceTimeBy(625)
        assertNotEquals("Foreground return must resume motion", resumedStart, currentPhase(phase))

        rule.runOnIdle { preferences.value = VisualPreferences(reducedMotion = true) }
        rule.mainClock.advanceTimeByFrame()
        val reducedStart = currentPhase(phase)
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals("Enabling reduced motion retires the active frame job", reducedStart, currentPhase(phase))
    }


    @Test fun latePaletteResultFromSupersededGenerationNeverReplacesCurrentOwner() {
        val redPalette = AeroDynamicPalette(
            upper = Color(0xFF5A1828), center = Color(0xFF42234E), lower = Color(0xFF231523),
        )
        val bluePalette = AeroDynamicPalette(
            upper = Color(0xFF18305A), center = Color(0xFF233A55), lower = Color(0xFF141B2B),
        )
        val trackA = Track(id = "a", title = "A", coverId = "content://fixture/a")
        val trackB = Track(id = "b", title = "B", coverId = "content://fixture/b")
        val a1Gate = CompletableDeferred<Unit>()
        val a2Gate = CompletableDeferred<Unit>()
        val aCalls = AtomicInteger(0)
        val shownTrack = mutableStateOf<Track?>(trackA)
        val observedPalette = java.util.concurrent.atomic.AtomicReference(AeroDefaultDynamicPalette)
        val fallback = aeroNowPlayingBackgroundPalette(
            AeroDefaultDynamicPalette, AeroNowPlayingBackgroundIntensity.BALANCED)
        val expectedA = aeroNowPlayingBackgroundPalette(
            redPalette, AeroNowPlayingBackgroundIntensity.BALANCED)
        val expectedB = aeroNowPlayingBackgroundPalette(
            bluePalette, AeroNowPlayingBackgroundIntensity.BALANCED)
        try {
            rule.setContent {
                AeroTheme(VisualPreferences(reducedMotion = true)) {
                    AeroDynamicMeshBackground(
                        track = shownTrack.value,
                        playing = false,
                        modifier = Modifier.width(180.dp).height(280.dp),
                        onPaletteResolved = { observedPalette.set(it) },
                        paletteResolver = { _, source ->
                            when (source.coverId) {
                                "content://fixture/b" -> bluePalette
                                "content://fixture/a" -> {
                                    val call = aCalls.getAndIncrement()
                                    val gate = if (call == 0) a1Gate else a2Gate
                                    // Simulate a stubborn resolver that ignores cancellation.
                                    withContext(NonCancellable) { gate.await() }
                                    redPalette
                                }
                                else -> AeroDefaultDynamicPalette
                            }
                        },
                    )
                }
            }
            rule.waitUntil(timeoutMillis = 5_000) { aCalls.get() == 1 }
            rule.runOnIdle { shownTrack.value = trackB }
            rule.waitUntil(timeoutMillis = 5_000) { observedPalette.get() == expectedB }

            // A -> B -> A must produce a fresh generation even though the snapshot equals A1.
            rule.runOnIdle { shownTrack.value = trackA }
            rule.waitUntil(timeoutMillis = 5_000) { aCalls.get() == 2 }
            rule.waitUntil(timeoutMillis = 5_000) { observedPalette.get() == fallback }

            rule.runOnIdle { a1Gate.complete(Unit) }
            rule.waitForIdle()
            assertEquals("Late A1 must not replace the pending A2 target", fallback,
                observedPalette.get())
            assertNotEquals("Late A1 must never publish as A2", expectedA, observedPalette.get())
            assertNotEquals("A2 must not keep B's owner palette", expectedB, observedPalette.get())

            rule.runOnIdle { a2Gate.complete(Unit) }
            rule.waitUntil(timeoutMillis = 5_000) { observedPalette.get() == expectedA }
        } finally {
            a1Gate.complete(Unit)
            a2Gate.complete(Unit)
        }
    }

    @Test fun intensityAndSpeedChangesReuseResolutionAndKeepPhaseContinuous() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        assumeFalse(activityManager.isLowRamDevice)
        assumeFalse(powerManager.isPowerSaveMode)
        val track = Track(id = "a", title = "A", coverId = "content://fixture/a")
        val resolvedPalette = AeroDynamicPalette(
            upper = Color(0xFF5A1828), center = Color(0xFF42234E), lower = Color(0xFF231523),
        )
        val calls = AtomicInteger(0)
        val preferences = mutableStateOf(VisualPreferences())
        val palette = java.util.concurrent.atomic.AtomicReference(AeroDefaultDynamicPalette)
        val phase = java.util.concurrent.atomic.AtomicReference(0f)
        val lifecycleOwner = TestLifecycleOwner()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                AeroTheme(preferences.value) {
                    AeroDynamicMeshBackground(
                        track = track,
                        playing = true,
                        modifier = Modifier.width(180.dp).height(280.dp),
                        onFramePhase = { phase.set(it) },
                        onPaletteResolved = { palette.set(it) },
                        paletteResolver = { _, _ ->
                            calls.incrementAndGet()
                            resolvedPalette
                        },
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitUntil(timeoutMillis = 5_000) { calls.get() == 1 }
        rule.mainClock.advanceTimeBy(625)
        val before = currentPhase(phase)
        assertTrue("Fixture resolution must be active", calls.get() == 1)

        rule.runOnIdle {
            preferences.value = preferences.value.copy(
                nowPlayingBackgroundIntensity = AeroNowPlayingBackgroundIntensity.VIVID,
            )
        }
        rule.mainClock.advanceTimeBy(200)
        val vividPalette = palette.get()
        assertNotEquals(aeroNowPlayingBackgroundPalette(
            resolvedPalette, AeroNowPlayingBackgroundIntensity.BALANCED), vividPalette)
        assertEquals(aeroNowPlayingBackgroundPalette(
            resolvedPalette, AeroNowPlayingBackgroundIntensity.VIVID), vividPalette)
        assertEquals("Intensity change must not decode/resolve again", 1, calls.get())
        val afterIntensity = currentPhase(phase)
        assertTrue("Intensity change must keep continuous phase",
            afterIntensity >= before && kotlin.math.abs(afterIntensity - before) < 1.2f)

        rule.runOnIdle {
            preferences.value = preferences.value.copy(
                nowPlayingBackgroundSpeed = AeroNowPlayingBackgroundSpeed.FAST,
            )
        }
        rule.mainClock.advanceTimeBy(200)
        assertEquals("Speed change must not decode/resolve again", 1, calls.get())
        val afterSpeed = currentPhase(phase)
        assertTrue("Speed change must keep continuous phase",
            afterSpeed >= afterIntensity && kotlin.math.abs(afterSpeed - afterIntensity) < 1.2f)
        assertTrue("Fast speed must advance the phase", afterSpeed > afterIntensity)
    }


    @Test fun repeatedOpenCloseLeavesNoAccumulatedFrameJob() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        assumeFalse(activityManager.isLowRamDevice)
        assumeFalse(powerManager.isPowerSaveMode)
        val show = mutableStateOf(true)
        val phase = java.util.concurrent.atomic.AtomicReference(0f)
        val lifecycleOwner = TestLifecycleOwner()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                AeroTheme(VisualPreferences()) {
                    if (show.value) {
                        AeroDynamicMeshBackground(
                            track = null,
                            playing = true,
                            modifier = Modifier.width(180.dp).height(280.dp),
                            onFramePhase = { phase.set(it) },
                        )
                    }
                }
            }
        }
        try {
            rule.mainClock.advanceTimeByFrame()
            repeat(3) {
                rule.mainClock.advanceTimeBy(200)
                rule.runOnIdle { show.value = false }
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeBy(500)
                val hidden = phase.get()
                rule.mainClock.advanceTimeBy(500)
                assertEquals("Disposed mesh must not keep a frame job", hidden, phase.get())
                rule.runOnIdle {
                    phase.set(Float.NaN)
                    show.value = true
                }
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeBy(200)
                assertTrue("Reopened mesh must produce frames", phase.get().isFinite())
            }
        } finally {
            rule.runOnIdle { show.value = false }
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.autoAdvance = true
        }
    }

    private fun currentPhase(phase: java.util.concurrent.atomic.AtomicReference<Float>): Float {
        rule.waitForIdle()
        return phase.get()
    }

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            .bufferedReader()
            .use { it.readText() }
    }

    private fun waitUntil(timeoutMillis: Long, condition: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMillis
        while (!condition()) {
            if (android.os.SystemClock.elapsedRealtime() >= deadline) {
                throw AssertionError("condition not met within ${timeoutMillis}ms")
            }
            Thread.sleep(50)
        }
    }

    @Test fun powerSaveModeFreezesTheActiveMeshWithoutInventingMotion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        assumeFalse("Low-RAM devices intentionally freeze Dynamic Mesh", activityManager.isLowRamDevice)
        assumeFalse("The test owns battery saver and must restore it", powerManager.isPowerSaveMode)

        val phase = java.util.concurrent.atomic.AtomicReference(0f)
        val playing = androidx.compose.runtime.mutableStateOf(true)
        var contentSet = false
        val application = context.applicationContext as Application
        val originalActivity = rule.activity
        val replacementActivity =
            java.util.concurrent.atomic.AtomicReference<ComponentActivity?>(null)
        val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) {
                if (activity is ComponentActivity && activity !== originalActivity) {
                    replacementActivity.set(activity)
                }
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        application.registerActivityLifecycleCallbacks(lifecycleCallbacks)
        try {
            // Force the real PowerManager state instead of stubbing isPowerSaveMode.
            // BatteryService needs both the frozen unplugged state and a battery-change
            // broadcast so BatterySaverStateMachine observes mIsPowered=false before
            // the manual low_power setting is applied. On API 36 the shell command
            // also accepts the explicit low-power mode; the persisted setting is
            // written unconditionally and the real PowerManager state is verified.
            shell("dumpsys battery unplug")
            shell("dumpsys battery unplug -f")
            // Let the unplugged battery broadcast reach BatterySaverStateMachine
            // before applying the manual setting; otherwise the request can race
            // the still-powered state and be dropped.
            Thread.sleep(250)
            shell("cmd power set-mode 1")
            shell("settings put global low_power 1")
            try {
                waitUntil(1_500) { powerManager.isPowerSaveMode }
            } catch (_: AssertionError) {
                // Recovery path for an emulator that dropped the first manual request:
                // refresh the unplugged broadcast and perform a real 0 -> 1 transition
                // so the setting observer is guaranteed to observe a change.
                shell("dumpsys battery unplug")
                shell("cmd power set-mode 0")
                shell("settings put global low_power 0")
                shell("cmd power set-mode 1")
                shell("settings put global low_power 1")
                try {
                    waitUntil(10_000) { powerManager.isPowerSaveMode }
                } catch (error: AssertionError) {
                    val lowPower = shell("settings get global low_power").trim()
                    val powered = shell("dumpsys battery").lineSequence()
                        .firstOrNull { it.contains("AC powered") }?.trim()
                    throw AssertionError(
                        "Battery saver did not become active (low_power=$lowPower, $powered)", error,
                    )
                }
            }

            // API 31+ forces night uiMode while battery saver is active, which makes
            // ActivityScenario recreate the host ComponentActivity. Wait for that
            // replacement (when expected) to reach RESUMED before installing content:
            // calling setContent during the relaunch race can attach to a destroyed
            // Activity and hang Compose idling on slower CI emulators.
            val originalNightMode = originalActivity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK
            if (originalNightMode != Configuration.UI_MODE_NIGHT_YES) {
                runCatching {
                    waitUntil(5_000) {
                        val candidate = replacementActivity.get()
                        candidate != null && !candidate.isDestroyed &&
                            candidate.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                            runCatching { rule.activity === candidate }.getOrDefault(false)
                    }
                }
            }

            rule.mainClock.autoAdvance = false
            rule.setContent {
                AeroTheme(VisualPreferences()) {
                    AeroDynamicMeshBackground(
                        track = null,
                        playing = playing.value,
                        modifier = Modifier.width(180.dp).height(280.dp),
                        onFramePhase = { phase.set(it) },
                    )
                }
            }
            contentSet = true
            rule.onNodeWithTag("aero_dynamic_mesh_background").assertExists()
            rule.mainClock.advanceTimeByFrame()
            val savingStart = currentPhase(phase)
            rule.mainClock.advanceTimeBy(1_000)
            assertEquals(
                "Battery saver must retire active mesh motion",
                savingStart,
                currentPhase(phase),
            )
        } finally {
            application.unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
            // Stop the infinite frame job before Compose's auto-advance resumes;
            // otherwise the test rule can wait forever for an idle clock.
            if (contentSet) {
                rule.runOnIdle { playing.value = false }
                rule.mainClock.advanceTimeByFrame()
            }
            rule.mainClock.autoAdvance = true
            shell("cmd power set-mode 0")
            shell("settings put global low_power 0")
            shell("dumpsys battery reset")
        }
    }

    @Test fun remotePaletteRequiresCurrentVisibleReceiptAndReleasesBorrowedBitmap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        assumeFalse(activityManager.isLowRamDevice)
        assumeFalse(powerManager.isPowerSaveMode)
        val red = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
        val blue = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
        val first = Track(id = "shared", title = "A", coverId = "https://host-a/cover",
            source = org.michimusic.core.models.TrackSource.STREAMING, sourceId = "host-a")
        val second = first.copy(title = "B", coverId = "https://host-b/cover", sourceId = "host-b")
        val firstReceipt = AeroVisibleArtwork(requireNotNull(aeroTrackArtSnapshot(first)))
        val secondReceipt = AeroVisibleArtwork(requireNotNull(aeroTrackArtSnapshot(second)))
        val shown = mutableStateOf(first)
        val receipt = mutableStateOf(firstReceipt)
        val palette = java.util.concurrent.atomic.AtomicReference(AeroDefaultDynamicPalette)
        try {
            rule.setContent {
                AeroTheme(VisualPreferences(reducedMotion = true)) {
                    AeroDynamicMeshBackground(
                        shown.value,
                        false,
                        Modifier.width(180.dp).height(280.dp),
                        receipt.value,
                        onPaletteResolved = { palette.set(it) },
                    )
                }
            }
            val fallback = palette.get()
            rule.runOnIdle { firstReceipt.bitmap.value = red }
            rule.waitUntil(timeoutMillis = 5_000) { palette.get() != fallback }
            val firstColor = palette.get()
            rule.runOnIdle { shown.value = second } // still holds A's receipt; reject it
            rule.waitUntil(timeoutMillis = 5_000) { palette.get() == fallback }
            rule.runOnIdle { firstReceipt.bitmap.value = blue } // late old image must not change B
            rule.waitForIdle()
            assertEquals(fallback, palette.get())
            rule.runOnIdle { receipt.value = secondReceipt; secondReceipt.bitmap.value = blue }
            rule.waitUntil(timeoutMillis = 5_000) { palette.get() != fallback }
            val secondColor = palette.get()
            assertNotEquals(firstColor, secondColor)
            rule.runOnIdle { secondReceipt.bitmap.value = null }
            rule.waitUntil(timeoutMillis = 5_000) { palette.get() == fallback }
            org.junit.Assert.assertFalse(red.isRecycled)
            org.junit.Assert.assertFalse(blue.isRecycled)
        } finally {
            rule.runOnIdle { firstReceipt.bitmap.value = null; secondReceipt.bitmap.value = null }
            red.recycle()
            blue.recycle()
        }
    }

    @Test fun unknownProgressRemainsIndeterminateInHighContrast() {
        rule.setContent {
            AeroTheme(VisualPreferences(highContrast = true)) {
                AeroTruthfulProgress(
                    fraction = null,
                    color = Color.Cyan,
                    trackColor = Color.DarkGray,
                    modifier = Modifier.width(140.dp).height(8.dp).testTag("hc_unknown_progress"),
                )
            }
        }
        rule.onNodeWithTag("hc_unknown_progress").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo.Indeterminate,
            ),
        )
    }

    @Test fun unknownProgressRemainsIndeterminateWithReducedMotion() {
        rule.setContent {
            AeroTheme(VisualPreferences(reducedMotion = true)) {
                AeroTruthfulProgress(
                    fraction = null,
                    color = Color.Cyan,
                    trackColor = Color.DarkGray,
                    modifier = Modifier.width(140.dp).height(8.dp).testTag("unknown_progress"),
                )
            }
        }
        rule.onNodeWithTag("unknown_progress").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo.Indeterminate,
            ),
        )
    }

    private fun createArtwork(name: String, colors: IntArray): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "$name-${System.nanoTime()}.png")
        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        for (y in 0 until bitmap.height) {
            val color = colors[(y * colors.size / bitmap.height).coerceAtMost(colors.lastIndex)]
            for (x in 0 until bitmap.width) bitmap.setPixel(x, y, color)
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        generatedArtwork += file
        return file
    }

    private fun localTrack(id: String, artwork: File) = Track(
        id = id,
        title = id,
        coverId = Uri.fromFile(artwork).toString(),
    )

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle = registry
    }
}
