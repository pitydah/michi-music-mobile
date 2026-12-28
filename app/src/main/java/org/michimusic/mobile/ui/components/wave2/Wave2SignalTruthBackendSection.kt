package org.michimusic.mobile.ui.components.wave2

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothLeAudio
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.hardware.usb.UsbManager
import java.util.concurrent.atomic.AtomicLong
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.Job
import org.michimusic.player.wave2.Wave2PublicBluetoothProfileEvidence
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.wave2.Wave2WirelessDiagnosticsCoordinator
import org.michimusic.player.wave2.WirelessTransportKind
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.michimusic.player.Wave2UsbExclusiveUiControls
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import org.koin.compose.koinInject
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.UsbDacManager
import org.michimusic.player.wave2.Wave2PlatformRouteCapabilities
import org.michimusic.player.wave2.Wave2UsbHostSurvey
import org.michimusic.player.wave2.Wave2UsbAuthorizedUac2Scan
import org.michimusic.player.wave2.Wave2WirelessSignalObservation
import org.michimusic.player.wave2.Wave2WirelessSignalPolicy
import org.michimusic.player.wave2.Wave2WirelessTransport
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.playback.formatSignalDisplayUnits
import org.michimusic.mobile.playback.formatSignalRateKhz
import org.michimusic.mobile.ui.components.SignalTruthSpecCard
import org.michimusic.mobile.ui.components.SignalTruthSpecPair
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiAuroraCyan
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainerLowest

/**
 * Wave 2 R2 readiness and read-only Bluetooth route evidence surface. No fake onClick: a real engine selector MUST NOT
 * be enabled until a Wave2BackendCoordinator is wired to the playback authority.
 * This module is descriptive today; its future interactive contract is specified
 * in docs/wave2/WAVE2_AUDIO_QUALITY_PHASE_MASTER.md.
 */
