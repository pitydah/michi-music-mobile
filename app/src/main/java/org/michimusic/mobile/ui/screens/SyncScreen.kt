package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.sameDiscoveredEndpoint
import org.michimusic.mobile.ui.components.parseManualEndpoint
import org.michimusic.mobile.ui.components.syncProgressPresentation
import org.michimusic.mobile.ui.components.allowLegacyReceiverButton
import org.michimusic.mobile.ui.components.UNVERIFIED_RECEIVER_GUIDANCE
import org.michimusic.mobile.ui.motion.AeroObservedText
import org.michimusic.mobile.ui.motion.aeroLinkHeadline
import org.michimusic.mobile.ui.motion.aeroLinkEvidenceColor
import org.michimusic.mobile.ui.motion.aeroLinkEvidenceLevel
import org.michimusic.mobile.ui.motion.aeroStreamPeerEvidenceLabel

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.androidx.compose.koinViewModel
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.mobile.sync.SyncProgress
import org.michimusic.mobile.sync.PairingNextAction
import org.michimusic.mobile.sync.SyncViewModel
import org.michimusic.mobile.ui.components.GlassCard
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.components.ManualConnectionDialog
import org.michimusic.mobile.ui.components.PinPairingDialog
import org.michimusic.mobile.ui.components.ServerPinChoiceDialog
import org.michimusic.mobile.ui.components.PulsingRadarRing
import org.michimusic.mobile.ui.components.isProvisionedMichiStream
import org.michimusic.mobile.ui.components.STREAM_PROVISIONING_GUIDANCE
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import org.michimusic.mobile.ui.components.QrScannerDialog
import org.michimusic.mobile.ui.components.ReceiverButtonPairingDialog
import org.michimusic.mobile.ui.theme.ErrorColor
import org.michimusic.mobile.ui.theme.GlassBorderHigh
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillHigh
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TertiaryCyanContainer

