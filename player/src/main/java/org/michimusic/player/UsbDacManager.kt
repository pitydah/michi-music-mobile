package org.michimusic.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "UsbDacManager"

data class AudioOutputDevice(
    val id: Int,
    val name: String,
    val type: Int,
    val isSelected: Boolean = false,
    val isUsbDac: Boolean = false,
    val isUsbHeadset: Boolean = false,
    val isBluetooth: Boolean = false,
    val isWired: Boolean = false,
    val isSpeaker: Boolean = false,
    val sampleRates: List<Int> = emptyList(),
)

data class UsbMixerState(
    val deviceId: Int? = null,
    val supportedRates: List<Int> = emptyList(),
    val requestedRate: Int? = null,
    val message: String = "",
)

data class UsbDacInfo(
    val isConnected: Boolean = false,
    val deviceName: String = "",
    val sampleRates: List<Int> = emptyList(),
    val channelCounts: List<Int> = emptyList(),
    val encodings: List<Int> = emptyList(),
    val deviceId: Int = 0,
    val isUsbHeadset: Boolean = false,
)

/**
 * Fuente por defecto basada en AudioManager del sistema.
 */
class SystemAudioDeviceSource(
    private val audioManager: AudioManager?,
) : AudioDeviceSource {

    private val listeners = mutableListOf<AudioDeviceSource.DeviceChangeListener>()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            notifyChanged()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            notifyChanged()
        }
    }

    private var registered = false

    init {
        try {
            audioManager?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
            registered = true
        } catch (e: Exception) {
            Log.w(TAG, "Error registering AudioDeviceCallback", e)
        }
    }

    private fun notifyChanged() {
        synchronized(listeners) {
            listeners.toList()
        }.forEach { it.onDevicesChanged() }
    }

    override fun getOutputDevices(): List<OutputDescriptor> {
        val am = audioManager ?: return emptyList()
        return try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { dev ->
                OutputDescriptor(
                    androidDeviceId = dev.id,
                    name = dev.productName?.toString().takeIf { !it.isNullOrBlank() }
                        ?: resolveFallbackDeviceName(dev.type),
                    androidType = dev.type,
                    announcedSampleRates = dev.sampleRates.toList(),
                    announcedChannelCounts = dev.channelCounts.toList(),
                    announcedEncodings = dev.encodings.toList(),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error fetching output devices", e)
            emptyList()
        }
    }

    override fun addListener(listener: AudioDeviceSource.DeviceChangeListener) {
        synchronized(listeners) {
            listeners.add(listener)
        }
    }

    override fun removeListener(listener: AudioDeviceSource.DeviceChangeListener) {
        synchronized(listeners) {
            listeners.remove(listener)
        }
    }

    fun release() {
        if (registered) {
            try {
                audioManager?.unregisterAudioDeviceCallback(callback)
            } catch (e: Exception) {
                Log.w(TAG, "Error unregistering AudioDeviceCallback", e)
            }
            registered = false
        }
        synchronized(listeners) {
            listeners.clear()
        }
    }

    private fun resolveFallbackDeviceName(type: Int): String {
        return when (type) {
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> "DAC USB Audio"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_HEARING_AID -> "Auriculares Bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Auriculares Cableados"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Altavoz del Dispositivo"
            else -> "Salida de Audio"
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class UsbDacManager(
    context: Context,
    deviceSource: AudioDeviceSource? = null,
    private val routeObserver: AudioRouteObserver = DefaultAudioRouteObserver(),
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mixerPreferences = context.getSharedPreferences("michi_usb_mixer_v1", Context.MODE_PRIVATE)
    // Building this eagerly crashed every JVM unit test: the Android stubs return
    // null from AudioAttributes.Builder.setUsage(). The attributes are only needed
    // for the API 34 mixer calls, so resolve them on first use and degrade to null.
    private val mediaAttributes: AudioAttributes? by lazy {
        runCatching {
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        }.getOrNull()
    }
    private val _mixerState = MutableStateFlow(UsbMixerState())
    val mixerState: StateFlow<UsbMixerState> = _mixerState.asStateFlow()
    private var lastMixerDevice: AudioDeviceInfo? = null
    @Volatile internal var recoveredSpeakerMinGeneration: Long = Long.MAX_VALUE
        private set
    private val tier2Exclusions = org.michimusic.player.wave2.Wave2Tier2SessionExclusions()
    private val mixerReadback = UsbMixerReadbackFence()
    private val defaultMixerLease = UsbMixerPreferenceLease()
    @Volatile private var mixerManagerReleased = false
    @Volatile private var mixerSelectionKnown = false
    @Volatile private var selectedMixerIdentity: UsbMixerPreferenceLease.Identity? = null
    private val mixerWorker = org.michimusic.player.wave2.Wave2UsbMixerWorker
    private val mixerReconcileQueued = java.util.concurrent.atomic.AtomicBoolean(false)
    private var tier2QualificationRuntime: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime? = null
    private var tier2QualificationCleanupHandle: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.CleanupHandle? = null
    @Volatile private var tier2OwnerRuntime: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime? = null

    private data class ConnectedDeviceIdentity(val type: Int, val name: String, val address: String)
    private val deviceGenerationLock = Any()
    private val activeDeviceAttachGenerations = mutableMapOf<Int, Pair<ConnectedDeviceIdentity, Long>>()

    /** Stable across AudioTrack restarts; changes only on physical output or user selection. */
    private val manualStallRouteEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    private val lastManualStallPhysicalOutputs = java.util.concurrent.atomic.AtomicReference<Set<Triple<Int, Int, String>>>(emptySet())
    private val attachGenerationCounter = java.util.concurrent.atomic.AtomicLong(0L)
    val manualStallRouteGeneration: Long get() = manualStallRouteEpoch.get()
    /** Monotonic generation incremented whenever connected physical outputs change or USB detaches. */
    val routeAttachGeneration: Long get() = attachGenerationCounter.get()

    /** Synchronous render admission revoke; Binder cleanup is exclusively on the owner worker. */
    internal fun revokeTier2OnFocusLoss(): Boolean {
        val runtime = tier2OwnerRuntime ?: return false
        if (!runtime.invalidateExclusiveForFocusLoss()) return false
        scheduleOwnedMixerReconciliation()
        return true
    }

    /** Only the installed owner bridge may clear its own Tier2 preference. */
    fun clearTier2BitPerfect(deviceId: Int? = null) {
        if (android.os.Build.VERSION.SDK_INT < 34) return
        val runtime = tier2OwnerRuntime ?: return
        if (!runtime.invalidateExclusiveForDevice(deviceId)) return
        // The synchronous fence is the revocation. An old queued clear must
        // not unconditionally revoke a newer transaction on the same DAC.
        mixerWorker.execute { synchronized(this) {
            if (tier2OwnerRuntime === runtime) runtime.reconcile(tier2LiveContext())
        } }
    }

    /** An advertised Tier 2 sample rate can fail below AudioTrack. Fail safely and remember it. */
    fun markTier2RateRejectedForSession(deviceId: Int, sampleRateHz: Int) {
        tier2Exclusions.markRejected(deviceId, sampleRateHz)
        clearTier2BitPerfect(deviceId)
    }

    fun isTier2RateEligibleForSession(deviceId: Int, sampleRateHz: Int): Boolean =
        deviceId > 0 && sampleRateHz > 0 && !tier2Exclusions.isRejected(deviceId, sampleRateHz)

    fun tier2RejectedRatesForSession(deviceId: Int): Set<Int> = tier2Exclusions.snapshotFor(deviceId)

    private val source: AudioDeviceSource = deviceSource ?: SystemAudioDeviceSource(audioManager)

    private val _dacState = MutableStateFlow(UsbDacInfo())
    val dacState: StateFlow<UsbDacInfo> = _dacState.asStateFlow()

    private val _outputDevices = MutableStateFlow<List<AudioOutputDevice>>(emptyList())
    val outputDevices: StateFlow<List<AudioOutputDevice>> = _outputDevices.asStateFlow()

    private val _selectedDeviceId = MutableStateFlow<Int?>(null)
    val selectedDeviceId: StateFlow<Int?> = _selectedDeviceId.asStateFlow()

    private val _preferredDeviceFlow = MutableStateFlow<AudioDeviceInfo?>(null)
    val preferredDeviceFlow: StateFlow<AudioDeviceInfo?> = _preferredDeviceFlow.asStateFlow()

    val routeStatus: StateFlow<AudioRouteStatus> = routeObserver.routeStatus

    data class UsbStagedRecoveryTarget(
        val id: Int,
        val type: Int,
        val address: String,
        val name: String,
        val attachGeneration: Long,
        val ownerRevision: Long = 0L,
    )

    sealed interface UsbStagedRecoveryState {
        data object None : UsbStagedRecoveryState
        data class Selected(val target: UsbStagedRecoveryTarget) : UsbStagedRecoveryState
        data class Removed(val lostTarget: UsbStagedRecoveryTarget) : UsbStagedRecoveryState
    }

    data class UsbRecoveryUiState(
        val isRecoveryRequired: Boolean = false,
        val stagedTarget: UsbStagedRecoveryTarget? = null,
        val stagedState: UsbStagedRecoveryState = UsbStagedRecoveryState.None,
        val recoveryDestinationRemoved: Boolean = false,
        val hasEligibleFallbackSpeaker: Boolean = false,
        val attachGeneration: Long = 0L,
    )

    enum class RecoveryAttemptResult {
        ALREADY_CLEAR,
        RECOVERED,
        NO_MEDIA_DESTINATION,
        DESTINATION_REMOVED,
    }

    private val _recoveryStateFlow = MutableStateFlow(UsbRecoveryUiState())
    val recoveryStateFlow: StateFlow<UsbRecoveryUiState> = _recoveryStateFlow.asStateFlow()

    private val _recoveryRequiredFlow = MutableStateFlow(false)
    val recoveryRequiredFlow: StateFlow<Boolean> = _recoveryRequiredFlow.asStateFlow()

    @Volatile private var hasEligibleFallbackSpeakerCached: Boolean = false

    private fun publishRecoveryState() {
        val staged = pendingRecoveryState
        val state = UsbRecoveryUiState(
            isRecoveryRequired = recoveryRequired,
            stagedTarget = (staged as? UsbStagedRecoveryState.Selected)?.target,
            stagedState = staged,
            recoveryDestinationRemoved = staged is UsbStagedRecoveryState.Removed,
            hasEligibleFallbackSpeaker = hasEligibleFallbackSpeakerCached,
            attachGeneration = attachGenerationCounter.get(),
        )
        _recoveryStateFlow.value = state
        _recoveryRequiredFlow.value = state.isRecoveryRequired
    }

    /** True after a watched USB device disappears; never cleared by an automatic scan. */
    val isRecoveryRequired: Boolean get() = recoveryRequired
    /** True while a post-detach recovery route has not yet been confirmed by AudioTrack. */
    val isSpeakerRecoveryUnconfirmed: Boolean
        get() = pendingSpeakerRecoveryId != null ||
            (recoveredSpeakerDeviceId != null && routeStatus.value !is AudioRouteStatus.Confirmed)
    /** Typed staged recovery state preserving Removed tombstones across intermediate scans. */
    @Volatile private var pendingRecoveryState: UsbStagedRecoveryState = UsbStagedRecoveryState.None
    val selectedRecoveryDestinationId: Int?
        get() = (pendingRecoveryState as? UsbStagedRecoveryState.Selected)?.target?.id
    val isRecoveryDestinationRemoved: Boolean
        get() = pendingRecoveryState is UsbStagedRecoveryState.Removed
    /** A one-shot native output preference must be applied before unpausing. */
    @Volatile private var pendingSpeakerRecoveryId: Int? = null
    val speakerRecoveryPendingDeviceId: Int? get() = pendingSpeakerRecoveryId
    /** Tracks the specific recovery target requested, to detect a different observed sink. */
    @Volatile private var authorizedSpeakerId: Int? = null
    val recoveredSpeakerDeviceId: Int? get() = authorizedSpeakerId
    /** Tracks the expected Android device type for the active recovery target. */
    @Volatile private var authorizedRecoveryType: Int? = null
    val recoveredOutputType: Int? get() = authorizedRecoveryType

    /**
     * Listener invocado cuando un dispositivo de salida USB se desconecta.
     * Utilizado para pausar la reproducción de inmediato y prevenir sonido abrupto por el altavoz.
     */
    private val disconnectListenerLease = SignalTruthUsbDisconnectListenerLease()
    var onUsbDisconnectedListener: (() -> Unit)?
        get() = disconnectListenerLease.current()
        set(value) { disconnectListenerLease.install(value) }

    /** Closing an old player must not erase its successor's unplug-safety listener. */
    fun clearUsbDisconnectedListenerIfOwned(callback: (() -> Unit)?): Boolean =
        disconnectListenerLease.clearIfOwned(callback)

    private var preferredUsbDevice: AudioDeviceInfo? = null
    // Android device IDs are ephemeral. A missing selected USB route requires user recovery.
    private var lastKnownUsbDeviceId: Int? = null
    @Volatile private var recoveryRequired = false
    // Repeated AudioDeviceCallback emissions must not erase observed routing truth.
    private var issuedRouteRequest = false
    private var lastIssuedDescriptor: OutputDescriptor? = null

    private val deviceChangeListener = object : AudioDeviceSource.DeviceChangeListener {
        override fun onDevicesChanged() {
            scanDevices()
        }
    }

    init {
        source.addListener(deviceChangeListener)
        scanDevices()
    }

    fun getAudioRouteObserver(): AudioRouteObserver = routeObserver

    /** No Binder work on the owner publication or device callback thread. */
    fun scheduleOwnedMixerReconciliation() {
        if (android.os.Build.VERSION.SDK_INT < 34 || !mixerReconcileQueued.compareAndSet(false, true)) return
        mixerWorker.execute {
            mixerReconcileQueued.set(false)
            reconcileOwnedMixerPreference()
        }
    }
    private fun noteMixerSelection(device: AudioDeviceInfo?) {
        // USBFS needs the same exact route identity on API 31–33. Only the
        // separate HAL mixer reconciliation is API 34+.
        selectedMixerIdentity = device?.mixerIdentity()
        mixerSelectionKnown = true
        scheduleOwnedMixerReconciliation()
    }
    private fun closeOwnedMixerLifecycle() {
        mixerManagerReleased = true
        scheduleOwnedMixerReconciliation()
    }

    private fun AudioDeviceInfo.mixerIdentity() = UsbMixerPreferenceLease.Identity(id, type, address)
    private fun liveMixerDevice(id: Int): AudioDeviceInfo? = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        ?.singleOrNull { it.id == id && isUsbAudioType(it.type) }

    /** Called only by the canonical manager/owner. Never clear another transport's preference. */
    @android.annotation.SuppressLint("NewApi") // Every API34 call below is behind the SDK guard.
    @Synchronized fun clearOwnedDefaultMixerPreference(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 34) return true
        val identity = defaultMixerLease.identity ?: return true
        mixerReadback.beginWrite() // revoke even if cleanup cannot be verified
        val manager = audioManager ?: return false
        val attrs = mediaAttributes ?: return false
        val cleared = runCatching {
            val device = liveMixerDevice(identity.id) ?: return@runCatching false
            if (device.mixerIdentity() != identity) return@runCatching false
            val before = manager.getPreferredMixerAttributes(attrs, device)
            if (!defaultMixerLease.mayClear(before?.let(::mixerProfileKey))) return@runCatching false
            if (before != null && !manager.clearPreferredMixerAttributes(attrs, device)) return@runCatching false
            val actual = manager.getPreferredMixerAttributes(attrs, device)?.let(::mixerProfileKey)
            if (liveMixerDevice(identity.id)?.mixerIdentity() != identity) return@runCatching false
            defaultMixerLease.releaseAfterVerifiedClear(identity, actual)
        }.getOrDefault(false)
        _mixerState.value = _mixerState.value.copy(requestedRate = if (cleared) null else _mixerState.value.requestedRate,
            message = if (cleared) "Preferencia propia eliminada y verificada"
            else "Limpieza HAL pendiente; adquisición exclusiva bloqueada")
        return cleared
    }

    /** Release our own DEFAULT preference before USBFS claims the stopped renderer.
     * Never clear a preference tied to another owner, device, or route generation. */
    @Synchronized internal fun clearOwnedDefaultMixerForExclusive(
        expected: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context,
        stillStopped: () -> Boolean,
    ): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 34) return false
        fun current(): Boolean = runCatching {
            val owner = PlayerDependencies.outputAuthority.value
            expected.valid() && !mixerManagerReleased && PlayerDependencies.usbDacManager === this &&
                owner.isLocal && owner.endpointId == "local_phone" && owner.revision == expected.ownerRevision &&
                manualStallRouteGeneration == expected.routeGeneration && stillStopped()
        }.getOrDefault(false)
        if (!current()) return false
        val identity = defaultMixerLease.identity ?: return current()
        if (identity.id != expected.deviceId || identity.address != expected.deviceAddress ||
            defaultMixerLease.ownerRevision != expected.ownerRevision) return false
        return clearOwnedDefaultMixerPreference() && current()
    }

    /** Owner handoff or device change revokes the preference, not merely the UI receipt. */
    @Synchronized fun reconcileOwnedMixerPreference() {
        tier2OwnerRuntime?.reconcile(tier2LiveContext())
        val identity = defaultMixerLease.identity ?: return
        val owner = PlayerDependencies.outputAuthority.value
        if (mixerManagerReleased || PlayerDependencies.usbDacManager !== this || !owner.isLocal || owner.endpointId != "local_phone" ||
            owner.revision != defaultMixerLease.ownerRevision || (mixerSelectionKnown && selectedMixerIdentity != identity) ||
            runCatching { liveMixerDevice(identity.id)?.mixerIdentity() }.getOrNull() != identity) {
            clearOwnedDefaultMixerPreference()
        }
    }

    /** Snapshot only: never query Binder from a renderer guard. */
    private fun tier2RendererContext(): org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context? {
        if (mixerManagerReleased || isRecoveryRequired || PlayerDependencies.usbDacManager !== this ||
            PlayerDependencies.audioModeManager?.currentMode?.value != org.michimusic.core.models.AudioProcessingMode.TRANSPARENT) return null
        val owner = PlayerDependencies.outputAuthority.value
        val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        val identity = selectedMixerIdentity ?: return null
        if (!owner.isLocal || owner.endpointId != "local_phone" || !occurrence.isBound) return null
        // During a stopped rebuild, Requested/LastObserved may be the only
        // Android evidence. They must still name the same independently
        // verified USB route; neither NoDevice nor an unknown route is a permit.
        val observed = when (val route = routeStatus.value) {
            is AudioRouteStatus.Confirmed -> route.device
            is AudioRouteStatus.LastObserved -> route.device
            is AudioRouteStatus.Requested -> route.device
            else -> return null
        }
        if (observed.androidDeviceId != identity.id || !isUsbAudioType(observed.androidType)) return null
        return org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context(owner.revision, occurrence.sessionId,
            occurrence.mediaEpoch, manualStallRouteGeneration, identity.id, identity.address)
    }

    internal fun captureTier2RendererGuard(generation: Long): org.michimusic.player.wave2.Wave2Tier2RendererGuard? =
        tier2OwnerRuntime?.captureRendererGuard(generation, { tier2RendererContext() == it },
            { task -> mixerWorker.execute { task() } })

    private fun tier2LiveContext(): org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context? {
        if (mixerManagerReleased || isRecoveryRequired || PlayerDependencies.usbDacManager !== this ||
            PlayerDependencies.audioModeManager?.currentMode?.value != org.michimusic.core.models.AudioProcessingMode.TRANSPARENT) return null
        val owner = PlayerDependencies.outputAuthority.value
        val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        val identity = selectedMixerIdentity ?: return null
        if (!owner.isLocal || owner.endpointId != "local_phone" || !occurrence.isBound ||
            runCatching { liveMixerDevice(identity.id)?.mixerIdentity() }.getOrNull() != identity) return null
        return org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context(owner.revision, occurrence.sessionId,
            occurrence.mediaEpoch, manualStallRouteGeneration, identity.id, identity.address)
    }

    /** Fresh physical Android device identity for a revoked, previously admitted USBFS route.
     * Unlike initial admission this does not require a live AudioTrack. Called on Main/IO,
     * never from the renderer. A changed route generation requires full new admission. */
    internal fun captureUsbReentryContext(previous: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context):
        org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context? = tier2LiveContext()?.takeIf {
        it.ownerRevision == previous.ownerRevision && it.serviceSessionId == previous.serviceSessionId &&
            it.routeGeneration == previous.routeGeneration && it.deviceId == previous.deviceId &&
            it.deviceAddress == previous.deviceAddress && hasNoTier2LabHistory()
    }

    /** Snapshot for an explicit in-process lab command only; an announced profile
     * or historical route alone cannot produce the initial consent context. */
    internal fun hasNoTier2LabHistory(): Boolean = tier2OwnerRuntime == null && !mixerManagerReleased

    internal fun isTier2LabAdmissionCurrent(context: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context): Boolean =
        tier2OwnerRuntime?.admissionCurrent(context) == true && !mixerManagerReleased

    /** Re-use the existing IO renewal cadence; do not call Binder on PCM or Main. */
    @Synchronized internal fun renewTier2HalEvidence(context: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context): Boolean {
        val runtime = tier2OwnerRuntime ?: return false
        if (!runtime.admissionCurrent(context)) return false
        runtime.reconcile(tier2LiveContext())
        return runtime.admissionCurrent(context) && !mixerManagerReleased
    }

    internal fun captureTier2LabConsentContext(): org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context? {
        val c = tier2RendererContext() ?: return null
        val route = routeStatus.value as? AudioRouteStatus.Confirmed ?: return null
        return c.takeIf { route.device.androidDeviceId == it.deviceId && isUsbAudioType(route.device.androidType) }
    }

    /** Lab-only owner entry: an explicit stopped-renderer permit, not a preference toggle.
     * No playback or renderer is created here. */
    @androidx.annotation.RequiresApi(34)
    @Synchronized internal fun prepareTier2ForStoppedOwner(
        request: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Request,
        safetyCurrent: () -> Boolean = { false },
        stillStopped: () -> Boolean,
    ): Boolean {
        if (!org.michimusic.player.wave2.Wave2Tier2PcmContract.nativeEncoding(request.profile.encoding,
                org.michimusic.player.wave2.Wave2PrecisionSinkFactory.isPrecisionEnabled()) ||
            android.os.Build.VERSION.SDK_INT !in 34..35 || request.sdkInt != android.os.Build.VERSION.SDK_INT ||
            tier2LiveContext() != request.context) return false
        if (!request.context.valid() || !request.explicitUserConsent || !request.hardwareVolumeVerified ||
            !request.rendererStopped || !request.transparentNoDsp || !request.singleUsbRoute ||
            !request.profile.isBitPerfectBehavior || request.profile.channelIndexMask != 0 ||
            request.profile.channelMask !in setOf(4,12) || request.profile.sampleRateHz !in 8_000..384_000 ||
            !isTier2RateEligibleForSession(request.context.deviceId, request.profile.sampleRateHz)) return false
        val manager = audioManager ?: return false
        val attrs = mediaAttributes ?: return false
        // DEFAULT may own a legitimate user-selected mixer preference. Retire
        // only our exact lease after the renderer release fence and physical
        // authority are confirmed; never clear a foreign preference.
        fun authorizedStopped() = runCatching {
            tier2LiveContext() == request.context && stillStopped() && safetyCurrent()
        }.getOrDefault(false)
        if (!authorizedStopped()) return false
        val runtime = tier2OwnerRuntime ?: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime(
            org.michimusic.player.wave2.Wave2Tier2MixerRuntimeBridge(
                org.michimusic.player.wave2.AndroidTier2PlatformMixerPort(manager, mixerWorker, mediaAttributes = attrs),
                tier2Exclusions,
                onPreferenceRevoked = {
                    tier2OwnerRuntime?.invalidateRendererAdmission()
                    scheduleOwnedMixerReconciliation()
                },
            ),
        ).also { tier2OwnerRuntime = it }
        return runtime.prepare(request, ::tier2LiveContext, stillStopped, safetyCurrent,
            beforeNegotiate = { clearOwnedDefaultMixerForExclusive(request.context, ::authorizedStopped) && authorizedStopped() })
    }

    /** Check vacancy/profile before stopping ordinary playback; never mutate HAL. */
    @androidx.annotation.RequiresApi(34)
    @Synchronized internal fun canQualifyTier2Profile(
        expected: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context,
        profile: org.michimusic.player.wave2.Tier2MixerProfileSpec,
    ): Boolean {
        val manager = audioManager ?: return false
        val attrs = mediaAttributes ?: return false
        if (android.os.Build.VERSION.SDK_INT !in 34..36 || tier2OwnerRuntime != null ||
            tier2LiveContext() != expected || !org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.isQuiescent() ||
            !profile.isBitPerfectBehavior || profile.encoding !in setOf(2,21,22) ||
            profile.sampleRateHz !in 8_000..384_000 || profile.channelMask !in setOf(4,12) || profile.channelIndexMask != 0 ||
            !isTier2RateEligibleForSession(expected.deviceId, profile.sampleRateHz)) return false
        return runCatching {
            val port = org.michimusic.player.wave2.AndroidTier2PlatformMixerPort(manager, mixerWorker, mediaAttributes = attrs)
            val inspection = port.inspect(expected.deviceId, expected.deviceAddress) ?: return@runCatching false
            inspection.preferred == null && profile in inspection.supported &&
                port.getSupportedMixerProfiles(expected.deviceId).count { it == profile } == 1 && tier2LiveContext() == expected
        }.getOrDefault(false)
    }

    /** Control-plane DIAG04; never admits PCM. Caller holds process-wide native
     * reservation. No DEFAULT preference is removed to make the test succeed. */
    @androidx.annotation.RequiresApi(34)
    @Synchronized internal fun qualifyTier2ForStoppedOwner(
        expected: org.michimusic.player.wave2.Wave2Tier2OwnerRuntime.Context,
        profile: org.michimusic.player.wave2.Tier2MixerProfileSpec,
        handle: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.CleanupHandle,
        stillStopped: () -> Boolean,
    ): org.michimusic.player.wave2.Tier2HalQualification {
        val rejected = org.michimusic.player.wave2.Tier2HalQualification.REJECTED
        val manager = audioManager ?: return rejected
        val attrs = mediaAttributes ?: return rejected
        if (android.os.Build.VERSION.SDK_INT !in 34..36 || tier2OwnerRuntime != null ||
            tier2LiveContext() != expected || !stillStopped() || !handle.isCurrent() ||
            !org.michimusic.player.wave2.ProcessUsbReclamationRegistry.shared.isQuiescent()) return rejected
        val runtime = org.michimusic.player.wave2.Wave2Tier2OwnerRuntime(
            org.michimusic.player.wave2.Wave2Tier2MixerRuntimeBridge(
                org.michimusic.player.wave2.AndroidTier2PlatformMixerPort(manager, mixerWorker, mediaAttributes = attrs),
                tier2Exclusions))
        tier2QualificationRuntime = runtime
        tier2QualificationCleanupHandle = handle
        tier2OwnerRuntime = runtime
        val result = runtime.qualifyStopped(expected, profile, android.os.Build.VERSION.SDK_INT, ::tier2LiveContext) {
            stillStopped() && !manager.isMusicActive
        }
        // On uncertain cleanup keep the actual owner so reconciliation can retry;
        // the caller retains the process allocation quarantine even after disposal.
        if (result != org.michimusic.player.wave2.Tier2HalQualification.CLEANUP_UNCERTAIN) {
            tier2QualificationRuntime = null
            tier2QualificationCleanupHandle = null
            tier2OwnerRuntime = null
        }
        return result
    }

    /** Cleanup-only on the ORIGINAL manager, even after its lifecycle closes.
     * The successor cannot borrow its runtime: it presents the exact capability
     * bound before mutation. The old port still verifies its own device, profile
     * and lease. This exception does not authorize any other manager operation. */
    @Synchronized internal fun retryStoppedTier2QualificationCleanup(
        handle: org.michimusic.player.wave2.Wave2NativeOutputReleaseFence.CleanupHandle,
        stillReserved: () -> Boolean): Boolean {
        val runtime = tier2QualificationRuntime ?: return false
        fun current() = tier2QualificationCleanupHandle === handle && handle.isCurrent() &&
            tier2OwnerRuntime === runtime && tier2QualificationRuntime === runtime &&
            runCatching { stillReserved() }.getOrDefault(false)
        if (!current() || !runtime.retryStoppedQualificationCleanup() || !current()) return false
        tier2QualificationRuntime = null
        tier2QualificationCleanupHandle = null
        tier2OwnerRuntime = null
        return true
    }

    /** Only currently observed USB routes can be configured. A request is NOT hardware proof. */
    fun requestMixerRate(sampleRate: Int?): Boolean = requestMixerRateWithReadback(sampleRate) != null

    private fun mixerContext(): UsbMixerReadbackFence.Context? {
        if (mixerManagerReleased || PlayerDependencies.usbDacManager !== this) return null
        val owner = PlayerDependencies.outputAuthority.value
        val observed = (routeStatus.value as? AudioRouteStatus.Confirmed)?.device ?: return null
        if (!owner.isLocal || owner.endpointId != "local_phone" || !isUsbAudioType(observed.androidType) ||
            (mixerSelectionKnown && selectedMixerIdentity?.id != observed.androidDeviceId)) return null
        return UsbMixerReadbackFence.Context(owner.revision, manualStallRouteGeneration, observed.androidDeviceId)
    }

    @androidx.annotation.RequiresApi(34)
    private fun mixerProfileKey(profile: AudioMixerAttributes): UsbMixerReadbackFence.Profile =
        UsbMixerReadbackFence.Profile(profile.format.sampleRate, profile.format.encoding,
            profile.format.channelMask, profile.format.channelIndexMask,
            profile.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT)

    /** Read-only advertised HAL capabilities, not an exclusive lease or DAC measurement. */
    fun inspectTier2AdvertisedProfiles(): List<String> = inspectTier2Profiles().map {
        "${it.sampleRateHz} Hz · PCM ${when (it.encoding) { 2 -> 16; 21 -> 24; else -> 32 }} bit · máscara ${it.channelMask}/${it.channelIndexMask}"
    }

    @Synchronized fun inspectTier2Profiles(): List<org.michimusic.player.wave2.Tier2MixerProfileSpec> {
        if (android.os.Build.VERSION.SDK_INT < 34 || isRecoveryRequired) return emptyList()
        val captured = mixerContext() ?: return emptyList()
        val manager = audioManager ?: return emptyList()
        val attrs = mediaAttributes ?: return emptyList()
        return runCatching {
            val device = liveMixerDevice(captured.deviceId) ?: return@runCatching emptyList()
            val identity = device.mixerIdentity()
            // DIAG04 read-only production consumer uses the very same public HAL
            // adapter as admission. No instrument is needed to inspect profiles.
            val inspection = org.michimusic.player.wave2.AndroidTier2PlatformMixerPort(
                manager, mixerWorker, mediaAttributes = attrs).inspect(identity.id, identity.address)
                ?: return@runCatching emptyList()
            val profiles = inspection.supported.filter {
                it.isBitPerfectBehavior && it.encoding in setOf(2,21,22) &&
                    it.sampleRateHz in 8_000..384_000 && it.channelMask in setOf(4,12) && it.channelIndexMask == 0 &&
                    isTier2RateEligibleForSession(device.id, it.sampleRateHz)
            }
            if (mixerContext() != captured || liveMixerDevice(identity.id)?.mixerIdentity() != identity)
                emptyList() else profiles
        }.getOrDefault(emptyList())
    }

    /** A single synchronous transaction; the standard mixer never selects BIT_PERFECT. */
    @Synchronized fun requestMixerRateWithReadback(sampleRate: Int?, expectedContext: UsbMixerReadbackFence.Context? = null): UsbMixerReadbackFence.Ticket? {
        val write = mixerReadback.beginWrite()
        if (tier2QualificationRuntime != null || org.michimusic.player.wave2.Wave2ProcessHalQualificationFence.shared.isReserved()) {
            _mixerState.value = _mixerState.value.copy(message = "Calificación HAL pendiente de limpieza; no cambiar mezclador")
            return null
        }
        if (android.os.Build.VERSION.SDK_INT < 34) {
            _mixerState.value = _mixerState.value.copy(message = "Requiere Android 14 o posterior")
            return null
        }
        val captured = mixerContext()
        if (captured == null || (expectedContext != null && captured != expectedContext)) {
            _mixerState.value = _mixerState.value.copy(message = "Reproduce por USB local y confirma la ruta primero")
            return null
        }
        val manager = audioManager ?: return null
        val attrs = mediaAttributes ?: return null
        val device = runCatching { liveMixerDevice(captured.deviceId) }.getOrNull() ?: return null
        val identity = device.mixerIdentity()
        if (!defaultMixerLease.acquire(identity, captured.ownerRevision)) {
            _mixerState.value = _mixerState.value.copy(message = "Otro transporte USB posee la sesión o hay limpieza pendiente")
            return null
        }
        return try { runCatching {
            val before = manager.getPreferredMixerAttributes(attrs, device)
            if (before != null && before.mixerBehavior != AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT) return@runCatching null
            val match = if (sampleRate == null) null else manager.getSupportedMixerAttributes(device)
                .firstOrNull { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT &&
                    it.format.sampleRate == sampleRate }
            if (sampleRate != null && match == null) {
                _mixerState.value = _mixerState.value.copy(message = "No hay perfil normal para esta frecuencia")
                return@runCatching null
            }
            val expected = match?.let(::mixerProfileKey)
            if (mixerContext() != captured || liveMixerDevice(identity.id)?.mixerIdentity() != identity) return@runCatching null
            if (defaultMixerLease.mutationPossible && !defaultMixerLease.mayClear(before?.let(::mixerProfileKey))) {
                _mixerState.value = _mixerState.value.copy(message = "Preferencia externa; no se sobrescribe automáticamente")
                return@runCatching null
            }
            if (org.michimusic.player.wave2.Wave2ProcessHalQualificationFence.shared.isReserved()) return@runCatching null
            defaultMixerLease.beforeWrite(expected, before?.let(::mixerProfileKey))
            val accepted = if (match == null) manager.clearPreferredMixerAttributes(attrs, device)
                else manager.setPreferredMixerAttributes(attrs, device, match)
            val observed = manager.getPreferredMixerAttributes(attrs, device)?.let(::mixerProfileKey)
            val present = liveMixerDevice(identity.id)?.mixerIdentity() == identity
            if (present && observed == null) defaultMixerLease.releaseAfterVerifiedClear(identity, null)
            val ticket = mixerReadback.commit(write, captured, mixerContext(), expected, observed,
                accepted && present)
            if (ticket == null) {
                _mixerState.value = _mixerState.value.copy(message = "Preferencia no confirmada por Android; estado incierto")
                return@runCatching null
            }
            val key = "rate_${device.productName}_${device.type}"
            if (sampleRate == null) mixerPreferences.edit().remove(key).apply()
            else mixerPreferences.edit().putInt(key, sampleRate).apply()
            _mixerState.value = _mixerState.value.copy(requestedRate = sampleRate,
                message = if (sampleRate == null) "Última eliminación confirmada en Android"
                else "Última solicitud HAL confirmada; esperando nueva salida. DAC físico no medido")
            ticket
        }.getOrElse { error ->
            mixerReadback.revoke(write)
            _mixerState.value = _mixerState.value.copy(message = "No se pudo confirmar: ${error.javaClass.simpleName}")
            null
        } } finally {
            defaultMixerLease.releaseIfNeverMutated()
            if (mixerContext() != captured) scheduleOwnedMixerReconciliation()
        }
    }

    /** Re-read HAL off the UI thread; null/throw is not successful observation of a missing DAC. */
    @Synchronized fun isMixerReadbackCurrent(ticket: UsbMixerReadbackFence.Ticket): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 34 || !mixerReadback.isCurrent(ticket, mixerContext())) return false
        val manager = audioManager ?: return false
        val attrs = mediaAttributes ?: return false
        val device = runCatching { liveMixerDevice(ticket.context.deviceId) }.getOrNull() ?: run {
            mixerReadback.revoke(ticket.revision); return false
        }
        val identity = device.mixerIdentity()
        if (!defaultMixerLease.acquire(identity, ticket.context.ownerRevision)) {
            mixerReadback.revoke(ticket.revision); return false
        }
        val matches = try { runCatching {
            val actual = manager.getPreferredMixerAttributes(attrs, device)?.let(::mixerProfileKey)
            val present = liveMixerDevice(identity.id)?.mixerIdentity() == identity
            if (present && actual == null) defaultMixerLease.releaseAfterVerifiedClear(identity, null)
            present && mixerReadback.matches(ticket, mixerContext(), actual)
        }.getOrDefault(false) } finally { defaultMixerLease.releaseIfNeverMutated() }
        if (!matches) mixerReadback.revoke(ticket.revision)
        return matches
    }

    private fun refreshMixerCaps(desired: AudioDeviceInfo?) {
        noteMixerSelection(desired) // worker clears only an owned preference
        lastMixerDevice = desired
        val rates = if (android.os.Build.VERSION.SDK_INT >= 34 && desired != null && isUsbAudioType(desired.type)) {
            // Filter out optional BIT_PERFECT profiles: an ordinary rate choice
            // is not permission to bypass Android's mixer, effects or volume.
            runCatching { audioManager?.getSupportedMixerAttributes(desired).orEmpty()
                .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT }
                .map { it.format.sampleRate }
                .filter { it > 0 }.distinct().sorted().take(12) }.getOrDefault(emptyList())
        } else emptyList()
        if (_mixerState.value.deviceId != desired?.id) {
            _mixerState.value = UsbMixerState(deviceId = desired?.id, supportedRates = rates,
                message = if (desired == null) "Sin salida USB seleccionada" else
                    if (android.os.Build.VERSION.SDK_INT < 34) "Android 14+ necesario para mezclar" else
                    "Configuración opcional; no se ha solicitado un cambio")
        } else if (_mixerState.value.supportedRates != rates) {
            _mixerState.value = _mixerState.value.copy(supportedRates = rates)
        }
    }

    fun scanDevices() {
        val descriptors = source.getOutputDevices()
        val nativeDevices = try {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList() ?: emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query output devices", e)
            emptyList()
        }

        val connectedIds = descriptors.map { it.androidDeviceId }.toSet()
        val connectedIdentities = descriptors.map { Triple(it.androidDeviceId, it.androidType, it.name) }.toSet()
        val speakerAvailable = UsbHotplugResumePolicy.safePhoneSpeaker(descriptors) != null
        var recoveryStateDirty = hasEligibleFallbackSpeakerCached != speakerAvailable
        hasEligibleFallbackSpeakerCached = speakerAvailable
        val topologyChanged = lastManualStallPhysicalOutputs.getAndSet(connectedIdentities) != connectedIdentities
        if (topologyChanged) {
            manualStallRouteEpoch.incrementAndGet()
            attachGenerationCounter.incrementAndGet()
            Wave2InAppManualPlayLease.invalidate()
            recoveryStateDirty = true
        }
        val currentNativeById = nativeDevices.associateBy { it.id }
        synchronized(deviceGenerationLock) {
            activeDeviceAttachGenerations.keys.retainAll(connectedIds)
            for (desc in descriptors) {
                val existing = activeDeviceAttachGenerations[desc.androidDeviceId]
                val nativeAddr = if (nativeDevices.isEmpty() && existing != null &&
                    existing.first.type == desc.androidType && existing.first.name == desc.name
                ) {
                    existing.first.address
                } else {
                    currentNativeById[desc.androidDeviceId]
                        ?.takeIf { it.type == desc.androidType }
                        ?.address.orEmpty()
                }
                val identity = ConnectedDeviceIdentity(desc.androidType, desc.name, nativeAddr)
                if (existing == null || existing.first != identity) {
                    val gen = attachGenerationCounter.incrementAndGet()
                    activeDeviceAttachGenerations[desc.androidDeviceId] = identity to gen
                }
            }
            // Preserve a Removed tombstone whenever an explicitly staged destination disappears,
            // reconnects with a new attachGeneration, or is recycled by another device.
            // Never silently clear it to None (which would allow implicit phone-speaker fallback).
            (pendingRecoveryState as? UsbStagedRecoveryState.Selected)?.target?.let { staged ->
                val currentGen = activeDeviceAttachGenerations[staged.id]?.second
                val stillSame = currentGen == staged.attachGeneration && descriptors.any {
                    it.androidDeviceId == staged.id &&
                        it.androidType == staged.type &&
                        it.name == staged.name
                } && (staged.address.isEmpty() || nativeDevices.isEmpty() || nativeDevices.any {
                    it.id == staged.id && it.type == staged.type && it.address.orEmpty() == staged.address
                })
                if (!stillSame) {
                    pendingRecoveryState = UsbStagedRecoveryState.Removed(staged)
                    recoveryStateDirty = true
                }
            }
        }
        // A physically removed DAC invalidates its HAL preference and rejected-rate lease.
        lastMixerDevice?.takeIf { isUsbAudioType(it.type) && it.id !in connectedIds }?.let { lost ->
            scheduleOwnedMixerReconciliation()
            tier2Exclusions.clearDevice(lost.id)
        }
        val explicitId = _selectedDeviceId.value
        val lostId = missingSelectedUsbOutput(explicitId, lastKnownUsbDeviceId, connectedIds)
        if (lostId != null && !recoveryRequired) {
            // Pause BEFORE Android silently changes to a speaker or a different DAC.
            recoveryRequired = true
            pendingRecoveryState = UsbStagedRecoveryState.None
            pendingSpeakerRecoveryId = null
            authorizedSpeakerId = null
            authorizedRecoveryType = null
            issuedRouteRequest = false
            lastIssuedDescriptor = null
            _selectedDeviceId.value = null
            _preferredDeviceFlow.value = null
            attachGenerationCounter.incrementAndGet()
            Wave2InAppManualPlayLease.invalidate()
            publishRecoveryState()
            recoveryStateDirty = false
            routeObserver.onRoutingFailed(lostId, RouteFailure.DISCONNECTED)
            try {
                onUsbDisconnectedListener?.invoke()
            } catch (e: Exception) {
                Log.w(TAG, "Disconnect callback failed", e)
            }
        }
        if (recoveryStateDirty) {
            publishRecoveryState()
        }

        val selectedId = _selectedDeviceId.value
        val selectedDescriptor = selectedId?.let { id ->
            descriptors.firstOrNull { it.androidDeviceId == id }
        }
        val automaticUsb = descriptors.firstOrNull { isUsbAudioType(it.androidType) }
        val desiredDescriptor = if (recoveryRequired) null else selectedDescriptor ?: automaticUsb
        lastKnownUsbDeviceId = desiredDescriptor?.takeIf { isUsbAudioType(it.androidType) }?.androidDeviceId

        val displayedUsb = selectedDescriptor?.takeIf { isUsbAudioType(it.androidType) }
            ?: automaticUsb
        _dacState.value = if (displayedUsb != null) {
            UsbDacInfo(
                isConnected = true,
                deviceName = displayedUsb.name.ifBlank { "DAC USB Externo" },
                sampleRates = displayedUsb.announcedSampleRates,
                channelCounts = displayedUsb.announcedChannelCounts,
                encodings = displayedUsb.announcedEncodings,
                deviceId = displayedUsb.androidDeviceId,
                isUsbHeadset = displayedUsb.androidType == AudioDeviceInfo.TYPE_USB_HEADSET,
            )
        } else {
            UsbDacInfo()
        }

        val nativePreferred = desiredDescriptor?.let { desired ->
            nativeDevices.firstOrNull { it.id == desired.androidDeviceId }
        }
        preferredUsbDevice = nativePreferred?.takeIf { isUsbAudioType(it.type) }
        refreshMixerCaps(preferredUsbDevice)
        _preferredDeviceFlow.value = nativePreferred
        if (!recoveryRequired &&
            (!issuedRouteRequest || !sameRequestedRoute(lastIssuedDescriptor, desiredDescriptor))) {
            // Only actual selection changes issue a new request. A routine USB rescan
            // must not demote a CONFIRMED or ROUTED_ELSEWHERE observation.
            issuedRouteRequest = true
            lastIssuedDescriptor = desiredDescriptor
            if (desiredDescriptor == null) {
                routeObserver.onDeviceRequested(null)
            } else {
                routeObserver.onDeviceDetected(desiredDescriptor)
                routeObserver.onDeviceRequested(desiredDescriptor)
            }
        }

        val deviceList = descriptors.map { desc ->
            val isUsb = desc.androidType == AudioDeviceInfo.TYPE_USB_DEVICE ||
                desc.androidType == AudioDeviceInfo.TYPE_USB_ACCESSORY
            val headset = desc.androidType == AudioDeviceInfo.TYPE_USB_HEADSET
            val bluetooth = desc.androidType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                desc.androidType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                desc.androidType == AudioDeviceInfo.TYPE_HEARING_AID
            val wired = desc.androidType == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                desc.androidType == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            val speaker = desc.androidType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                desc.androidType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            AudioOutputDevice(
                id = desc.androidDeviceId,
                name = desc.name,
                type = desc.androidType,
                // A request is only a preference, not yet confirmed by AudioTrack.
                isSelected = !recoveryRequired && desiredDescriptor?.androidDeviceId == desc.androidDeviceId,
                isUsbDac = isUsb,
                isUsbHeadset = headset,
                isBluetooth = bluetooth,
                isWired = wired,
                isSpeaker = speaker,
                sampleRates = desc.announcedSampleRates,
            )
        }
        // Never fabricate a synthetic fallback device (id=1). An empty inventory
        // must surface honestly so the UI and recovery fail closed with NO_MEDIA_DESTINATION.
        _outputDevices.value = deviceList
    }

    fun selectDevice(deviceId: Int) {
        val owner = PlayerDependencies.outputAuthority.value
        if (!owner.isLocal || owner.endpointId != "local_phone") {
            routeObserver.onRoutingFailed(deviceId, RouteFailure.ROUTING_REJECTED)
            return
        }
        // Reject stale or synthetic IDs: merely requesting a route cannot create a device.
        if (source.getOutputDevices().none { it.androidDeviceId == deviceId }) {
            routeObserver.onRoutingFailed(deviceId, RouteFailure.DEVICE_NOT_FOUND)
            return
        }
        val ok = synchronized(deviceGenerationLock) {
            if (PlayerDependencies.outputAuthority.value != owner) return@synchronized false
            Wave2InAppManualPlayLease.invalidate()
            recoveryRequired = false
            pendingRecoveryState = UsbStagedRecoveryState.None
            pendingSpeakerRecoveryId = null
            authorizedSpeakerId = null
            authorizedRecoveryType = null
            issuedRouteRequest = false // explicit reselect is a genuine retry
            _selectedDeviceId.value = deviceId
            manualStallRouteEpoch.incrementAndGet()
            true
        }
        if (!ok) {
            routeObserver.onRoutingFailed(deviceId, RouteFailure.ROUTING_REJECTED)
            return
        }
        publishRecoveryState()
        scanDevices()
    }

    /** Stage a user-chosen eligible route while paused after USB detach WITHOUT clearing
     *  the recovery latch (selecting a route while paused never implies autoplay) and
     *  WITHOUT overwriting AudioRouteStatus.Failed(DISCONNECTED). */
    fun selectRecoveryDestinationWhilePaused(deviceId: Int): Boolean {
        val owner = PlayerDependencies.outputAuthority.value
        if (!recoveryRequired || !owner.isLocal || owner.endpointId != "local_phone") return false
        val candidate = source.getOutputDevices().firstOrNull {
            it.androidDeviceId == deviceId && isSelectableMediaRouteType(it.androidType)
        } ?: return false
        val nativeAddress = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull {
                it.id == candidate.androidDeviceId && it.type == candidate.androidType
            }?.address.orEmpty()
        }.getOrDefault("")
        val deviceAttachGen = synchronized(deviceGenerationLock) {
            val identity = ConnectedDeviceIdentity(candidate.androidType, candidate.name, nativeAddress)
            val existing = activeDeviceAttachGenerations[candidate.androidDeviceId]
            if (existing != null && existing.first == identity) {
                existing.second
            } else {
                val gen = attachGenerationCounter.incrementAndGet()
                activeDeviceAttachGenerations[candidate.androidDeviceId] = identity to gen
                gen
            }
        }
        Wave2InAppManualPlayLease.invalidate()
        pendingRecoveryState = UsbStagedRecoveryState.Selected(
            UsbStagedRecoveryTarget(
                id = candidate.androidDeviceId,
                type = candidate.androidType,
                address = nativeAddress,
                name = candidate.name,
                attachGeneration = deviceAttachGen,
                ownerRevision = owner.revision,
            ),
        )
        manualStallRouteEpoch.incrementAndGet()
        publishRecoveryState()
        return true
    }

    /** Return to automatic route selection ONLY when NOT latched in post-detach recovery.
     *  Never silently clears recoveryRequired or Failed(DISCONNECTED) without an explicit destination. */
    fun clearDeviceSelection() {
        if (recoveryRequired) {
            Wave2InAppManualPlayLease.invalidate()
            return
        }
        issuedRouteRequest = false // user deliberately returns to automatic routing
        pendingRecoveryState = UsbStagedRecoveryState.None
        pendingSpeakerRecoveryId = null
        authorizedSpeakerId = null
        authorizedRecoveryType = null
        _selectedDeviceId.value = null
        manualStallRouteEpoch.incrementAndGet()
        publishRecoveryState()
        scanDevices()
    }

    /** Explicit user confirmation to recover to the current automatic eligible output after detach.
     *  Fails closed if no eligible output exists or if an explicitly staged route is in Removed state. */
    fun confirmAutomaticRecoveryAfterDetach(): Boolean {
        val owner = PlayerDependencies.outputAuthority.value
        if (!owner.isLocal || owner.endpointId != "local_phone") return false
        synchronized(deviceGenerationLock) {
            if (pendingRecoveryState !is UsbStagedRecoveryState.None) return false
        }
        scanDevices()
        val devices = source.getOutputDevices()
        val target = devices.firstOrNull { isUsbAudioType(it.androidType) }
            ?: UsbHotplugResumePolicy.safePhoneSpeaker(devices)
            ?: return false
        synchronized(deviceGenerationLock) {
            if (pendingRecoveryState !is UsbStagedRecoveryState.None) return false
            if (PlayerDependencies.outputAuthority.value != owner) return false
            Wave2InAppManualPlayLease.invalidate()
            recoveryRequired = false
            pendingRecoveryState = UsbStagedRecoveryState.None
            pendingSpeakerRecoveryId = null
            authorizedSpeakerId = null
            authorizedRecoveryType = null
            issuedRouteRequest = false
            _selectedDeviceId.value = null
            manualStallRouteEpoch.incrementAndGet()
        }
        publishRecoveryState()
        scanDevices()
        return target.androidDeviceId in _outputDevices.value.map { it.id }
    }

    /** Invalidates any pending gesture lease and staged recovery authorization on owner handoff.
     *  Transitions Selected -> Removed so bouncing back to local_phone never permits implicit speaker fallback. */
    fun onOutputOwnerChanged() {
        Wave2InAppManualPlayLease.invalidate()
        pendingSpeakerRecoveryId = null
        authorizedSpeakerId = null
        authorizedRecoveryType = null
        val changed = synchronized(deviceGenerationLock) {
            val prev = pendingRecoveryState
            if (prev is UsbStagedRecoveryState.Selected) {
                pendingRecoveryState = UsbStagedRecoveryState.Removed(prev.target)
                true
            } else false
        }
        if (changed) publishRecoveryState()
    }

    /** Resolve the display name of the destination that one manual Play tap will recover to.
     *  Returns null when a staged route was removed OR when no eligible speaker exists. */
    fun recoveryTargetDisplayName(): String? {
        if (!recoveryRequired) return null
        val devices = source.getOutputDevices()
        val target = when (val staged = pendingRecoveryState) {
            is UsbStagedRecoveryState.Removed -> return null
            is UsbStagedRecoveryState.Selected -> {
                val t = staged.target
                devices.firstOrNull {
                    it.androidDeviceId == t.id && it.androidType == t.type && it.name == t.name &&
                        isSelectableMediaRouteType(it.androidType)
                } ?: return null
            }
            is UsbStagedRecoveryState.None -> UsbHotplugResumePolicy.safePhoneSpeaker(devices) ?: return null
        }
        return if (target.androidType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
            target.androidType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE
        ) "este teléfono" else target.name.ifBlank { "salida seleccionada" }
    }

    /** Arms recovery fields BEFORE clearing recoveryRequired or publishing _preferredDeviceFlow,
     *  so any synchronous callback observes the complete recovery target tuple. */
    private fun commitRecoveryTarget(
        target: OutputDescriptor,
        native: AudioDeviceInfo,
        expectedRecoveryState: UsbStagedRecoveryState,
        expectedOwnerRevision: Long,
    ): Boolean {
        val committed = synchronized(deviceGenerationLock) {
            val liveOwner = PlayerDependencies.outputAuthority.value
            if (!recoveryRequired ||
                !liveOwner.isLocal || liveOwner.endpointId != "local_phone" ||
                liveOwner.revision != expectedOwnerRevision ||
                pendingRecoveryState !== expectedRecoveryState
            ) return@synchronized false
            pendingSpeakerRecoveryId = target.androidDeviceId
            recoveredSpeakerMinGeneration = SignalTruthAudioRouteGenerationPolicy.nextRecoveryGenerationFloor()
            authorizedSpeakerId = target.androidDeviceId
            authorizedRecoveryType = target.androidType
            pendingRecoveryState = UsbStagedRecoveryState.None
            recoveryRequired = false
            issuedRouteRequest = false
            _selectedDeviceId.value = target.androidDeviceId
            manualStallRouteEpoch.incrementAndGet()
            true
        }
        if (!committed) return false
        publishRecoveryState()
        scanDevices()
        val selected = _preferredDeviceFlow.value
        val accepted = !recoveryRequired && _selectedDeviceId.value == target.androidDeviceId &&
            selected?.id == native.id && selected?.type == target.androidType
        if (!accepted) {
            failSpeakerRecovery()
            return false
        }
        return true
    }

    /** Detailed recovery entry point distinguishing missing inventory vs disappeared staged route.
     *  Never silently falls back to the built-in phone speaker when an explicit staged route vanished,
     *  even after intermediate scanDevices() calls. */
    fun recoverAfterManualPlayDetailed(requireStagedOrSpeaker: Boolean = true): RecoveryAttemptResult {
        if (!recoveryRequired) return RecoveryAttemptResult.ALREADY_CLEAR
        val owner = PlayerDependencies.outputAuthority.value
        if (!owner.isLocal || owner.endpointId != "local_phone") {
            return RecoveryAttemptResult.NO_MEDIA_DESTINATION
        }
        val devices = source.getOutputDevices()
        val currentState = pendingRecoveryState
        if (currentState is UsbStagedRecoveryState.Removed) {
            // Keep Removed tombstone intact until user picks a new explicit output!
            return RecoveryAttemptResult.DESTINATION_REMOVED
        }
        val stagedTarget = (currentState as? UsbStagedRecoveryState.Selected)?.target
        val target = if (stagedTarget != null && requireStagedOrSpeaker) {
            val currentDeviceGen = synchronized(deviceGenerationLock) {
                activeDeviceAttachGenerations[stagedTarget.id]?.second
            }
            if (stagedTarget.ownerRevision != owner.revision ||
                currentDeviceGen != stagedTarget.attachGeneration
            ) {
                pendingRecoveryState = UsbStagedRecoveryState.Removed(stagedTarget)
                publishRecoveryState()
                return RecoveryAttemptResult.DESTINATION_REMOVED
            }
            val matched = devices.firstOrNull {
                it.androidDeviceId == stagedTarget.id &&
                    it.androidType == stagedTarget.type &&
                    it.name == stagedTarget.name &&
                    isSelectableMediaRouteType(it.androidType)
            }
            if (matched == null) {
                pendingRecoveryState = UsbStagedRecoveryState.Removed(stagedTarget)
                publishRecoveryState()
                return RecoveryAttemptResult.DESTINATION_REMOVED
            }
            matched
        } else {
            UsbHotplugResumePolicy.safePhoneSpeaker(devices)
                ?: return RecoveryAttemptResult.NO_MEDIA_DESTINATION
        }
        val native = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull {
                it.id == target.androidDeviceId && it.type == target.androidType &&
                    (stagedTarget == null || stagedTarget.address.isEmpty() || it.address.orEmpty() == stagedTarget.address)
            }
        }.getOrNull() ?: return if (stagedTarget != null && requireStagedOrSpeaker) {
            pendingRecoveryState = UsbStagedRecoveryState.Removed(stagedTarget)
            publishRecoveryState()
            RecoveryAttemptResult.DESTINATION_REMOVED
        } else {
            RecoveryAttemptResult.NO_MEDIA_DESTINATION
        }
        return if (commitRecoveryTarget(target, native, currentState, owner.revision)) {
            RecoveryAttemptResult.RECOVERED
        } else {
            if (stagedTarget != null) {
                synchronized(deviceGenerationLock) {
                    pendingRecoveryState = UsbStagedRecoveryState.Removed(stagedTarget)
                }
                publishRecoveryState()
            }
            RecoveryAttemptResult.DESTINATION_REMOVED
        }
    }

    /** Only invoked by the app's dedicated user-gesture playback path.
     * Targets the user-staged eligible alternative route if still present, failing closed if it vanished.
     * Otherwise falls back to the validated built-in phone speaker. Never fabricates a device.
     */
    fun recoverToEligibleOutputAfterManualPlay(): Boolean =
        when (recoverAfterManualPlayDetailed(requireStagedOrSpeaker = true)) {
            RecoveryAttemptResult.ALREADY_CLEAR, RecoveryAttemptResult.RECOVERED -> true
            RecoveryAttemptResult.NO_MEDIA_DESTINATION, RecoveryAttemptResult.DESTINATION_REMOVED -> false
        }

    /** Only invoked by the app's dedicated user-gesture playback path.
     * Never overrides a Removed staged destination tombstone.
     */
    fun recoverToSpeakerAfterManualPlay(): Boolean {
        if (!recoveryRequired) return true
        val currentState = synchronized(deviceGenerationLock) { pendingRecoveryState }
        if (currentState !is UsbStagedRecoveryState.None) return false
        val owner = PlayerDependencies.outputAuthority.value
        if (!owner.isLocal || owner.endpointId != "local_phone") return false
        val speaker = UsbHotplugResumePolicy.safePhoneSpeaker(source.getOutputDevices()) ?: return false
        val native = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull {
                UsbHotplugResumePolicy.nativeSpeakerMatches(speaker.androidDeviceId, it.id, it.type)
            }
        }.getOrNull() ?: return false
        return commitRecoveryTarget(speaker, native, currentState, owner.revision)
    }

    /** This confirms only the ExoPlayer route preference request, NOT the AudioTrack. */
    fun markSpeakerPreferenceRequested() { pendingSpeakerRecoveryId = null }

    /** Restore the safety latch if the route request is rejected or routed elsewhere. */
    fun failSpeakerRecovery() {
        val failureId = authorizedSpeakerId ?: pendingSpeakerRecoveryId ?: selectedRecoveryDestinationId
        Wave2InAppManualPlayLease.invalidate()
        recoveryRequired = true
        pendingRecoveryState = when (val prev = pendingRecoveryState) {
            is UsbStagedRecoveryState.Removed -> prev
            else -> UsbStagedRecoveryState.None
        }
        pendingSpeakerRecoveryId = null
        authorizedSpeakerId = null
        authorizedRecoveryType = null
        _selectedDeviceId.value = null
        _preferredDeviceFlow.value = null
        publishRecoveryState()
        routeObserver.onRoutingFailed(failureId, RouteFailure.ROUTING_REJECTED)
    }

    internal fun isSelectableMediaRouteType(type: Int): Boolean = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_HEARING_AID,
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        AudioDeviceInfo.TYPE_HDMI_EARC,
        AudioDeviceInfo.TYPE_DOCK,
        AudioDeviceInfo.TYPE_DOCK_ANALOG,
        -> true
        else -> (android.os.Build.VERSION.SDK_INT >= 31 &&
            (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) ||
            (android.os.Build.VERSION.SDK_INT >= 33 && type == AudioDeviceInfo.TYPE_BLE_BROADCAST)
    }

    fun getPreferredUsbDevice(): AudioDeviceInfo? = preferredUsbDevice

    fun isUsbAudioDevice(device: AudioDeviceInfo): Boolean {
        return isUsbAudioType(device.type)
    }

    private fun isUsbAudioType(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY
    }

    fun release() {
        closeOwnedMixerLifecycle()
        source.removeListener(deviceChangeListener)
        if (source is SystemAudioDeviceSource) {
            source.release()
        }
        routeObserver.release()
    }

    companion object {
        /**
         * R3.1 ST-P03: Queries `AudioManager.getRoutedDevices(AudioAttributes)` safely via
         * reflection on Android 16 (API 36+) without breaking compilation on lower SDK targets.
         * Returns empty list on API < 36 or if the method is unavailable/fails.
         */
        @Suppress("UNCHECKED_CAST")
        fun queryRoutedOutputDevicesApi36(
            audioManager: AudioManager?,
            attributes: AudioAttributes?,
        ): List<AudioDeviceInfo> {
            if (android.os.Build.VERSION.SDK_INT < 36 || audioManager == null || attributes == null) {
                return emptyList()
            }
            return runCatching {
                val method = audioManager.javaClass.getMethod("getRoutedDevices", AudioAttributes::class.java)
                val result = method.invoke(audioManager, attributes)
                when (result) {
                    is List<*> -> result.filterIsInstance<AudioDeviceInfo>()
                    is Array<*> -> result.filterIsInstance<AudioDeviceInfo>()
                    else -> emptyList()
                }
            }.getOrDefault(emptyList())
        }
    }
}
