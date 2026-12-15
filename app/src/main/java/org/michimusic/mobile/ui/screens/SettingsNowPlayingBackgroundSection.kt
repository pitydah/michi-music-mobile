package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.BuildConfig
import org.michimusic.mobile.ui.components.AeroSegmentTreatment
import org.michimusic.mobile.ui.components.AeroSegmentedChoice
import org.michimusic.mobile.ui.components.aeroSegmentStacking
import org.michimusic.mobile.ui.motion.AeroDynamicMeshContext
import org.michimusic.mobile.ui.motion.AeroDynamicMeshPolicy
import org.michimusic.mobile.ui.motion.AeroDynamicMeshReason
import org.michimusic.mobile.ui.motion.AeroDynamicMeshSurface
import org.michimusic.mobile.ui.motion.AeroDynamicPalette
import org.michimusic.mobile.ui.motion.aeroDynamicMeshPolicy
import org.michimusic.mobile.ui.motion.rememberAeroDynamicMeshEnvironment
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundMode
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextPrimary
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.VisualPreferences
import org.michimusic.mobile.ui.theme.VisualPreferencesRepository

/** Real viewport bounds of Settings' existing scroller; null outside SettingsScreen. */
internal val LocalSettingsContentViewport = staticCompositionLocalOf<Rect?> { null }

/** Fixed demo palette (base caps R90/G78/B95) for the illustrative preview only. */
internal const val AERO_PREVIEW_MAX_MS: Long = 20_000L

internal val AeroPreviewBasePalette = AeroDynamicPalette(
    upper = Color(0xFF5A1828),
    center = Color(0xFF42234E),
    lower = Color(0xFF231523),
)

internal fun aeroPreviewVisible(preview: Rect?, viewport: Rect?): Boolean {
    if (preview == null || viewport == null) return true
    return preview.right > viewport.left && preview.left < viewport.right &&
        preview.bottom > viewport.top && preview.top < viewport.bottom
}

internal fun aeroNowPlayingPreviewStatus(
    policy: AeroDynamicMeshPolicy,
    mode: AeroNowPlayingBackgroundMode,
): String = when (policy.reason) {
    AeroDynamicMeshReason.BUILD_DISABLED -> "No disponible en esta compilación"
    AeroDynamicMeshReason.OBSIDIAN_MODE -> "Fondo Obsidiana sin movimiento"
    AeroDynamicMeshReason.HIGH_CONTRAST -> "Alto contraste activo · fondo estático"
    AeroDynamicMeshReason.BACKGROUND -> "Vista previa pausada fuera de pantalla"
    AeroDynamicMeshReason.LOW_RAM -> "Memoria limitada · fondo estático"
    AeroDynamicMeshReason.POWER_SAVE -> "Suspendido por ahorro de energía"
    AeroDynamicMeshReason.REDUCED_MOTION -> "Movimiento reducido activo"
    AeroDynamicMeshReason.STATIC_MODE -> "Paleta estática sin movimiento"
    AeroDynamicMeshReason.PAUSED ->
        if (mode == AeroNowPlayingBackgroundMode.ANIMATED)
            "Animado seleccionado · se animará durante la reproducción"
        else "Paleta estática sin movimiento"
    AeroDynamicMeshReason.ACTIVE_ANIMATED -> "Vista previa en movimiento · máximo 20 s"
}