@Composable
fun SyncScreen(
    onNavigateToSynced: () -> Unit = {},
    onNavigateToDevices: () -> Unit = {},
    viewModel: SyncViewModel = koinViewModel(),
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pairingFlow by viewModel.pairingFlow.collectAsStateWithLifecycle()
    val isSearching = uiState.state == SyncConnectionState.DISCOVERING

    var showQrDialog by remember { mutableStateOf(false) }
    var showStreamProvisioningNotice by remember { mutableStateOf(false) }
    var showHomeMembershipNotice by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showUnverifiedReceiverNotice by remember { mutableStateOf(false) }
    var pendingPeerForPin by remember { mutableStateOf<Pair<DiscoveredPeer, String>?>(null) }
    var pendingPeerForPinChoice by remember { mutableStateOf<Pair<DiscoveredPeer, String>?>(null) }
    var pendingPeerForReceiver by remember { mutableStateOf<Pair<DiscoveredPeer, String>?>(null) }
    var pendingPeerForPassword by remember { mutableStateOf<Pair<DiscoveredPeer, String>?>(null) }
    var pendingQrForPin by remember { mutableStateOf<String?>(null) }
    var pairingNotice by remember { mutableStateOf<String?>(null) }
    // MIM07/M5: a blocked preparation never opens an unrelated credential dialog.
    val pairingBlockedAction: () -> Boolean = {
        val action = viewModel.pairingFlow.value.action
        val blocked = action == PairingNextAction.BLOCKED_IDENTITY ||
            action == PairingNextAction.BLOCKED_ADMIN_ONLY ||
            action == PairingNextAction.BLOCKED_TLS_NOT_CONFIGURED ||
            action == PairingNextAction.BLOCKED_TLS_UNTRUSTED ||
            action == PairingNextAction.BLOCKED_MEMBERSHIP_REVOKED ||
            action == PairingNextAction.ERROR
        if (blocked) {
            pairingNotice = viewModel.pairingFlow.value.message.ifBlank {
                "No se pudo preparar la vinculación."
            }
        }
        blocked
    }

    LaunchedEffect(Unit) {
        if (uiState.state == SyncConnectionState.DISCONNECTED) {
            viewModel.startDiscovery()
        }
    }

    val reducedMotion = org.michimusic.mobile.ui.theme.LocalVisualPreferences.current.reducedMotion
    val spinAngle = if (isSearching && !reducedMotion) {
        val refreshTransition = rememberInfiniteTransition(label = "refresh_spin")
        val animatedAngle by refreshTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(1000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "spin",
        )
        animatedAngle
    } else 0f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SurfaceObsidian),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MichiIconAction(
                    icon = Icons.Filled.FolderSpecial,
                    contentDescription = "Pistas Sincronizadas",
                    onClick = onNavigateToSynced,
                    tint = PrimaryPink,
                    iconSize = 24.dp,
                    minTargetSize = MichiSpacing.minTouchTarget,
                )

                Text(
                    text = "Michi Link",
                    color = PureWhite,
                    style = MichiTypography.sectionTitle,
                    modifier = Modifier.testTag("sync_title"),
                )

                MichiIconAction(
                    icon = Icons.Filled.Refresh,
                    contentDescription = "Refrescar búsqueda",
                    onClick = { viewModel.startDiscovery() },
                    isLoading = isSearching,
                    tint = PrimaryPink,
                    iconSize = 24.dp,
                    minTargetSize = MichiSpacing.minTouchTarget,
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("sync_scroll_list"),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Connection Status Search Card
                item {
                    AeroSurface(
                        role = AeroSurfaceRole.Content,
                        finish = AeroFinish.Satin,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sync_search_card"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val statusHue = aeroLinkEvidenceColor(aeroLinkEvidenceLevel(uiState.state))
                            Box(
                                modifier = Modifier.size(48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                // Discovery is real; never animate the radar in reduced-motion mode.
                                if (isSearching && !reducedMotion) PulsingRadarRing(color = statusHue, size = 48.dp)
                                Icon(
                                    imageVector = Icons.Filled.WifiTethering,
                                    contentDescription = null,
                                    tint = statusHue,
                                    modifier = Modifier.size(24.dp),
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                AeroObservedText(
                                    value = aeroLinkHeadline(uiState.state, isSearching),
                                    color = PureWhite,
                                    style = MichiTypography.cardTitle,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                                    modifier = Modifier.testTag("michi_link_observed_state"),
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Descubre equipos en la red local. La presencia no confirma una vinculación segura.",
                                    color = OnSurfaceVariant.copy(alpha = 0.8f),
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }

                // Pair via QR Card
                item {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = GlassFillLow,
                        borderColor = GlassBorderLow,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Info,
                                    contentDescription = null,
                                    tint = TertiaryCyan,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "VINCULAR POR QR",
                                    color = TertiaryCyan,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp,
                                )
                            }
                            Text(
                                text = "Escanea el código QR que se muestra en tu aplicación de escritorio Michi Music para sincronizar.",
                                color = OnSurfaceVariant.copy(alpha = 0.8f),
                                fontSize = 13.sp,
                            )
                        }
                    }
                }

                // Scan QR Button
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "SERVIDORES DESCUBIERTOS (${uiState.peers.size})",
                            color = OnSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                            modifier = Modifier.padding(start = 4.dp),
                        )

                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .testTag("scan_qr_button"),
                            backgroundColor = GlassFillHigh,
                            borderColor = PrimaryPinkContainer.copy(alpha = 0.5f),
                            onClick = { showQrDialog = true },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.QrCodeScanner,
                                    contentDescription = null,
                                    tint = PrimaryPink,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Escanear Código QR",
                                    color = PrimaryPink,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                // Discovered Devices list
                if (uiState.peers.isNotEmpty()) {
                    items(uiState.peers) { peer ->
                        DiscoveredPeerViewItem(
                            peer = peer,
                            onConnect = {
                                viewModel.preparePairing(peer) { strategy, serverName ->
                                    if (pairingBlockedAction()) return@preparePairing
                                    when (strategy) {
                                        org.michimusic.link.dto.PairingStrategy.SERVER_CODE -> {
                                            when (viewModel.pairingFlow.value.action) {
                                                PairingNextAction.SERVER_PIN ->
                                                    pendingPeerForPinChoice = peer to serverName
                                                PairingNextAction.LEGACY_ADMIN_QR ->
                                                    showQrDialog = true
                                                else -> pendingPeerForPin = peer to serverName
                                            }
                                        }
                                        org.michimusic.link.dto.PairingStrategy.RECEIVER_BUTTON -> {
                                            if (isProvisionedMichiStream(peer.deviceType)) {
                                                showStreamProvisioningNotice = true
                                            } else {
                                                viewModel.beginReceiverPairing(peer) { ready, message ->
                                                    if (ready) {
                                                        pendingPeerForReceiver = peer to serverName
                                                    } else {
                                                        pairingNotice = message
                                                    }
                                                }
                                            }
                                        }
                                        org.michimusic.link.dto.PairingStrategy.PLAYER_PASSWORD, org.michimusic.link.dto.PairingStrategy.LEGACY -> {
                                            pendingPeerForPassword = peer to serverName
                                        }
                                        org.michimusic.link.dto.PairingStrategy.ED25519_CHALLENGE -> {
                                            viewModel.beginChallengePairing(peer) { ready, message ->
                                                if (ready) {
                                                    pendingPeerForPin = peer to serverName
                                                } else {
                                                    pairingNotice = message
                                                }
                                            }
                                        }
                                        org.michimusic.link.dto.PairingStrategy.HOME_MEMBERSHIP -> {
                                            showHomeMembershipNotice = true
                                        }
                                    }
                                }
                            },
                        )
                    }
                }

                // Active Sync Progress Card (Peer-aware)
                val targetDeviceId = uiState.connectedPeer?.deviceId
                val progress = if (!targetDeviceId.isNullOrEmpty() && uiState.deviceSyncProgress.containsKey(targetDeviceId)) {
                    uiState.deviceSyncProgress[targetDeviceId] ?: SyncProgress.Idle
                } else {
                    uiState.syncProgress
                }
                if (progress is SyncProgress.Downloading) {
                    item {
                        SyncProgressCard(
                            completed = progress.completed,
                            total = progress.total,
                            isCancelling = false,
                            onCancel = { viewModel.cancelSync(progress.deviceId) },
                        )
                    }
                } else if (progress is SyncProgress.Cancelling) {
                    item {
                        SyncProgressCard(
                            completed = progress.completed,
                            total = progress.total,
                            isCancelling = true,
                            onCancel = {},
                        )
                    }
                }

                // Manual Connection Link
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable { showManualDialog = true }
                                .padding(8.dp)
                                .testTag("manual_connection_link"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AddLink,
                                contentDescription = null,
                                tint = OnSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Conexión Manual por IP",
                                color = OnSurfaceVariant,
                                fontSize = 13.sp,
                                textDecoration = TextDecoration.Underline,
                            )
                        }
                    }
                }
            }
        }

        if (showQrDialog) {
            QrScannerDialog(
                onScanSuccess = { code ->
                    showQrDialog = false
                    when (val classified =
                        org.michimusic.link.identity.PairingQrClassifier.classify(code)
                    ) {
                        is org.michimusic.link.identity.PairingQrPayload.HomeEnrollment -> {
                            showHomeMembershipNotice = true
                        }
                        is org.michimusic.link.identity.PairingQrPayload.LegacyServerCode -> {
                            viewModel.pairWithQr(code, "") { _, _ -> }
                        }
                        is org.michimusic.link.identity.PairingQrPayload.CanonicalLink -> {
                            pendingQrForPin = code
                        }
                        is org.michimusic.link.identity.PairingQrPayload.Invalid -> Unit
                    }
                },
                onDismiss = { showQrDialog = false },
            )
        }

        if (showUnverifiedReceiverNotice) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showUnverifiedReceiverNotice = false },
                title = { androidx.compose.material3.Text("Receptor no identificado") },
                text = { androidx.compose.material3.Text(UNVERIFIED_RECEIVER_GUIDANCE) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        showUnverifiedReceiverNotice = false
                        viewModel.startDiscovery()
                    }) { androidx.compose.material3.Text("Buscar dispositivos") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showUnverifiedReceiverNotice = false }) {
                        androidx.compose.material3.Text("Cerrar")
                    }
                },
            )
        }

        if (showManualDialog) {
            ManualConnectionDialog(
                onConnect = { name, ipStr ->
                    showManualDialog = false
                    val endpoint = parseManualEndpoint(ipStr)
                    if (endpoint == null) {
                        showUnverifiedReceiverNotice = true
                    } else {
                    val discovered = uiState.peers.firstOrNull {
                        sameDiscoveredEndpoint(endpoint.host, endpoint.port, it.ip, it.port)
                    }
                    val peer = discovered ?: DiscoveredPeer(
                        alias = name.ifBlank { "Michi Node" },
                        ip = endpoint.host,
                        port = endpoint.port,
                    )
                    // The discovered peer keeps its type/device ID; the ViewModel still
                    // resolves and authenticates the pairing strategy against Michi Link.
                    viewModel.preparePairing(peer) { strategy, serverName ->
                        if (pairingBlockedAction()) return@preparePairing
                        when (strategy) {
                            org.michimusic.link.dto.PairingStrategy.SERVER_CODE -> when (viewModel.pairingFlow.value.action) {
                                PairingNextAction.SERVER_PIN ->
                                    pendingPeerForPinChoice = peer to serverName
                                PairingNextAction.LEGACY_ADMIN_QR -> showQrDialog = true
                                else -> pendingPeerForPin = peer to serverName
                            }
                            org.michimusic.link.dto.PairingStrategy.RECEIVER_BUTTON -> {
                                when {
                                    isProvisionedMichiStream(peer.deviceType) -> showStreamProvisioningNotice = true
                                    !allowLegacyReceiverButton(peer.deviceType, discovered != null) -> showUnverifiedReceiverNotice = true
                                    else -> viewModel.beginReceiverPairing(peer) { ready, message ->
                                        if (ready) {
                                            pendingPeerForReceiver = peer to serverName
                                        } else {
                                            pairingNotice = message
                                        }
                                    }
                                }
                            }
                            org.michimusic.link.dto.PairingStrategy.PLAYER_PASSWORD, org.michimusic.link.dto.PairingStrategy.LEGACY -> pendingPeerForPassword = peer to serverName
                            org.michimusic.link.dto.PairingStrategy.ED25519_CHALLENGE ->
                                viewModel.beginChallengePairing(peer) { ready, message ->
                                    if (ready) {
                                        pendingPeerForPin = peer to serverName
                                    } else {
                                        pairingNotice = message
                                    }
                                }
                            org.michimusic.link.dto.PairingStrategy.HOME_MEMBERSHIP -> {
                                pairingNotice = viewModel.pairingFlow.value.message.ifBlank {
                                    "Home requiere una sesión válida"
                                }
                                showHomeMembershipNotice =
                                    viewModel.pairingFlow.value.action ==
                                    PairingNextAction.HOME_ENROLLMENT_QR
                            }
                        }
                    }
                    }
                },
                onDismiss = { showManualDialog = false },
            )
        }

        if (pendingQrForPin != null) {
            val qrCode = pendingQrForPin!!
            PinPairingDialog(
                deviceName = "Dispositivo QR",
                onConfirm = { pin ->
                    viewModel.pairWithQr(qrCode, pin) { success, msg ->
                        // Status updated via viewModel.uiState
                    }
                    pendingQrForPin = null
                },
                onDismiss = { pendingQrForPin = null },
            )
        }

        if (pendingPeerForPinChoice != null) {
            val (peer, serverName) = pendingPeerForPinChoice!!
            ServerPinChoiceDialog(
                deviceName = serverName,
                onUsePin = {
                    pendingPeerForPinChoice = null
                    viewModel.beginServerPinPairing(peer) { ready, message ->
                        if (ready) {
                            pendingPeerForPin = peer to serverName
                        } else {
                            pairingNotice = message
                        }
                    }
                },
                onUseLegacyQr = {
                    pendingPeerForPinChoice = null
                    showQrDialog = true
                },
                onDismiss = { pendingPeerForPinChoice = null },
                onUseHome = if (pairingFlow.pinAlternative) {
                    {
                        pendingPeerForPinChoice = null
                        showHomeMembershipNotice = true
                    }
                } else {
                    null
                },
                capabilityMessage = pairingFlow.message
                    .takeIf { pairingFlow.pinAlternative },
            )
        }

        if (pendingPeerForPin != null) {
            val (peer, serverName) = pendingPeerForPin!!
            PinPairingDialog(
                deviceName = serverName,
                onConfirm = { pin ->
                    viewModel.confirmPairing(pin = pin, peer = peer)
                    pendingPeerForPin = null
                },
                onDismiss = { pendingPeerForPin = null },
            )
        }

        if (showHomeMembershipNotice) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showHomeMembershipNotice = false },
                title = { Text("Enrollment Home requerido") },
                text = { Text(
                    viewModel.pairingFlow.value.message.ifBlank {
                        "Este nodo exige una membresía Home aprobada por su administrador. Escaneá el QR administrativo en Dispositivos y completá el enrollment; la app no degrada este nodo a un pairing legacy."
                    },
                ) },
                confirmButton = {
                    TextButton(onClick = {
                        showHomeMembershipNotice = false
                        onNavigateToDevices()
                    }) { Text("Abrir Michi Devices") }
                },
            )
        }

        if (showStreamProvisioningNotice) {
            AlertDialog(
                onDismissRequest = { showStreamProvisioningNotice = false },
                title = { Text("Michi Stream · Aprovisionamiento") },
                text = { Text(STREAM_PROVISIONING_GUIDANCE) },
                confirmButton = {
                    TextButton(onClick = { showStreamProvisioningNotice = false }) { Text("Entendido") }
                },
            )
        }

        if (pairingNotice != null) {
            AlertDialog(
                onDismissRequest = { pairingNotice = null },
                title = { Text("Vinculación") },
                text = { Text(pairingNotice.orEmpty()) },
                confirmButton = {
                    TextButton(onClick = { pairingNotice = null }) { Text("Entendido") }
                },
            )
        }

        if (pendingPeerForReceiver != null) {
            val (peer, serverName) = pendingPeerForReceiver!!
            ReceiverButtonPairingDialog(
                deviceName = serverName,
                onConfirm = { pin ->
                    viewModel.confirmReceiverPairing(pin) { success, message ->
                        if (success) pendingPeerForReceiver = null
                        if (!success) pairingNotice = message
                    }
                },
                onDismiss = { pendingPeerForReceiver = null },
            )
        }

        if (pendingPeerForPassword != null) {
            val (peer, serverName) = pendingPeerForPassword!!
            org.michimusic.mobile.ui.components.PlayerPasswordPairingDialog(
                deviceName = serverName,
                onConfirm = { user, pass ->
                    viewModel.confirmPairing(username = user, password = pass, peer = peer)
                    pendingPeerForPassword = null
                },
                onDismiss = { pendingPeerForPassword = null },
            )
        }
    }
}

