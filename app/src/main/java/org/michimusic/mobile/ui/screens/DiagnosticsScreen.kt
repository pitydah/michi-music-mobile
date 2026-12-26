package org.michimusic.mobile.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import org.michimusic.data.repository.DiagnosticCoverage
import org.michimusic.data.repository.DiagnosticOrigin
import org.michimusic.data.repository.FavoritesRepository
import org.michimusic.data.repository.LibraryReferenceReconciler
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MediaResult
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.data.repository.SafMediaRepository
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkDiagnostics
import org.michimusic.link.TokenStore
import org.michimusic.link.dto.DiagnosticReport
import org.michimusic.mobile.ui.components.GlassCard
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.components.PulsingDot
import org.michimusic.mobile.ui.theme.GlassBorderHigh
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillHigh
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SecondaryPurple
import org.michimusic.mobile.ui.theme.SurfaceDark
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextDim
import org.michimusic.mobile.ui.theme.TextMuted
import org.michimusic.mobile.ui.theme.TextPrimary
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised
import org.michimusic.mobile.ui.theme.AeroHairline

@Composable
fun DiagnosticsScreen(
    localRepo: LocalMediaRepository = koinInject(),
    safRepo: SafMediaRepository = koinInject(),
    favoritesRepo: FavoritesRepository = koinInject(),
    playlistRepo: PlaylistRepository = koinInject(),
    rootAuthority: MusicRootAuthority = koinInject(),
    clockMs: () -> Long = { System.currentTimeMillis() },
    freshnessMaxAgeMs: Long = LibraryIntegrityUiState.MAX_FRESH_AGE_MS,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<DiagnosticReport?>(null) }
    var running by remember { mutableStateOf(false) }
    val tokenStore = remember(context) { TokenStore(context.applicationContext) }
    val savedUrl = remember(tokenStore) { tokenStore.getServerUrl() }
    val hasToken = remember(tokenStore) { !tokenStore.getDeviceToken().isNullOrEmpty() }
    val currentRootStamp by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
    val currentRootRevision by rootAuthority.revision.collectAsStateWithLifecycle()
    val localReconcileWarning by localRepo.reconciliationWarning.collectAsStateWithLifecycle()
    val safReconcileWarning by safRepo.reconciliationWarning.collectAsStateWithLifecycle()
    var integrityUiState by remember(rootAuthority, localRepo, safRepo) {
        mutableStateOf<LibraryIntegrityUiState>(LibraryIntegrityUiState.Idle)
    }
    var auditJob by remember(rootAuthority, localRepo, safRepo) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val auditGeneration = remember(rootAuthority, localRepo, safRepo) { java.util.concurrent.atomic.AtomicLong(0L) }
    val auditingLibrary = integrityUiState is LibraryIntegrityUiState.Analyzing
    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleResumeTick by remember(rootAuthority, localRepo, safRepo) { mutableStateOf(0) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                lifecycleResumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val nowMs = clockMs()
    val displayState = integrityUiState.reconcileValidity(
        liveRevision = currentRootRevision,
        liveStamp = currentRootStamp,
        nowMs = nowMs,
        maxAgeMs = freshnessMaxAgeMs,
    )
    androidx.compose.runtime.LaunchedEffect(
        integrityUiState,
        currentRootRevision,
        currentRootStamp,
        lifecycleResumeTick,
        freshnessMaxAgeMs,
    ) {
        val capturedState = integrityUiState
        if (capturedState !is LibraryIntegrityUiState.Complete && capturedState !is LibraryIntegrityUiState.Partial) {
            return@LaunchedEffect
        }
        val capturedGen = auditGeneration.get()
        // Bounded wakeups (never an infinite loop) in case wall clock trails slightly behind delay().
        for (attempt in 0..2) {
            val reconciled = capturedState.reconcileValidity(
                liveRevision = currentRootRevision,
                liveStamp = currentRootStamp,
                nowMs = clockMs(),
                maxAgeMs = freshnessMaxAgeMs,
            )
            if (reconciled !== capturedState) {
                if (auditGeneration.get() == capturedGen && integrityUiState === capturedState) {
                    integrityUiState = reconciled
                }
                return@LaunchedEffect
            }
            val remaining = capturedState.remainingFreshnessMs(
                nowMs = clockMs(),
                maxAgeMs = freshnessMaxAgeMs,
            ) ?: return@LaunchedEffect
            if (remaining <= 0L) {
                val expired = capturedState.reconcileValidity(
                    liveRevision = currentRootRevision,
                    liveStamp = currentRootStamp,
                    nowMs = clockMs(),
                    maxAgeMs = freshnessMaxAgeMs,
                )
                if (auditGeneration.get() == capturedGen && integrityUiState === capturedState && expired !== capturedState) {
                    integrityUiState = expired
                }
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(remaining)
            if (auditGeneration.get() != capturedGen || integrityUiState !== capturedState) {
                return@LaunchedEffect
            }
        }
        // Final post-delay reconciliation so the last wakeup never exits without checking expiry.
        val finalState = capturedState.reconcileValidity(
            liveRevision = currentRootRevision,
            liveStamp = currentRootStamp,
            nowMs = clockMs(),
            maxAgeMs = freshnessMaxAgeMs,
        )
        if (finalState !== capturedState && auditGeneration.get() == capturedGen && integrityUiState === capturedState) {
            integrityUiState = finalState
        }
    }
    val canExportIntegrity = displayState is LibraryIntegrityUiState.Complete ||
        displayState is LibraryIntegrityUiState.Partial
    androidx.compose.runtime.DisposableEffect(rootAuthority, localRepo, safRepo) {
        onDispose {
            auditGeneration.incrementAndGet()
            auditJob?.cancel()
            auditJob = null
        }
    }
    androidx.compose.runtime.LaunchedEffect(currentRootRevision, currentRootStamp) {
        auditGeneration.incrementAndGet()
        auditJob?.cancel()
        auditJob = null
        integrityUiState = integrityUiState.onRootInvalidated()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceObsidian)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = MichiSpacing.screenHorizontal)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(16.dp))

            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "TELEMETRÍA",
                        style = MichiTypography.screenEyebrowTechnical,
                    )
                    Text(
                        text = "Diagnóstico Michi Link",
                        style = MichiTypography.sectionTitle,
                        maxLines = 2,
                        modifier = Modifier.semantics { heading() },
                    )
                }

                // Live Health Pill
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(AeroGraphiteRaised)
                        .border(
                            1.dp,
                            AeroHairline,
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(8.dp).background(
                                if (!savedUrl.isNullOrBlank()) TertiaryCyan else TextMuted,
                                CircleShape,
                            ),
                        )
                        Text(
                            text = if (!savedUrl.isNullOrBlank()) "CONFIGURADO" else "SIN CONFIGURAR",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (!savedUrl.isNullOrBlank()) TertiaryCyan else TextMuted,
                            letterSpacing = 1.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            UI9PlaybackDiagnosticsCard()
            Spacer(Modifier.height(20.dp))

            // Telemetry Cards Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TelemetryCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Dns,
                    title = "Servidor",
                    value = if (!savedUrl.isNullOrBlank()) "Configurado" else "No vinculado",
                    accent = if (!savedUrl.isNullOrBlank()) TertiaryCyan else TextMuted,
                )
                TelemetryCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.VpnKey,
                    title = "Credencial local",
                    value = if (hasToken) "Guardada" else "Sin credencial",
                    accent = if (hasToken) PrimaryPink else TextMuted,
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TelemetryCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Lan,
                    title = "Host Destino",
                    value = savedUrl?.takeIf { it.isNotBlank() } ?: "Sin asignar",
                    accent = if (!savedUrl.isNullOrBlank()) SecondaryPurple else TextMuted,
                )
                TelemetryCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Speed,
                    title = "Protocolo",
                    value = if (savedUrl.isNullOrBlank()) "Sin configurar" else "Pendiente de verificar",
                    accent = TextMuted,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Run Diagnostic Action Button
            val isConfigured = !savedUrl.isNullOrBlank()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isConfigured) {
                            Brush.horizontalGradient(
                                colors = listOf(PrimaryPinkContainer, PrimaryPinkContainer),
                            )
                        } else {
                            Brush.horizontalGradient(
                                colors = listOf(GlassFillHigh, GlassFillHigh),
                            )
                        },
                    )
                    .border(
                        1.dp,
                        if (isConfigured) Color.Transparent else GlassBorderLow,
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = PureWhite),
                        enabled = !running && isConfigured,
                        onClick = {
                            val targetUrl = savedUrl?.takeIf { it.isNotBlank() } ?: return@clickable
                            running = true
                            report = null
                            scope.launch {
                                val client = LinkClient(
                                    baseUrl = targetUrl,
                                    deviceToken = tokenStore.getDeviceToken() ?: "",
                                    clientDeviceId = tokenStore.getClientDeviceId() ?: "",
                                )
                                val diagnostics = LinkDiagnostics(context)
                                try {
                                    report = diagnostics.runAll(client)
                                } catch (error: Exception) {
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    Toast.makeText(context, "No se pudo completar el diagnóstico", Toast.LENGTH_LONG).show()
                                } finally {
                                    running = false
                                }
                            }
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (running) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = PureWhite,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Ejecutando Sockets & Tests...",
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                    } else {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = null,
                            tint = PureWhite,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = if (isConfigured) "Ejecutar diagnóstico completo" else "Configura un servidor para diagnosticar",
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Diagnostic Results
            AnimatedVisibility(
                visible = report != null,
                enter = fadeIn() + slideInVertically(),
            ) {
                report?.let { rep ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "RESULTADOS DE AUDITORÍA",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = TertiaryCyan,
                            letterSpacing = 1.5.sp,
                        )

                        rep.tests.forEach { testResult ->
                            val isOk = testResult.passed
                            GlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                backgroundColor = GlassFillLow,
                                borderColor = if (isOk) TertiaryCyan.copy(alpha = 0.3f) else PrimaryPinkContainer.copy(alpha = 0.3f),
                                accent = if (isOk) TertiaryCyan else PrimaryPinkContainer,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isOk) Icons.Default.CheckCircle else Icons.Default.Error,
                                            contentDescription = null,
                                            tint = if (isOk) TertiaryCyan else PrimaryPinkContainer,
                                            modifier = Modifier.size(22.dp),
                                        )

                                        Column {
                                            Text(
                                                text = testResult.name,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = PureWhite,
                                            )
                                            Text(
                                                text = testResult.message,
                                                fontSize = 11.sp,
                                                color = TextSecondary,
                                            )
                                        }
                                    }

                                    Text(
                                        text = "${testResult.durationMs}ms",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = TextMuted,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))

                        // Actions: Copy Redacted Report & Clear
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val formatted = DiagnosticsRedactor.formatExportReport(rep)
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val clip = android.content.ClipData.newPlainText("michi_diagnostics", formatted)
                                    clipboard?.setPrimaryClip(clip)
                                    Toast.makeText(context, "Informe expurgado copiado al portapapeles", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, TertiaryCyan.copy(alpha = 0.5f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = TertiaryCyan,
                                ),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Copiar Informe", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            OutlinedButton(
                                onClick = {
                                    report = null
                                    Toast.makeText(context, "Diagnósticos reiniciados", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorderLow),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = TextMuted,
                                ),
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Limpiar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Non-destructive Library Integrity & Ghost Track Diagnostics (OMEGA R2.1 S05)
            AeroSurface(
                role = AeroSurfaceRole.Content,
                finish = AeroFinish.Plain,
                modifier = Modifier.fillMaxWidth().testTag("diagnostics_library_integrity_card"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Integridad de biblioteca y pistas fantasma",
                        style = MichiTypography.cardTitle,
                        color = PureWhite,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "Análisis de solo lectura: nunca elimina música, carátulas ni registros legítimos.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                    )
                    val activeWarning = listOfNotNull(localReconcileWarning, safReconcileWarning)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                        .ifBlank { null }
                    if (!activeWarning.isNullOrBlank()) {
                        Text(
                            text = activeWarning,
                            fontSize = 12.sp,
                            color = PrimaryPink,
                            modifier = Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("diagnostics_reconciliation_warning"),
                        )
                    }
                    val errorMessage = when (val s = displayState) {
                        is LibraryIntegrityUiState.Error -> s.messageEs
                        is LibraryIntegrityUiState.PermissionDenied -> s.messageEs
                        else -> null
                    }
                    errorMessage?.let { err ->
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            color = PrimaryPink,
                            modifier = Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("diagnostics_library_integrity_error"),
                        )
                    }
                    val activeReport = displayState.activeReportOrNull()
                    if (activeReport != null) {
                        val isComplete = displayState is LibraryIntegrityUiState.Complete
                        val statusLabel = when {
                            isComplete -> "Vigente"
                            activeReport.coverage == DiagnosticCoverage.EMPTY -> "Vigente (sin pistas)"
                            else -> "Vigente (cobertura parcial)"
                        }
                        IntegrityDetailsBlock(
                            rep = activeReport,
                            isCurrent = true,
                            statusLabel = statusLabel,
                            containerTag = "diagnostics_library_integrity_summary",
                        )
                    }
                    displayState.historicalReportOrNull()?.let { hist ->
                        IntegrityDetailsBlock(
                            rep = hist.report,
                            isCurrent = false,
                            statusLabel = hist.statusLabelEs(),
                            containerTag = "diagnostics_library_integrity_historical",
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (!auditingLibrary) {
                                    integrityUiState = integrityUiState.onAnalysisStarted()
                                    val myGen = auditGeneration.incrementAndGet()
                                    val capturedRevision = rootAuthority.revision.value
                                    val capturedStamp = rootAuthority.currentReviewStamp()
                                    auditJob = scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                val snapshot = localRepo.readDiagnosticSnapshot()
                                                when (snapshot.coverage) {
                                                    DiagnosticCoverage.PERMISSION_DENIED ->
                                                        Result.failure<LibraryReferenceReconciler.LibraryIntegrityReport>(
                                                            SecurityException("Permiso de lectura de audio no concedido."),
                                                        )
                                                    DiagnosticCoverage.ERROR ->
                                                        Result.failure(
                                                            DiagnosticSnapshotReadException(snapshot.errorSimpleName ?: "DiagnosticReadFailed"),
                                                        )
                                                    else -> {
                                                        val liveWarning = listOfNotNull(
                                                            localRepo.reconciliationWarning.value,
                                                            safRepo.reconciliationWarning.value,
                                                        ).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }
                                                        Result.success(
                                                            LibraryReferenceReconciler.auditSnapshot(
                                                                snapshot = snapshot,
                                                                favoritesRepository = favoritesRepo,
                                                                playlistRepository = playlistRepo,
                                                                reconciliationWarning = liveWarning,
                                                                isStillCurrent = {
                                                                    auditGeneration.get() == myGen &&
                                                                        rootAuthority.revision.value == capturedRevision &&
                                                                        rootAuthority.currentReviewStamp() == capturedStamp
                                                                },
                                                            ),
                                                        )
                                                    }
                                                }
                                            }
                                            val stillCurrent = auditGeneration.get() == myGen &&
                                                rootAuthority.revision.value == capturedRevision &&
                                                rootAuthority.currentReviewStamp() == capturedStamp
                                            if (!stillCurrent) {
                                                // Never publish stale results after root change or cancellation.
                                                return@launch
                                            }
                                            result.onSuccess { rep ->
                                                integrityUiState = integrityUiState.onAnalysisSucceeded(
                                                    report = rep,
                                                    capturedRevision = capturedRevision,
                                                    capturedStamp = capturedStamp,
                                                    nowMs = clockMs(),
                                                    maxAgeMs = freshnessMaxAgeMs,
                                                )
                                            }.onFailure { err ->
                                                val isDenied = err is SecurityException
                                                val code = when (err) {
                                                    is DiagnosticSnapshotReadException -> err.errorCode
                                                    else -> err.javaClass.simpleName
                                                }
                                                val message = if (isDenied) {
                                                    "Permiso de lectura de audio no concedido."
                                                } else {
                                                    "No se pudo analizar la biblioteca ($code)."
                                                }
                                                integrityUiState = integrityUiState.onAnalysisFailed(
                                                    isPermissionDenied = isDenied,
                                                    messageEs = message,
                                                )
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (err: Exception) {
                                            val rootUnchanged = rootAuthority.revision.value == capturedRevision &&
                                                rootAuthority.currentReviewStamp() == capturedStamp
                                            if (auditGeneration.get() == myGen && rootUnchanged) {
                                                integrityUiState = integrityUiState.onAnalysisFailed(
                                                    isPermissionDenied = err is SecurityException,
                                                    messageEs = "No se pudo analizar la biblioteca (${err.javaClass.simpleName}).",
                                                )
                                            }
                                        } finally {
                                            val rootUnchanged = rootAuthority.revision.value == capturedRevision &&
                                                rootAuthority.currentReviewStamp() == capturedStamp
                                            if (auditGeneration.get() == myGen && rootUnchanged && integrityUiState is LibraryIntegrityUiState.Analyzing) {
                                                integrityUiState = integrityUiState.onAnalysisFailed(
                                                    isPermissionDenied = false,
                                                    messageEs = "Análisis interrumpido.",
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !auditingLibrary,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("diagnostics_library_audit_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PrimaryPinkContainer,
                                contentColor = SurfaceObsidian,
                            ),
                        ) {
                            Text(
                                text = if (auditingLibrary) "Analizando…" else "Analizar biblioteca",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        if (activeReport != null || displayState.historicalReportOrNull() != null) {
                            OutlinedButton(
                                onClick = {
                                    val now = clockMs()
                                    val liveRevision = rootAuthority.revision.value
                                    val liveStamp = rootAuthority.currentReviewStamp()
                                    val checked = integrityUiState.reconcileValidity(
                                        liveRevision = liveRevision,
                                        liveStamp = liveStamp,
                                        nowMs = now,
                                        maxAgeMs = freshnessMaxAgeMs,
                                    )
                                    if (checked !== integrityUiState) {
                                        integrityUiState = checked
                                    }
                                    val liveAllowed = checked is LibraryIntegrityUiState.Complete ||
                                        checked is LibraryIntegrityUiState.Partial
                                    if (liveAllowed) {
                                        checked.activeReportOrNull()?.let { rep ->
                                            val formatted = LibraryReferenceReconciler.formatRedactedSummary(rep)
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            clipboard?.setPrimaryClip(
                                                android.content.ClipData.newPlainText("michi_library_integrity", formatted),
                                            )
                                            Toast.makeText(context, "Resumen de integridad copiado", Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        Toast.makeText(context, "El informe ya no está vigente; vuelve a analizar la biblioteca.", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = canExportIntegrity,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("diagnostics_library_copy_button"),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (canExportIntegrity) TertiaryCyan.copy(alpha = 0.5f) else GlassBorderLow,
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = TertiaryCyan,
                                    disabledContentColor = TextMuted,
                                ),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copiar resumen", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

private class DiagnosticSnapshotReadException(val errorCode: String) : IllegalStateException(errorCode)

@Composable
private fun IntegrityDetailsBlock(
    rep: LibraryReferenceReconciler.LibraryIntegrityReport,
    isCurrent: Boolean,
    statusLabel: String,
    containerTag: String,
) {
    val originLabel = when (rep.origin) {
        DiagnosticOrigin.MEDIASTORE_PRIMARY -> "MediaStore (en vivo)"
        DiagnosticOrigin.SAF_INDEX_CACHE -> "Índice SAF (sin verificar archivos vivos)"
        DiagnosticOrigin.UNKNOWN -> "Origen no verificado"
    }
    val coverageLabel = when (rep.coverage) {
        DiagnosticCoverage.COMPLETE -> "Completa"
        DiagnosticCoverage.PARTIAL -> "Parcial (no verificable)"
        DiagnosticCoverage.EMPTY -> "Vacía"
        DiagnosticCoverage.PERMISSION_DENIED -> "Permiso denegado"
        DiagnosticCoverage.ERROR -> "Error de lectura"
        DiagnosticCoverage.UNKNOWN -> "No verificable"
    }
    val stagingText = if (rep.stagingVerifiable) {
        "Staging: ${rep.stagingArtifactCount}"
    } else {
        "Staging: No verificable"
    }
    val accessText = when (rep.origin) {
        DiagnosticOrigin.MEDIASTORE_PRIMARY -> "Observadas en vivo: ${rep.observedLiveRowCount}"
        DiagnosticOrigin.SAF_INDEX_CACHE -> "Solo índice SAF (existencia no verificada): ${rep.indexOnlyUnverifiedRowCount}"
        DiagnosticOrigin.UNKNOWN -> "Acceso: No verificable"
    }
    val favText = if (isCurrent && rep.isCompleteCoverage && rep.origin == DiagnosticOrigin.MEDIASTORE_PRIMARY) {
        "Ausencia verificada fav.: ${rep.verifiedAbsentFavoriteCount} · No verificables fav.: ${rep.unverifiableFavoriteCount}"
    } else {
        "Favoritos obsoletos: No verificable"
    }
    val playlistText = if (isCurrent && rep.isCompleteCoverage && rep.origin == DiagnosticOrigin.MEDIASTORE_PRIMARY) {
        "Refs. playlist ausentes: ${rep.stalePlaylistRefCount} · No verificables: ${rep.unverifiablePlaylistRefCount}"
    } else {
        "Refs. playlist: No verificable"
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.testTag(containerTag),
    ) {
        Text(
            text = "Vigencia: $statusLabel · Capturado: ${formatDiagnosticCapturedTimestamp(rep.capturedAtMs)}",
            fontSize = 11.sp,
            color = if (isCurrent && rep.isCompleteCoverage) TertiaryCyan else PrimaryPink,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            text = "Alcance: $originLabel · Cobertura: $coverageLabel · $accessText",
            fontSize = 11.sp,
            color = if (isCurrent && rep.isCompleteCoverage) TertiaryCyan else TextSecondary,
        )
        Text(
            text = "Filas brutas: ${rep.totalTracks} · Visibles: ${rep.visibleTrackCount} · " +
                "Duplicados exactos: ${rep.exactDuplicateCount} · Variantes: ${rep.legitimateVariantCount} · " +
                "$stagingText · Ocultas: ${rep.hiddenTrackCount}",
            fontSize = 12.sp,
            color = if (isCurrent) TextPrimary else TextSecondary,
        )
        Text(
            text = "$favText · $playlistText",
            fontSize = 11.sp,
            color = TextSecondary,
        )
        rep.reconciliationWarning?.takeIf { it.isNotBlank() }?.let { warn ->
            Text(
                text = warn,
                fontSize = 11.sp,
                color = PrimaryPink,
            )
        }
        if (!isCurrent) {
            Text(
                text = LibraryIntegrityUiState.REANALYSIS_REQUIRED_ES,
                fontSize = 11.sp,
                color = TextSecondary,
                modifier = Modifier.testTag("diagnostics_library_integrity_reanalysis_notice"),
            )
        }
    }
}

@Composable
private fun TelemetryCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    value: String,
    accent: Color,
) {
    // Telemetry values have no implied physical observation or elevated status.
    AeroSurface(
        role = AeroSurfaceRole.Content,
        finish = AeroFinish.Plain,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = title,
                    fontSize = 11.sp,
                    color = TextMuted,
                )
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = PureWhite,
                maxLines = 1,
            )
        }
    }
}
