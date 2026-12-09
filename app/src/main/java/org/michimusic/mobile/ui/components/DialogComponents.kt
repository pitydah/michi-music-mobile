package org.michimusic.mobile.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.michimusic.core.models.Track
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.michimusic.mobile.ui.theme.*
import org.michimusic.mobile.ui.components.premium.AeroFloatingSurface
import org.michimusic.mobile.playback.RemoteQueuePreflightDecision

data class EqBand(val frequencyLabel: String, var gainDb: Float)

@Composable
fun QueueDialog(
    queue: List<Track>,
    currentTrack: Track?,
    onTrackSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    currentIndex: Int = -1,
) {
    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("queue_dialog"),
        ) {
            UI9ModalListViewport(listTag = "ui9_queue_dialog_list", header = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = TertiaryCyan,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Cola de Reproducción",
                            color = PureWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                        )
                    }
                }

            }) {
                if (queue.isEmpty()) {
                    item(key = "ui9_queue_empty") { Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 96.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("No hay canciones en cola", color = OnSurfaceVariant, fontSize = 14.sp)
                    } }
                } else {
                        itemsIndexed(queue) { index, track ->
                            // A song can appear twice in the same queue, so the highlighted row is
                            // the one at the active position, not every row sharing the track id.
                            val isCurrent = if (currentIndex >= 0) index == currentIndex else track.id == currentTrack?.id
                            // Only the active queue row receives a satin technical lip.
                            // No glass blur per row; target/callback semantics remain unchanged.
                            AeroSurface(
                                role = AeroSurfaceRole.Content,
                                finish = if (isCurrent) AeroFinish.Satin else AeroFinish.Plain,
                                modifier = Modifier.fillMaxWidth(),
                                borderStroke = BorderStroke(
                                    if (isCurrent) 0.85.dp else 0.65.dp,
                                    if (isCurrent) TertiaryCyan.copy(alpha = 0.56f) else GlassBorderLow,
                                ),
                                onClick = {
                                    onTrackSelect(index)
                                    onDismiss()
                                },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AlbumArtView(
                                        coverStyle = coverStyleFor(track.coverId.ifEmpty { track.title }),
                                        imageModel = track.coverId,
                                        fallbackMediaUri = track.filepath,
                                        modifier = Modifier.size(40.dp),
                                        cornerRadius = 8.dp,
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = track.title,
                                            color = if (isCurrent) TertiaryCyan else PureWhite,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = track.artist,
                                            color = OnSurfaceVariant,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (isCurrent) {
                                        // Queue selection does not prove active playback; keep the indicator static.
                                        EqualizerWaveBars(isPlaying = false, color = TertiaryCyan)
                                    } else {
                                        Text(
                                            text = formatTimeMillis(track.duration),
                                            color = OnSurfaceVariant,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }
                        }
                }
            }
        }
    }
}
@Composable
fun EqualizerDialog(
    onDismiss: () -> Unit,
) {
    val audioEffects: org.michimusic.player.MichiAudioEffects? = runCatching { org.koin.compose.koinInject<org.michimusic.player.MichiAudioEffects>() }.getOrNull()
    val usbDacManager: org.michimusic.player.UsbDacManager? = runCatching { org.koin.compose.koinInject<org.michimusic.player.UsbDacManager>() }.getOrNull()
    val audioModeManager: org.michimusic.player.AudioModeManager? = runCatching { org.koin.compose.koinInject<org.michimusic.player.AudioModeManager>() }.getOrNull()

    val effectsState by (audioEffects?.effectsState?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.player.AudioEffectsState())
    })
    val dacInfo by (usbDacManager?.dacState?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.player.UsbDacInfo())
    })
    val currentMode by (audioModeManager?.currentMode?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.core.models.AudioProcessingMode.DSP)
    })

    var selectedTab by remember { mutableStateOf(0) }
    // Local presentation state only; the two DSP engines keep their own stores.
    var studioSection by remember { mutableStateOf(0) }
    val dialogMaxHeight = (LocalConfiguration.current.screenHeightDp.dp - 40.dp).coerceAtLeast(280.dp)

    val presets = listOf(
        "Michi Signature",
        "Flat / Plano",
        "Bass Punch",
        "Treble Clarity",
        "Vocal Presence",
        "Cyberpunk EDM",
        "Acoustic Hi-Fi",
        "Rock & Metal",
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .padding(vertical = 12.dp)
                .testTag("equalizer_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = dialogMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                // Header Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (effectsState.isEnabled) TertiaryCyan.copy(alpha = 0.2f) else GlassFillLow)
                                .border(
                                    1.dp,
                                    if (effectsState.isEnabled) TertiaryCyan.copy(alpha = 0.6f) else GlassBorderLow,
                                    RoundedCornerShape(12.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = null,
                                tint = if (effectsState.isEnabled) TertiaryCyan else TextMuted,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        Column {
                            Text(
                                text = "Ecualizador & DSP Studio",
                                color = PureWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = if (effectsState.isEnabled) "DSP HABILITADO" else "BYPASS SOLICITADO",
                                    color = if (effectsState.isEnabled) TertiaryCyan else TextMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (dacInfo.isConnected) {
                                    Text(text = "•", color = TextMuted, fontSize = 10.sp)
                                    Text(
                                        text = "DAC: ${dacInfo.deviceName.take(14)}",
                                        color = PrimaryPink,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = { audioEffects?.resetToFlat() },
                            enabled = studioSection == 0,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.RestartAlt,
                                contentDescription = "Restablecer únicamente las bandas del EQ Android a plano",
                                tint = OnSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Switch(
                            checked = effectsState.isEnabled,
                            onCheckedChange = { audioEffects?.setEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = PureWhite,
                                checkedTrackColor = TertiaryCyanContainer,
                                uncheckedThumbColor = TextMuted,
                                uncheckedTrackColor = GlassFillHigh,
                            ),
                        )

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Cerrar",
                                tint = OnSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Mode Selector Bar (DSP / TRANSPARENT / AUTO). Three equal thirds of a
                // narrow dialog ellipsized "Personalizado", so the group stacks once the
                // rail stops fitting instead of cutting the label.
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stacked = aeroSegmentStacking(
                        availableWidthDp = maxWidth.value,
                        fontScale = LocalDensity.current.fontScale,
                    )
                    val modes = listOf(
                        org.michimusic.core.models.AudioProcessingMode.DSP to "Personalizado",
                        org.michimusic.core.models.AudioProcessingMode.TRANSPARENT to "Sin efectos",
                        org.michimusic.core.models.AudioProcessingMode.AUTO to "Automático",
                    )
                    if (stacked) {
                        AeroSegmentStack {
                            modes.forEach { (m, label) ->
                                AeroSegmentedChoice(
                                    label = label,
                                    selected = currentMode == m,
                                    onClick = { audioModeManager?.setMode(m) },
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "audio_mode_${m.name.lowercase()}",
                                )
                            }
                        }
                    } else {
                        AeroSegmentRail {
                            modes.forEach { (m, label) ->
                                AeroSegmentedChoice(
                                    label = label,
                                    selected = currentMode == m,
                                    onClick = { audioModeManager?.setMode(m) },
                                    modifier = Modifier.weight(1f),
                                    testTag = "audio_mode_${m.name.lowercase()}",
                                )
                            }
                        }
                    }
                }

                if (currentMode == org.michimusic.core.models.AudioProcessingMode.TRANSPARENT) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Modo Sin efectos: Ecualizador y ReplayGain en bypass voluntario en la aplicación. No garantiza ausencia de procesamiento por Android o hardware.",
                        color = TertiaryCyan,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                // Distinct engines need distinct workspaces, not one never-ending scroll.
                // Selecting a workspace does NOT change AudioProcessingMode or enable effects.
                Text("MOTOR DE ECUALIZACIÓN", color = OnSurfaceVariant,
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stacked = aeroSegmentStacking(maxWidth.value, LocalDensity.current.fontScale)
                    if (stacked) {
                        AeroSegmentStack {
                            AeroSegmentedChoice("EQ de Android", selected = studioSection == 0,
                                onClick = { studioSection = 0 }, modifier = Modifier.fillMaxWidth(),
                                testTag = "dsp_studio_android_tab")
                            AeroSegmentedChoice("Auriculares · PEQ", selected = studioSection == 1,
                                onClick = { studioSection = 1 }, modifier = Modifier.fillMaxWidth(),
                                testTag = "dsp_studio_headphones_tab")
                        }
                    } else {
                        AeroSegmentRail {
                            AeroSegmentedChoice("EQ de Android", selected = studioSection == 0,
                                onClick = { studioSection = 0 }, modifier = Modifier.weight(1f),
                                testTag = "dsp_studio_android_tab")
                            AeroSegmentedChoice("Auriculares · PEQ", selected = studioSection == 1,
                                onClick = { studioSection = 1 }, modifier = Modifier.weight(1f),
                                testTag = "dsp_studio_headphones_tab")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                if (studioSection == 1) {
                    Text("PEQ local de seis filtros · perfil guardado no implica salida aplicada.",
                        color = TextSecondary, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    HeadphoneStudioSection()
                } else {
                    Text("EQ Android · bandas y presets dependen de la sesión y el dispositivo.",
                        color = TextSecondary, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(10.dp))

                // Curva ILUSTRATIVA del EQ Android. No representa una medición física.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(SurfaceContainerLowest)
                        .border(1.dp, GlassBorderLow, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                        val width = size.width
                        val height = size.height
                        val midY = height / 2f

                        val gridColor = Color(0x22FFFFFF)
                        val centerLineColor = if (effectsState.isEnabled) TertiaryCyan.copy(alpha = 0.35f) else Color(0x33FFFFFF)

                        drawLine(color = gridColor, start = androidx.compose.ui.geometry.Offset(0f, height * 0.15f), end = androidx.compose.ui.geometry.Offset(width, height * 0.15f), strokeWidth = 1f)
                        drawLine(color = centerLineColor, start = androidx.compose.ui.geometry.Offset(0f, midY), end = androidx.compose.ui.geometry.Offset(width, midY), strokeWidth = 1.5f)
                        drawLine(color = gridColor, start = androidx.compose.ui.geometry.Offset(0f, height * 0.85f), end = androidx.compose.ui.geometry.Offset(width, height * 0.85f), strokeWidth = 1f)

                        val bands = effectsState.bands
                        if (bands.isNotEmpty()) {
                            val path = androidx.compose.ui.graphics.Path()
                            val fillPath = androidx.compose.ui.graphics.Path()

                            val points = bands.mapIndexed { idx, band ->
                                val x = (idx.toFloat() / (bands.size - 1).coerceAtLeast(1)) * width
                                val rawGain = if (effectsState.isEnabled) band.currentGainMilliDb.toFloat() else 0f
                                val normalizedGain = (rawGain / (band.maxGainMilliDb.toFloat().coerceAtLeast(1f))).coerceIn(-1f, 1f)
                                val y = midY - (normalizedGain * (midY * 0.75f))
                                androidx.compose.ui.geometry.Offset(x, y)
                            }

                            path.moveTo(points.first().x, points.first().y)
                            fillPath.moveTo(points.first().x, midY)
                            fillPath.lineTo(points.first().x, points.first().y)

                            for (i in 1 until points.size) {
                                val prev = points[i - 1]
                                val cur = points[i]
                                val cX = (prev.x + cur.x) / 2f
                                path.cubicTo(cX, prev.y, cX, cur.y, cur.x, cur.y)
                                fillPath.cubicTo(cX, prev.y, cX, cur.y, cur.x, cur.y)
                            }

                            fillPath.lineTo(points.last().x, midY)
                            fillPath.close()

                            if (effectsState.isEnabled) {
                                drawPath(
                                    path = fillPath,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            PrimaryPink.copy(alpha = 0.25f),
                                            TertiaryCyan.copy(alpha = 0.08f),
                                            Color.Transparent,
                                        ),
                                    ),
                                )
                            }

                            val curveBrush = if (effectsState.isEnabled) {
                                Brush.horizontalGradient(listOf(TertiaryCyan, PrimaryPink))
                            } else {
                                Brush.horizontalGradient(listOf(TextMuted, TextMuted))
                            }

                            drawPath(
                                path = path,
                                brush = curveBrush,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = 2.5.dp.toPx(),
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                ),
                            )

                            points.forEach { pt ->
                                drawCircle(
                                    color = if (effectsState.isEnabled) TertiaryCyan else TextMuted,
                                    radius = 3.5.dp.toPx(),
                                    center = pt,
                                )
                                if (effectsState.isEnabled) {
                                    drawCircle(
                                        color = PureWhite,
                                        radius = 1.8.dp.toPx(),
                                        center = pt,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Presets Carousel
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(presets) { preset ->
                        val isSelected = effectsState.selectedPreset == preset
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(if (isSelected) PrimaryPinkContainer else GlassFillLow)
                                .border(
                                    1.dp,
                                    if (isSelected) PrimaryPink else GlassBorderLow,
                                    RoundedCornerShape(20.dp),
                                )
                                .clickable { audioEffects?.applyPreset(preset) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = preset,
                                color = if (isSelected) PureWhite else OnSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Tab Selector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceContainerLowest)
                        .padding(3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selectedTab == 0) SurfaceContainer else Color.Transparent)
                            .clickable { selectedTab = 0 }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Bandas del sistema",
                            color = if (selectedTab == 0) PureWhite else TextMuted,
                            fontSize = 12.sp,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selectedTab == 1) SurfaceContainer else Color.Transparent)
                            .clickable { selectedTab = 1 }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "DSP & Dinámica",
                            color = if (selectedTab == 1) PureWhite else TextMuted,
                            fontSize = 12.sp,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (selectedTab == 0) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        effectsState.bands.forEach { band ->
                            val freqLabel = eqCenterFrequencyLabel(band.centerFreqHz)
                            val gainDb = band.currentGainMilliDb / 100f

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(GlassFillLow)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(58.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(SurfaceContainerLowest)
                                        .padding(vertical = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = freqLabel,
                                        color = PureWhite,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                MichiFineSlider(
                                    value = band.currentGainMilliDb.toFloat(),
                                    onValueChange = { audioEffects?.setBandGain(band.index, it.toInt()) },
                                    valueRange = band.minGainMilliDb.toFloat()..band.maxGainMilliDb.toFloat(),
                                    enabled = effectsState.isEnabled,
                                    accentColor = TertiaryCyan,
                                    modifier = Modifier.weight(1f),
                                )

                                Spacer(modifier = Modifier.width(8.dp))

                                Box(
                                    modifier = Modifier.width(54.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Text(
                                        text = eqGainMilliDbLabel(band.currentGainMilliDb),
                                        color = if (gainDb > 0.05f) TertiaryCyan else if (gainDb < -0.05f) PrimaryPink else TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Preamp Slider
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassFillLow)
                                .padding(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(text = "Preamplificador Hi-Fi", fontSize = 12.sp, color = PureWhite, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${if (effectsState.preampGainDb > 0) "+" else ""}${String.format("%.1f", effectsState.preampGainDb)} dB",
                                    fontSize = 12.sp,
                                    color = if (effectsState.preampGainDb != 0f) TertiaryCyan else TextMuted,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            MichiFineSlider(
                                value = effectsState.preampGainDb,
                                onValueChange = { audioEffects?.setPreamp(it) },
                                valueRange = -12f..12f,
                                enabled = effectsState.isEnabled,
                                accentColor = TertiaryCyan,
                            )
                        }

                        // Bass Boost & Virtualizer Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // Bass Boost
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(GlassFillLow)
                                    .padding(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(text = "Bass Boost", fontSize = 11.sp, color = PureWhite, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "${effectsState.bassBoostStrength / 10}%",
                                        fontSize = 11.sp,
                                        color = PrimaryPink,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                MichiFineSlider(
                                    value = effectsState.bassBoostStrength.toFloat(),
                                    onValueChange = { audioEffects?.setBassBoost(it.toInt()) },
                                    valueRange = 0f..1000f,
                                    enabled = effectsState.isEnabled,
                                    accentColor = PrimaryPink,
                                )
                            }

                            // Virtualizer 3D
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(GlassFillLow)
                                    .padding(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(text = "Espacio 3D", fontSize = 11.sp, color = PureWhite, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "${effectsState.virtualizerStrength / 10}%",
                                        fontSize = 11.sp,
                                        color = SecondaryPurple,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                MichiFineSlider(
                                    value = effectsState.virtualizerStrength.toFloat(),
                                    onValueChange = { audioEffects?.setVirtualizer(it.toInt()) },
                                    valueRange = 0f..1000f,
                                    enabled = effectsState.isEnabled,
                                    accentColor = SecondaryPurple,
                                )
                            }
                        }

                        // Loudness Enhancer
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassFillLow)
                                .padding(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(text = "Loudness Enhancer (Nivelador Dinámico)", fontSize = 12.sp, color = PureWhite, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "+${String.format("%.1f", effectsState.loudnessGainMb / 100f)} dB",
                                    fontSize = 12.sp,
                                    color = if (effectsState.loudnessGainMb > 0) TertiaryCyan else TextMuted,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            MichiFineSlider(
                                value = effectsState.loudnessGainMb.toFloat(),
                                onValueChange = { audioEffects?.setLoudness(it.toInt()) },
                                valueRange = 0f..1000f,
                                enabled = effectsState.isEnabled,
                                accentColor = TertiaryCyan,
                            )
                        }
                    }
                }
                } // Fin del espacio de trabajo EQ Android; PEQ mantiene su propia vista.

                Spacer(modifier = Modifier.height(16.dp))

                // Footer Apply Button
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = "Cerrar",
                        color = PureWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

enum class QrScannerPurpose { LINK_PAIRING, HOME_ADMIN }

@Composable
fun QrScannerDialog(
    onScanSuccess: (String) -> Unit,
    onDismiss: () -> Unit,
    purpose: QrScannerPurpose = QrScannerPurpose.LINK_PAIRING,
) {
    var manualCode by remember { mutableStateOf("") }
    val trimmedCode = manualCode.trim()
    // QrPairingParser only accepts the michi://pair URI emitted by the node that
    // wants to be paired (Michi Music Player or a server). A short "MLINK-1234"
    // token is not a pairing payload, so the dialog must not suggest one.
    val looksLikePairingLink = trimmedCode.startsWith("michi://pair")
    val looksLikeHomeQr = runCatching {
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(trimmedCode)
            as? kotlinx.serialization.json.JsonObject
        (obj?.get("type") as? kotlinx.serialization.json.JsonPrimitive)?.content ==
            "michi.aircat.home.enrollment.v1"
    }.getOrDefault(false)
    val looksLikeLegacyUuid = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    ).matches(trimmedCode)
    val validForMode = if (purpose == QrScannerPurpose.HOME_ADMIN)
        looksLikeHomeQr else looksLikePairingLink || looksLikeLegacyUuid
    // Camera capture is optional: a tablet without a sensor, a denied permission or
    // an emulator without a virtual scene must still be able to paste the link.
    val context = LocalContext.current
    var cameraGranted by remember { mutableStateOf(canUseQrScanner(context)) }
    var cameraActive by remember { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        cameraGranted = granted
        cameraActive = granted
    }

    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("qr_scanner_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // A71-S9: at 2.0x the content is taller than the dialog window, and a
                    // plain Column squeezes its last child — the confirm button dropped to
                    // 42.6 dp, below the 48 dp touch target. Scrolling keeps every action at
                    // its declared size instead of clipping it to fit.
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (purpose == QrScannerPurpose.HOME_ADMIN)
                            "Vincular Home para AirCat" else "Vincular Dispositivo",
                        color = PureWhite,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        // A71-S9: without the weight the title keeps the whole row width at
                        // 2.0x and pushes the close button out of the Row, leaving the dialog
                        // with no visible way to dismiss it.
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    // Truthful affordance: the pairing payload is the michi://pair
                    // link that the target node displays. This build has no camera
                    // capture, so it must not promise a viewfinder. CameraX + ZXing
                    // is tracked as its own feature instead of faking one.
                    text = if (purpose == QrScannerPurpose.HOME_ADMIN)
                        "Escaneá el QR administrativo que muestra tu propia autoridad Home. " +
                        "No se aceptan enlaces de pairing, anuncios de red ni códigos de terceros."
                    else "El dispositivo que querés vincular (por ejemplo Michi Music Player) " +
                        "muestra un código QR con un enlace de emparejamiento. Escanealo con " +
                        "la cámara o pegá el enlace manualmente.",
                    color = OnSurfaceVariant,
                    fontSize = 13.sp,
                )

                TextButton(
                    onClick = {
                        if (cameraGranted) cameraActive = !cameraActive
                        else cameraPermission.launch(android.Manifest.permission.CAMERA)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = if (cameraActive) "Ocultar cámara" else "Escanear con la cámara",
                        color = PrimaryPinkContainer,
                        fontSize = 13.sp,
                    )
                }

                if (cameraActive && cameraGranted) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .border(0.65.dp, GlassBorderHigh, RoundedCornerShape(16.dp)),
                    ) {
                        QrCameraScanner(
                            onQrDetected = { payload ->
                                manualCode = payload
                                cameraActive = false
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = manualCode,
                    onValueChange = {
                        manualCode = it
                    },
                    label = { Text(if (purpose == QrScannerPurpose.HOME_ADMIN)
                        "Código administrativo Home" else "Enlace de emparejamiento") },
                    placeholder = { Text(if (purpose == QrScannerPurpose.HOME_ADMIN)
                        "{\"type\":\"michi.aircat.home.enrollment.v1\",…}"
                    else "michi://pair?format=michi-link-pairing&…", color = OnSurfaceVariant) },
                    singleLine = purpose != QrScannerPurpose.HOME_ADMIN,
                    isError = trimmedCode.isNotEmpty() && !validForMode,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = TertiaryCyan),
                    modifier = Modifier.fillMaxWidth().testTag("pairing_link_field"),
                )

                if (trimmedCode.isNotEmpty() && !validForMode) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (purpose == QrScannerPurpose.HOME_ADMIN)
                            "El código debe ser un QR de administración Home válido."
                        else "El QR no es Home, ni michi://pair, ni un código legacy autorizado.",
                        color = ErrorColor,
                        fontSize = 12.sp,
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    // The payload must exist before the action is offered: a disabled
                    // button states the requirement instead of failing on tap.
                    enabled = validForMode,
                    onClick = {
                        onScanSuccess(trimmedCode)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag(if (purpose == QrScannerPurpose.HOME_ADMIN)
                            "home_admin_qr_confirm" else "pairing_link_confirm"),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(if (purpose == QrScannerPurpose.HOME_ADMIN)
                        "Revisar autorización Home" else "Vincular",
                        color = PureWhite, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun ManualConnectionDialog(
    onConnect: (name: String, ip: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var serverName by remember { mutableStateOf("") }
    var ipAddress by remember { mutableStateOf("") }
    var connectionError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("manual_connection_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aeroModalFormViewport()
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Conexión Manual",
                        color = PureWhite,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = serverName,
                    onValueChange = {
                        serverName = it
                        connectionError = null
                    },
                    label = { Text("Nombre del Dispositivo") },
                    placeholder = { Text("Ej. Michi Server", color = OnSurfaceVariant) },
                    singleLine = true,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = TertiaryCyan),
                    modifier = Modifier.fillMaxWidth().testTag("manual_connection_name_field"),
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = ipAddress,
                    onValueChange = {
                        ipAddress = it
                        connectionError = null
                    },
                    label = { Text("IP o nombre local · puerto opcional") },
                    placeholder = { Text("192.168.1.20:8400", color = OnSurfaceVariant) },
                    singleLine = true,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = TertiaryCyan),
                    modifier = Modifier.fillMaxWidth().testTag("manual_connection_endpoint_field"),
                )

                if (connectionError != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = connectionError!!,
                        color = ErrorColor,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("manual_connection_error"),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        val endpoint = parseManualEndpoint(ipAddress)
                        if (endpoint != null) {
                            onConnect(serverName.trim().ifEmpty { "Michi Node" }, endpoint.authority)
                            onDismiss()
                        } else {
                            connectionError = MANUAL_ENDPOINT_ERROR
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("manual_connection_confirm_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Conectar", color = PureWhite, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun CreatePlaylistDialog(
    isCreating: Boolean = false,
    errorMessage: String? = null,
    onCreate: (name: String) -> Unit,
    onDismiss: () -> Unit,
    onCreateWithReceipt: ((String, (Boolean?) -> Unit) -> Unit)? = null,
    canSubmit: Boolean = true,
) {
    var playlistName by remember { mutableStateOf("") }

    Dialog(onDismissRequest = {
        if (!isCreating) onDismiss()
    }, properties = androidx.compose.ui.window.DialogProperties(
        dismissOnBackPress = !isCreating, dismissOnClickOutside = !isCreating)) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("create_playlist_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aeroModalFormViewport()
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Nueva Playlist",
                        color = PureWhite,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val close = rememberUI9RowGuard("create_playlist_close", !isCreating)
                    IconButton(
                        onClick = { close.dispatch(onDismiss) },
                        enabled = close.enabled,
                        modifier = Modifier.size(48.dp).then(close.modifier),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = playlistName,
                    onValueChange = { playlistName = it },
                    placeholder = { Text("Ej. Cyberpunk Chill", color = OnSurfaceVariant) },
                    enabled = canSubmit && !isCreating,
                    singleLine = true,
                    isError = errorMessage != null,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = PrimaryPink),
                    modifier = Modifier.fillMaxWidth().testTag("create_playlist_name_field"),
                )

                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = errorMessage,
                        color = androidx.compose.ui.graphics.Color(0xFFFF5252),
                        fontSize = 12.sp,
                        modifier = ui9LiveStatusModifier().padding(start = 4.dp),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                val admitOutcome = rememberUI9OutcomeAdmission()
                val guard = rememberUI9RowGuard(listOf("create_playlist", playlistName), canSubmit && !isCreating && playlistName.isNotBlank())
                Button(
                    onClick = { guard.dispatch {
                        val trimmed = playlistName.trim()
                        if (canSubmit && trimmed.isNotBlank() && !isCreating) {
                            if (onCreateWithReceipt == null) onCreate(trimmed)
                            else {
                                val receipt = admitOutcome()
                                onCreateWithReceipt(trimmed) { success -> receipt(when (success) {
                                    true -> org.michimusic.mobile.playback.UI9ResultFeedback.CONFIRMED
                                    false -> org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED
                                    null -> null
                                }) }
                            }
                        }
                    } },
                    enabled = guard.enabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .then(guard.modifier)
                        .testTag("create_playlist_confirm_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PrimaryPinkContainer,
                        disabledContainerColor = PrimaryPinkContainer.copy(alpha = 0.5f),
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    if (isCreating) {
                        androidx.compose.material3.CircularProgressIndicator(
                            color = PureWhite,
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Crear Playlist", color = PureWhite, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun AudioRouteDialog(
    onDismiss: () -> Unit,
) {
    val sessionManager: org.michimusic.mobile.playback.PlaybackSessionManager? = runCatching {
        org.koin.compose.koinInject<org.michimusic.mobile.playback.PlaybackSessionManager>()
    }.getOrNull()
    val sessionState by (sessionManager?.sessionState?.collectAsStateWithLifecycle() ?: remember {
        mutableStateOf(org.michimusic.mobile.playback.PlaybackSessionState())
    })

    val usbDacManager: org.michimusic.player.UsbDacManager? = runCatching {
        org.koin.compose.koinInject<org.michimusic.player.UsbDacManager>()
    }.getOrNull()
    val outputDevices by (usbDacManager?.outputDevices?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(emptyList()) })
    val friendlyOutputNames = remember(outputDevices) { audioOutputDisambiguatedNames(outputDevices) }
    val dacInfo by (usbDacManager?.dacState?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(org.michimusic.player.UsbDacInfo()) })
    val selectedId by (usbDacManager?.selectedDeviceId?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })
    val routeStatus by (usbDacManager?.routeStatus?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(org.michimusic.player.AudioRouteStatus.NoDevice) })

    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .testTag("audio_route_dialog"),
        ) {
            val transferGate = remember { UI9ModalGate() }
            var transferAttempt by remember { mutableStateOf<Any?>(null) }
            var routeNotice by remember { mutableStateOf<String?>(null) }
            var handoffReceipt by remember { mutableStateOf<org.michimusic.mobile.playback.UI9HandoffReceipt?>(null) }
            androidx.compose.runtime.LaunchedEffect(sessionState.activeEndpoint.id, sessionManager?.currentSessionEpoch, handoffReceipt) {
                val receipt = handoffReceipt ?: return@LaunchedEffect
                if (sessionManager?.ui9HandoffReceiptCurrent(receipt) != true) {
                    handoffReceipt = null
                    routeNotice = null
                }
            }
            var physicalAttempt by remember { mutableStateOf<UI9PhysicalRouteAttempt?>(null) }
            val admitOutcome = rememberUI9OutcomeAdmission()
            androidx.compose.runtime.DisposableEffect(transferGate) {
                onDispose { transferGate.invalidate() }
            }
            androidx.compose.runtime.LaunchedEffect(transferAttempt) {
                val token = transferAttempt ?: return@LaunchedEffect
                kotlinx.coroutines.delay(10000L)
                if (transferAttempt === token && transferGate.isBusy) {
                    // The handoff may still finish. Do not resend or call it rejected.
                    routeNotice = "Traspaso aún no confirmado; puedes cerrar este panel"
                }
            }
            androidx.compose.runtime.LaunchedEffect(physicalAttempt, selectedId, routeStatus,
                sessionState.activeEndpoint.id, sessionState.isRemoteActive) {
                val attempt = physicalAttempt ?: return@LaunchedEffect
                val result = ui9PhysicalRouteResult(attempt, selectedId, routeStatus,
                    sessionState.activeEndpoint.isLocal && !sessionState.isRemoteActive,
                    sessionManager?.currentSessionEpoch)
                if (result != null && physicalAttempt === attempt) {
                    physicalAttempt = null
                    routeNotice = result.message
                    val live = usbDacManager?.routeStatus?.value
                    val actualSelected = usbDacManager?.selectedDeviceId?.value
                    val actualSession = sessionManager?.sessionState?.value
                    val stillObserved = live == routeStatus && actualSelected == selectedId &&
                        sessionManager?.currentSessionEpoch == attempt.epoch &&
                        actualSession?.activeEndpoint?.isLocal != false && actualSession?.isRemoteActive != true
                    attempt.finish(if (stillObserved) result.feedback else null)
                }
            }
            androidx.compose.runtime.LaunchedEffect(physicalAttempt) {
                val attempt = physicalAttempt ?: return@LaunchedEffect
                kotlinx.coroutines.delay(5000L)
                if (physicalAttempt === attempt) {
                    physicalAttempt = null
                    routeNotice = "Salida solicitada; enrutamiento todavía no verificado"
                    attempt.finish(null)
                }
            }
            UI9ModalListViewport(listTag = "ui9_audio_route_list", header = {
                Column(Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(TertiaryCyan.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Headphones,
                                contentDescription = null,
                                tint = TertiaryCyan,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Column {
                            Text(
                                text = "Enrutamiento de Audio",
                                color = PureWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Endpoints Michi & Salidas Locales",
                                color = TextSecondary,
                                fontSize = 11.sp,
                            )
                        }
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Reproductor y salida física son controles diferentes.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                )
                }
            }, footer = {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ui9_audio_route_done"),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("Listo", color = PureWhite, fontWeight = FontWeight.Bold) }
                routeNotice?.let { notice ->
                    Text(notice, color = TextSecondary, fontSize = 12.sp,
                        modifier = ui9LiveStatusModifier().testTag("ui9_audio_route_notice"))
                }
            }) {
                    // Section 1: Endpoints Michi
                    item {
                        Text(
                            text = "REPRODUCIR EN",
                            color = PrimaryPink,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                        )
                    }

                    items(sessionState.availableEndpoints) { endpoint ->
                        val isCurrent = sessionState.activeEndpoint.id == endpoint.id
                        val icon = when (endpoint.type) {
                            org.michimusic.mobile.playback.EndpointType.LOCAL_PHONE -> Icons.Filled.Headphones
                            org.michimusic.mobile.playback.EndpointType.DESKTOP_PLAYER -> Icons.Filled.LaptopMac
                            org.michimusic.mobile.playback.EndpointType.SERVER -> Icons.Filled.Dns
                            org.michimusic.mobile.playback.EndpointType.STREAM_RECEIVER, org.michimusic.mobile.playback.EndpointType.ROOM -> Icons.Filled.Speaker
                            org.michimusic.mobile.playback.EndpointType.UNKNOWN -> Icons.Filled.Speaker
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isCurrent) PrimaryPinkContainer.copy(alpha = 0.095f) else GlassFillLow)
                                .border(
                                    0.75.dp,
                                    if (isCurrent) PrimaryPink else GlassBorderLow,
                                    RoundedCornerShape(14.dp),
                                )
                                .heightIn(min = 48.dp)
                                .ui9RowClickable(listOf("output_host", endpoint, sessionManager?.currentSessionEpoch),
                                    enabled = sessionManager != null && transferAttempt == null) {
                                    val manager = sessionManager ?: return@ui9RowClickable
                                    val token = transferGate.begin() ?: return@ui9RowClickable
                                    physicalAttempt?.finish?.invoke(null)
                                    physicalAttempt = null
                                    transferAttempt = token
                                    val finish = admitOutcome()
                                    handoffReceipt = null
                                    routeNotice = "Traspaso en curso; destino pendiente de verificar"
                                    try {
                                        manager.handoffWithReceipt(endpoint) { receipt ->
                                            if (transferGate.finish(token, success = false)) {
                                                transferAttempt = null
                                                val current = manager.ui9HandoffReceiptCurrent(receipt)
                                                handoffReceipt = receipt.takeIf { current }
                                                routeNotice = if (current) ui9TypedHandoffNotice(receipt)
                                                    else "Traspaso sustituido; resultado retirado"
                                                finish(if (current) manager.ui9HandoffFeedback(receipt) else null)
                                            }
                                        }
                                    } catch (error: Exception) {
                                        if (transferGate.finish(token, success = false)) {
                                            transferAttempt = null
                                            routeNotice = ui9HandoffNotice(false, "")
                                            finish(null)
                                        }
                                    }
                                }
                                .padding(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(if (isCurrent) PrimaryPink.copy(alpha = 0.25f) else GlassFillHigh),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = if (isCurrent) PrimaryPink else PureWhite,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }

                                    Column {
                                        Text(
                                            text = endpoint.name,
                                            color = if (isCurrent) PrimaryPink else PureWhite,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = if (endpoint.isLocal) "Reproductor local de este teléfono" else "Nodo remoto en red local",
                                            color = TextMuted,
                                            fontSize = 10.sp,
                                        )
                                    }
                                }

                                if (isCurrent) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(PrimaryPink),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Activo",
                                            tint = SurfaceObsidian,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Section 2: Salida Física de Audio de Este Teléfono (si está activo localmente)
                    if (sessionState.activeEndpoint.isLocal) {
                        item {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "SALIDA DE AUDIO DE ESTE TELÉFONO",
                                color = TertiaryCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.5.sp,
                            )
                        }

                        if (dacInfo.isConnected) {
                            item {
                                val statusLabel = usbDacRouteLabel(routeStatus, dacInfo.deviceId)
                                val ratesStr = if (dacInfo.sampleRates.isNotEmpty()) {
                                    "Frecuencias declaradas: " + dacInfo.sampleRates.joinToString(", ") { "${it / 1000.0} kHz" }
                                } else {
                                    "Frecuencias: No especificadas"
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(TertiaryCyan.copy(alpha = 0.12f))
                                        .border(1.dp, TertiaryCyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                        .padding(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Usb,
                                            contentDescription = null,
                                            tint = TertiaryCyan,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Column {
                                            Text(
                                                text = "DAC USB: ${dacInfo.deviceName} ($statusLabel)",
                                                color = TertiaryCyan,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                text = ratesStr,
                                                color = TextSecondary,
                                                fontSize = 9.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (dacInfo.isConnected) {
                            item { UsbMixerStudioSection() }
                        }
                        items(outputDevices, key = { "audio_output_${it.id}" }) { device ->
                            val isCurrentSelected = (selectedId == device.id) || (selectedId == null && device.isSelected)
                            val isObservedActive = isObservedOutputInUse(routeStatus, device.id)
                            val icon = when {
                                device.isUsbDac -> Icons.Filled.Usb
                                device.isUsbHeadset -> Icons.Filled.Headphones
                                device.isBluetooth -> Icons.Filled.Bluetooth
                                device.isWired -> Icons.Filled.Headphones
                                else -> Icons.Filled.Speaker
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isCurrentSelected) TertiaryCyan.copy(alpha = 0.15f) else GlassFillLow)
                                    .border(
                                        1.dp,
                                        if (isCurrentSelected) TertiaryCyan else GlassBorderLow,
                                        RoundedCornerShape(14.dp),
                                    )
                                    .heightIn(min = 48.dp)
                                    .ui9RowClickable(listOf("output_usb", device, sessionManager?.currentSessionEpoch),
                                        enabled = usbDacManager != null && transferAttempt == null) {
                                        val manager = usbDacManager ?: return@ui9RowClickable
                                        if (sessionManager?.sessionState?.value?.activeEndpoint?.isLocal == false ||
                                            sessionManager?.sessionState?.value?.isRemoteActive == true || transferGate.isBusy) return@ui9RowClickable
                                        val finish = admitOutcome()
                                        physicalAttempt?.finish?.invoke(null)
                                        handoffReceipt = null
                                        val prior = manager.routeStatus.value
                                        val attempt = UI9PhysicalRouteAttempt(device.id, prior, sessionManager?.currentSessionEpoch,
                                            System.currentTimeMillis(), finish)
                                        physicalAttempt = attempt
                                        routeNotice = "Salida solicitada; esperando observación de Android"
                                        try {
                                            manager.selectDevice(device.id)
                                        } catch (error: Exception) {
                                            if (physicalAttempt === attempt) {
                                                physicalAttempt = null
                                                routeNotice = "No se pudo verificar el cambio de salida"
                                                finish(null)
                                            }
                                        }
                                    }
                                    .padding(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(if (isCurrentSelected) TertiaryCyan.copy(alpha = 0.25f) else GlassFillHigh),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = if (isCurrentSelected) TertiaryCyan else PureWhite,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }

                                        Column {
                                            Text(
                                                text = friendlyOutputNames[device.id] ?: audioOutputFriendlyName(device),
                                                color = if (isCurrentSelected || isObservedActive) TertiaryCyan else PureWhite,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = if (isObservedActive) "En uso · AudioTrack" else if (isCurrentSelected) "Solicitado · pendiente" else "Disponible · no activo",
                                                color = TextMuted,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }

                                    if (isObservedActive || isCurrentSelected) {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(if (isObservedActive) TertiaryCyan else GlassFillHigh),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = if (isObservedActive) "En uso confirmado" else "Salida solicitada",
                                                tint = if (isObservedActive) SurfaceObsidian else TertiaryCyan,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
            }
        }
    }
}

@Composable
fun PinPairingDialog(
    deviceName: String,
    onConfirm: (pin: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("pin_pairing_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aeroModalFormViewport()
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(TertiaryCyan.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Key,
                                contentDescription = null,
                                tint = TertiaryCyan,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Column {
                            Text(
                                text = "Código PIN",
                                color = PureWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = deviceName,
                                color = TextSecondary,
                                fontSize = 11.sp,
                            )
                        }
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Ingresa el código PIN de 6 dígitos mostrado en la pantalla de $deviceName",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = pin,
                    onValueChange = {
                        if (it.length <= 8) {
                            pin = it
                            error = null
                        }
                    },
                    placeholder = { Text("000000", color = OnSurfaceVariant) },
                    singleLine = true,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = TertiaryCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pin_input_field"),
                )

                if (error != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = error!!, color = ErrorColor, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (pin.trim().isNotEmpty()) {
                            onConfirm(pin.trim())
                            onDismiss()
                        } else {
                            error = "Ingresa el código PIN"
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("confirm_pin_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Vincular", color = PureWhite, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun ReceiverButtonPairingDialog(
    deviceName: String,
    onConfirm: (pin: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("receiver_button_pairing_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aeroModalFormViewport()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(TertiaryCyan.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speaker,
                        contentDescription = null,
                        tint = TertiaryCyan,
                        modifier = Modifier.size(32.dp),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Autorización de Receptor",
                    color = PureWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "Ingresa el código PIN o clave de autorización mostrado en $deviceName para autorizar la conexión:",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = pin,
                    onValueChange = {
                        if (it.length <= 8) {
                            pin = it
                            error = null
                        }
                    },
                    placeholder = { Text("Código PIN (ej. 123456)", color = OnSurfaceVariant) },
                    singleLine = true,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = TertiaryCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("receiver_pin_input_field"),
                )

                if (error != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = error!!, color = ErrorColor, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (pin.trim().isEmpty()) {
                            error = "Debes ingresar el código PIN mostrado por el dispositivo"
                            return@Button
                        }
                        onConfirm(pin.trim())
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("confirm_receiver_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Confirmar Emparejamiento", color = PureWhite, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderLow),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Cancelar", color = PureWhite)
                }
            }
        }
    }
}

@Composable
fun PlayerPasswordPairingDialog(
    deviceName: String,
    onConfirm: (username: String, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("player_password_pairing_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aeroModalFormViewport()
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(TertiaryCyan.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LaptopMac,
                                contentDescription = null,
                                tint = TertiaryCyan,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Column {
                            Text(
                                text = "Autenticación",
                                color = PureWhite,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = deviceName,
                                color = TextSecondary,
                                fontSize = 11.sp,
                            )
                        }
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Ingresa las credenciales configuradas en $deviceName:",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = username,
                    onValueChange = {
                        username = it
                        error = null
                    },
                    placeholder = { Text("Usuario (opcional)", color = OnSurfaceVariant) },
                    singleLine = true,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = TertiaryCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("player_username_input_field"),
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        error = null
                    },
                    placeholder = { Text("Contraseña", color = OnSurfaceVariant) },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                    ),
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = TertiaryCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("player_password_input_field"),
                )

                if (error != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = error!!, color = ErrorColor, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (password.trim().isEmpty()) {
                            error = "Ingresa la contraseña del reproductor"
                            return@Button
                        }
                        onConfirm(username.trim(), password.trim())
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("confirm_player_password_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Emparejar", color = PureWhite, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun AddTracksDialog(
    availableTracks: List<Track>,
    isLoadingTracks: Boolean,
    isSaving: Boolean,
    onConfirm: (List<org.michimusic.data.repository.UI9PlaylistTrackEvidence>, (org.michimusic.data.repository.UI9PlaylistEditResult) -> Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val gate = remember { UI9ModalGate() }
    var busy by remember { mutableStateOf(false) }
    var deadline by remember { mutableStateOf<UI9ModalOutcomeDeadline?>(null) }
    UI9ModalOutcomeDeadlineEffect(deadline)
    var error by remember { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<org.michimusic.data.repository.UI9PlaylistTrackEvidence>() }
    val catalog = remember(availableTracks) { org.michimusic.data.repository.UI9PlaylistCatalogEvidence(availableTracks) }
    val latestCatalog by androidx.compose.runtime.rememberUpdatedState(catalog)
    val latestSaving by androidx.compose.runtime.rememberUpdatedState(isSaving)
    val latestLoading by androidx.compose.runtime.rememberUpdatedState(isLoadingTracks)
    val latestConfirm by androidx.compose.runtime.rememberUpdatedState(onConfirm)
    val latestDismiss by androidx.compose.runtime.rememberUpdatedState(onDismiss)
    val uniqueTracks = catalog.uniqueTracks
    androidx.compose.runtime.DisposableEffect(gate) { onDispose { gate.invalidate() } }
    val dismissible = !busy && gate.canDismiss(externalBusy = isSaving)
    fun dismiss() { if (gate.tryClose(externalBusy = latestSaving)) latestDismiss() }
    fun confirm(admit: () -> (org.michimusic.mobile.playback.UI9ResultFeedback?) -> Unit) {
        if (latestSaving || latestLoading || !gate.isOpen || selected.isEmpty()) return
        val snapshot = selected.toList()
        if (!latestCatalog.matches(snapshot)) {
            error = "La selección cambió. Desmarca las canciones y vuelve a seleccionarlas."
            return
        }
        val token = gate.begin() ?: return
        val receipt = admit()
        busy = true
        error = null
        fun complete(result: org.michimusic.data.repository.UI9PlaylistEditResult): Boolean {
            val applied = result == org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED
            val finished = if (result == org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
                gate.finishUncertain(token) else gate.finish(token, applied)
            if (!finished) return false
            deadline = null
            busy = false
            receipt(when (result) {
                org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED -> org.michimusic.mobile.playback.UI9ResultFeedback.CONFIRMED
                org.michimusic.data.repository.UI9PlaylistEditResult.CONFLICT,
                org.michimusic.data.repository.UI9PlaylistEditResult.INVALID -> org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED
                else -> null
            })
            if (applied) latestDismiss()
            else error = if (result == org.michimusic.data.repository.UI9PlaylistEditResult.CONFLICT)
                "La playlist o la biblioteca cambió. Cierra y vuelve a abrir para revisar."
            else if (result == org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
                "No se pudo verificar el resultado. Cierra y revisa la playlist antes de repetirlo."
            else "No se pudieron añadir las canciones. Revisa la selección."
            return true
        }
        deadline = UI9ModalOutcomeDeadline { complete(org.michimusic.data.repository.UI9PlaylistEditResult.FAILED) }
        try { latestConfirm(snapshot, ::complete) }
        catch (cancelled: kotlinx.coroutines.CancellationException) {
            complete(org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
            throw cancelled
        }
        catch (error: Exception) {
            if (!gate.isBusy) throw error
            complete(org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
        }
    }

    Dialog(onDismissRequest = { dismiss() }, properties = androidx.compose.ui.window.DialogProperties(
        dismissOnBackPress = dismissible, dismissOnClickOutside = dismissible)) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("add_tracks_dialog"),
        ) {
            val admit = rememberUI9OutcomeAdmission()
            UI9ModalListViewport(listTag = "add_tracks_dialog_list", header = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Añadir Canciones",
                            color = PureWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (selected.isNotEmpty()) {
                            Text(
                                text = "${selected.size} seleccionadas",
                                color = TertiaryCyan,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    IconButton(onClick = { dismiss() },
                        enabled = gate.canDismiss(externalBusy = isSaving),
                        modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }, footer = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val stale = selected.isNotEmpty() && !catalog.matches(selected.toList())
                val canConfirm = gate.isOpen && selected.isNotEmpty() && !busy && !isSaving && !isLoadingTracks && !stale
                Button(
                    onClick = { confirm(admit) },
                    enabled = canConfirm,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("add_tracks_dialog_confirm_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (canConfirm) PrimaryPinkContainer else PrimaryPinkContainer.copy(alpha = 0.4f),
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    if (busy || (isSaving && !gate.requiresReview)) {
                        CircularProgressIndicator(
                            color = PureWhite,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Text(
                            text = if (selected.isEmpty()) "Añadir" else "Añadir (${selected.size})",
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (stale && !busy) Text("Hay canciones que cambiaron. Revisa la selección.",
                    color = MaterialTheme.colorScheme.error, modifier = ui9LiveStatusModifier())
                error?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error,
                        modifier = ui9LiveStatusModifier().testTag("ui9_append_error"))
                }
                if (gate.isOpen && selected.isNotEmpty() && !busy && !isSaving) {
                    UI9ModalTextAction(identity = listOf(gate, "clear", selected.toList()),
                        onClick = { if (gate.isOpen && !latestSaving) { selected.clear(); error = null } },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Limpiar selección") }
                }
                }
            }) {
                when {
                    isLoadingTracks -> item(key = "ui9_append_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 96.dp)
                                .testTag("add_tracks_dialog_loading"),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = TertiaryCyan)
                        }
                    }

                    uniqueTracks.isEmpty() -> item(key = "ui9_append_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 96.dp)
                                .testTag("add_tracks_dialog_empty"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                    contentDescription = null,
                                    tint = TextMuted,
                                    modifier = Modifier.size(40.dp),
                                )
                                Text(
                                    text = "No hay canciones disponibles para añadir",
                                    color = TextSecondary,
                                    fontSize = 13.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                )
                            }
                        }
                    }

                    else -> {
                            items(uniqueTracks, key = { "track:${it.id}" }) { track ->
                                val evidence = org.michimusic.data.repository.UI9PlaylistTrackEvidence.capture(track)
                                val isSelected = selected.any { it.id == track.id }
                                AddTracksDialogRow(
                                    track = track,
                                    isSelected = isSelected,
                                    enabled = gate.isOpen && !busy && !isSaving && !isLoadingTracks,
                                    onToggle = {
                                        if (gate.isOpen && !latestSaving && !latestLoading) {
                                            if (selected.any { it.id == evidence.id }) selected.removeAll { it.id == evidence.id }
                                            else if (latestCatalog.contains(evidence)) selected.add(evidence)
                                            error = null
                                        }
                                    },
                                )
                            }
                    }
                }
            }
        }
    }
}

@Composable
fun RemoveTrackFromPlaylistDialog(
    trackTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("remove_track_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
            ) {
                Text(
                    text = "Quitar de la playlist",
                    color = PureWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "¿Quieres quitar \"$trackTitle\" de esta playlist?",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("remove_track_dialog_cancel_button"),
                        border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderLow),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Cancelar", color = PureWhite)
                    }

                    Button(
                        onClick = onConfirm,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("remove_track_dialog_confirm_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Quitar", color = PureWhite, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun DeletePlaylistDialog(
    isDeleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = { if (!isDeleting) onDismiss() }) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("delete_playlist_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
            ) {
                Text(
                    text = "Eliminar playlist",
                    color = PureWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "¿Quieres eliminar esta playlist? Las canciones no se eliminarán del dispositivo.",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isDeleting,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("delete_playlist_dialog_cancel_button"),
                        border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderLow),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Cancelar", color = PureWhite)
                    }

                    Button(
                        onClick = onConfirm,
                        enabled = !isDeleting,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("delete_playlist_dialog_confirm_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isDeleting) PrimaryPinkContainer.copy(alpha = 0.4f) else PrimaryPinkContainer,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (isDeleting) {
                            CircularProgressIndicator(
                                color = PureWhite,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Text("Eliminar", color = PureWhite, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RenamePlaylistDialog(
    currentName: String,
    isSaving: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var textValue by remember {
        mutableStateOf(TextFieldValue(text = currentName, selection = TextRange(0, currentName.length)))
    }

    Dialog(onDismissRequest = { if (!isSaving) onDismiss() }) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("rename_playlist_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aeroModalFormViewport()
                    .padding(20.dp),
            ) {
                Text(
                    text = "Renombrar playlist",
                    color = PureWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = textValue,
                    onValueChange = { textValue = it },
                    singleLine = true,
                    shape = AeroDialogFieldShape,
                    colors = aeroDialogFieldColors(accent = PrimaryPink),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_playlist_dialog_field"),
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("rename_playlist_dialog_cancel_button"),
                        border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderLow),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Cancelar", color = PureWhite)
                    }

                    val trimmedName = textValue.text.trim()
                    val canConfirm = trimmedName.isNotEmpty() && !isSaving
                    Button(
                        onClick = { onConfirm(trimmedName) },
                        enabled = canConfirm,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("rename_playlist_dialog_confirm_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PrimaryPinkContainer,
                            disabledContainerColor = PrimaryPinkContainer.copy(alpha = 0.4f),
                        ),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                color = PureWhite,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Text("Guardar", color = PureWhite, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddTracksDialogRow(
    track: Track,
    isSelected: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) SecondaryPurple.copy(alpha = 0.15f) else GlassFillLow)
            .border(1.dp, if (isSelected) SecondaryPurple else GlassBorderLow, RoundedCornerShape(12.dp))
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(10.dp)
            .testTag("add_tracks_dialog_track_${track.id}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AlbumArtView(
                coverStyle = coverStyleFor(track.coverId.ifEmpty { track.title }),
                imageModel = track.filepath.ifEmpty { track.coverId },
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = PureWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artist,
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) SecondaryPurple else Color.Transparent)
                    .border(1.dp, if (isSelected) SecondaryPurple else GlassBorderHigh, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "Seleccionada",
                        tint = PureWhite,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

/**
 * Pre-dispatch interactive dialog prompting user to choose between REPLACE, APPEND, or CANCEL
 * when sending a new queue to an active remote playback host (K49-03).
 */
@Composable
fun RemoteQueueConfirmationDialog(
    confirmation: RemoteQueuePreflightDecision.ConfirmationRequired,
    onConfirmReplace: () -> Unit,
    onConfirmAppend: () -> Unit,
    onDismiss: () -> Unit,
) {
    val gate = remember(confirmation.ticket.ticketId) { UI9ModalGate() }
    androidx.compose.runtime.DisposableEffect(gate) { onDispose { gate.invalidate() } }
    var resolved by remember(gate) { mutableStateOf(false) }
    fun resolve(action: () -> Unit) {
        if (gate.tryClose()) { resolved = true; action() }
    }
    androidx.compose.runtime.key(gate) {
    Dialog(onDismissRequest = { resolve(onDismiss) }) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("remote_queue_confirmation_dialog"),
        ) {
            val closeGuard = rememberUI9RowGuard(listOf(gate, "close"), !resolved)
            val replaceGuard = rememberUI9RowGuard(listOf(gate, "replace"), !resolved)
            val appendGuard = rememberUI9RowGuard(listOf(gate, "append"), !resolved)
            val cancelGuard = rememberUI9RowGuard(listOf(gate, "cancel"), !resolved)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = TertiaryCyan,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Cola en ${confirmation.destinationName}",
                            color = PureWhite,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { closeGuard.dispatch { resolve(onDismiss) } },
                        enabled = !resolved,
                        modifier = Modifier.then(closeGuard.modifier).testTag("remote_queue_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                val subtitle = buildString {
                    append("El host remoto tiene ")
                    append(confirmation.remoteQueueSize)
                    append(" pista(s) en su cola activa")
                    if (!confirmation.remoteActiveTrackTitle.isNullOrBlank()) {
                        append(" (reproduciendo: \"${confirmation.remoteActiveTrackTitle}\")")
                    }
                    append(". ¿Deseas reemplazarla o añadir las ")
                    append(confirmation.proposedTracks.size)
                    append(" pista(s) al final?")
                }

                Text(
                    text = subtitle,
                    color = TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )

                Spacer(modifier = Modifier.height(20.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { replaceGuard.dispatch { resolve(onConfirmReplace) } },
                        enabled = !resolved,
                        modifier = Modifier
                            .then(replaceGuard.modifier)
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("remote_queue_replace_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TertiaryCyan,
                            contentColor = PureWhite,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = "Reemplazar cola",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }

                    OutlinedButton(
                        onClick = { appendGuard.dispatch { resolve(onConfirmAppend) } },
                        enabled = !resolved,
                        modifier = Modifier
                            .then(appendGuard.modifier)
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("remote_queue_append_button"),
                        border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderLow),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = "Añadir al final",
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }

                    OutlinedButton(
                        onClick = { cancelGuard.dispatch { resolve(onDismiss) } },
                        enabled = !resolved,
                        modifier = Modifier
                            .then(cancelGuard.modifier)
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("remote_queue_cancel_button"),
                        border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderLow),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = "Cancelar",
                            color = TextSecondary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
fun ServerPinChoiceDialog(
    deviceName: String,
    onUsePin: () -> Unit,
    onUseLegacyQr: () -> Unit,
    onDismiss: () -> Unit,
    onUseHome: (() -> Unit)? = null,
    capabilityMessage: String? = null,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vincular $deviceName") },
        text = {
            Text(
                capabilityMessage ?: if (onUseHome != null) {
                    "Home es la modalidad recomendada. También podés iniciar una sesión PIN " +
                        "convencional; el servidor mostrará un código y el alcance de esa sesión " +
                        "no equivale a Home."
                } else {
                    "Este servidor admite una sesión PIN. Si elegís PIN, el servidor " +
                        "mostrará un código que deberás introducir acá. También podés " +
                        "usar el QR legacy generado por su administrador."
                },
            )
        },
        confirmButton = {
            if (onUseHome != null) {
                androidx.compose.material3.TextButton(onClick = onUseHome) {
                    Text("Usar Home")
                }
            } else {
                androidx.compose.material3.TextButton(onClick = onUsePin) {
                    Text("Usar PIN")
                }
            }
        },
        dismissButton = {
            if (onUseHome != null) {
                androidx.compose.material3.TextButton(onClick = onUsePin) {
                    Text("Usar PIN")
                }
            } else {
                androidx.compose.material3.TextButton(onClick = onUseLegacyQr) {
                    Text("Escanear QR legacy")
                }
            }
        },
    )
}


@Composable
fun AddTracksDialogLegacy(
    availableTracks: List<Track>,
    isLoadingTracks: Boolean,
    isSaving: Boolean,
    onConfirm: (List<org.michimusic.data.repository.UI9PlaylistTrackEvidence>, (org.michimusic.data.repository.UI9PlaylistEditResult) -> Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val gate = remember { UI9ModalGate() }
    var busy by remember { mutableStateOf(false) }
    var deadline by remember { mutableStateOf<UI9ModalOutcomeDeadline?>(null) }
    UI9ModalOutcomeDeadlineEffect(deadline)
    var error by remember { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<org.michimusic.data.repository.UI9PlaylistTrackEvidence>() }
    val catalog = remember(availableTracks) { org.michimusic.data.repository.UI9PlaylistCatalogEvidence(availableTracks) }
    val latestCatalog by androidx.compose.runtime.rememberUpdatedState(catalog)
    val latestSaving by androidx.compose.runtime.rememberUpdatedState(isSaving)
    val latestLoading by androidx.compose.runtime.rememberUpdatedState(isLoadingTracks)
    val latestConfirm by androidx.compose.runtime.rememberUpdatedState(onConfirm)
    val latestDismiss by androidx.compose.runtime.rememberUpdatedState(onDismiss)
    val uniqueTracks = catalog.uniqueTracks
    androidx.compose.runtime.DisposableEffect(gate) { onDispose { gate.invalidate() } }
    val dismissible = !busy && gate.canDismiss(externalBusy = isSaving)
    fun dismiss() { if (gate.tryClose(externalBusy = latestSaving)) latestDismiss() }
    fun confirm(admit: () -> (org.michimusic.mobile.playback.UI9ResultFeedback?) -> Unit) {
        if (latestSaving || latestLoading || !gate.isOpen || selected.isEmpty()) return
        val snapshot = selected.toList()
        if (!latestCatalog.matches(snapshot)) {
            error = "La selección cambió. Desmarca las canciones y vuelve a seleccionarlas."
            return
        }
        val token = gate.begin() ?: return
        val receipt = admit()
        busy = true
        error = null
        fun complete(result: org.michimusic.data.repository.UI9PlaylistEditResult): Boolean {
            val applied = result == org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED
            val finished = if (result == org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
                gate.finishUncertain(token) else gate.finish(token, applied)
            if (!finished) return false
            deadline = null
            busy = false
            receipt(when (result) {
                org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED -> org.michimusic.mobile.playback.UI9ResultFeedback.CONFIRMED
                org.michimusic.data.repository.UI9PlaylistEditResult.CONFLICT,
                org.michimusic.data.repository.UI9PlaylistEditResult.INVALID -> org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED
                else -> null
            })
            if (applied) latestDismiss()
            else error = if (result == org.michimusic.data.repository.UI9PlaylistEditResult.CONFLICT)
                "La playlist o la biblioteca cambió. Cierra y vuelve a abrir para revisar."
            else if (result == org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
                "No se pudo verificar el resultado. Cierra y revisa la playlist antes de repetirlo."
            else "No se pudieron añadir las canciones. Revisa la selección."
            return true
        }
        deadline = UI9ModalOutcomeDeadline { complete(org.michimusic.data.repository.UI9PlaylistEditResult.FAILED) }
        try { latestConfirm(snapshot, ::complete) }
        catch (cancelled: kotlinx.coroutines.CancellationException) {
            complete(org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
            throw cancelled
        }
        catch (error: Exception) {
            if (!gate.isBusy) throw error
            complete(org.michimusic.data.repository.UI9PlaylistEditResult.FAILED)
        }
    }

    Dialog(onDismissRequest = { dismiss() }, properties = androidx.compose.ui.window.DialogProperties(
        dismissOnBackPress = dismissible, dismissOnClickOutside = dismissible)) {
        AeroFloatingSurface(
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("add_tracks_dialog"),
        ) {
            val admit = rememberUI9OutcomeAdmission()
            UI9ModalListViewport(listTag = "add_tracks_dialog_list", header = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Añadir Canciones",
                            color = PureWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (selected.isNotEmpty()) {
                            Text(
                                text = "${selected.size} seleccionadas",
                                color = TertiaryCyan,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    val close = rememberUI9RowGuard(listOf(gate, "close"), dismissible)
                    IconButton(onClick = { close.dispatch { dismiss() } }, enabled = close.enabled,
                        modifier = Modifier.size(48.dp).then(close.modifier)) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Cerrar",
                            tint = OnSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }, footer = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val stale = selected.isNotEmpty() && !catalog.matches(selected.toList())
                val canConfirm = gate.isOpen && selected.isNotEmpty() && !busy && !isSaving && !isLoadingTracks && !stale
                Button(
                    onClick = { confirm(admit) },
                    enabled = canConfirm,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("add_tracks_dialog_confirm_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (canConfirm) PrimaryPinkContainer else PrimaryPinkContainer.copy(alpha = 0.4f),
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    if (busy || (isSaving && !gate.requiresReview)) {
                        CircularProgressIndicator(
                            color = PureWhite,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Text(
                            text = if (selected.isEmpty()) "Añadir" else "Añadir (${selected.size})",
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (stale && !busy) Text("Hay canciones que cambiaron. Revisa la selección.",
                    color = MaterialTheme.colorScheme.error, modifier = ui9LiveStatusModifier())
                error?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error,
                        modifier = ui9LiveStatusModifier().testTag("ui9_append_error"))
                }
                if (gate.isOpen && selected.isNotEmpty() && !busy && !isSaving) {
                    UI9ModalTextAction(identity = listOf(gate, "clear", selected.toList()),
                        onClick = { if (gate.isOpen && !latestSaving) { selected.clear(); error = null } },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Limpiar selección") }
                }
                }
            }) {
                when {
                    isLoadingTracks -> item(key = "ui9_append_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 96.dp)
                                .testTag("add_tracks_dialog_loading"),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = TertiaryCyan)
                        }
                    }

                    uniqueTracks.isEmpty() -> item(key = "ui9_append_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 96.dp)
                                .testTag("add_tracks_dialog_empty"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                    contentDescription = null,
                                    tint = TextMuted,
                                    modifier = Modifier.size(40.dp),
                                )
                                Text(
                                    text = "No hay canciones disponibles para añadir",
                                    color = TextSecondary,
                                    fontSize = 13.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                )
                            }
                        }
                    }

                    else -> {
                            items(uniqueTracks, key = { "track:${it.id}" }) { track ->
                                val evidence = org.michimusic.data.repository.UI9PlaylistTrackEvidence.capture(track)
                                val isSelected = selected.any { it.id == track.id }
                                AddTracksDialogRow(
                                    track = track,
                                    isSelected = isSelected,
                                    enabled = gate.isOpen && !busy && !isSaving && !isLoadingTracks,
                                    onToggle = {
                                        if (gate.isOpen && !latestSaving && !latestLoading) {
                                            if (selected.any { it.id == evidence.id }) selected.removeAll { it.id == evidence.id }
                                            else if (latestCatalog.contains(evidence)) selected.add(evidence)
                                            error = null
                                        }
                                    },
                                )
                            }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddTracksDialogRowLegacy(
    track: Track,
    isSelected: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val guard = rememberUI9RowGuard(org.michimusic.data.repository.UI9PlaylistTrackEvidence.capture(track), enabled)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) SecondaryPurple.copy(alpha = 0.15f) else GlassFillLow)
            .border(1.dp, if (isSelected) SecondaryPurple else GlassBorderLow, RoundedCornerShape(12.dp))
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(10.dp)
            .testTag("add_tracks_dialog_track_${track.id}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AlbumArtView(
                coverStyle = coverStyleFor(track.coverId.ifEmpty { track.title }),
                imageModel = track.filepath.ifEmpty { track.coverId },
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = PureWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artist,
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) SecondaryPurple else Color.Transparent)
                    .border(1.dp, if (isSelected) SecondaryPurple else GlassBorderHigh, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "Seleccionada",
                        tint = PureWhite,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

