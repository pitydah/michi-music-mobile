package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.motion.AeroDynamicMeshPolicy
import org.michimusic.mobile.ui.motion.AeroDynamicMeshReason
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundMode
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.VisualPreferences
import org.michimusic.mobile.ui.theme.VisualPreferencesRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w800dp-h2000dp")
class SettingsNowPlayingBackgroundTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var context: android.content.Context
    private lateinit var repository: VisualPreferencesRepository
    private val viewportState = mutableStateOf<Rect?>(null)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("michi_settings", 0).edit().clear().commit()
        repository = VisualPreferencesRepository(context, UnconfinedTestDispatcher())
        viewportState.value = null
    }

    private fun setSection() {
        compose.setContent {
            val preferences by repository.preferences.collectAsState()
            MichiTheme(visualPreferences = preferences) {
                CompositionLocalProvider(
                    LocalSettingsContentViewport provides viewportState.value,
                    LocalDensity provides Density(1f, 1f),
                ) {
                    Box(Modifier.width(412.dp).testTag("settings_background_host")) {
                        SettingsNowPlayingBackgroundSection(repository, preferences)
                    }
                }
            }
        }
    }

    @Test
    fun selectorsPersistInRealRepositoryAndHideWhenModeDoesNotUseThem() {
        setSection()
        compose.waitForIdle()
        compose.onNodeWithTag("settings_now_playing_background_mode_animated").assertIsSelected()
        compose.onNodeWithTag("settings_now_playing_background_intensity_balanced").assertIsSelected()
        compose.onNodeWithTag("settings_now_playing_background_speed_normal").assertIsSelected()
        compose.onNodeWithTag("settings_now_playing_background_status")
            .assertIsDisplayed()
        compose.onNodeWithText("Animado seleccionado · se animará durante la reproducción")
            .assertIsDisplayed()
        listOf(
            "settings_now_playing_background_mode_obsidian",
            "settings_now_playing_background_mode_animated",
            "settings_now_playing_background_intensity_balanced",
            "settings_now_playing_background_speed_normal",
            "settings_now_playing_background_preview_toggle",
        ).forEach { tag ->
            val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag target height ${bounds.height} >= 48", bounds.height >= 48f)
        }
        val previewBounds = compose.onNodeWithTag("settings_now_playing_background_preview")
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Preview height ${previewBounds.height} within 128..160",
            previewBounds.height in 128f..160f)

        compose.onNodeWithTag("settings_now_playing_background_mode_static").performClick()
        compose.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundMode.STATIC,
            repository.preferences.value.nowPlayingBackgroundMode)
        compose.onNodeWithTag("settings_now_playing_background_mode_static").assertIsSelected()
        compose.onNodeWithTag("settings_now_playing_background_speed_normal")
            .assertDoesNotExist()
        compose.onNodeWithTag("settings_now_playing_background_intensity_balanced")
            .assertIsDisplayed()
        compose.onNodeWithTag("settings_now_playing_background_preview_toggle")
            .assertIsNotEnabled()

        compose.onNodeWithTag("settings_now_playing_background_intensity_vivid").performClick()
        compose.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundIntensity.VIVID,
            repository.preferences.value.nowPlayingBackgroundIntensity)
        compose.onNodeWithTag("settings_now_playing_background_mode_obsidian").performClick()
        compose.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundMode.OBSIDIAN,
            repository.preferences.value.nowPlayingBackgroundMode)
        compose.onNodeWithTag("settings_now_playing_background_intensity_vivid")
            .assertDoesNotExist()
        assertEquals(AeroNowPlayingBackgroundIntensity.VIVID,
            repository.preferences.value.nowPlayingBackgroundIntensity)
        compose.onNodeWithText("Fondo Obsidiana sin movimiento").assertIsDisplayed()
        compose.onNodeWithTag("settings_now_playing_background_preview_toggle")
            .assertIsNotEnabled()

        compose.onNodeWithTag("settings_now_playing_background_mode_animated").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("settings_now_playing_background_intensity_vivid")
            .assertIsSelected()
        compose.onNodeWithTag("settings_now_playing_background_speed_fast").performClick()
        compose.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundSpeed.FAST,
            repository.preferences.value.nowPlayingBackgroundSpeed)
        compose.onNodeWithTag("settings_now_playing_background_preview_toggle")
            .assertIsEnabled()
    }

    @Test
    fun repositoryResetRestoresBackgroundDefaultsWhileSectionIsVisible() {
        setSection()
        compose.waitForIdle()
        compose.onNodeWithTag("settings_now_playing_background_mode_static").performClick()
        compose.onNodeWithTag("settings_now_playing_background_intensity_vivid").performClick()
        compose.waitForIdle()
        assertEquals(AeroNowPlayingBackgroundMode.STATIC,
            repository.preferences.value.nowPlayingBackgroundMode)
        assertEquals(AeroNowPlayingBackgroundIntensity.VIVID,
            repository.preferences.value.nowPlayingBackgroundIntensity)

        compose.runOnIdle { repository.resetAppearance() }
        compose.waitForIdle()
        compose.onNodeWithTag("settings_now_playing_background_mode_animated").assertIsSelected()
        compose.onNodeWithTag("settings_now_playing_background_intensity_balanced").assertIsSelected()
        compose.onNodeWithTag("settings_now_playing_background_speed_normal").assertIsSelected()
        assertEquals("BALANCED",
            context.getSharedPreferences("michi_settings", 0)
                .getString("aero_now_playing_background_intensity", null))
    }

    @Test
    fun previewVisibilityIntersectionAndPolicyDisableAreTruthful() {
        viewportState.value = Rect(0f, 5000f, 1000f, 6000f)
        setSection()
        compose.waitForIdle()
        compose.onNodeWithText("Vista previa pausada fuera de pantalla").assertIsDisplayed()
        compose.onNodeWithTag("settings_now_playing_background_preview_toggle")
            .assertIsNotEnabled()

        compose.runOnIdle { viewportState.value = Rect(0f, 0f, 1000f, 2000f) }
        compose.waitForIdle()
        compose.onNodeWithText("Animado seleccionado · se animará durante la reproducción")
            .assertIsDisplayed()
        compose.onNodeWithTag("settings_now_playing_background_preview_toggle")
            .assertIsEnabled()

        compose.runOnIdle { repository.setReducedMotion(true) }
        compose.waitForIdle()
        compose.onNodeWithText("Movimiento reducido activo").assertIsDisplayed()
        compose.onNodeWithTag("settings_now_playing_background_preview_toggle")
            .assertIsNotEnabled()
    }

    @Test
    fun previewIntersectionHelperUsesRealViewportRectangle() {
        val viewport = Rect(0f, 100f, 400f, 500f)
        assertTrue(aeroPreviewVisible(Rect(10f, 150f, 200f, 300f), viewport))
        assertTrue(!aeroPreviewVisible(Rect(10f, 600f, 200f, 800f), viewport))
        assertTrue(!aeroPreviewVisible(Rect(500f, 150f, 700f, 300f), viewport))
        assertTrue(aeroPreviewVisible(Rect(10f, 150f, 200f, 300f), null))
    }

    @Test
    fun previewStatusMapsEveryPolicyReasonTruthfully() {
        fun status(reason: AeroDynamicMeshReason) = aeroNowPlayingPreviewStatus(
            AeroDynamicMeshPolicy(
                drawPalette = reason != AeroDynamicMeshReason.BUILD_DISABLED &&
                    reason != AeroDynamicMeshReason.OBSIDIAN_MODE,
                allowPaletteLoad = false,
                allowFiniteTransition = true,
                allowDrift = reason == AeroDynamicMeshReason.ACTIVE_ANIMATED,
                reason = reason,
            ),
            AeroNowPlayingBackgroundMode.ANIMATED,
        )
        assertEquals("No disponible en esta compilación", status(AeroDynamicMeshReason.BUILD_DISABLED))
        assertEquals("Fondo Obsidiana sin movimiento", status(AeroDynamicMeshReason.OBSIDIAN_MODE))
        assertEquals("Alto contraste activo · fondo estático",
            status(AeroDynamicMeshReason.HIGH_CONTRAST))
        assertEquals("Vista previa pausada fuera de pantalla",
            status(AeroDynamicMeshReason.BACKGROUND))
        assertEquals("Memoria limitada · fondo estático", status(AeroDynamicMeshReason.LOW_RAM))
        assertEquals("Suspendido por ahorro de energía", status(AeroDynamicMeshReason.POWER_SAVE))
        assertEquals("Movimiento reducido activo", status(AeroDynamicMeshReason.REDUCED_MOTION))
        assertEquals("Paleta estática sin movimiento", status(AeroDynamicMeshReason.STATIC_MODE))
        assertEquals("Animado seleccionado · se animará durante la reproducción",
            status(AeroDynamicMeshReason.PAUSED))
        assertEquals("Vista previa en movimiento · máximo 20 s",
            status(AeroDynamicMeshReason.ACTIVE_ANIMATED))
    }

}