@Composable
internal fun SettingsNowPlayingBackgroundSection(
    visualPreferencesRepo: VisualPreferencesRepository,
    visualPrefs: VisualPreferences,
) {
    val environment = rememberAeroDynamicMeshEnvironment()
    val viewport = LocalSettingsContentViewport.current
    val latestViewport by rememberUpdatedState(viewport)
    val previewBounds = remember { PreviewBoundsHolder() }
    var previewVisible by remember { mutableStateOf(true) }
    var previewRunning by remember { mutableStateOf(false) }

    val startPolicy = aeroDynamicMeshPolicy(
        buildEnabled = BuildConfig.AERO_DYNAMIC_MESH_ENABLED,
        requestedMode = visualPrefs.nowPlayingBackgroundMode,
        context = AeroDynamicMeshContext.PREVIEW,
        playing = true,
        foreground = environment.foreground && previewVisible,
        reducedMotion = visualPrefs.reducedMotion,
        highContrast = visualPrefs.highContrast,
        powerSaveMode = environment.powerSave,
        lowRamDevice = environment.lowRam,
    )
    val canAnimate = startPolicy.allowDrift
    val foreground = environment.foreground && previewVisible
    val effectiveRunning = previewRunning && canAnimate && foreground
    val previewPolicy = aeroDynamicMeshPolicy(
        buildEnabled = BuildConfig.AERO_DYNAMIC_MESH_ENABLED,
        requestedMode = visualPrefs.nowPlayingBackgroundMode,
        context = AeroDynamicMeshContext.PREVIEW,
        playing = effectiveRunning,
        foreground = foreground,
        reducedMotion = visualPrefs.reducedMotion,
        highContrast = visualPrefs.highContrast,
        powerSaveMode = environment.powerSave,
        lowRamDevice = environment.lowRam,
    )

    LaunchedEffect(viewport) {
        val next = aeroPreviewVisible(previewBounds.bounds, viewport)
        if (next != previewVisible) previewVisible = next
    }
    LaunchedEffect(canAnimate, foreground) {
        if (!canAnimate || !foreground) previewRunning = false
    }


    SettingsSectionCard(
        icon = Icons.Default.Palette,
        title = "Fondo ambiental Aero",
        subtitle = "Colores de la portada y movimiento de Now Playing",
        accent = PrimaryPink,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(RoundedCornerShape(16.dp))
                .onGloballyPositioned { coords ->
                    val nextBounds = coords.boundsInRoot()
                    previewBounds.bounds = nextBounds
                    val visible = aeroPreviewVisible(nextBounds, latestViewport)
                    if (visible != previewVisible) previewVisible = visible
                }
                .testTag("settings_now_playing_background_preview")
                .semantics {
                    contentDescription = "Vista previa ilustrativa del fondo ambiental de Now Playing"
                },
        ) {
            AeroDynamicMeshSurface(
                basePalette = AeroPreviewBasePalette,
                intensity = visualPrefs.nowPlayingBackgroundIntensity,
                speed = visualPrefs.nowPlayingBackgroundSpeed,
                policy = previewPolicy,
                highContrast = visualPrefs.highContrast,
                modifier = Modifier.fillMaxSize(),
                testTag = "settings_now_playing_background_preview_surface",
                maxRunMs = AERO_PREVIEW_MAX_MS,
                onRunLimitReached = { previewRunning = false },
            )
            Column(
                modifier = Modifier.align(Alignment.Center).fillMaxWidth().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF7A3B55), Color(0xFF3B2E66)),
                            ),
                        ),
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    "Canción de ejemplo",
                    color = PureWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("Artista de ejemplo", color = TextSecondary, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = null,
                        tint = PureWhite.copy(alpha = 0.88f), modifier = Modifier.size(22.dp))
                    Icon(Icons.Default.PlayArrow, contentDescription = null,
                        tint = PureWhite, modifier = Modifier.size(28.dp))
                    Icon(Icons.Default.SkipNext, contentDescription = null,
                        tint = PureWhite.copy(alpha = 0.88f), modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier.fillMaxWidth(0.65f).height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(PureWhite.copy(alpha = 0.28f)),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Vista previa ilustrativa",
            color = TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.testTag("settings_now_playing_background_preview_disclosure"),
        )
        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = { previewRunning = !previewRunning },
            enabled = canAnimate,
            modifier = Modifier.heightIn(min = 48.dp)
                .testTag("settings_now_playing_background_preview_toggle"),
        ) {
            Text(
                if (previewRunning) "Detener" else "Ver animación",
                color = if (canAnimate) PrimaryPink else TextSecondary.copy(alpha = 0.65f),
            )
        }
        Text(
            aeroNowPlayingPreviewStatus(previewPolicy, visualPrefs.nowPlayingBackgroundMode),
            color = TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.testTag("settings_now_playing_background_status"),
        )
        Spacer(Modifier.height(14.dp))

        BackgroundChoiceGroup(
            title = "Modo",
            choices = AeroNowPlayingBackgroundMode.entries.map { mode ->
                BackgroundChoice(
                    label = mode.label,
                    selected = visualPrefs.nowPlayingBackgroundMode == mode,
                    testTag = "settings_now_playing_background_mode_${mode.name.lowercase()}",
                    onClick = { visualPreferencesRepo.setNowPlayingBackgroundMode(mode) },
                )
            },
        )
        if (visualPrefs.nowPlayingBackgroundMode != AeroNowPlayingBackgroundMode.OBSIDIAN) {
            Spacer(Modifier.height(14.dp))
            BackgroundChoiceGroup(
                title = "Intensidad",
                choices = AeroNowPlayingBackgroundIntensity.entries.map { intensity ->
                    BackgroundChoice(
                        label = intensity.label,
                        selected = visualPrefs.nowPlayingBackgroundIntensity == intensity,
                        testTag =
                            "settings_now_playing_background_intensity_${intensity.name.lowercase()}",
                        onClick = {
                            visualPreferencesRepo.setNowPlayingBackgroundIntensity(intensity)
                        },
                    )
                },
            )
        }
        if (visualPrefs.nowPlayingBackgroundMode == AeroNowPlayingBackgroundMode.ANIMATED) {
            Spacer(Modifier.height(14.dp))
            BackgroundChoiceGroup(
                title = "Velocidad",
                choices = AeroNowPlayingBackgroundSpeed.entries.map { speed ->
                    BackgroundChoice(
                        label = speed.label,
                        selected = visualPrefs.nowPlayingBackgroundSpeed == speed,
                        testTag = "settings_now_playing_background_speed_${speed.name.lowercase()}",
                        onClick = { visualPreferencesRepo.setNowPlayingBackgroundSpeed(speed) },
                    )
                },
            )
        }
    }
}

private class PreviewBoundsHolder {
    var bounds: Rect? = null
}

private data class BackgroundChoice(
    val label: String,
    val selected: Boolean,
    val testTag: String,
    val onClick: () -> Unit,
)

@Composable
private fun BackgroundChoiceGroup(
    title: String,
    choices: List<BackgroundChoice>,
) {
    Text(
        title,
        color = TextPrimary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(7.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = aeroSegmentStacking(maxWidth.value, LocalDensity.current.fontScale)
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEach { choice ->
                    AeroSegmentedChoice(
                        label = choice.label,
                        selected = choice.selected,
                        onClick = choice.onClick,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        treatment = AeroSegmentTreatment.Filter,
                        testTag = choice.testTag,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                choices.forEach { choice ->
                    AeroSegmentedChoice(
                        label = choice.label,
                        selected = choice.selected,
                        onClick = choice.onClick,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        treatment = AeroSegmentTreatment.Filter,
                        testTag = choice.testTag,
                    )
                }
            }
        }
    }
}
