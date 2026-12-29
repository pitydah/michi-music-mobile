package org.michimusic.mobile.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Portrait
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import org.michimusic.mobile.R
import org.michimusic.mobile.artist.ArtistEnrichmentField
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentPermissions
import org.michimusic.mobile.artist.ArtistEnrichmentRunMode
import org.michimusic.mobile.artist.ArtistEnrichmentSessionSnapshot
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistEnrichmentUnitApproval
import org.michimusic.mobile.artist.ArtistEnrichmentUnitState
import org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel
import org.michimusic.mobile.artist.ArtistVariantHint
import org.michimusic.mobile.ui.theme.AeroGraphite
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.MichiAuroraCyan
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary
import java.io.File
import java.text.DateFormat
import java.util.Date

private val AmberWait = Color(0xFFFFD28D)
private val GreenOk = Color(0xFF87EBC3)

@Composable
internal fun ArtistEnrichmentTabBar(
    activeTab: ArtistEnrichmentTab,
    decisionBadgeCount: Int,
    onSelectTab: (ArtistEnrichmentTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().testTag("artist_centre_tabs"),
    ) {
        ArtistEnrichmentTab.entries.forEach { tab ->
            val selected = activeTab == tab
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Tab) { onSelectTab(tab) }
                    .testTag("artist_centre_tab_${tab.id}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        tab.labelEs,
                        color = if (selected) PureWhite else TextSecondary,
                        fontFamily = InterFontFamily,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                    if (tab == ArtistEnrichmentTab.REVISAR && decisionBadgeCount > 0) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(PrimaryPinkContainer.copy(alpha = 0.25f))
                                .padding(horizontal = 7.dp, vertical = 1.dp)
                                .testTag("ae_review_badge"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                decisionBadgeCount.toString(),
                                color = PrimaryPinkContainer,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(3.dp)
                        .background(if (selected) PrimaryPinkContainer else Color.Transparent, RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

@Composable
internal fun ArtistEnrichmentResumenHeaderCard(
    scopeTitle: String,
    snapshot: ArtistEnrichmentSessionSnapshot,
    projection: ArtistEnrichmentUiProjection,
    totalCredits: Int,
    totalAlbums: Int,
    totalTracks: Int,
    modifier: Modifier = Modifier,
) {
    val waitingQuota = projection.isWaitingQuota
    val running = snapshot.isBusy
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    if (waitingQuota) listOf(Color(0xFF2B241A), Color(0xFF171A21))
                    else listOf(Color(0xFF2D1924), Color(0xFF171C24)),
                ),
            )
            .border(1.dp, AeroHairline, RoundedCornerShape(24.dp))
            .padding(20.dp)
            .testTag("artist_batch_scope_summary"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    if (waitingQuota) Icons.Outlined.Schedule else Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = if (waitingQuota) AmberWait else PrimaryPinkContainer,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    scopeTitle.uppercase(),
                    color = if (waitingQuota) AmberWait else Color(0xFFFFB3B5),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                waitingQuota -> {
                    val provider = snapshot.activeQuotaProviderEs ?: "Proveedor"
                    Text(
                        "$provider\nen espera",
                        color = PureWhite,
                        fontFamily = InterFontFamily,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 30.sp,
                    )
                    Text(
                        "El análisis se retomará desde este punto.",
                        color = TextSecondary,
                        fontSize = 14.sp,
                    )
                    Text(
                        "${projection.evaluatedCreditsCount} de ${projection.eligibleCreditsCount.coerceAtLeast(totalCredits)} créditos evaluados",
                        color = PureWhite,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val progress = if (projection.eligibleCreditsCount > 0) {
                        projection.evaluatedCreditsCount.toFloat() / projection.eligibleCreditsCount
                    } else 0f
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = MichiAuroraCyan,
                        trackColor = Color(0x36FFFFFF),
                    )
                }
                running -> {
                    Text(
                        "Analizando tu\ncolección",
                        color = PureWhite,
                        fontFamily = InterFontFamily,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 30.sp,
                    )
                    Text(
                        "${projection.evaluatedCreditsCount} de ${projection.eligibleCreditsCount.coerceAtLeast(totalCredits)} créditos evaluados",
                        color = TextSecondary,
                        fontSize = 14.sp,
                    )
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = TertiaryCyan,
                        trackColor = Color(0x36FFFFFF),
                    )
                }
                else -> {
                    Text(
                        "Completa tu\ncolección",
                        color = PureWhite,
                        fontFamily = InterFontFamily,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 32.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        SummaryStat(totalCredits.toString(), if (totalCredits == 1) "crédito" else "créditos")
                        SummaryStat(totalAlbums.toString(), if (totalAlbums == 1) "álbum" else "álbumes")
                        SummaryStat(totalTracks.toString(), if (totalTracks == 1) "pista" else "pistas")
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStat(value: String, label: String) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            value,
            color = PureWhite,
            fontFamily = InterFontFamily,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            label,
            color = TextSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 2.dp),
        )
    }
}

@Composable
internal fun ArtistEnrichmentFieldsSelectorCard(
    mode: ArtistEnrichmentRunMode,
    permissions: ArtistEnrichmentPermissions,
    enabled: Boolean,
    onPermissionsChange: (ArtistEnrichmentPermissions) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (mode == ArtistEnrichmentRunMode.UNIFY || mode == ArtistEnrichmentRunMode.IDENTIFY) return
    val selectedCount = listOf(permissions.allowBiography, permissions.allowPortrait, permissions.allowHero).count { it }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Qué quieres completar",
                color = PureWhite,
                fontFamily = InterFontFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "$selectedCount de 3",
                color = TertiaryCyan,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(AeroGraphite)
                .border(1.dp, AeroHairline, RoundedCornerShape(20.dp)),
        ) {
            FieldSelectRow(
                icon = Icons.Outlined.Description,
                title = "Biografías",
                subtitle = "Historia y trayectoria",
                checked = permissions.allowBiography,
                enabled = enabled,
                tag = "artist_batch_perm_bio",
                onToggle = { onPermissionsChange(permissions.copy(allowBiography = it)) },
            )
            HorizontalDivider(color = AeroHairline, modifier = Modifier.padding(horizontal = 16.dp))
            FieldSelectRow(
                icon = Icons.Outlined.Portrait,
                title = "Retratos",
                subtitle = "Fotos de los artistas",
                checked = permissions.allowPortrait,
                enabled = enabled,
                tag = "artist_batch_perm_portrait",
                onToggle = { onPermissionsChange(permissions.copy(allowPortrait = it)) },
            )
            HorizontalDivider(color = AeroHairline, modifier = Modifier.padding(horizontal = 16.dp))
            FieldSelectRow(
                icon = Icons.Outlined.Wallpaper,
                title = "Cabeceras",
                subtitle = "Imágenes de fondo",
                checked = permissions.allowHero,
                enabled = enabled,
                tag = "artist_batch_perm_hero",
                onToggle = { onPermissionsChange(permissions.copy(allowHero = it)) },
            )
        }
    }
}

