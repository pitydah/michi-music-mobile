package org.michimusic.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.artist.ArtistEnrichmentCandidateSummary
import org.michimusic.mobile.artist.ArtistEnrichmentField
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentPermissions
import org.michimusic.mobile.artist.ArtistEnrichmentRunMode
import org.michimusic.mobile.artist.ArtistEnrichmentSessionSnapshot
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistEnrichmentUnitApproval
import org.michimusic.mobile.artist.ArtistEnrichmentUnitState
import org.michimusic.mobile.artist.ArtistIdentityEvidenceLevel
import org.michimusic.mobile.artist.ArtistIdentityResolutionClass
import org.michimusic.mobile.artist.ArtistLegacyFieldExclusionReview
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainer
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * Pure, state-hoisted Aero UI panel for the durable Artist Enrichment R5.1 session.
 * Renders mode selection, independent capability permissions, separated honest progress,
 * collective proposal approval, exception handling, and selective per-field retries.
 */
@Composable
internal fun ArtistBatchDurableControlsCard(
    mode: ArtistEnrichmentRunMode,
    permissions: ArtistEnrichmentPermissions,
    enabled: Boolean,
    onSelectMode: (ArtistEnrichmentRunMode) -> Unit,
    onPermissionsChange: (ArtistEnrichmentPermissions) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SurfaceContainer, RoundedCornerShape(16.dp))
            .border(0.75.dp, PureWhite.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .padding(14.dp)
            .testTag("artist_batch_durable_controls"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Modo y permisos de esta serie",
            color = PureWhite,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ArtistEnrichmentRunMode.entries) { candidate ->
                FilterChip(
                    selected = mode == candidate,
                    enabled = enabled,
                    onClick = { onSelectMode(candidate) },
                    label = { Text(candidate.labelEs) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("artist_batch_run_mode_${candidate.name}"),
                )
            }
        }
        Text(mode.descriptionEs, color = TextSecondary, fontSize = 12.sp)

        if (mode != ArtistEnrichmentRunMode.UNIFY) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PermissionToggle(
                    label = "Identificar pendientes",
                    checked = permissions.allowIdentifyPending,
                    enabled = enabled && mode in setOf(
                        ArtistEnrichmentRunMode.INTELLIGENT,
                        ArtistEnrichmentRunMode.IDENTIFY,
                        ArtistEnrichmentRunMode.COMPLETE_NEW,
                    ),
                    tag = "artist_batch_perm_identify",
                    modifier = Modifier.weight(1f),
                ) { onPermissionsChange(permissions.copy(allowIdentifyPending = it)) }
                PermissionToggle(
                    label = "Enviar títulos",
                    checked = permissions.allowSendTitlesForDisambiguation,
                    enabled = enabled && permissions.allowIdentifyPending,
                    tag = "artist_batch_perm_titles",
                    modifier = Modifier.weight(1f),
                ) { onPermissionsChange(permissions.copy(allowSendTitlesForDisambiguation = it)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PermissionToggle(
                    label = "Biografía",
                    checked = permissions.allowBiography,
                    enabled = enabled && mode != ArtistEnrichmentRunMode.IDENTIFY,
                    tag = "artist_batch_perm_bio",
                    modifier = Modifier.weight(1f),
                ) { onPermissionsChange(permissions.copy(allowBiography = it)) }
                PermissionToggle(
                    label = "Retrato",
                    checked = permissions.allowPortrait,
                    enabled = enabled && mode != ArtistEnrichmentRunMode.IDENTIFY,
                    tag = "artist_batch_perm_portrait",
                    modifier = Modifier.weight(1f),
                ) { onPermissionsChange(permissions.copy(allowPortrait = it)) }
                PermissionToggle(
                    label = "Cabecera",
                    checked = permissions.allowHero,
                    enabled = enabled && mode != ArtistEnrichmentRunMode.IDENTIFY,
                    tag = "artist_batch_perm_hero",
                    modifier = Modifier.weight(1f),
                ) { onPermissionsChange(permissions.copy(allowHero = it)) }
            }
        }
    }
}

@Composable
private fun PermissionToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = onToggle)
        Text(label, color = if (enabled) PureWhite else TextSecondary, fontSize = 12.sp, maxLines = 2)
    }
}

