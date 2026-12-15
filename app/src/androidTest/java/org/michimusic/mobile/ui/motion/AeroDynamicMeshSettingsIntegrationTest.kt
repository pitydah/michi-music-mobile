package org.michimusic.mobile.ui.motion

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinContext
import org.koin.core.Koin
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.michimusic.mobile.ui.screens.SettingsScreen
import org.michimusic.mobile.ui.screens.SettingsSection
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundMode
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.VisualPreferencesRepository

/**
 * Real Settings Screen -> real VisualPreferencesRepository Flow -> real theme ->
 * production mount gate and background renderer. No copied preference object,
 * no audio, no library lookup and no network (track=null uses canonical fallback).
 */
@RunWith(AndroidJUnit4::class)
class AeroDynamicMeshSettingsIntegrationTest {
    @get:Rule val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var repository: VisualPreferencesRepository
    private lateinit var localKoin: Koin
    private val showSettings = mutableStateOf(true)
    private val playing = mutableStateOf(false)
    private val phase = AtomicReference(0f)
    private val palette = AtomicReference(AeroDefaultDynamicPalette)

    @Before
    fun setUp() {
        showSettings.value = true
        playing.value = false
        phase.set(0f)
        palette.set(AeroDefaultDynamicPalette)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("michi_settings", 0).edit().clear().commit()
        repository = VisualPreferencesRepository(context, Dispatchers.IO)
        repository.start(scope)
        // Isolated Koin application: never stop/replace the production graph
        // started by MichiApp for the other instrumented tests in this process.
        localKoin = koinApplication {
            modules(module { single { repository } })
        }.koin
    }

    @After
    fun tearDown() {
        repository.stop()
        scope.cancel()
        localKoin.close()
        rule.mainClock.autoAdvance = true
    }

