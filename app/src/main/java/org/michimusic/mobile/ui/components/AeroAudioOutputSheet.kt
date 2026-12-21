package org.michimusic.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.playback.AeroAudioOutputPresentation
import org.michimusic.mobile.playback.AeroAudioOutputUiState
import org.michimusic.mobile.playback.AeroMixerPresentation
import org.michimusic.mobile.playback.AeroOutputOption
import org.michimusic.mobile.playback.AeroRouteEvidenceLevel
import org.michimusic.mobile.playback.AeroRouteKind
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * Shared Aero Audio Output Signature visual tokens & components (Annex A §§4.2–4.5).
 */
internal object AeroOutputColors {
    val SheetTop = Color(0xFF0C111A)
    val SheetBottom = Color(0xFF1B2530)
    val SheetBorder = Color(0xFF344454)
    val HeroTop = Color(0xFF10262F)
    val HeroBottom = Color(0xFF162A35)
    val HeroBorderActive = Color(0xFF479DA7)
    val HeroBorderNeutral = Color(0xFF2C3947)
    val HeroIconBgActive = Color(0xFF19434C)
    val HeroIconBgNeutral = Color(0xFF23303E)
    val CyanRail = Color(0xFF55F1FF)
    val RowFill = Color(0xFF171E29)
    val RowBorder = Color(0xFF2C3947)
    val Divider = Color(0xFF283543)
    val AmberPending = Color(0xFFEFBA75)
    val ErrorTint = Color(0xFFF5A0B1)
    val TextPrimary = Color(0xFFE7F0F9)
    val TextMuted = Color(0xFF8E9BAE)
    val TextSub = Color(0xFFA5B8C9)
}

internal fun aeroRouteIcon(kind: AeroRouteKind): ImageVector = when (kind) {
    AeroRouteKind.USB_DAC -> Icons.Filled.Usb
    AeroRouteKind.USB_HEADSET -> Icons.Filled.Headphones
    AeroRouteKind.WIRED_HEADPHONES -> Icons.Filled.Headphones
    AeroRouteKind.BLUETOOTH_MEDIA -> Icons.Filled.Bluetooth
    AeroRouteKind.HDMI_OR_DOCK -> Icons.Filled.GraphicEq
    AeroRouteKind.SPEAKER -> Icons.AutoMirrored.Filled.VolumeUp
    AeroRouteKind.INTERNAL_OR_UNSUPPORTED -> Icons.Filled.Speaker
}