@Composable
internal fun ArtistBatchDurableProgressCard(
    snapshot: ArtistEnrichmentSessionSnapshot,
    requestedPermissions: ArtistEnrichmentPermissions = snapshot.permissions,
    onResume: () -> Unit,
    onRenewConsent: (allowBroadening: Boolean) -> Unit = { onResume() },
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = snapshot.progress
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SurfaceContainer, RoundedCornerShape(16.dp))
            .border(0.75.dp, TertiaryCyan.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
            .padding(14.dp)
            .testTag("artist_batch_durable_progress"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            sessionStatusLabelEs(snapshot.status),
            color = PureWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        snapshot.noticeEs?.let {
            Text(it, color = TertiaryCyan, fontSize = 12.sp)
        }
        if (snapshot.deferredTasksCount > 0 || snapshot.status == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
            val providerName = snapshot.activeQuotaProviderEs ?: "Proveedor"
            val retryTimeSuffix = if (snapshot.quotaRetryAtMs > 0L) {
                val formattedTime = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                    .format(java.util.Date(snapshot.quotaRetryAtMs))
                " Reintento a las $formattedTime."
            } else ""
            val quotaBannerText = if (snapshot.status == ArtistEnrichmentSessionStatus.PAUSED_QUOTA) {
                "$providerName no disponible temporalmente. ${snapshot.deferredTasksCount} tarea(s) pendiente(s).$retryTimeSuffix"
            } else {
                "Espera parcial: $providerName limitado (${snapshot.deferredTasksCount} pendiente(s)).$retryTimeSuffix El resto continúa."
            }
            Text(
                quotaBannerText,
                color = PrimaryPinkContainer,
                fontSize = 12.sp,
                modifier = Modifier.testTag("artist_batch_quota_status"),
            )
        }
        if (snapshot.isBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = TertiaryCyan)
        }
        ProgressRow("Inventario", "${p.totalCredits} créditos · ${p.totalAlbums} álbumes · ${p.totalTracks} pistas")
        ProgressRow(
            "Identidad",
            "${p.confirmedIdentities} confirmadas · ${p.pendingProposals} propuestas (${p.pendingProposalCredits} créditos) · ${p.trackCorroboratedCount} con prueba de pista",
        )
        ProgressRow(
            "Disponibilidad",
            "${p.fieldsReady} campos listos · ${p.fieldsAbsent} sin fuente · ${p.fieldsPending} pendientes · ${p.fieldsProtectedManual} manuales",
        )
        ProgressRow(
            "Excepciones",
            "${p.ambiguousCount} ambiguas · ${p.probableCount} probables · ${p.noMatchCount} sin coincidencia · ${p.researchErrorCount} err. búsqueda · ${p.fieldsError} err. campo · ${p.blockedCount} bloqueadas",
        )
        if (snapshot.requiresConsentRenewal) {
            val previousScope = buildList {
                if (snapshot.permissions.allowIdentifyPending) add("Identificar pendientes")
                if (snapshot.permissions.allowSendTitlesForDisambiguation) add("Enviar títulos")
                if (snapshot.permissions.allowBiography) add("Biografía")
                if (snapshot.permissions.allowPortrait) add("Retrato")
                if (snapshot.permissions.allowHero) add("Cabecera")
            }.ifEmpty { listOf("Sin capacidades externas") }.joinToString(" · ")
            val broadened = buildList {
                if (requestedPermissions.allowIdentifyPending && !snapshot.permissions.allowIdentifyPending) add("Identificar pendientes")
                if (requestedPermissions.allowSendTitlesForDisambiguation && !snapshot.permissions.allowSendTitlesForDisambiguation) add("Enviar títulos")
                if (requestedPermissions.allowBiography && !snapshot.permissions.allowBiography) add("Biografía")
                if (requestedPermissions.allowPortrait && !snapshot.permissions.allowPortrait) add("Retrato")
                if (requestedPermissions.allowHero && !snapshot.permissions.allowHero) add("Cabecera")
            }
            var confirmBroadening by remember(snapshot.sessionId, snapshot.permissions, requestedPermissions) {
                mutableStateOf(false)
            }
            Text(
                "Alcance previo autorizado: $previousScope",
                color = TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.testTag("artist_batch_durable_prior_scope"),
            )
            if (broadened.isNotEmpty()) {
                Text(
                    "Los permisos actuales amplían el alcance previo (${broadened.joinToString(", ")}). Confirma explícitamente si deseas autorizarlos.",
                    color = PrimaryPinkContainer,
                    fontSize = 12.sp,
                    modifier = Modifier.testTag("artist_batch_durable_broaden_warning"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = confirmBroadening,
                            role = Role.Checkbox,
                            onValueChange = { confirmBroadening = it },
                        )
                        .testTag("artist_batch_durable_broaden_consent"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = confirmBroadening,
                        onCheckedChange = null,
                    )
                    Text("Autorizar ampliación del alcance", color = PureWhite, fontSize = 12.sp)
                }
            }
            Button(
                onClick = { onRenewConsent(broadened.isNotEmpty() && confirmBroadening) },
                enabled = broadened.isEmpty() || confirmBroadening,
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer, contentColor = SurfaceObsidian),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("artist_batch_durable_renew_consent"),
            ) { Text("Revisar alcance y renovar") }
        } else if (snapshot.requiresScopeReapproval || snapshot.foreignLibraryRejected) {
            Text(
                if (snapshot.foreignLibraryRejected) {
                    "Esta sesión pertenece a otra biblioteca o raíz. Inicia una nueva serie para el catálogo actual."
                } else {
                    "El catálogo o la selección cambiaron. Inicia una revisión actualizada antes de continuar."
                },
                color = PrimaryPinkContainer,
                fontSize = 12.sp,
            )
        } else if (snapshot.status in setOf(
                ArtistEnrichmentSessionStatus.PAUSED_NETWORK,
                ArtistEnrichmentSessionStatus.PAUSED_QUOTA,
                ArtistEnrichmentSessionStatus.PAUSED_STORAGE,
                ArtistEnrichmentSessionStatus.CANCELLED,
                ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED,
            ) || (!snapshot.isBusy && snapshot.status in setOf(
                ArtistEnrichmentSessionStatus.RUNNING,
                ArtistEnrichmentSessionStatus.PLANNING,
            ))
        ) {
            Button(
                onClick = onResume,
                colors = ButtonDefaults.buttonColors(containerColor = TertiaryCyan, contentColor = SurfaceObsidian),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("artist_batch_durable_resume"),
            ) { Text("Reanudar pendientes") }
        } else if (snapshot.isBusy) {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_durable_cancel"),
            ) { Text("Cancelar serie", color = TertiaryCyan) }
        }
    }
}