    @Test
    fun settingsSelectionPropagatesThroughThemeFlowToProductionBackgroundMountAndPhase() {
        rule.setContent {
            val preferences by repository.preferences.collectAsStateWithLifecycle()
            MichiTheme(visualPreferences = preferences) {
                KoinContext(context = localKoin) {
                    if (showSettings.value) {
                        SettingsScreen(initialSection = SettingsSection.APPEARANCE)
                    } else {
                        Box(Modifier.fillMaxSize().testTag("integration_now_playing_host")) {
                            if (aeroNowPlayingBackgroundMounted(preferences)) {
                                AeroDynamicMeshBackground(
                                    track = null,
                                    playing = playing.value,
                                    modifier = Modifier.fillMaxSize(),
                                    onFramePhase = { phase.set(it) },
                                    onPaletteResolved = { palette.set(it) },
                                )
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()

        // 1) Select Static + Vivid from real Settings UI.
        rule.onNodeWithTag("settings_now_playing_background_mode_static")
            .performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_now_playing_background_intensity_vivid")
            .performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundMode.STATIC,
            repository.preferences.value.nowPlayingBackgroundMode)
        assertEquals(AeroNowPlayingBackgroundIntensity.VIVID,
            repository.preferences.value.nowPlayingBackgroundIntensity)

        // 2) Return to Now Playing fixture: production gate mounts and static mode does not drift.
        rule.runOnIdle { showSettings.value = false }
        rule.waitForIdle()
        rule.onNodeWithTag("aero_dynamic_mesh_background").assertExists()
        val vividTarget = aeroNowPlayingBackgroundPalette(
            AeroDefaultDynamicPalette, AeroNowPlayingBackgroundIntensity.VIVID)
        rule.waitUntil(timeoutMillis = 5_000) { palette.get() == vividTarget }
        val frozenPhase = phase.get()
        rule.mainClock.advanceTimeBy(1_200)
        assertEquals("Static mode must not drift", frozenPhase, phase.get())

        // 3) Obsidian from Settings: sampler/receipt wrapper is not mounted at all.
        rule.runOnIdle { showSettings.value = true }
        rule.waitForIdle()
        rule.onNodeWithTag("settings_now_playing_background_mode_obsidian")
            .performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundMode.OBSIDIAN,
            repository.preferences.value.nowPlayingBackgroundMode)
        rule.onNodeWithTag("settings_now_playing_background_mode_obsidian").assertIsDisplayed()
        assertEquals(AeroNowPlayingBackgroundIntensity.VIVID,
            repository.preferences.value.nowPlayingBackgroundIntensity)
        rule.runOnIdle { showSettings.value = false }
        rule.waitForIdle()
        rule.onNodeWithTag("aero_dynamic_mesh_background").assertDoesNotExist()
        rule.onNodeWithTag("integration_now_playing_host").assertExists()

        // 4) Animated + Fast: real background drifts and intensity remains preserved.
        rule.runOnIdle { showSettings.value = true }
        rule.waitForIdle()
        rule.onNodeWithTag("settings_now_playing_background_mode_animated")
            .performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_now_playing_background_speed_fast")
            .performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundSpeed.FAST,
            repository.preferences.value.nowPlayingBackgroundSpeed)
        rule.runOnIdle { showSettings.value = false }
        rule.waitForIdle()
        rule.onNodeWithTag("aero_dynamic_mesh_background").assertExists()

        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { playing.value = true }
            rule.mainClock.advanceTimeByFrame()
            val start = runCatching { phase.get() }.getOrDefault(0f)
            rule.mainClock.advanceTimeBy(625)
            val end = phase.get()
            assertNotEquals("Animated mode must advance phase", start, end)
            rule.runOnIdle { playing.value = false }
            rule.mainClock.advanceTimeByFrame()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun settingsBackgroundSearchTermsFindTheRealPanelSection() {
        rule.setContent {
            val preferences by repository.preferences.collectAsStateWithLifecycle()
            // ROOT Settings needs the production dependency graph (AppDao etc.)
            // started by MichiApp; the index itself does not alter preferences.
            MichiTheme(visualPreferences = preferences) {
                SettingsScreen()
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("settings_search_input").performScrollTo()
            .performTextInput("now playing")
        rule.waitForIdle()
        rule.onNodeWithTag("settings_route_appearance").assertExists()
        rule.onNodeWithTag("settings_route_playback").assertDoesNotExist()
    }
    @Test
    fun previewRunsOnlyByExplicitActivationAndStopsOnModeChangeAndTwentySecondCap() {
        rule.setContent {
            val preferences by repository.preferences.collectAsStateWithLifecycle()
            MichiTheme(visualPreferences = preferences) {
                KoinContext(context = localKoin) { SettingsScreen(initialSection = SettingsSection.APPEARANCE) }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("settings_now_playing_background_preview_toggle")
            .performScrollTo()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("settings_now_playing_background_preview_toggle")
                .performSemanticsAction(SemanticsActions.OnClick)
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithText("Detener").assertExists()
            rule.onNodeWithText("Vista previa en movimiento · máximo 20 s").assertExists()

            rule.runOnIdle {
                repository.setNowPlayingBackgroundMode(AeroNowPlayingBackgroundMode.STATIC)
            }
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithText("Ver animación").assertExists()
            rule.onNodeWithText("Paleta estática sin movimiento").assertExists()

            rule.runOnIdle {
                repository.setNowPlayingBackgroundMode(AeroNowPlayingBackgroundMode.ANIMATED)
            }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("settings_now_playing_background_preview_toggle")
                .performSemanticsAction(SemanticsActions.OnClick)
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithText("Detener").assertExists()

            rule.mainClock.advanceTimeBy(20_300L)
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithText("Ver animación").assertExists()

            // Activation budget restarts after Obsidian/high-contrast disables the surface.
            rule.onNodeWithTag("settings_now_playing_background_preview_toggle")
                .performSemanticsAction(SemanticsActions.OnClick)
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(10_000L)
            rule.runOnIdle {
                repository.setNowPlayingBackgroundMode(AeroNowPlayingBackgroundMode.OBSIDIAN)
            }
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                repository.setNowPlayingBackgroundMode(AeroNowPlayingBackgroundMode.ANIMATED)
            }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("settings_now_playing_background_preview_toggle")
                .performSemanticsAction(SemanticsActions.OnClick)
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(11_000L)
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithText("Detener").assertExists()
            rule.mainClock.advanceTimeBy(9_300L)
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithText("Ver animación").assertExists()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

}