@Composable
internal fun AeroSignatureRail(
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val prefs = LocalVisualPreferences.current
    val glowing = active && !prefs.highContrast
    val color = when {
        glowing -> AeroOutputColors.CyanRail
        prefs.highContrast && active -> PureWhite
        else -> AeroOutputColors.TextMuted.copy(alpha = 0.45f)
    }
    Canvas(modifier = modifier.fillMaxWidth().height(24.dp)) {
        val midY = size.height / 2f
        val path = Path().apply {
            moveTo(0f, midY)
            if (active) {
                val seg = size.width * 0.42f
                cubicTo(seg * 0.18f, midY - 6.dp.toPx(), seg * 0.34f, midY + 6.dp.toPx(), seg * 0.50f, midY)
                cubicTo(seg * 0.66f, midY - 5.dp.toPx(), seg * 0.82f, midY + 5.dp.toPx(), seg, midY)
                lineTo(size.width, midY)
            } else {
                lineTo(size.width, midY)
            }
        }
        if (glowing) {
            drawPath(path, color.copy(alpha = 0.10f), style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, color.copy(alpha = 0.26f), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, color.copy(alpha = 0.90f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(color, radius = 3.5.dp.toPx(), center = Offset(size.width * 0.42f, midY))
        } else {
            drawPath(path, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
internal fun AeroAudioOutputHeroCard(
    state: AeroAudioOutputUiState,
    onOpenMixer: () -> Unit,
    onContinueRecovery: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val prefs = LocalVisualPreferences.current
    val isObserved = state.evidenceLevel == AeroRouteEvidenceLevel.OBSERVED_CURRENT
    val isRecovery = state.evidenceLevel == AeroRouteEvidenceLevel.DISCONNECTED_RECOVERY
    val borderColor = when {
        prefs.highContrast -> PureWhite.copy(alpha = 0.85f)
        isObserved -> AeroOutputColors.HeroBorderActive
        isRecovery -> AeroOutputColors.AmberPending.copy(alpha = 0.65f)
        else -> AeroOutputColors.HeroBorderNeutral
    }
    val statusDot = when {
        isObserved -> AeroOutputColors.CyanRail
        isRecovery || state.evidenceLevel == AeroRouteEvidenceLevel.REQUESTED_PENDING ||
            state.evidenceLevel == AeroRouteEvidenceLevel.ROUTED_ELSEWHERE -> AeroOutputColors.AmberPending
        else -> AeroOutputColors.TextMuted
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    if (prefs.highContrast) listOf(Color(0xFF0A0D12), Color(0xFF0A0D12))
                    else listOf(AeroOutputColors.HeroTop, AeroOutputColors.HeroBottom),
                ),
                RoundedCornerShape(20.dp),
            )
            .testTag("audio_output_current"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isObserved -> AeroOutputColors.HeroIconBgActive
                                isRecovery -> AeroOutputColors.AmberPending.copy(alpha = 0.16f)
                                else -> AeroOutputColors.HeroIconBgNeutral
                            },
                        )
                        .border(
                            1.dp,
                            when {
                                isObserved -> AeroOutputColors.CyanRail.copy(alpha = 0.45f)
                                isRecovery -> AeroOutputColors.AmberPending.copy(alpha = 0.45f)
                                else -> AeroOutputColors.RowBorder
                            },
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = when {
                            isRecovery -> Icons.Filled.WarningAmber
                            state.heroOption != null -> aeroRouteIcon(state.heroOption.kind)
                            !state.host.isLocal -> Icons.Filled.Dns
                            else -> Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = null,
                        tint = when {
                            isObserved -> AeroOutputColors.CyanRail
                            isRecovery -> AeroOutputColors.AmberPending
                            else -> AeroOutputColors.TextPrimary
                        },
                        modifier = Modifier.size(27.dp),
                    )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = state.heroEyebrow,
                        color = if (isObserved) AeroOutputColors.CyanRail else AeroOutputColors.TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp,
                    )
                    Text(
                        text = when {
                            isRecovery -> "DAC USB desconectado"
                            state.heroOption != null -> state.heroOption.displayName
                            !state.host.isLocal -> state.host.name
                            else -> "Salida no confirmada"
                        },
                        color = AeroOutputColors.TextPrimary,
                        fontSize = 19.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            isRecovery -> "Reproducción en pausa segura"
                            state.heroOption != null -> state.heroOption.subtitle
                            !state.host.isLocal -> "Host remoto"
                            else -> "Revisa la conexión de salida"
                        },
                        color = AeroOutputColors.TextSub,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }

                if (isObserved) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(AeroOutputColors.CyanRail.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Ruta observada en uso",
                            tint = AeroOutputColors.CyanRail,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            AeroSignatureRail(active = state.showActiveSignatureRail)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("audio_output_status"),
            ) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(statusDot))
                Text(
                    text = state.heroStatusText,
                    color = AeroOutputColors.TextSub,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }

            val recovery = state.recovery
            if (recovery != null) {
                if (recovery.detail.isNotBlank()) {
                    Text(
                        text = recovery.detail,
                        color = if (recovery.isDestinationRemoved) AeroOutputColors.AmberPending else AeroOutputColors.TextSub,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                if (onContinueRecovery != null || !recovery.canContinue) {
                    Button(
                        onClick = { if (recovery.canContinue) onContinueRecovery?.invoke() },
                        enabled = recovery.canContinue && onContinueRecovery != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PrimaryPinkContainer,
                            disabledContainerColor = AeroOutputColors.HeroIconBgNeutral,
                            disabledContentColor = AeroOutputColors.TextMuted,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("audio_output_recovery_continue"),
                    ) {
                        Text(
                            text = recovery.continueLabel,
                            color = if (recovery.canContinue && onContinueRecovery != null) SurfaceObsidian else AeroOutputColors.TextMuted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            val mixer = state.mixer
            if (mixer != null) {
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(AeroOutputColors.Divider))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onOpenMixer)
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                        .testTag("audio_output_advanced"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = AeroOutputColors.TextSub,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Configuración del DAC",
                            color = AeroOutputColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = if (mixer.requestedRateHz != null) {
                                "Mezclador · ${AeroAudioOutputPresentation.formatRateKhz(mixer.requestedRateHz)}"
                            } else {
                                "Mezclador automático"
                            },
                            color = AeroOutputColors.TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Abrir configuración USB",
                        tint = AeroOutputColors.TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun AeroOutputOptionRow(
    option: AeroOutputOption,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeHighlight = option.isObservedActive || option.isStagedRecoveryTarget
    val border = when {
        option.isStagedRecoveryTarget -> AeroOutputColors.AmberPending.copy(alpha = 0.7f)
        option.isObservedActive -> AeroOutputColors.HeroBorderActive
        option.isRequestedPending -> AeroOutputColors.AmberPending.copy(alpha = 0.5f)
        else -> AeroOutputColors.RowBorder
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(AeroOutputColors.RowFill)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag("audio_output_route_${option.stableUiId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(if (activeHighlight) AeroOutputColors.HeroIconBgActive else Color(0xFF212B37)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = aeroRouteIcon(option.kind),
                contentDescription = null,
                tint = when {
                    option.isObservedActive -> AeroOutputColors.CyanRail
                    option.isStagedRecoveryTarget -> AeroOutputColors.AmberPending
                    else -> AeroOutputColors.TextPrimary
                },
                modifier = Modifier.size(22.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = option.displayName,
                color = AeroOutputColors.TextPrimary,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = when {
                    option.isStagedRecoveryTarget -> "Destino elegido para reanudar"
                    option.isRequestedPending -> "Solicitando salida…"
                    option.isObservedActive -> "En uso · AudioTrack"
                    else -> option.subtitle
                },
                color = when {
                    option.isStagedRecoveryTarget || option.isRequestedPending -> AeroOutputColors.AmberPending
                    option.isObservedActive -> AeroOutputColors.CyanRail
                    else -> AeroOutputColors.TextMuted
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        Icon(
            imageVector = if (option.isObservedActive || option.isStagedRecoveryTarget) Icons.Filled.Check
            else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = if (option.isObservedActive) AeroOutputColors.CyanRail else AeroOutputColors.TextMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AeroUsbMixerDetailView(
    deviceName: String,
    mixer: AeroMixerPresentation,
    onRequestRate: (Int?) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("usb_mixer_studio"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp).testTag("audio_output_back"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = "Volver a salida de audio",
                    tint = AeroOutputColors.TextPrimary,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Configuración USB",
                    color = AeroOutputColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = deviceName,
                    color = AeroOutputColors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(48.dp).testTag("audio_output_close"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Cerrar",
                    tint = AeroOutputColors.TextSub,
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = AeroOutputColors.RowFill,
            border = BorderStroke(1.dp, AeroOutputColors.RowBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "PREFERENCIA DE FRECUENCIA DEL MEZCLADOR",
                    color = AeroOutputColors.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                if (!mixer.isApi34Supported) {
                    Text(
                        text = "Android 14 o superior permite configurar el mezclador USB cuando el dispositivo es compatible.",
                        color = AeroOutputColors.TextSub,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                } else if (mixer.configurableRatesHz.isEmpty()) {
                    Text(
                        text = "Android no ofrece preferencias para esta salida.",
                        color = AeroOutputColors.TextSub,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                } else {
                    AeroSegmentedChoice(
                        label = "Automático",
                        selected = mixer.requestedRateHz == null,
                        onClick = { onRequestRate(null) },
                        treatment = AeroSegmentTreatment.Filter,
                        testTag = "usb_mixer_auto",
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("audio_output_mixer_auto"),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        mixer.configurableRatesHz.forEach { hz ->
                            AeroSegmentedChoice(
                                label = AeroAudioOutputPresentation.formatRateKhz(hz),
                                selected = mixer.requestedRateHz == hz,
                                onClick = { onRequestRate(hz) },
                                treatment = AeroSegmentTreatment.Filter,
                                testTag = "usb_mixer_rate_$hz",
                                modifier = Modifier.heightIn(min = 48.dp).testTag("audio_output_mixer_rate_$hz"),
                            )
                        }
                    }
                    Text(
                        text = mixer.statusMessage,
                        color = AeroOutputColors.TextSub,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }

                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(AeroOutputColors.Divider))

                Text(
                    text = "FRECUENCIAS DECLARADAS POR EL DAC",
                    color = AeroOutputColors.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                if (mixer.declaredRatesHz.isEmpty()) {
                    Text(
                        text = "No especificadas por Android.",
                        color = AeroOutputColors.TextSub,
                        fontSize = 12.sp,
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        mixer.declaredRatesHz.forEach { hz ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF212B37),
                                border = BorderStroke(1.dp, AeroOutputColors.RowBorder),
                            ) {
                                Text(
                                    text = AeroAudioOutputPresentation.formatRateKhz(hz),
                                    color = AeroOutputColors.TextSub,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = "Preferencia solicitada a Android. No mide el reloj físico del DAC.",
                    color = AeroOutputColors.TextMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

/** Discrete Aero recovery banner rendered inside NowPlayingScreen on USB DAC detach. */
@Composable
fun AeroUsbRecoveryNoticeCard(
    targetDisplayName: String?,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
    headline: String = "DAC USB desconectado",
    detail: String = "Tu reproducción está en pausa.",
    continueLabel: String? = targetDisplayName?.let { "Continuar en $it" },
    canContinue: Boolean = targetDisplayName != null,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF1E222B),
        border = BorderStroke(1.dp, AeroOutputColors.AmberPending.copy(alpha = 0.60f)),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("audio_output_recovery_notice"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = AeroOutputColors.AmberPending,
                    modifier = Modifier.size(24.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        color = AeroOutputColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = detail,
                        color = AeroOutputColors.TextSub,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
            Button(
                onClick = onContinue,
                enabled = canContinue && continueLabel != null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = PrimaryPinkContainer,
                    disabledContainerColor = AeroOutputColors.HeroIconBgNeutral,
                    disabledContentColor = AeroOutputColors.TextMuted,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("audio_output_recovery_continue"),
            ) {
                Text(
                    text = continueLabel ?: "Elige una salida disponible",
                    color = if (canContinue && continueLabel != null) SurfaceObsidian else AeroOutputColors.TextMuted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