@Composable
private fun FieldSelectRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(SurfaceObsidian.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (checked) TertiaryCyan else TextSecondary, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = TextSecondary, fontSize = 13.sp)
        }
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = TertiaryCyan, checkmarkColor = SurfaceObsidian),
        )
    }
}

@Composable
internal fun ArtistEnrichmentStatusSummaryCards(
    snapshot: ArtistEnrichmentSessionSnapshot,
    projection: ArtistEnrichmentUiProjection,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (projection.isWaitingQuota) {
            val provider = snapshot.activeQuotaProviderEs ?: "Proveedor"
            val queriesLabel = pluralStringResource(R.plurals.ae_query_count, projection.pendingQueriesCount, projection.pendingQueriesCount)
            val retryTime = if (snapshot.quotaRetryAtMs > 0L) {
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(snapshot.quotaRetryAtMs))
            } else null
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF28221A))
                    .border(1.dp, AmberWait.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                    .padding(14.dp)
                    .testTag("artist_batch_quota_status"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = AmberWait, modifier = Modifier.size(22.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(queriesLabel, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (retryTime != null) "$provider volverá a estar disponible a las $retryTime."
                        else "$provider no disponible temporalmente.",
                        color = TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
        }
        if (projection.retryableDiscoveryUnits.isNotEmpty() && !projection.isWaitingQuota) {
            val count = projection.retryableDiscoveryUnits.size
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(AeroGraphiteRaised)
                    .border(1.dp, PrimaryPinkContainer.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                    .padding(14.dp)
                    .testTag("ae_retryable_discovery_card"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Outlined.Info, contentDescription = null, tint = PrimaryPinkContainer, modifier = Modifier.size(22.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (count == 1) "1 consulta interrumpida" else "$count consultas interrumpidas",
                        color = PureWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("Puedes reintentar solo lo que falló sin repetir el resto.", color = TextSecondary, fontSize = 13.sp)
                }
            }
        }
        // Summary card for pending human decisions (pure informational — navigation lives in Revisar tab!).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(AeroGraphite)
                .border(1.dp, AeroHairline, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.Shield, contentDescription = null, tint = PrimaryPinkContainer, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (projection.decisionCount > 0) {
                        pluralStringResource(R.plurals.ae_decision_pending, projection.decisionCount, projection.decisionCount)
                    } else "Sin decisiones pendientes",
                    color = PureWhite,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (projection.decisionCount > 0) "Disponibles en la pestaña Revisar."
                    else "Michi te avisará si requiere tu confirmación.",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(AeroGraphite)
                .border(1.dp, AeroHairline, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = GreenOk, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (projection.confirmedResults.isNotEmpty()) {
                        "${projection.confirmedResults.size} identidades confirmadas"
                    } else "Sin identidades confirmadas",
                    color = PureWhite,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("Aquí verás el avance del análisis.", color = TextSecondary, fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun ArtistEnrichmentPrivacyNote(
    text: String = "Solo se consultarán nombres de artistas. Tus archivos se conservan.",
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Shield, contentDescription = null, tint = TertiaryCyan, modifier = Modifier.size(20.dp))
        Text(text, color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun ArtistEnrichmentReliableProposalsSection(
    proposals: List<ArtistEnrichmentUnitState>,
    selectedIds: Set<String>,
    preferredNames: Map<String, String>,
    enabled: Boolean,
    onToggleSelection: (String, Boolean) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onOpenArtistFicha: (ArtistEnrichmentUnitState) -> Unit,
    onSelectPreferredName: (String, String) -> Unit,
    portraitPathForUnit: (ArtistEnrichmentUnitState) -> String? = { null },
    modifier: Modifier = Modifier,
) {
    if (proposals.isEmpty()) return
    val allSelected = proposals.all { it.unitId in selectedIds }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Propuestas fiables",
                color = PureWhite,
                fontFamily = InterFontFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            if (proposals.size >= 2) {
                TextButton(
                    onClick = if (allSelected) onClearSelection else onSelectAll,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("ae_proposals_select_all"),
                ) {
                    Text(
                        if (allSelected) "Quitar selección" else "Seleccionar todas",
                        color = TertiaryCyan,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(AeroGraphite)
                .border(1.dp, AeroHairline, RoundedCornerShape(20.dp))
                .testTag("artist_batch_proposals_card"),
        ) {
            proposals.forEachIndexed { idx, unit ->
                val checked = unit.unitId in selectedIds
                val chosenName = preferredNames[unit.unitId] ?: unit.displayName
                val nameOptions = (listOfNotNull(unit.proposedPreferredName?.takeIf { it.isNotBlank() }) + unit.credits)
                    .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                Column(modifier = Modifier.fillMaxWidth().testTag("artist_batch_proposal_${unit.unitId}")) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Independent avatar button (UI15.b): ONLY opens artist ficha, NEVER toggles selection!
                        ArtistEnrichmentAvatarButton(
                            displayName = chosenName,
                            accessibilityLabel = "Abrir ficha provisional de $chosenName",
                            onOpenArtist = { onOpenArtistFicha(unit) },
                            visualSize = 48.dp,
                            localImagePath = portraitPathForUnit(unit),
                            testTag = "ae_proposal_avatar_${unit.unitId}",
                        )
                        // Sibling toggleable block (text + Checkbox with onCheckedChange = null).
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .toggleable(
                                    value = checked,
                                    enabled = enabled,
                                    role = Role.Checkbox,
                                    onValueChange = { onToggleSelection(unit.unitId, it) },
                                )
                                .testTag("ae_proposal_toggle_${unit.unitId}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(chosenName, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (unit.credits.size > 1) "${unit.credits.joinToString(" · ")} · Coincidencia corroborada"
                                    else "Coincidencia corroborada",
                                    color = TextSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                )
                            }
                            Checkbox(
                                checked = checked,
                                enabled = enabled,
                                onCheckedChange = null,
                                colors = CheckboxDefaults.colors(checkedColor = TertiaryCyan, checkmarkColor = SurfaceObsidian),
                            )
                        }
                    }
                    if (nameOptions.size >= 2) {
                        LazyRow(
                            modifier = Modifier.padding(start = 70.dp, end = 12.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(nameOptions.withIndex().toList(), key = { "${unit.unitId}_pref_${it.index}" }) { (nIdx, opt) ->
                                FilterChip(
                                    selected = chosenName == opt,
                                    enabled = enabled && checked,
                                    onClick = { onSelectPreferredName(unit.unitId, opt) },
                                    label = { Text(opt, fontSize = 12.sp) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_preferred_${unit.unitId}_$nIdx"),
                                )
                            }
                        }
                    }
                }
                if (idx < proposals.lastIndex) {
                    HorizontalDivider(color = AeroHairline, modifier = Modifier.padding(horizontal = 14.dp))
                }
            }
        }
    }
}

@Composable
internal fun ArtistEnrichmentPairReviewRow(
    leftCredit: String,
    rightCredit: String,
    subtitle: String,
    tag: String,
    onOpenLeftAvatar: () -> Unit,
    onOpenRightAvatar: () -> Unit,
    onOpenCompare: () -> Unit,
    leftImagePath: String? = null,
    rightImagePath: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(AeroGraphite)
            .border(1.dp, AeroHairline, RoundedCornerShape(20.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Two strictly non-overlapping sibling circular buttons (UI15.c).
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ArtistEnrichmentAvatarButton(
                displayName = leftCredit,
                accessibilityLabel = "Abrir ficha de $leftCredit",
                onOpenArtist = onOpenLeftAvatar,
                visualSize = 48.dp,
                localImagePath = leftImagePath,
                testTag = "${tag}_avatar_left",
            )
            ArtistEnrichmentAvatarButton(
                displayName = rightCredit,
                accessibilityLabel = "Abrir ficha de $rightCredit",
                onOpenArtist = onOpenRightAvatar,
                visualSize = 48.dp,
                localImagePath = rightImagePath,
                testTag = "${tag}_avatar_right",
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClick = onOpenCompare)
                .padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("$leftCredit · $rightCredit", color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Comparar", tint = TextSecondary)
        }
    }
}

/**
 * R5.1.5 E4 D06: Virtualized LazyColumn items for Resultados so 600+ artist catalogues
 * scroll smoothly without inflating all rows inside one monolithic Column item.
 */
internal fun LazyListScope.artistEnrichmentResultadosItems(
    snapshot: ArtistEnrichmentSessionSnapshot,
    results: List<ArtistEnrichmentUnitState>,
    featuredUnitId: String?,
    featuredHeroPath: String?,
    portraitPathForUnit: (ArtistEnrichmentUnitState) -> String?,
    onOpenResult: (ArtistEnrichmentUnitState) -> Unit,
) {
    val featured = results.firstOrNull {
        (featuredUnitId != null && it.unitId == featuredUnitId) && !featuredHeroPath.isNullOrBlank()
    }
    val others = if (featured != null) results.filterNot { it.unitId == featured.unitId } else results

    item(key = "res_status_header") {
        val statusLabel = if (snapshot.status == ArtistEnrichmentSessionStatus.COMPLETED) {
            "Revisión terminada"
        } else "Resultados disponibles"
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = GreenOk, modifier = Modifier.size(18.dp))
            Text(statusLabel, color = TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }

    if (featured != null && !featuredHeroPath.isNullOrBlank()) {
        item(key = "res_featured_${featured.unitId}") {
            val bitmap = remember(featuredHeroPath) {
                runCatching {
                    val f = File(featuredHeroPath)
                    if (f.isFile && f.length() > 0L) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
                }.getOrNull()
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(184.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(AeroGraphite)
                    .border(1.dp, AeroHairline, RoundedCornerShape(24.dp))
                    .clickable { onOpenResult(featured) }
                    .testTag("artist_batch_confirmed_${featured.unitId}"),
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, SurfaceObsidian.copy(alpha = 0.88f)))),
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = GreenOk, modifier = Modifier.size(14.dp))
                        Text("Identidad confirmada", color = GreenOk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(featured.displayName, color = PureWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(resultFieldsSummaryEs(featured), color = TextSecondary, fontSize = 13.sp)
                }
            }
        }
    }

    item(key = "res_kpis") {
        val confirmedExternal = results.count { it.proposedMbid != null }
        val confirmedLocal = results.count { it.proposedMbid == null && it.approvalState == ArtistEnrichmentUnitApproval.APPLIED }
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KpiCard(
                value = (if (confirmedExternal > 0) confirmedExternal else results.size).toString(),
                label = if (confirmedExternal > 0 || confirmedLocal == 0) "Identidades confirmadas" else "Agrupaciones locales",
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            KpiCard(
                value = snapshot.progress.fieldsReady.toString(),
                label = "Campos disponibles",
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }

    if (others.isNotEmpty()) {
        item(key = "res_others_heading") {
            Text(
                if (featured != null) "Otros artistas" else "Artistas",
                color = PureWhite,
                fontFamily = InterFontFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
        }
        itemsIndexed(others, key = { _, u -> "res_row_${u.unitId}" }) { idx, unit ->
            val shape = when {
                others.size == 1 -> RoundedCornerShape(20.dp)
                idx == 0 -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                idx == others.lastIndex -> RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
                else -> RoundedCornerShape(0.dp)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(AeroGraphite)
                    .border(
                        width = if (others.size == 1) 1.dp else 0.5.dp,
                        color = AeroHairline,
                        shape = shape,
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 68.dp)
                        .clickable { onOpenResult(unit) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("artist_batch_confirmed_${unit.unitId}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ArtistEnrichmentAvatarButton(
                        displayName = unit.displayName,
                        accessibilityLabel = "",
                        onOpenArtist = {},
                        visualSize = 48.dp,
                        localImagePath = portraitPathForUnit(unit),
                        testTag = "artist_batch_open_confirmed_${unit.unitId}",
                        interactive = false,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(unit.displayName, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(resultFieldsSummaryEs(unit), color = TextSecondary, fontSize = 13.sp, maxLines = 2)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextSecondary)
                }
            }
        }
    } else if (results.isEmpty()) {
        item(key = "res_empty") {
            Text("Aún no hay identidades confirmadas en esta revisión.", color = TextSecondary, fontSize = 14.sp)
        }
    }
}

@Composable
internal fun ArtistEnrichmentResultadosSection(
    snapshot: ArtistEnrichmentSessionSnapshot,
    results: List<ArtistEnrichmentUnitState>,
    featuredHeroPath: String?,
    onOpenResult: (ArtistEnrichmentUnitState) -> Unit,
    portraitPathForUnit: (ArtistEnrichmentUnitState) -> String? = { null },
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val statusLabel = if (snapshot.status == ArtistEnrichmentSessionStatus.COMPLETED) {
            "Revisión terminada"
        } else "Resultados disponibles"
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = GreenOk, modifier = Modifier.size(18.dp))
            Text(statusLabel, color = TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }

        val featured = results.firstOrNull { !featuredHeroPath.isNullOrBlank() }
        val others = if (featured != null) results.filterNot { it.unitId == featured.unitId } else results

        if (featured != null && !featuredHeroPath.isNullOrBlank()) {
            val bitmap = remember(featuredHeroPath) {
                runCatching {
                    val f = File(featuredHeroPath)
                    if (f.isFile && f.length() > 0L) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
                }.getOrNull()
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(184.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(AeroGraphite)
                    .border(1.dp, AeroHairline, RoundedCornerShape(24.dp))
                    .clickable { onOpenResult(featured) }
                    .testTag("artist_batch_confirmed_${featured.unitId}"),
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, SurfaceObsidian.copy(alpha = 0.88f)))),
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = GreenOk, modifier = Modifier.size(14.dp))
                        Text("Identidad confirmada", color = GreenOk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(featured.displayName, color = PureWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(resultFieldsSummaryEs(featured), color = TextSecondary, fontSize = 13.sp)
                }
            }
        }

        val confirmedExternal = results.count { it.proposedMbid != null }
        val confirmedLocal = results.count { it.proposedMbid == null && it.approvalState == ArtistEnrichmentUnitApproval.APPLIED }
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KpiCard(
                value = (if (confirmedExternal > 0) confirmedExternal else results.size).toString(),
                label = if (confirmedExternal > 0 || confirmedLocal == 0) "Identidades confirmadas" else "Agrupaciones locales",
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            KpiCard(
                value = snapshot.progress.fieldsReady.toString(),
                label = "Campos disponibles",
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }

        if (others.isNotEmpty()) {
            Text(
                if (featured != null) "Otros artistas" else "Artistas",
                color = PureWhite,
                fontFamily = InterFontFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(AeroGraphite)
                    .border(1.dp, AeroHairline, RoundedCornerShape(20.dp)),
            ) {
                others.forEachIndexed { idx, unit ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 68.dp)
                            .clickable { onOpenResult(unit) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("artist_batch_confirmed_${unit.unitId}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ArtistEnrichmentAvatarButton(
                            displayName = unit.displayName,
                            accessibilityLabel = "",
                            onOpenArtist = {},
                            visualSize = 48.dp,
                            localImagePath = portraitPathForUnit(unit),
                            testTag = "artist_batch_open_confirmed_${unit.unitId}",
                            interactive = false,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(unit.displayName, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(resultFieldsSummaryEs(unit), color = TextSecondary, fontSize = 13.sp, maxLines = 2)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextSecondary)
                    }
                    if (idx < others.lastIndex) {
                        HorizontalDivider(color = AeroHairline, modifier = Modifier.padding(horizontal = 14.dp))
                    }
                }
            }
        } else if (results.isEmpty()) {
            Text("Aún no hay identidades confirmadas en esta revisión.", color = TextSecondary, fontSize = 14.sp)
        }
    }
}

@Composable
private fun KpiCard(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .heightIn(min = 104.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(AeroGraphite)
            .border(1.dp, AeroHairline, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Text(value, color = PureWhite, fontFamily = InterFontFamily, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(label, color = TextSecondary, fontSize = 13.sp, maxLines = 2)
    }
}

/** Human-facing summary of available/missing fields without leaking raw NO_IMAGE/NO_P18 codes (§3.2 F). */
internal fun resultFieldsSummaryEs(unit: ArtistEnrichmentUnitState): String {
    if (unit.evidenceLevel == ArtistIdentityEvidenceLevel.LOCAL_ONLY && unit.proposedMbid == null) {
        return when {
            unit.mergeJournalId != null && unit.approvalState == ArtistEnrichmentUnitApproval.APPLIED ->
                "Unificación local aplicada"
            unit.explanationEs.contains("conflicto", ignoreCase = true) ->
                "Revisar conflicto"
            else -> "Identidad solo local"
        }
    }
    val available = buildList {
        if (unit.bioStatus == ArtistEnrichmentFieldStatus.READY) add("Biografía")
        if (unit.portraitStatus == ArtistEnrichmentFieldStatus.READY) add("retrato")
        if (unit.heroStatus == ArtistEnrichmentFieldStatus.READY) add("cabecera")
    }
    val missingImage = unit.portraitStatus == ArtistEnrichmentFieldStatus.ABSENT &&
        unit.heroStatus != ArtistEnrichmentFieldStatus.READY
    val parts = mutableListOf<String>()
    if (available.isNotEmpty()) {
        val text = when (available.size) {
            1 -> available.first()
            2 -> "${available[0]} y ${available[1]}"
            else -> "${available[0]}, ${available[1]} y ${available[2]}"
        }
        parts += text.replaceFirstChar { it.uppercase() }
    }
    if (missingImage) parts += "Sin imagen verificada"
    if (unit.bioStatus == ArtistEnrichmentFieldStatus.ERROR ||
        unit.portraitStatus == ArtistEnrichmentFieldStatus.ERROR ||
        unit.heroStatus == ArtistEnrichmentFieldStatus.ERROR
    ) {
        parts += "Hay campos por reintentar"
    }
    return if (parts.isEmpty()) "Identidad confirmada" else parts.joinToString(" · ")
}