@Composable
private fun DiscoveredPeerViewItem(
    peer: DiscoveredPeer,
    onConnect: () -> Unit,
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_item_${peer.ip}"),
        backgroundColor = GlassFillLow,
        borderColor = GlassBorderLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x1AFFFFFF))
                        .border(1.dp, GlassBorderLow, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (peer.alias.contains("Mac", ignoreCase = true)) Icons.Filled.LaptopMac else Icons.Filled.DesktopWindows,
                        contentDescription = null,
                        tint = PureWhite,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Column {
                    Text(
                        text = peer.alias,
                        color = PureWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    // Advertised device type is not authentication or an active audio session.
                    aeroStreamPeerEvidenceLabel(isProvisionedMichiStream(peer.deviceType))?.let { label ->
                        Text(
                            text = label,
                            color = TertiaryCyan,
                            fontSize = 11.sp,
                            modifier = Modifier.testTag("michi_stream_advertised_peer"),
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${peer.ip}:${peer.port}",
                        color = OnSurfaceVariant.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0x1AFF5167))
                    .border(
                        1.dp,
                        PrimaryPinkContainer,
                        RoundedCornerShape(20.dp),
                    )
                    .clickable { onConnect() }
                    .padding(horizontal = 18.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "Conectar",
                    color = PrimaryPink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SyncProgressCard(
    completed: Int,
    total: Int,
    isCancelling: Boolean = false,
    onCancel: () -> Unit = {},
) {
    val progress = syncProgressPresentation(completed, total)
    val fraction = progress.fraction

    // Progress uses a raised graphite instrument, never simulated completed work.
    AeroSurface(
        role = AeroSurfaceRole.Raised,
        finish = AeroFinish.Anodized,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sync_progress_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        text = if (isCancelling) "Cancelando Sincronización..." else "Sincronizando Biblioteca...",
                        color = PureWhite,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isCancelling) "Deteniendo transferencias..." else "Descargando pistas...",
                        color = OnSurfaceVariant,
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }

                Text(
                    text = if (fraction == null) "Total pendiente" else "${(fraction * 100).toInt()}%",
                    color = if (isCancelling) ErrorColor else TertiaryCyan,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            // Unknown totals use an indeterminate indicator, never fictional progress.
            if (fraction == null) {
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = if (isCancelling) ErrorColor else TertiaryCyan,
                    trackColor = Color(0x22FFFFFF),
                )
            } else {
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = if (isCancelling) ErrorColor else TertiaryCyan,
                    trackColor = Color(0x22FFFFFF),
                )
            }

            // Stats footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = progress.detail,
                    color = OnSurfaceVariant,
                    fontSize = 11.sp,
                )
                if (!isCancelling) {
                    androidx.compose.material3.TextButton(
                        onClick = onCancel,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(text = "Detener", color = PrimaryPink, style = MichiTypography.metadata)
                    }
                }
            }
        }
    }
}