@Composable
private fun ProgressRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(value, color = PureWhite, fontSize = 13.sp)
    }
}

@Composable
internal fun ArtistBatchProposalsCard(
    proposals: List<ArtistEnrichmentUnitState>,
    selectedIds: Set<String>,
    preferredNames: Map<String, String> = emptyMap(),
    enabled: Boolean,
    onToggleSelection: (String, Boolean) -> Unit,
    onSelectPreferredName: (String, String) -> Unit = { _, _ -> },
    onApproveSelected: () -> Unit,
    onRejectAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (proposals.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SurfaceContainer, RoundedCornerShape(16.dp))
            .border(1.dp, PrimaryPinkContainer.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(14.dp)
            .testTag("artist_batch_proposals_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Propuestas fiables listas para confirmar (${proposals.size})",
            color = PureWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            "Evidencia estructurada verificada sin exigir MBID de pista. Confirma en un paso para unir alias y descargar biografía e imágenes autorizadas.",
            color = TextSecondary,
            fontSize = 12.sp,
        )
        proposals.forEach { unit ->
            val checked = unit.unitId in selectedIds
            val nameOptions = (listOfNotNull(unit.proposedPreferredName?.takeIf { it.isNotBlank() }) + unit.credits)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val chosenName = preferredNames[unit.unitId] ?: unit.displayName
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceObsidian.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(10.dp)
                    .testTag("artist_batch_proposal_${unit.unitId}"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = checked,
                        enabled = enabled,
                        onCheckedChange = { onToggleSelection(unit.unitId, it) },
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(chosenName, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "Créditos: ${unit.credits.joinToString(" · ")} · ${unit.albumIds.size} álbum(es) · ${unit.trackIds.size} pista(s)",
                            color = TextSecondary,
                            fontSize = 12.sp,
                        )
                        Text(unit.explanationEs, color = TertiaryCyan, fontSize = 11.sp)
                    }
                }
                if (nameOptions.size >= 2) {
                    Text("Nombre preferido:", color = TextSecondary, fontSize = 11.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(nameOptions.withIndex().toList(), key = { "${unit.unitId}_name_${it.index}" }) { (idx, option) ->
                            FilterChip(
                                selected = chosenName == option,
                                enabled = enabled && checked,
                                onClick = { onSelectPreferredName(unit.unitId, option) },
                                label = { Text(option, fontSize = 12.sp) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("artist_batch_preferred_${unit.unitId}_$idx"),
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onApproveSelected,
                enabled = enabled && selectedIds.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer, contentColor = SurfaceObsidian),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("artist_batch_approve_proposals"),
            ) {
                Text("Confirmar (${selectedIds.size})", fontWeight = FontWeight.SemiBold)
            }
            TextButton(
                onClick = onRejectAll,
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_reject_proposals"),
            ) {
                Text("Descartar lote", color = TextSecondary)
            }
        }
    }
}

@Composable
internal fun ArtistBatchUnitResultsSection(
    confirmed: List<ArtistEnrichmentUnitState>,
    exceptions: List<ArtistEnrichmentUnitState>,
    enabled: Boolean,
    showConfirmed: Boolean = true,
    showExceptions: Boolean = true,
    onRetryField: (ArtistEnrichmentUnitState, ArtistEnrichmentField) -> Unit,
    onToggleFieldExcluded: (ArtistEnrichmentUnitState, ArtistEnrichmentField, Boolean) -> Unit = { _, _, _ -> },
    onOpenArtist: ((ArtistEnrichmentUnitState) -> Unit)? = null,
    onUndoLocalMerge: (ArtistEnrichmentUnitState) -> Unit = {},
    onChooseCandidate: (ArtistEnrichmentUnitState, ArtistEnrichmentCandidateSummary) -> Unit = { _, _ -> },
    onConfirmLocalOnly: (ArtistEnrichmentUnitState) -> Unit = {},
    onKeepSeparate: (ArtistEnrichmentUnitState) -> Unit,
    onDefer: (ArtistEnrichmentUnitState) -> Unit,
    onDismiss: (ArtistEnrichmentUnitState) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showConfirmed && confirmed.isNotEmpty()) {
            Text(
                "Perfiles confirmados (${confirmed.size})",
                color = PureWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            confirmed.forEach { unit ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(SurfaceContainer, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                        .testTag("artist_batch_confirmed_${unit.unitId}"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(unit.displayName, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "${unit.credits.joinToString(" · ")} · ${unit.trackIds.size} pista(s)",
                                color = TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        val isLocalMerge = unit.evidenceLevel == ArtistIdentityEvidenceLevel.LOCAL_ONLY &&
                            unit.proposedMbid == null
                        if (isLocalMerge) {
                            val localStatusText = when {
                                unit.mergeJournalId != null && unit.approvalState == ArtistEnrichmentUnitApproval.APPLIED ->
                                    "Unificación aplicada"
                                unit.explanationEs.contains("conflicto", ignoreCase = true) ->
                                    "Revisar conflicto"
                                else -> "Pendiente de recuperar"
                            }
                            Text(
                                localStatusText,
                                color = if (unit.mergeJournalId != null) TertiaryCyan else PrimaryPinkContainer,
                                fontSize = 11.sp,
                                modifier = Modifier.testTag("artist_batch_local_status_${unit.unitId}"),
                            )
                        }
                        if (unit.mergeJournalId != null && unit.approvalState == ArtistEnrichmentUnitApproval.APPLIED) {
                            TextButton(
                                onClick = { onUndoLocalMerge(unit) },
                                enabled = enabled,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_undo_local_${unit.unitId}"),
                            ) { Text("Deshacer unificación", color = TertiaryCyan, fontSize = 12.sp) }
                        }
                        if (onOpenArtist != null) {
                            TextButton(
                                onClick = { onOpenArtist(unit) },
                                enabled = enabled,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_open_confirmed_${unit.unitId}"),
                            ) { Text("Abrir ficha", color = TertiaryCyan, fontSize = 12.sp) }
                        }
                    }
                    FieldStatusRow("Biografía", unit.bioStatus, unit.bioReason, enabled, excluded = unit.bioExcludedByUser, allowExcludeToggle = false) {
                        onRetryField(unit, ArtistEnrichmentField.BIOGRAPHY)
                    }
                    FieldStatusRow(
                        "Retrato",
                        unit.portraitStatus,
                        unit.portraitReason,
                        enabled,
                        excluded = unit.portraitExcludedByUser,
                        allowExcludeToggle = true,
                        onToggleExclude = { onToggleFieldExcluded(unit, ArtistEnrichmentField.PORTRAIT, !unit.portraitExcludedByUser) },
                        onRetry = { onRetryField(unit, ArtistEnrichmentField.PORTRAIT) },
                    )
                    FieldStatusRow(
                        "Cabecera",
                        unit.heroStatus,
                        unit.heroReason,
                        enabled,
                        excluded = unit.heroExcludedByUser,
                        allowExcludeToggle = true,
                        onToggleExclude = { onToggleFieldExcluded(unit, ArtistEnrichmentField.HERO, !unit.heroExcludedByUser) },
                        onRetry = { onRetryField(unit, ArtistEnrichmentField.HERO) },
                    )
                }
            }
        }

        if (showExceptions && exceptions.isNotEmpty()) {
            Text(
                "Casos por revisar o excepciones (${exceptions.size})",
                color = PureWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            exceptions.forEach { unit ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(SurfaceContainer, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                        .testTag("artist_batch_exception_${unit.unitId}"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(unit.displayName, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(classificationLabelEs(unit.classification), color = TertiaryCyan, fontSize = 12.sp)
                    Text(unit.explanationEs, color = TextSecondary, fontSize = 12.sp)
                    if (unit.classification in setOf(
                            ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
                            ArtistIdentityResolutionClass.PROBABLE,
                        ) && unit.candidates.isNotEmpty()
                    ) {
                        unit.candidates.take(5).forEach { cand ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(SurfaceObsidian.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(cand.name, color = PureWhite, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    val meta = listOf(cand.type, cand.area, cand.disambiguation).filter { it.isNotBlank() }.joinToString(" · ")
                                    if (meta.isNotBlank()) Text(meta, color = TextSecondary, fontSize = 11.sp)
                                }
                                TextButton(
                                    onClick = { onChooseCandidate(unit, cand) },
                                    enabled = enabled,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_choose_${unit.unitId}_${cand.mbid}"),
                                ) { Text("Elegir", color = TertiaryCyan, fontSize = 12.sp) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (unit.classification in setOf(
                                ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
                                ArtistIdentityResolutionClass.PROBABLE,
                                ArtistIdentityResolutionClass.SIN_FUENTE,
                            )
                        ) {
                            TextButton(
                                onClick = { onConfirmLocalOnly(unit) },
                                enabled = enabled,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_local_only_${unit.unitId}"),
                            ) { Text("Solo en Michi", color = TertiaryCyan, fontSize = 12.sp) }
                        }
                        if (unit.classification in setOf(
                                ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO,
                                ArtistIdentityResolutionClass.PROBABLE,
                            )
                        ) {
                            TextButton(
                                onClick = { onKeepSeparate(unit) },
                                enabled = enabled,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Separar", color = TertiaryCyan, fontSize = 12.sp) }
                        }
                        TextButton(
                            onClick = { onDefer(unit) },
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Aplazar", color = TextSecondary, fontSize = 12.sp) }
                        TextButton(
                            onClick = { onDismiss(unit) },
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Descartar", color = TextSecondary, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldStatusRow(
    label: String,
    status: ArtistEnrichmentFieldStatus,
    reason: String?,
    enabled: Boolean,
    excluded: Boolean = false,
    allowExcludeToggle: Boolean = false,
    onToggleExclude: () -> Unit = {},
    onRetry: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$label: ${fieldStatusLabelEs(status)}${reason?.let { " ($it)" }.orEmpty()}",
            color = when (status) {
                ArtistEnrichmentFieldStatus.READY, ArtistEnrichmentFieldStatus.SKIPPED_CURRENT -> TertiaryCyan
                ArtistEnrichmentFieldStatus.ERROR -> PrimaryPinkContainer
                else -> TextSecondary
            },
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (status == ArtistEnrichmentFieldStatus.ERROR && !excluded) {
                TextButton(
                    onClick = onRetry,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Reintentar", color = TertiaryCyan, fontSize = 12.sp) }
            }
            if (allowExcludeToggle && status != ArtistEnrichmentFieldStatus.PROTECTED_MANUAL) {
                TextButton(
                    onClick = onToggleExclude,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (excluded) "Permitir" else "Excluir", color = TextSecondary, fontSize = 11.sp) }
            }
        }
    }
}

private fun sessionStatusLabelEs(status: ArtistEnrichmentSessionStatus): String = when (status) {
    ArtistEnrichmentSessionStatus.IDLE -> "Listo para iniciar"
    ArtistEnrichmentSessionStatus.PLANNING -> "Preparando inventario local…"
    ArtistEnrichmentSessionStatus.AWAITING_APPROVAL -> "Esperando tu confirmación"
    ArtistEnrichmentSessionStatus.RUNNING -> "Enriquecimiento en curso…"
    ArtistEnrichmentSessionStatus.PAUSED_NETWORK -> "Pausado por red"
    ArtistEnrichmentSessionStatus.PAUSED_QUOTA -> "Pausado por cuota del proveedor"
    ArtistEnrichmentSessionStatus.PAUSED_STORAGE -> "Pausado por espacio insuficiente"
    ArtistEnrichmentSessionStatus.CANCELLED -> "Cancelado"
    ArtistEnrichmentSessionStatus.COMPLETED -> "Serie completada"
    ArtistEnrichmentSessionStatus.CONTEXT_INVALIDATED -> "Contexto modificado"
}

private fun classificationLabelEs(cls: ArtistIdentityResolutionClass): String = when (cls) {
    ArtistIdentityResolutionClass.RESUELTA -> "Confirmada"
    ArtistIdentityResolutionClass.ALTA_CONFIANZA -> "Propuesta fiable"
    ArtistIdentityResolutionClass.PROBABLE -> "Coincidencia probable"
    ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO -> "Ambigua / conflicto"
    ArtistIdentityResolutionClass.SOLO_LOCAL -> "Solo local"
    ArtistIdentityResolutionClass.SIN_FUENTE -> "Sin coincidencias"
    ArtistIdentityResolutionClass.BLOQUEADA -> "Bloqueada"
    ArtistIdentityResolutionClass.ERROR_TEMPORAL -> "Error temporal"
}

private fun fieldStatusLabelEs(status: ArtistEnrichmentFieldStatus): String = when (status) {
    ArtistEnrichmentFieldStatus.NOT_REQUESTED -> "No solicitado"
    ArtistEnrichmentFieldStatus.PENDING -> "Pendiente"
    ArtistEnrichmentFieldStatus.READY -> "Disponible"
    ArtistEnrichmentFieldStatus.ABSENT -> "Sin fuente"
    ArtistEnrichmentFieldStatus.ERROR -> "Error"
    ArtistEnrichmentFieldStatus.PROTECTED_MANUAL -> "Manual protegido"
    ArtistEnrichmentFieldStatus.EXCLUDED -> "Excluido"
    ArtistEnrichmentFieldStatus.SKIPPED_CURRENT -> "Vigente"
}

/** R514-AUD03 (X12): Discreet card for ambiguous legacy bare `credit:` exclusions awaiting explicit user resolution. */
@Composable
internal fun ArtistBatchLegacyExclusionsCard(
    pendingExclusions: List<ArtistLegacyFieldExclusionReview>,
    candidateUnits: List<ArtistEnrichmentUnitState>,
    enabled: Boolean,
    onApplyToUnit: (ArtistLegacyFieldExclusionReview, ArtistEnrichmentUnitState) -> Unit,
    onDismiss: (ArtistLegacyFieldExclusionReview) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pendingExclusions.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SurfaceContainer, RoundedCornerShape(16.dp))
            .border(0.75.dp, PrimaryPinkContainer.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(14.dp)
            .testTag("artist_batch_legacy_exclusions_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Preferencia anterior sin identidad confirmada — revisar (${pendingExclusions.size})",
            color = PureWhite,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            "No se aplica automáticamente a homónimos. Elige el artista verificado al que corresponde o descártala.",
            color = TextSecondary,
            fontSize = 12.sp,
        )
        pendingExclusions.forEachIndexed { idx, excl ->
            val fieldLabel = when (excl.field) {
                ArtistEnrichmentField.BIOGRAPHY -> "Biografía"
                ArtistEnrichmentField.PORTRAIT -> "Retrato"
                ArtistEnrichmentField.HERO -> "Cabecera"
            }
            val matchingUnits = candidateUnits.filter { u ->
                u.libraryId == excl.libraryId &&
                    u.credits.any { it.trim().equals(excl.creditDisplay, ignoreCase = true) }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceObsidian.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(10.dp)
                    .testTag("artist_batch_legacy_excl_$idx"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("${excl.creditDisplay} · $fieldLabel", color = PureWhite, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                matchingUnits.forEach { target ->
                    TextButton(
                        onClick = { onApplyToUnit(excl, target) },
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .testTag("artist_batch_legacy_apply_${idx}_${target.unitId}"),
                    ) {
                        Text(
                            "Aplicar solo a ${target.displayName} (${target.proposedMbid?.take(8) ?: "${target.albumIds.size} álb."})",
                            color = TertiaryCyan,
                            fontSize = 12.sp,
                        )
                    }
                }
                TextButton(
                    onClick = { onDismiss(excl) },
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("artist_batch_legacy_dismiss_$idx"),
                ) { Text("Descartar preferencia", color = TextSecondary, fontSize = 12.sp) }
            }
        }
    }
}