@Composable
fun Wave2SignalTruthBackendSection(
    isLocal: Boolean,
    modifier: Modifier = Modifier,
) {
    // Reuse the existing AudioTrack route observer: discovery != effective route.
    // The inspector is read-only and NEVER negotiates an A2DP codec or initiates playback.
    val manager: UsbDacManager? = runCatching { koinInject<UsbDacManager>() }.getOrNull()
    val routeStatus = manager?.routeStatus?.collectAsStateWithLifecycle()?.value ?: AudioRouteStatus.NoDevice
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val owner by PlayerDependencies.outputAuthority.collectAsStateWithLifecycle()
    val localOwner = isLocal && owner.isLocal && owner.endpointId == "local_phone"
    // Route-only projection is disposable: never retain codec samples in Compose.
    var surveyRevision by remember { mutableIntStateOf(0) }
    val topologyFence = remember(context) { AtomicLong(0L) }
    var topologyRevision by remember(context) { mutableStateOf(0L) }
    var usbHost by remember(owner.revision, routeStatus, surveyRevision, localOwner) { mutableStateOf<org.michimusic.player.wave2.Wave2UsbHostSnapshot?>(null) }
    var exclusiveProbeRevision by remember { mutableIntStateOf(0) }
    var authorizedUac2 by remember(owner.revision, routeStatus, exclusiveProbeRevision, localOwner) { mutableStateOf<List<Wave2UsbAuthorizedUac2Scan.Observation>?>(null) }
    val usbScope = rememberCoroutineScope()
    var usbSnapshot by remember { mutableStateOf(Wave2UsbExclusiveUiControls.Snapshot(Wave2UsbExclusiveUiControls.Status.DISTRIBUTION_BLOCKED)) }
    var usbOffer by remember(owner.revision, routeStatus) { mutableStateOf<Wave2UsbExclusiveUiControls.Offer?>(null) }
    var usbAction by remember { mutableStateOf(false) }
    var usbMessage by remember(owner.revision, routeStatus) { mutableStateOf("") }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { usbSnapshot = Wave2UsbExclusiveUiControls.snapshot(); delay(500L) }
        }
    }
    // Public USB topology events only invalidate diagnostics. A fresh passive survey
    // is allowed, but an authorized descriptor open always needs a new user gesture.
    DisposableEffect(context, localOwner, owner.revision) {
        val app = context.applicationContext
        var alive = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (!alive || isInitialStickyBroadcast || PlayerDependencies.outputAuthority.value != owner) return
                if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED &&
                    intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
                topologyRevision = topologyFence.incrementAndGet()
                usbHost = null
                authorizedUac2 = null
                exclusiveProbeRevision = 0
                usbOffer = null
            }
        }
        val registered = localOwner && runCatching {
            ContextCompat.registerReceiver(app, receiver, IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            true
        }.getOrDefault(false)
        onDispose {
            alive = false
            topologyFence.incrementAndGet()
            if (registered) runCatching { app.unregisterReceiver(receiver) }
        }
    }
    // A route change expires previously inspected USB facts; no new open is triggered.
    LaunchedEffect(routeStatus, localOwner, owner.revision) {
        authorizedUac2 = null
        exclusiveProbeRevision = 0
    }
    LaunchedEffect(context, routeStatus, localOwner, owner.revision, exclusiveProbeRevision, topologyRevision) {
        authorizedUac2 = null
        if (localOwner && PlayerDependencies.outputAuthority.value == owner && exclusiveProbeRevision > 0) {
            // Explicit user action, off Compose; opens only already-permitted devices.
            val capturedOwner = owner
            val capturedTopology = topologyFence.get()
            val capturedGeneration = manager?.manualStallRouteGeneration
            val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
            fun stillRequested() = job?.isActive == true && topologyFence.get() == capturedTopology && PlayerDependencies.outputAuthority.value == capturedOwner &&
                manager != null && manager.routeStatus.value == routeStatus && manager.manualStallRouteGeneration == capturedGeneration
            val observations = withContext(Dispatchers.IO) {
                Wave2UsbAuthorizedUac2Scan(context.applicationContext).inspect(
                    includeMasterVolume = false, stillRequested = ::stillRequested)
            }
            if (stillRequested()) {
                authorizedUac2 = observations
                // A descriptor inspection is a snapshot, not a lease. Expiry
                // requires a fresh gesture, never an automatic device open.
                delay(15_000L)
                if (stillRequested()) {
                    authorizedUac2 = null
                    exclusiveProbeRevision = 0
                }
            }
        }
    }
    LaunchedEffect(context, routeStatus, surveyRevision, localOwner, owner.revision, topologyRevision) {
        usbHost = null
        if (localOwner && PlayerDependencies.outputAuthority.value == owner) {
            // USB metadata and device enumeration never run in the Compose render pass.
            val capturedTopology = topologyFence.get()
            val capturedGeneration = manager?.manualStallRouteGeneration
            val job = kotlin.coroutines.coroutineContext[Job]
            fun stillRequested() = job?.isActive == true && topologyFence.get() == capturedTopology && PlayerDependencies.outputAuthority.value == owner &&
                (manager == null || manager.routeStatus.value === routeStatus && manager.manualStallRouteGeneration == capturedGeneration)
            val observation = withContext(Dispatchers.IO) {
                Wave2UsbHostSurvey(context.applicationContext).inspect(::stillRequested)
            }
            if (stillRequested()) usbHost = observation
        }
    }
    val generation = manager?.manualStallRouteGeneration ?: 0L
    val ownerCurrent = localOwner
    val routeCurrent = ownerCurrent && manager != null &&
        manager.manualStallRouteGeneration == generation
    val effectiveType: Int? = if (!routeCurrent) null else when (val route = routeStatus) {
        is AudioRouteStatus.Confirmed -> route.device.androidType
        is AudioRouteStatus.RoutedElsewhere -> route.actual.androidType
        else -> null
    }
    val transport = when (effectiveType) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> Wave2WirelessTransport.A2DP
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST -> Wave2WirelessTransport.LE_AUDIO
        null -> Wave2WirelessTransport.UNKNOWN
        else -> Wave2WirelessTransport.NON_BLUETOOTH
    }
    val wireless = Wave2WirelessSignalPolicy.describe(ownerCurrent,
        Wave2WirelessSignalObservation(transport, effectiveType != null))
    val kind = when (effectiveType) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> WirelessTransportKind.BLUETOOTH_A2DP
        AudioDeviceInfo.TYPE_BLE_HEADSET -> WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> WirelessTransportKind.BLUETOOTH_LE_AUDIO_BROADCAST
        else -> WirelessTransportKind.NONE
    }
    // Read the existing topology generation, never infer it from device ID.
    // Codec negotiation remains unavailable; public profile events are separate diagnostics.
    val diagnostics = Wave2WirelessDiagnosticsCoordinator().observePublicRoute(Build.VERSION.SDK_INT,
        routeCurrent,
        kind, generation,
        Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(context,
            android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED,
        api36SingleRouteObserved = Build.VERSION.SDK_INT >= 36 && routeCurrent && effectiveType != null)
    // Register only while this local, single routed endpoint is being inspected.
    // Do not request permission or use hidden codec APIs. Profile events are ephemeral.
    fun hasBtPermission() = Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(context,
        android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    var btPermission by remember(context) { mutableStateOf(hasBtPermission()) }
    LaunchedEffect(context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { btPermission = hasBtPermission(); delay(500L) }
        }
    }
    val routeId = if (!routeCurrent) null else when (val route = routeStatus) {
        is AudioRouteStatus.Confirmed -> route.device.androidDeviceId
        is AudioRouteStatus.RoutedElsewhere -> route.actual.androidDeviceId
        else -> null
    }
    var capabilityRefresh by remember { mutableIntStateOf(0) }
    val capabilityObserver = remember(context) { Wave2PlatformRouteCapabilities(context.applicationContext) }
    val mixerChangeFence = remember(context) { AtomicLong(0L) }
    // Candidate tuple is a read-only diagnostic input; never writes mixer settings.
    var matrixRate by remember { mutableIntStateOf(48000) }
    var matrixEncoding by remember { mutableIntStateOf(android.media.AudioFormat.ENCODING_PCM_16BIT) }
    var matrixMono by remember { mutableStateOf(false) }
    var capabilities by remember(owner.revision, routeStatus, generation, routeId, topologyRevision, capabilityRefresh) {
        mutableStateOf<Wave2PlatformRouteCapabilities.Snapshot?>(null)
    }
    var softwarePcm by remember(owner.revision, routeStatus, generation, routeId, topologyRevision, capabilityRefresh) {
        mutableStateOf<org.michimusic.player.AudioRouteObserver.SoftwarePcm?>(null)
    }
    var softwareInterval by remember(owner.revision, routeStatus, generation, routeId, topologyRevision, capabilityRefresh) {
        mutableStateOf<org.michimusic.player.AudioRouteObserver.SoftwarePcmInterval?>(null)
    }
    DisposableEffect(context, routeId, routeStatus, owner.revision, generation) {
        val id = routeId
        val watcher = if (id != null && routeCurrent && (effectiveType == AudioDeviceInfo.TYPE_USB_DEVICE ||
            effectiveType == AudioDeviceInfo.TYPE_USB_HEADSET)) capabilityObserver.watchMixerChanges(context,id) {
                mixerChangeFence.incrementAndGet()
                capabilities = null
                softwarePcm = null
                capabilityRefresh++
                softwareInterval = null
            } else null
        onDispose { watcher?.close(); mixerChangeFence.incrementAndGet() }
    }
    LaunchedEffect(context, owner.revision, routeStatus, generation, routeId, effectiveType, topologyRevision, capabilityRefresh) {
        capabilities = null
        softwarePcm = null
        softwareInterval = null
        val id = routeId ?: return@LaunchedEffect
        val type = effectiveType ?: return@LaunchedEffect
        val job = kotlin.coroutines.coroutineContext[Job]
        val topology = topologyFence.get()
        val mixerFence = mixerChangeFence.get()
        fun current() = job?.isActive == true && routeCurrent && topologyFence.get() == topology && mixerChangeFence.get() == mixerFence &&
            PlayerDependencies.outputAuthority.value == owner && manager?.routeStatus?.value === routeStatus &&
            manager?.manualStallRouteGeneration == generation
        val (observed, software) = withContext(Dispatchers.IO) {
            val cap = capabilityObserver.inspect(id,type,::current)
            val sw = if (current()) manager?.getAudioRouteObserver()?.inspectSoftwarePcm(routeStatus) else null
            cap to sw
        }
        if (current()) {
            capabilities = observed
            softwarePcm = software?.takeIf { it.routeId == id &&
                manager?.getAudioRouteObserver()?.isCurrentRouteObservation(routeStatus, it.trackGeneration) == true }
            // A bounded second read measures the counter delta only for this exact
            // AudioTrack configuration and route. No polling after this window.
            if (softwarePcm != null) {
                delay(1_000L)
                val second = withContext(Dispatchers.IO) {
                    if (current()) manager?.getAudioRouteObserver()?.inspectSoftwarePcm(routeStatus) else null
                }
                if (current()) {
                    val first = softwarePcm
                    softwareInterval = if (first != null && second != null &&
                        manager?.getAudioRouteObserver()?.isCurrentRouteObservation(routeStatus, second.trackGeneration) == true)
                        org.michimusic.player.AudioRouteObserver.SoftwarePcmInterval.between(first, second) else null
                    softwarePcm = second?.takeIf { manager?.getAudioRouteObserver()?.isCurrentRouteObservation(routeStatus, it.trackGeneration) == true }
                }
                delay(7_000L)
            } else delay(10_000L)
            if (current()) { capabilities = null; softwarePcm = null; softwareInterval = null }
        }
    }
    var profileRefresh by remember { mutableIntStateOf(0) }
    val profileChangeFence = remember(context) { AtomicLong(0L) }
    var profileReading by remember(owner.revision, routeStatus, generation, routeId, btPermission, profileRefresh, topologyRevision) {
        mutableStateOf<org.michimusic.player.wave2.Wave2PublicBluetoothProfileQuery.Snapshot?>(null)
    }
    LaunchedEffect(context, owner.revision, routeStatus, generation, routeId, effectiveType, btPermission, profileRefresh, topologyRevision) {
        profileReading = null
        val id = routeId ?: return@LaunchedEffect
        val type = effectiveType ?: return@LaunchedEffect
        val job = kotlin.coroutines.coroutineContext[Job]
        val eventFence = profileChangeFence.get()
        val topology = topologyFence.get()
        fun current() = job?.isActive == true && routeCurrent && hasBtPermission() && profileChangeFence.get() == eventFence && topologyFence.get() == topology &&
            PlayerDependencies.outputAuthority.value == owner && manager?.routeStatus?.value === routeStatus &&
            manager?.manualStallRouteGeneration == generation
        if (!btPermission || !current()) return@LaunchedEffect
        val observed = org.michimusic.player.wave2.Wave2PublicBluetoothProfileQuery(context).inspect(id, type, ::current)
        if (observed != null && current()) {
            profileReading = observed
            delay((5_000L - (SystemClock.elapsedRealtime() - observed.observedAtMs)).coerceAtLeast(0L))
            profileReading = null
        }
    }
    var profileEvent by remember(owner.revision, routeStatus, generation, btPermission, kind, routeCurrent, routeId, topologyRevision) {
        mutableStateOf<Wave2PublicBluetoothProfileEvidence.Event?>(null)
    }
    DisposableEffect(context, owner.revision, routeStatus, generation, routeCurrent, routeId, kind, btPermission, topologyRevision) {
        val app = context.applicationContext
        var registered = false
        var alive = true
        var eventJob: Job? = null
        val topology = topologyFence.get()
        val a2dp = kind == WirelessTransportKind.BLUETOOTH_A2DP
        val le = kind == WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET || kind == WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER
        fun current() = alive && routeCurrent && routeId != null && generation > 0 && hasBtPermission() && topologyFence.get() == topology &&
            PlayerDependencies.outputAuthority.value == owner && manager?.routeStatus?.value === routeStatus &&
            manager?.manualStallRouteGeneration == generation
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (isInitialStickyBroadcast || !current()) return
                eventJob?.cancel()
                profileEvent = null
                // Invalidate before asynchronous peer correlation: a delayed read
                // must not appear fresh during a topology/profile transition.
                profileChangeFence.incrementAndGet()
                profileReading = null
                val action = intent.action ?: return
                val state = runCatching { intent.getIntExtra(BluetoothProfile.EXTRA_STATE, Int.MIN_VALUE) }.getOrNull() ?: return
                val event = when {
                    a2dp && action == BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED -> when (state) {
                        BluetoothA2dp.STATE_PLAYING -> Wave2PublicBluetoothProfileEvidence.Event.PROFILE_PLAYING
                        BluetoothA2dp.STATE_NOT_PLAYING -> Wave2PublicBluetoothProfileEvidence.Event.PROFILE_NOT_PLAYING
                        else -> null
                    }
                    (a2dp && action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) ||
                        (le && action == BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED) -> when (state) {
                        BluetoothProfile.STATE_CONNECTING -> Wave2PublicBluetoothProfileEvidence.Event.CONNECTING
                        BluetoothProfile.STATE_CONNECTED -> Wave2PublicBluetoothProfileEvidence.Event.CONNECTED
                        BluetoothProfile.STATE_DISCONNECTING -> Wave2PublicBluetoothProfileEvidence.Event.DISCONNECTING
                        BluetoothProfile.STATE_DISCONNECTED -> Wave2PublicBluetoothProfileEvidence.Event.DISCONNECTED
                        else -> null
                    }
                    else -> null
                } ?: return
                @Suppress("DEPRECATION")
                val device = runCatching {
                    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    else intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                }.getOrNull() ?: return
                val receivedAt = SystemClock.elapsedRealtime()
                eventJob = usbScope.launch {
                    val matched = withContext(Dispatchers.IO) {
                        runCatching {
                            val audio = app.getSystemService(AudioManager::class.java)
                            val output = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.singleOrNull {
                                it.id == routeId && it.type == effectiveType
                            }
                            Wave2PublicBluetoothProfileEvidence.sameAddress(output?.address, device.address)
                        }.getOrDefault(false)
                    }
                    if (matched && current() && Wave2PublicBluetoothProfileEvidence.fresh(receivedAt, SystemClock.elapsedRealtime())) {
                        // A correlated public event invalidates a prior proxy read.
                        // Re-query the exact peer; neither event nor proxy claims codec.
                        profileChangeFence.incrementAndGet()
                        profileReading = null
                        profileRefresh++
                        profileEvent = event
                        delay((5_001L - (SystemClock.elapsedRealtime() - receivedAt)).coerceAtLeast(0L))
                        profileEvent = null
                    }
                }
            }
        }
        if (current() && (a2dp || le)) {
            val filter = IntentFilter().apply {
                if (a2dp) { addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED); addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED) }
                if (le) addAction(BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
            }
            // Exported for the privileged Bluetooth process, but ordinary apps cannot
            // send events to this receiver. OEM delivery can still be unavailable.
            registered = runCatching {
                ContextCompat.registerReceiver(app, receiver, filter, "android.permission.BLUETOOTH_PRIVILEGED",
                    null, ContextCompat.RECEIVER_EXPORTED)
                true
            }.getOrDefault(false)
        }
        onDispose {
            alive = false
            eventJob?.cancel()
            if (registered) runCatching { app.unregisterReceiver(receiver) }
        }
    }
    val highContrast = LocalVisualPreferences.current.highContrast
    val accent = if (highContrast) PureWhite else MichiAuroraCyan
    val noteColor = if (highContrast) PureWhite.copy(alpha = 0.85f) else Color(0xFFAFBDCC)
    val usbStatusLabel = when (usbSnapshot.status) {
        Wave2UsbExclusiveUiControls.Status.DISTRIBUTION_BLOCKED -> "No disponible en esta compilación"
        Wave2UsbExclusiveUiControls.Status.LAB_UNAVAILABLE -> "Servicio no vinculado"
        Wave2UsbExclusiveUiControls.Status.IDLE -> "Inactivo"
        Wave2UsbExclusiveUiControls.Status.PREPARING -> "Preparando"
        Wave2UsbExclusiveUiControls.Status.PREPARED -> "Preparado · no certificado"
        Wave2UsbExclusiveUiControls.Status.REVOKED -> "Autorización revocada"
    }
    Column(
        modifier = modifier.fillMaxWidth().testTag("wave2_signal_truth_backend_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SignalTruthSpecCard(title = "Motor de salida") {
            SignalTruthSpecPair(
                label = "Motor Android",
                value = if (isLocal) "Media3 · Disponible" else "Solo local",
            )
            SignalTruthSpecPair(
                label = "Michi USB Audio Exclusive",
                value = usbStatusLabel,
            )
            Text(
                when {
                    !isLocal -> "La reproducción remota no admite seleccionar un motor USB del teléfono."
                    usbSnapshot.status == Wave2UsbExclusiveUiControls.Status.DISTRIBUTION_BLOCKED ->
                        "USB Exclusive está desactivado por política de compilación hasta certificación física (no indica fallo del DAC). Configuración no acredita una medición física de la señal."
                    else -> "Configuración no acredita una medición física de la señal."
                },
                color = noteColor,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            if (ownerCurrent && usbSnapshot.status == Wave2UsbExclusiveUiControls.Status.IDLE) {
                if (Wave2UsbExclusiveUiControls.canRequestHostPermission()) {
                    TextButton(enabled = !usbAction, onClick = {
                        usbOffer = null; usbAction = true
                        usbScope.launch {
                            try { usbMessage = if (Wave2UsbExclusiveUiControls.requestHostPermission(context))
                                "Permiso Android disponible. Consulta una nueva oferta USB; no se ha preparado ni iniciado audio."
                            else "Permiso no confirmado o sesión/dispositivo cambió." }
                            finally { usbAction = false }
                        }
                    }) { Text("Solicitar permiso USB de Android") }
                }
                TextButton(enabled = !usbAction, onClick = {
                    usbAction = true
                    val capturedTopology = topologyFence.get()
                    usbScope.launch {
                        try {
                            val inspection = Wave2UsbExclusiveUiControls.inspect(context)
                            if (topologyFence.get() == capturedTopology && PlayerDependencies.outputAuthority.value == owner) {
                                usbOffer = inspection.offer; usbMessage = inspection.explanation
                            } else {
                                usbOffer = null; usbMessage = "Topología USB cambió; consulta una nueva oferta."
                            }
                        } finally { usbAction = false }
                    }
                }) { Text("Consultar preparación USB Exclusive") }
            }
            usbSnapshot.offer?.takeIf { usbSnapshot.status in setOf(Wave2UsbExclusiveUiControls.Status.PREPARING,
                Wave2UsbExclusiveUiControls.Status.PREPARED) }?.let { expected ->
                TextButton(onClick = { usbScope.launch { Wave2UsbExclusiveUiControls.revoke(expected) } }) {
                    Text("Revocar salida USB Exclusive")
                }
            }
            usbSnapshot.transport?.let { receipt ->
                Text(formatSignalDisplayUnits("${formatSignalRateKhz(receipt.sampleRateHz)} · ${receipt.channels} ch · ${receipt.validBits}/${receipt.wireBits} bits · ${receipt.cadence}"),
                    color = OnSurfaceVariant, style = MichiTypography.microLabel)
                Text("Paquetes de transporte: ${receipt.acceptedFrames} admitidos / ${receipt.submittedFrames} enviados / ${receipt.completedFrames} completados · ${receipt.pendingOutUrbs} envíos pendientes",
                    color = OnSurfaceVariant, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                Text("Posición estimada del controlador USB: ${receipt.positionUs / 1000} ms · no mide conversión física del DAC",
                    color = OnSurfaceVariant, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                receipt.registerRawQ88?.takeIf { usbSnapshot.volume == null }?.let { raw ->
                    Text(if (raw == -32768) "Registro UAC: silencio · SPL no verificado"
                        else "Registro UAC: ${raw / 256.0} dB · SPL no verificado",
                        color = OnSurfaceVariant, style = MichiTypography.microLabel)
                }
                if (receipt.volumeAuthority == "UAC_REGISTER_OPERATIONAL_ONLY")
                    Text("Autoridad operativa UAC · no verifica seguridad acústica", color = OnSurfaceVariant,
                        style = MichiTypography.microLabel)
                if (receipt.volumeAuthority == "OFFLINE_FIXTURE_PLUS_UAC_REGISTER")
                    Text("Autoridad de banco caracterizado + readback UAC · sin instrumento continuo",
                        color = OnSurfaceVariant, style = MichiTypography.microLabel)
            }
            usbSnapshot.independentPlayoutUs?.let { positionUs ->
                Text("Posición firmada y corroborada por USBFS: ${positionUs / 1000} ms · experimental, sin certificar conversión analógica",
                    color = OnSurfaceVariant, style = MichiTypography.microLabel)
            }
            val volume = usbSnapshot.volume
            val volumeOffer = usbSnapshot.offer
            if (ownerCurrent && volumeOffer != null && volume != null && usbSnapshot.status == Wave2UsbExclusiveUiControls.Status.PREPARED) {
                Text(if (volume.rawQ88 == -32768) "Registro UAC: silencio" else "Volumen hardware UAC: ${volume.rawQ88 / 256.0} dB",
                    color = OnSurfaceVariant, style = MichiTypography.microLabel)
                Text("Techo de sesión: ${volumeOffer.ceilingDb} dB · registro, no SPL",
                    color = OnSurfaceVariant, style = MichiTypography.microLabel)
                fun request(action: Wave2UsbExclusiveUiControls.VolumeAction) {
                    usbScope.launch {
                        val queued = Wave2UsbExclusiveUiControls.requestVolume(volumeOffer, action, volume.rawQ88)
                        usbMessage = if (queued) "" else "Gesto UAC rechazado o sesión cambió"
                        usbSnapshot = Wave2UsbExclusiveUiControls.snapshot()
                    }
                }
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stack = maxWidth < 280.dp || LocalDensity.current.fontScale >= 1.3f
                    if (stack) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(enabled = !volume.pending && volume.rawQ88 != -32768,
                                onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.LOWER) }) { Text("−3 dB") }
                            TextButton(enabled = !volume.pending && volume.rawQ88 != -32768 && volume.rawQ88 / 256.0 < volumeOffer.ceilingDb,
                                onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.RAISE) }) { Text("+3 dB") }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(enabled = !volume.pending && volume.rawQ88 != -32768,
                                onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.LOWER) }) { Text("−3 dB") }
                            TextButton(enabled = !volume.pending && volume.rawQ88 != -32768 && volume.rawQ88 / 256.0 < volumeOffer.ceilingDb,
                                onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.RAISE) }) { Text("+3 dB") }
                        }
                    }
                }
                if (volume.muteSupported) BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stack = maxWidth < 280.dp || LocalDensity.current.fontScale >= 1.3f
                    if (stack) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(enabled = !volume.pending, onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.MUTE) }) { Text("Silenciar UAC") }
                            TextButton(enabled = !volume.pending && volume.rawQ88 != -32768,
                                onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.UNMUTE) }) { Text("Quitar silencio UAC") }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(enabled = !volume.pending, onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.MUTE) }) { Text("Silenciar UAC") }
                            TextButton(enabled = !volume.pending && volume.rawQ88 != -32768,
                                onClick = { request(Wave2UsbExclusiveUiControls.VolumeAction.UNMUTE) }) { Text("Quitar silencio UAC") }
                        }
                    }
                }
                if (volume.pending) Text("Esperando confirmación UAC…",
                    color = OnSurfaceVariant, style = MichiTypography.microLabel,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                else volume.message?.let {
                    Text(it, color = OnSurfaceVariant, style = MichiTypography.microLabel,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            usbSnapshot.offer?.takeIf { ownerCurrent && usbSnapshot.status == Wave2UsbExclusiveUiControls.Status.REVOKED }?.let { expected ->
                if (expected.production && usbSnapshot.interruption != null) {
                    var consentIsoIn by remember(expected) { mutableStateOf(false) }
                    Text("Preparar USB para la posición actual de Media3. Para otra pista local se inspecciona el perfil PCM raw/FLAC/ALAC y se negocia de nuevo, sin retorno de sincronización por entrada USB. " +
                        "El motor debe confirmar el PCM real; se descarta la época anterior y se comprueba de nuevo el volumen UAC. No inicia Play.",
                        color = OnSurfaceVariant, style = MichiTypography.microLabel)
                    if (expected.requiresImplicitCapture) Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = consentIsoIn,
                                role = Role.Checkbox,
                                onValueChange = { consentIsoIn = it },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = consentIsoIn, onCheckedChange = null)
                        Text("Autorizar retorno de sincronización USB solo para cadencia")
                    }
                    TextButton(enabled = !usbAction && (!expected.requiresImplicitCapture || consentIsoIn), onClick = {
                        usbAction = true
                        usbScope.launch {
                            try { usbMessage = if (Wave2UsbExclusiveUiControls.reprepare(expected, context, consentIsoIn))
                                "USB preparado de nuevo, en pausa. Pulsa Play mediante otro gesto."
                            else "No se confirmó la reconstrucción USB; no se ha iniciado audio." }
                            finally { usbAction = false }
                        }
                    }) { Text("Preparar USB de nuevo (sin reproducir)") }
                }
                TextButton(enabled = !usbAction, onClick = {
                    usbAction = true
                    usbScope.launch {
                        try { usbMessage = if (Wave2UsbExclusiveUiControls.recoverAndroid(expected))
                            "Salida Android preparada, en pausa. Play requiere otro gesto."
                        else "No se confirmó la liberación USB o cambió la sesión; permanece en pausa." }
                        finally { usbAction = false }
                    }
                }) { Text("Volver a salida Android (sin reproducir)") }
            }
            usbSnapshot.interruption?.let { reason ->
                Text("USB interrumpido: $reason. Los recibos anteriores quedan invalidados. Puedes solicitar una reconstrucción USB compatible o recuperar Android; no hay reanudación automática.",
                    color = noteColor, style = MichiTypography.microLabel,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            usbSnapshot.terminalPcm?.let { pcm ->
                Text("Época cerrada · frames aceptados: ${pcm.acceptedFrames}; enviados (mínimo): ${pcm.submittedFramesLowerBound}; " +
                    "confirmados por host (mínimo): ${pcm.completedFramesLowerBound}; descartados comprobados en staging: ${pcm.discardedStagingFrames}; " +
                    "enviados sin confirmación observada (mínimo): ${pcm.submittedNotConfirmedFrames}; " +
                    "aceptados sin clasificar: ${pcm.unclassifiedAcceptedFrames}; " +
                    "sin confirmar (total): ${pcm.unconfirmedFrames}. No mide reproducción física del DAC." +
                    (if (pcm.unacknowledgedWritePossible) " Escritura sin ACK: hasta ${pcm.unacknowledgedFramesUpperBound} frames adicionales posibles." else "") +
                    (if (!pcm.portCleanupConfirmed) " Cierre del puerto no confirmado." else ""),
                    color = OnSurfaceVariant, style = MichiTypography.microLabel)
            }
            usbSnapshot.terminalPcm?.nativeTerminal?.let { ledger ->
                Text("USBFS cierre · bytes de transporte: ${ledger.submittedWireBytes}; " +
                    "URB completos: ${ledger.fullCompletionWireBytes}; cancelación con longitud cero: ${ledger.zeroCancellationWireBytes}; " +
                    "otros URB recuperados: ${ledger.otherReapedWireBytes}; sin recuperar: ${ledger.unreapedWireBytes}; " +
                    "prefijo contiguo previo al cierre: ${ledger.contiguousWireBytes}. " +
                    "Tamaños solicitados por URB. Por paquete: actual con estado correcto ${ledger.packetReportedOkBytes}; " +
                    "actual con error ${ledger.packetReportedErrorBytes}; diferencia solicitada/actual ${ledger.packetReportedRemainderBytes}; " +
                    "desconocidos ${ledger.packetUnknownBytes}. No son muestras reproducidas por el DAC.",
                    color = OnSurfaceVariant, style = MichiTypography.microLabel)
            }
            if (usbMessage.isNotBlank()) Text(
                usbMessage,
                color = OnSurfaceVariant,
                style = MichiTypography.microLabel,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            usbOffer?.let { offer ->
                var allowCapture by remember(offer) { mutableStateOf(false) }
                AlertDialog(onDismissRequest = { usbOffer = null },
                    title = { Text(if (offer.production) "Preparar USB Exclusive · experimental" else "Preparar USB Exclusive · laboratorio") },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(formatSignalDisplayUnits("${formatSignalRateKhz(offer.sampleRateHz)} · ${offer.channels} ch · ${offer.validBits}/${offer.wireBits} bits. " +
                                "Se detendrá el audio y se permitirá conservar o reducir la ganancia maestra hasta el límite del registro UAC de ${offer.ceilingDb} dB. " +
                                "No solicita ganancia superior a la leída, no inicia Play ni certifica la salida física."))
                            if (offer.production) Text("DAC seleccionado: ${offer.deviceLabel}. El límite inicial es del registro UAC, no de SPL; verifica el control físico y la conexión antes de un Play separado. " +
                                "Play autoriza el orden local actual, incluida repetición o shuffle ya seleccionados: al fin confirmado de una pista puede renegociarse el DAC, con una pausa de transición. Pause, Seek, cambio de orden/ruta o error cancelan esa continuidad; no se habilita con ISO IN.")
                            if (offer.offlineCharacterization) Text("Caracterización firmada de banco sin escucha; " +
                                "requiere limitador físico independiente fijo. No es medición SPL en vivo ni autorización para auriculares.")
                            offer.cadence?.let { Text("Cadencia negociable: $it (declarada, aún no observada).") }
                            if (!offer.production || offer.requiresImplicitCapture) Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .toggleable(
                                        value = allowCapture,
                                        role = Role.Checkbox,
                                        onValueChange = { allowCapture = it },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = allowCapture, onCheckedChange = null)
                                Text("Permitir ISO IN solo para cadencia, si el DAC requiere feedback implícito. Sin grabar ni exponer PCM.")
                            }
                        }
                    }, confirmButton = {
                        TextButton(enabled = !usbAction && (!offer.requiresImplicitCapture || allowCapture), onClick = {
                            val capture = allowCapture
                            usbOffer = null; usbAction = true
                            usbScope.launch {
                                try { usbMessage = if (Wave2UsbExclusiveUiControls.confirm(offer, capture))
                                    "Preparado. Requiere un nuevo Play explícito." else "Preparación rechazada o revocada." }
                                finally { usbAction = false }
                            }
                        }) { Text("Confirmar y preparar") }
                    }, dismissButton = { TextButton(onClick = { usbOffer = null }) { Text("Cancelar") } })
            }
        }
        SignalTruthSpecCard(title = "Transportes") {
            if (ownerCurrent) {
                val candidates = usbHost?.audioCandidates.orEmpty()
                SignalTruthSpecPair(
                    label = "USB Host",
                    value = when {
                        usbHost == null -> "Comprobando dispositivos USB…"
                        usbHost?.error != null -> usbHost?.error ?: "Inventario USB no disponible"
                        usbHost?.hostApiAvailable != true -> "Android USB Host no disponible"
                        candidates.isEmpty() -> "Sin interfaz detectada"
                        else -> "${candidates.size} dispositivo(s) AudioStreaming"
                    },
                    modifier = Modifier.testTag("wave2_usb_host_evidence"),
                )
                candidates.take(3).forEach { candidate ->
                    Text(
                        "VID ${candidate.vendorId.toString(16).padStart(4, '0')} · " +
                            "PID ${candidate.productId.toString(16).padStart(4, '0')}: ${candidate.summary}",
                        color = noteColor, fontSize = 12.sp, lineHeight = 16.sp,
                    )
                }
                if (usbHost?.limitsReached == true) Text("Inventario parcial por límites de dispositivos/interfaces/endpoints.",
                    color = noteColor, fontSize = 12.sp, lineHeight = 16.sp)
            }
            SignalTruthSpecPair(
                label = "Bluetooth",
                value = wireless.routeLabel,
            )
            if (routeCurrent && routeStatus is AudioRouteStatus.Unknown) {
                Text(routeStatus.reason, color = noteColor, fontSize = 12.sp,
                    modifier = Modifier.testTag("wave2_route_unknown_reason"))
            }
            if (wireless.isBluetoothRoute) {
                SignalTruthSpecPair(label = "Códec de enlace", value = wireless.codecLabel)
                Text(diagnostics.disclaimer, color = noteColor, fontSize = 12.sp,
                    modifier = Modifier.testTag("wave2_wireless_diagnostics"))
            }
            if (ownerCurrent) {
                val dividerColor = if (highContrast) PureWhite.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f)
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(top = 4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { surveyRevision++ }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Actualizar inventario USB"
                        }
                        .testTag("wave2_usb_probe_refresh")
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Actualizar inventario",
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "›",
                        color = accent.copy(alpha = 0.72f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
                HorizontalDivider(color = dividerColor)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { exclusiveProbeRevision++ }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Inspeccionar perfiles UAC1 y UAC2"
                        }
                        .testTag("wave2_uac2_authorized_diagnostic")
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Inspeccionar perfiles UAC1/UAC2",
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "›",
                        color = accent.copy(alpha = 0.72f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
                if (exclusiveProbeRevision > 0) {
                    Text("Esta inspección abre temporalmente solo los dispositivos USB ya autorizados y lee sus descriptores. " +
                        "No consulta ni modifica el volumen actual, no cambia reloj ni reclama interfaces.",
                        color = noteColor, fontSize = 12.sp, lineHeight = 16.sp,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    authorizedUac2?.take(8)?.forEach { item ->
                        Text("VID ${item.vendorId.toString(16).padStart(4, '0')} · " +
                            "PID ${item.productId.toString(16).padStart(4, '0')}: " +
                            "UAC1: ${item.uac1PcmAlternates} · UAC2: ${item.pcmAlternates} alternates PCM · ${item.note}",
                            color = noteColor, fontSize = 12.sp)
                        if (item.declaredUac1) Text("UAC1: volumen maestro ${item.uac1MasterVolumeAlternates} · " +
                            "mute maestro ${item.uac1MasterMuteAlternates} alternates (solo descriptores; sin readback)",
                            color = noteColor, fontSize = 12.sp)
                        Text("USB Exclusive: ${item.exclusiveProfiles.size} perfil(es) PCM candidato(s) por descriptor. " +
                            "Activación de distribución no habilitada en esta compilación; sin negociación de reloj ni prueba física.",
                            color = noteColor, fontSize = 12.sp)
                        item.exclusiveProfiles.take(8).forEach { profile ->
                            val rateLabel = if (profile.rateRequiresReadback && profile.discreteRates.isEmpty() && profile.continuousRates == null)
                                "frecuencia por negociar" else (profile.discreteRates.take(8).joinToString("/") { formatSignalRateKhz(it) } +
                                (profile.continuousRates?.let { " ${formatSignalRateKhz(it.first)}–${formatSignalRateKhz(it.last)}" } ?: "")).trim()
                            Text("${profile.protocol} · ${profile.channels} ch · ${profile.validBits} bits/${profile.subslotBytes * 8} · " +
                                "${profile.cadence} · $rateLabel · volumen/mute maestro " +
                                "${if (profile.masterVolumeWritable) "sí" else "no"}/${if (profile.masterMuteWritable) "sí" else "no"}" +
                                (if (profile.stereoVolumeWritable) " · volumen L/R anunciado" else ""),
                                color = noteColor, fontSize = 12.sp)
                        }
                        val readback = item.masterVolumeReadback
                        Text(if (readback == null) "Volumen maestro: registro no observable sin reclamar AudioControl" else
                            "${readback.spec}: lectura puntual del control de volumen " +
                                (if (readback.rawQ88 == -32768) "silencio (sentinel)" else "${readback.db} dB") +
                                " · no mide SPL ni habilita acceso directo USB",
                            color = noteColor, fontSize = 12.sp)
                    }
                }
            }
            if (routeCurrent && btPermission && hasBtPermission()) {
                if (kind == WirelessTransportKind.BLUETOOTH_A2DP || kind == WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET ||
                    kind == WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER) {
                    TextButton(onClick = { profileRefresh++ }) { Text("Consultar estado del perfil Bluetooth") }
                    val reading = profileReading
                    if (reading == null) Text("Sin consulta vigente del perfil", color = noteColor, fontSize = 12.sp)
                    else if (Wave2PublicBluetoothProfileEvidence.fresh(reading.observedAtMs, SystemClock.elapsedRealtime())) {
                        val connection = when (reading.connectionState) {
                            BluetoothProfile.STATE_CONNECTED -> "conectado"
                            BluetoothProfile.STATE_CONNECTING -> "conectando"
                            BluetoothProfile.STATE_DISCONNECTING -> "desconectando"
                            else -> "desconectado"
                        }
                        Text("Perfil consultado: $connection", color = noteColor, fontSize = 12.sp,
                            modifier = Modifier.testTag("wave2_bluetooth_profile_query").semantics { liveRegion = LiveRegionMode.Polite })
                        reading.a2dpStreaming?.let { streaming ->
                            Text(if (streaming) "A2DP reporta streaming (no playout de Michi)" else "A2DP no reporta streaming",
                                color = noteColor, fontSize = 12.sp)
                        }
                    }
                }
                profileEvent?.let { event ->
                    Text(Wave2PublicBluetoothProfileEvidence.label(event), color = noteColor,
                        fontSize = 12.sp, modifier = Modifier.testTag("wave2_bluetooth_profile_event"))
                }
            }
            if (routeCurrent && routeId != null && btPermission && kind == WirelessTransportKind.BLUETOOTH_A2DP) {
                androidx.compose.runtime.key(owner.revision, routeStatus, generation, routeId, topologyRevision, btPermission) {
                    val capturedTopology = topologyFence.get()
                    Wave2BluetoothCaptureAction(routeId) {
                        topologyFence.get() == capturedTopology && hasBtPermission() && PlayerDependencies.outputAuthority.value == owner &&
                            manager?.routeStatus?.value === routeStatus && manager?.manualStallRouteGeneration == generation
                    }
                }
            }
            Text(wireless.confidenceNote, color = noteColor, fontSize = 12.sp, lineHeight = 16.sp)
            if (routeCurrent && routeId != null && (wireless.isBluetoothRoute ||
                effectiveType == AudioDeviceInfo.TYPE_USB_DEVICE || effectiveType == AudioDeviceInfo.TYPE_USB_HEADSET)) {
                HorizontalDivider(color = if (highContrast) PureWhite.copy(alpha = 0.25f) else GlassBorderLow)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Capacidades de la ruta Android", color = PureWhite, style = MichiTypography.metadata)
                    TextButton(
                        onClick = { capabilityRefresh++ },
                        modifier = Modifier.semantics { contentDescription = "Actualizar capacidades de la ruta Android" },
                    ) { Text("Actualizar") }
                }
                val cap = capabilities
                fun encLabel(value: Int) = when (value) {
                    2 -> "PCM16"; 3 -> "PCM8"; 4 -> "Float32"; 21 -> "PCM24"; 22 -> "PCM32"
                    else -> "formato Android $value"
                }
                val sw = softwarePcm?.takeIf { manager?.getAudioRouteObserver()?.isCurrentRouteObservation(routeStatus, it.trackGeneration) == true }
                if (sw != null) {
                    Text(formatSignalDisplayUnits("AudioTrack configurado: ${formatSignalRateKhz(sw.rate)} · ${encLabel(sw.encoding)} · ${sw.channels} canales"),
                        color = noteColor, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                    Text("Buffer: ${sw.bufferFrames}/${sw.capacityFrames} frames · underruns acumulados de esta instancia: ${sw.underruns}",
                        color = noteColor, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                    val interval = softwareInterval
                    Text(if (interval == null) "Sin intervalo comparable de underruns." else
                        "Ventana observada: ${interval.elapsedMs} ms · ${interval.additionalUnderruns} underruns adicionales",
                        color = noteColor, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                    Text("Capacidad nominal del buffer, no latencia medida ni tasa del DAC.", color = noteColor, style = MichiTypography.microLabel)
                } else Text("Sin lectura vigente del AudioTrack de Michi.", color = noteColor, style = MichiTypography.microLabel)
                if (cap == null) Text("Sin lectura vigente. Actualizar para consultar el dispositivo enrutado.",
                    color = noteColor, style = MichiTypography.microLabel)
                else {
                    fun listed(values: List<Int>, suffix: String = "") = if (values.isEmpty()) "No especificado"
                        else values.take(12).joinToString(" / ") { "$it$suffix" } + if (values.size>12) " …" else ""
                    fun mixerLabel(p: Wave2PlatformRouteCapabilities.MixerProfile) =
                        formatSignalDisplayUnits("${formatSignalRateKhz(p.rateHz)} · ${encLabel(p.encoding)} · máscara 0x${p.channelMask.toString(16)}" +
                        (if (p.indexMask != 0) " · índice 0x${p.indexMask.toString(16)}" else "") +
                        " · " + when (p.behavior) { android.media.AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT -> "DEFAULT"; android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT -> "BIT_PERFECT anunciado"; else -> "comportamiento ${p.behavior}" })
                    val listedRates = if (cap.sampleRates.isEmpty()) "No especificado"
                        else cap.sampleRates.take(12).joinToString(" / ") { formatSignalRateKhz(it) } + if (cap.sampleRates.size > 12) " …" else ""
                    Text(formatSignalDisplayUnits("Frecuencias anunciadas: $listedRates"), color = noteColor, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                    Text("Canales anunciados: ${listed(cap.channelCounts)}", color = noteColor, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                    Text("Formatos anunciados: " + (if (cap.encodings.isEmpty()) "No especificado" else
                        cap.encodings.take(12).joinToString(" / ",transform=::encLabel) + (if (cap.encodings.size>12) " …" else "")),
                        color = noteColor, style = MichiTypography.microLabel)
                    when (cap.profileState) {
                        Wave2PlatformRouteCapabilities.ProfileState.OBSERVED -> {
                            Text("Perfiles Android por formato: ${cap.deviceProfiles.size}", color = noteColor, style = MichiTypography.microLabel)
                            cap.deviceProfiles.take(8).forEach { p ->
                                fun masks(values: List<Int>) = if (values.isEmpty()) "No especificado"
                                    else values.take(8).joinToString(" / ") { "0x${it.toUInt().toString(16)}" } + if (values.size > 8) " …" else ""
                                val profileRates = if (p.rates.isEmpty()) "No especificado"
                                    else p.rates.take(12).joinToString(" / ") { formatSignalRateKhz(it) } + if (p.rates.size > 12) " …" else ""
                                Text(formatSignalDisplayUnits("${encLabel(p.encoding)} · $profileRates · máscaras ${masks(p.masks)} · índices ${masks(p.indexMasks)} · tipo ${p.encapsulation}"),
                                    color = noteColor, style = MichiTypography.microLabel.merge(TextStyle(fontFeatureSettings = "tnum")))
                            }
                            if (cap.deviceProfiles.size > 8) Text("Se muestran los primeros 8 perfiles Android.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                            if (cap.deviceProfiles.isEmpty()) Text("Sin perfiles detallados anunciados.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        }
                        Wave2PlatformRouteCapabilities.ProfileState.API_UNAVAILABLE -> Text("Perfiles detallados requieren API 31.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        Wave2PlatformRouteCapabilities.ProfileState.QUERY_FAILED -> Text("Consulta de perfiles Android no disponible.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                    }
                    when (cap.mixerState) {
                        Wave2PlatformRouteCapabilities.MixerState.OBSERVED -> {
                            Text("Perfiles HAL anunciados: ${cap.supportedMixerProfiles.size}", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                            cap.supportedMixerProfiles.take(8).forEach { Text(mixerLabel(it), color = OnSurfaceVariant, style = MichiTypography.microLabel) }
                            if (cap.supportedMixerProfiles.size>8) Text("Se muestran los primeros 8 perfiles.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                            Text("Preferencia HAL leída: " + (cap.preferredMixerProfile?.let(::mixerLabel) ?: "Ninguna"), color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        }
                        Wave2PlatformRouteCapabilities.MixerState.API_UNAVAILABLE -> Text("Mezclador preferente requiere API 34.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        Wave2PlatformRouteCapabilities.MixerState.QUERY_FAILED -> Text("Consulta HAL no disponible.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        Wave2PlatformRouteCapabilities.MixerState.NOT_USB -> Unit
                    }
                    HorizontalDivider(color = GlassBorderLow)
                    Text("Comparar un formato PCM", color = PureWhite, style = MichiTypography.metadata)
                    val rates = listOf(44100,48000,88200,96000,176400,192000,352800,384000)
                    val encodings = listOf(android.media.AudioFormat.ENCODING_PCM_16BIT,
                        android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED,android.media.AudioFormat.ENCODING_PCM_32BIT,
                        android.media.AudioFormat.ENCODING_PCM_FLOAT)
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stack = maxWidth < 290.dp || LocalDensity.current.fontScale >= 1.3f
                        if (stack) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(
                                    onClick = { matrixRate = rates[(rates.indexOf(matrixRate)+1)%rates.size] },
                                    modifier = Modifier.semantics { contentDescription = "Cambiar frecuencia de muestreo a comparar, actual ${formatSignalRateKhz(matrixRate)}" },
                                ) { Text(formatSignalDisplayUnits(formatSignalRateKhz(matrixRate)), style = LocalTextStyle.current.merge(TextStyle(fontFeatureSettings = "tnum"))) }
                                TextButton(
                                    onClick = { matrixEncoding = encodings[(encodings.indexOf(matrixEncoding)+1)%encodings.size] },
                                    modifier = Modifier.semantics { contentDescription = "Cambiar formato PCM a comparar, actual ${encLabel(matrixEncoding)}" },
                                ) { Text(encLabel(matrixEncoding)) }
                                TextButton(
                                    onClick = { matrixMono = !matrixMono },
                                    modifier = Modifier.semantics { contentDescription = "Cambiar canales a comparar, actual ${if (matrixMono) "Mono" else "Estéreo"}" },
                                ) { Text(if (matrixMono) "Mono" else "Estéreo") }
                            }
                        } else {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(
                                    onClick = { matrixRate = rates[(rates.indexOf(matrixRate)+1)%rates.size] },
                                    modifier = Modifier.semantics { contentDescription = "Cambiar frecuencia de muestreo a comparar, actual ${formatSignalRateKhz(matrixRate)}" },
                                ) { Text(formatSignalDisplayUnits(formatSignalRateKhz(matrixRate)), style = LocalTextStyle.current.merge(TextStyle(fontFeatureSettings = "tnum"))) }
                                TextButton(
                                    onClick = { matrixEncoding = encodings[(encodings.indexOf(matrixEncoding)+1)%encodings.size] },
                                    modifier = Modifier.semantics { contentDescription = "Cambiar formato PCM a comparar, actual ${encLabel(matrixEncoding)}" },
                                ) { Text(encLabel(matrixEncoding)) }
                                TextButton(
                                    onClick = { matrixMono = !matrixMono },
                                    modifier = Modifier.semantics { contentDescription = "Cambiar canales a comparar, actual ${if (matrixMono) "Mono" else "Estéreo"}" },
                                ) { Text(if (matrixMono) "Mono" else "Estéreo") }
                            }
                        }
                    }
                    val candidate = org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Request(matrixRate,matrixEncoding,
                        if (matrixMono) android.media.AudioFormat.CHANNEL_OUT_MONO else android.media.AudioFormat.CHANNEL_OUT_STEREO)
                    val comparison = capabilityObserver.assess(cap,candidate)
                    fun matchLabel(value: org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Match) = when(value) {
                        org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Match.EXACT_ADVERTISED -> "Coincidencia exacta anunciada"
                        org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Match.NOT_LISTED -> "No figura en la lectura"
                        org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Match.UNKNOWN -> "Sin evidencia suficiente"
                    }
                    if (sw != null) {
                        // When both masks are reported do not invent the active mask convention.
                        val actual = if ((sw.mask != 0) xor (sw.indexMask != 0))
                            capabilityObserver.assess(cap, org.michimusic.player.wave2.Wave2PcmCapabilityMatrix.Request(
                                sw.rate,sw.encoding,sw.mask,sw.indexMask)) else null
                        Text("AudioTrack vs perfil anunciado: ${actual?.device?.let(::matchLabel) ?: "Sin evidencia suficiente"}",
                            color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        if (!wireless.isBluetoothRoute) Text("AudioTrack vs preferencia HAL: ${actual?.preferred?.let(::matchLabel) ?: "Sin evidencia suficiente"}",
                            color = OnSurfaceVariant, style = MichiTypography.microLabel)
                    }
                    Text("Perfil PCM Android: ${matchLabel(comparison.device)}", color = noteColor, style = MichiTypography.microLabel,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (!wireless.isBluetoothRoute) {
                        Text("HAL DEFAULT: ${matchLabel(comparison.defaultMixer)}", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        Text("HAL BIT_PERFECT: ${matchLabel(comparison.bitPerfectMixer)}", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                        Text("Preferencia HAL: ${matchLabel(comparison.preferred)}", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                    } else Text("El PCM anunciado no identifica el códec inalámbrico.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                    if (cap.truncated) Text("Inventario parcial por límites de diagnóstico.", color = OnSurfaceVariant, style = MichiTypography.microLabel)
                    Text("Capacidades y preferencias, no formato negociado ni medición física. No habilita acceso directo ni USB Exclusive.",
                        color = OnSurfaceVariant, style = MichiTypography.microLabel)
                }
            }
        }
    }
}
