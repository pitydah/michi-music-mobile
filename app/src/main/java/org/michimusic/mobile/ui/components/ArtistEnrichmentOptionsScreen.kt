package org.michimusic.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.michimusic.mobile.artist.ArtistEnrichmentPermissions
import org.michimusic.mobile.artist.ArtistEnrichmentRunMode
import org.michimusic.mobile.ui.theme.AeroGraphite
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * R5.1.5 E4 §3.2 G: Dedicated Options screen opened from Resumen's top-right tune icon.
 * Houses the 7 operational modes, privacy controls (`allowSendTitlesForDisambiguation` off by default),
 * and "Nueva revisión" after completion — intentionally NO duplicate Start button.
 */
@Composable
internal fun ArtistEnrichmentOptionsScreen(
    selectedMode: ArtistEnrichmentRunMode,
    permissions: ArtistEnrichmentPermissions,
    scopeLabel: String,
    canStartNewReview: Boolean,
    enabled: Boolean,
    onSelectMode: (ArtistEnrichmentRunMode) -> Unit,
    onPermissionsChange: (ArtistEnrichmentPermissions) -> Unit,
    onRequestNewReview: () -> Unit,
    onBack: () -> Unit,
    initialDiagnosticsExpanded: Boolean = false,
    diagnosticsContent: (@Composable () -> Unit)? = null,
) {
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(initialDiagnosticsExpanded) }
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(SurfaceObsidian)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("ae_options_screen"),
            containerColor = SurfaceObsidian,
            topBar = {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("ae_options_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = PureWhite)
                    }
                    Text(
                        "Opciones de análisis",
                        color = PureWhite,
                        fontFamily = InterFontFamily,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                }
            },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(innerPadding).testTag("ae_options_list"),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item(key = "scope") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(AeroGraphite)
                            .border(1.dp, AeroHairline, RoundedCornerShape(20.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Alcance", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(scopeLabel, color = PureWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("Guardar ajustes no envía datos ni inicia consultas.", color = TextSecondary, fontSize = 12.sp)
                    }
                }

                item(key = "modes_title") {
                    Text(
                        "Objetivo",
                        color = PureWhite,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                }

                item(key = "modes_card") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(AeroGraphite)
                            .border(1.dp, AeroHairline, RoundedCornerShape(20.dp)),
                    ) {
                        ArtistEnrichmentRunMode.entries.forEachIndexed { idx, mode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .selectable(
                                        selected = selectedMode == mode,
                                        enabled = enabled,
                                        role = Role.RadioButton,
                                        onClick = { onSelectMode(mode) },
                                    )
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .testTag("artist_batch_run_mode_${mode.name}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RadioButton(
                                    selected = selectedMode == mode,
                                    enabled = enabled,
                                    onClick = null,
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(mode.userLabelEs(), color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    Text(mode.descriptionEs, color = TextSecondary, fontSize = 12.sp)
                                }
                            }
                            if (idx < ArtistEnrichmentRunMode.entries.lastIndex) {
                                HorizontalDivider(color = AeroHairline, modifier = Modifier.padding(horizontal = 14.dp))
                            }
                        }
                    }
                }

                item(key = "privacy_card") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(AeroGraphite)
                            .border(1.dp, AeroHairline, RoundedCornerShape(20.dp)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .toggleable(
                                    value = permissions.allowIdentifyPending,
                                    enabled = enabled && selectedMode in setOf(
                                        ArtistEnrichmentRunMode.INTELLIGENT,
                                        ArtistEnrichmentRunMode.IDENTIFY,
                                        ArtistEnrichmentRunMode.COMPLETE_NEW,
                                    ),
                                    role = Role.Checkbox,
                                    onValueChange = { onPermissionsChange(permissions.copy(allowIdentifyPending = it)) },
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("artist_batch_perm_identify"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(checked = permissions.allowIdentifyPending, onCheckedChange = null, enabled = enabled)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Identificar pendientes", color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("Consulta nombres de artistas en MusicBrainz.", color = TextSecondary, fontSize = 12.sp)
                            }
                        }
                        HorizontalDivider(color = AeroHairline, modifier = Modifier.padding(horizontal = 14.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .toggleable(
                                    value = permissions.allowSendTitlesForDisambiguation,
                                    enabled = enabled && permissions.allowIdentifyPending,
                                    role = Role.Checkbox,
                                    onValueChange = {
                                        onPermissionsChange(permissions.copy(allowSendTitlesForDisambiguation = it))
                                    },
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("artist_batch_perm_titles"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(
                                checked = permissions.allowSendTitlesForDisambiguation,
                                onCheckedChange = null,
                                enabled = enabled && permissions.allowIdentifyPending,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Enviar títulos para desambiguar", color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("Desactivado por defecto. Sin esto, los títulos se comparan solo en este dispositivo.", color = TextSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }

                if (canStartNewReview) {
                    item(key = "new_review") {
                        TextButton(
                            onClick = onRequestNewReview,
                            enabled = enabled,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ae_options_new_review"),
                        ) {
                            Text("Iniciar nueva revisión", color = PrimaryPinkContainer, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (diagnosticsContent != null) {
                    item(key = "diagnostics_toggle") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(AeroGraphite)
                                .border(1.dp, AeroHairline, RoundedCornerShape(20.dp)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clickable { diagnosticsExpanded = !diagnosticsExpanded }
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .testTag("ae_options_diagnostics_toggle"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Diagnóstico y recibos históricos",
                                    color = PureWhite,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    if (diagnosticsExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = if (diagnosticsExpanded) "Ocultar diagnóstico" else "Mostrar diagnóstico",
                                    tint = TertiaryCyan,
                                )
                            }
                            if (diagnosticsExpanded) {
                                HorizontalDivider(color = AeroHairline)
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    diagnosticsContent()
                                }
                            }
                        }
                    }
                }

                item(key = "done_hint") {
                    Text(
                        "Los campos (Biografías, Retratos y Cabeceras) se eligen en la pantalla Resumen.",
                        color = TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}
