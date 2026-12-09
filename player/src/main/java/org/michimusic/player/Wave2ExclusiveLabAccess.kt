package org.michimusic.player

import kotlinx.coroutines.Dispatchers
import org.michimusic.player.wave2.Wave2CalibratedVolumeProbe
import org.michimusic.player.wave2.Wave2UsbCharacterizationGrant
import org.michimusic.player.wave2.Wave2UsbPcmInputContract
import org.michimusic.player.wave2.Wave2UsbLabEntry
import org.michimusic.player.wave2.Wave2UsbIndependentPlayout
import kotlinx.coroutines.withContext
import org.michimusic.player.wave2.Wave2Tier2LabEntry
import org.michimusic.player.wave2.Wave2LabVolumeSafetyProbe
import org.michimusic.player.wave2.Wave2Tier2OwnerRuntime

/** In-process access for a separately authorized, instrumented debug lab.
 * Not a Binder/Intent endpoint. Release builds cannot install lab probes or
 * activate Tier2. The ordinary diagnostic adapter does not use this facade.
 * The existing service and controller still own all playback decisions. */
internal object Wave2ExclusiveLabAccess {
    internal class Binding(val sessionId: String, val controller: PlayerController) {
        @Volatile var uiProbe: org.michimusic.player.wave2.Wave2LabVolumeSafetyProbe? = null
        @Volatile var usbProvision: UsbProvision? = null
        @Volatile var characterizationNonce: String = java.util.UUID.randomUUID().toString()
    }
    internal data class UsbProvision(val deviceKey: String, val serviceIntervalMicros: Int,
        val wireSubslotBytes: Int, val hardwareCeilingDb: Double, val probe: Wave2CalibratedVolumeProbe?,
        val characterization: Wave2UsbCharacterizationGrant? = null,
        val registerAdmission: org.michimusic.player.wave2.Wave2UsbRegisterAdmission? = null,
        val signedPlayout: Wave2UsbIndependentPlayout? = null) {
        fun matches(context: Wave2Tier2OwnerRuntime.Context, source: Wave2UsbPcmInputContract, now: Long): Boolean =
            if (registerAdmission != null) probe == null && characterization == null &&
                registerAdmission.matches(context, source, deviceKey, wireSubslotBytes, serviceIntervalMicros, hardwareCeilingDb)
            else if (probe != null && characterization == null) probe.belongsToUsb(context, deviceKey)
            else probe == null && characterization?.current(now) == true &&
                characterization.matches(context, deviceKey, source, wireSubslotBytes, serviceIntervalMicros, hardwareCeilingDb)
        fun revoke() { probe?.revoke(); characterization?.revoke(); registerAdmission?.revoke(); signedPlayout?.revoke() }
    }
    @Volatile private var binding: Binding? = null
    fun enabled() = BuildConfig.DEBUG && BuildConfig.WAVE2_EXCLUSIVE_LAB && !BuildConfig.WAVE2_NATIVE_LOSSLESS &&
        !BuildConfig.WAVE2_USB_ORDINARY_OPT_IN && !BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION
    @Synchronized fun bind(sessionId: String, controller: PlayerController) {
        if (sessionId.isNotBlank()) {
            binding?.let { revokeProbe(it); Wave2Tier2UiControls.onUnbind(it); Wave2UsbExclusiveUiControls.onUnbind(it) }
            binding = Binding(sessionId, controller)
        }
    }
    @Synchronized fun unbind(sessionId: String) {
        binding?.takeIf { it.sessionId == sessionId }?.let {
            revokeProbe(it)
            binding = null
            Wave2Tier2UiControls.onUnbind(it)
            Wave2UsbExclusiveUiControls.onUnbind(it)
        }
    }
    // Production diagnostics use the read-only HAL adapter, not this lab facade.
    // A provision is only consumed by the explicit androidTest qualification.
    // No production listening authority is established by a signed lab challenge.
    internal fun tier2Enabled() = enabled()
    internal fun uiBinding(): Binding? = binding.takeIf { enabled() }
    internal fun tier2Binding(): Binding? = binding.takeIf { tier2Enabled() }
    /** No-audio HAL qualification does not authorize lab access or playback. */
    internal fun tier2QualificationBinding(): Binding? = binding
    internal fun tier2ProfileAllowed(profile: org.michimusic.player.wave2.Tier2MixerProfileSpec) =
        enabled() && profile.isBitPerfectBehavior && profile.sampleRateHz in 8_000..384_000 &&
            profile.encoding in setOf(2,21,22) && profile.channelMask in setOf(4,12) && profile.channelIndexMask == 0
    internal fun tier2AdmissionEnabled(entry: Wave2Tier2LabEntry): Boolean {
        val b = tier2Binding() ?: return false
        return b.sessionId == entry.consent.serviceSessionId && tier2ProfileAllowed(entry.profile)
    }
    @Synchronized internal fun prepareTier2Instrument(b: Binding,
        context: Wave2Tier2OwnerRuntime.Context): Wave2LabVolumeSafetyProbe? {
        if (tier2Binding() !== b || b.sessionId != context.serviceSessionId) return null
        return b.uiProbe
    }
    // Separate opt-in debug variant: native codecs and USB qualification only.
    // Tier2, ordinary USB production and noninstrumented paths stay excluded.
    internal fun nativeUsbQualificationEnabled() = BuildConfig.DEBUG && BuildConfig.WAVE2_NATIVE_LOSSLESS &&
        BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION && !BuildConfig.WAVE2_EXCLUSIVE_LAB && !BuildConfig.WAVE2_USB_ORDINARY_OPT_IN
    /** Ordinary listening candidate: explicit local debug build, never a lab grant
     * or distribution certification. Native codecs may coexist in this mode. */
    internal fun ordinaryUsbEnabled() = org.michimusic.player.wave2.Wave2UsbSessionAdmissionPolicy.ordinaryOptIn(
        BuildConfig.DEBUG, BuildConfig.WAVE2_USB_ORDINARY_OPT_IN, BuildConfig.WAVE2_EXCLUSIVE_LAB,
        BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION, BuildConfig.WAVE2_TIER2_PROVISION.isNotEmpty())
    internal fun usbEnabled() = ordinaryUsbEnabled() || nativeUsbQualificationEnabled() || enabled()
    internal fun usbBinding(): Binding? = binding.takeIf { usbEnabled() }
    internal fun usbAdmissionEnabled(entry: Wave2UsbLabEntry) = when {
        entry.nativeQualification -> nativeUsbQualificationEnabled()
        entry.production -> ordinaryUsbEnabled() && entry.usesOperationalClock
        BuildConfig.WAVE2_NATIVE_LOSSLESS -> false
        else -> enabled()
    }
    @Synchronized internal fun publishRegisterProvision(b: Binding, p: UsbProvision): Boolean {
        if (binding !== b || !ordinaryUsbEnabled() || p.registerAdmission == null ||
            p.probe != null || p.characterization != null || p.signedPlayout != null ||
            b.usbProvision?.let { it.registerAdmission == null } == true) return false
        b.usbProvision?.revoke()
        b.usbProvision = p
        return true
    }
    private fun revokeProbe(b: Binding) {
        (b.uiProbe as? Wave2CalibratedVolumeProbe)?.revoke()
        b.uiProbe = null
        b.usbProvision?.revoke()
        b.usbProvision = null
    }

    @Synchronized internal fun retireUsbProvision(b: Binding, expected: UsbProvision) {
        if (binding === b && b.usbProvision === expected) {
            expected.revoke()
            b.usbProvision = null
        }
    }

    /** Explicit trusted provisioning for USBFS. The signed challenge includes the exact
     * USB Host device key. No VID/PID/address heuristic, defaults or saved grants. */
    @Synchronized internal fun installUsbUiInstrument(sessionId: String, deviceKey: String,
        serviceIntervalMicros: Int, wireSubslotBytes: Int, trustedKey: java.security.PublicKey,
        calibrationId: String, safeLimitDb: Double, hardwareCeilingDb: Double,
        exchange: (Wave2CalibratedVolumeProbe.Challenge) -> Wave2CalibratedVolumeProbe.Response?): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val b = uiBinding()?.takeIf { it.sessionId == sessionId && it.usbProvision == null } ?: return false
        if (deviceKey.isBlank() || deviceKey.length > 512 || wireSubslotBytes !in 2..4 ||
            !hardwareCeilingDb.isFinite() || hardwareCeilingDb > 0.0 ||
            serviceIntervalMicros !in 125..16_000 || serviceIntervalMicros % 125 != 0) return false
        val c = b.controller.captureTier2LabConsent()?.takeIf { it.serviceSessionId == sessionId } ?: return false
        val probe = runCatching { Wave2CalibratedVolumeProbe(c, trustedKey, calibrationId,
            safeLimitDb, android.os.SystemClock::elapsedRealtime, exchange, usbDeviceKey = deviceKey) }.getOrNull() ?: return false
        b.usbProvision = UsbProvision(deviceKey, serviceIntervalMicros, wireSubslotBytes, hardwareCeilingDb, probe)
        return true
    }
    /** Explicit in-process instrument setup for the combined debug qualification.
     * Both the volume and playout exchanges must be supplied by a trusted operator.
     * No default keys, measurement, IPC, release or ordinary-listening path. */
    @Synchronized internal fun installNativeUsbQualificationInstrument(sessionId: String, deviceKey: String,
        serviceIntervalMicros: Int, wireSubslotBytes: Int, trustedVolumeKey: java.security.PublicKey,
        calibrationId: String, safeLimitDb: Double, hardwareCeilingDb: Double,
        volumeExchange: (Wave2CalibratedVolumeProbe.Challenge) -> Wave2CalibratedVolumeProbe.Response?,
        trustedPlayoutKey: java.security.PublicKey,
        playoutExchange: (Wave2UsbIndependentPlayout.Challenge) -> Wave2UsbIndependentPlayout.Response?): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        if (!nativeUsbQualificationEnabled() || !hardwareCeilingDb.isFinite() || hardwareCeilingDb > safeLimitDb) return false
        val b = usbBinding()?.takeIf { it.sessionId == sessionId && it.usbProvision == null } ?: return false
        val c = b.controller.captureUsbUiConsent()?.takeIf { it.serviceSessionId == sessionId } ?: return false
        val selection = b.controller.captureUsbCompressedSelection()?.takeIf { it.nativeProjection && !it.metadataOnly } ?: return false
        val source = b.controller.captureUsbUiSource()?.takeIf { it == selection.source } ?: return false
        val probe = runCatching { Wave2CalibratedVolumeProbe(c, trustedVolumeKey, calibrationId,
            safeLimitDb, android.os.SystemClock::elapsedRealtime, volumeExchange, usbDeviceKey = deviceKey) }.getOrNull() ?: return false
        val playout = runCatching { Wave2UsbIndependentPlayout(c,deviceKey,source,selection.signature,
            wireSubslotBytes,serviceIntervalMicros,trustedPlayoutKey,playoutExchange) }.getOrNull() ?: run { probe.revoke(); return false }
        b.usbProvision = UsbProvision(deviceKey, serviceIntervalMicros, wireSubslotBytes, hardwareCeilingDb, probe,
            signedPlayout = playout)
        return true
    }
    /** Trusted in-process operator, after installation but before preparation.
     * This is a reviewable digest for the external producer's fixture file, not
     * authorization to prepare, play, or generate a physical measurement. */
    @Synchronized internal fun nativeUsbPlayoutScopeSha256(sessionId: String): String? {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        if (!nativeUsbQualificationEnabled()) return null
        val b = usbBinding()?.takeIf { it.sessionId == sessionId } ?: return null
        val provision = b.usbProvision ?: return null
        val playout = provision.signedPlayout ?: return null
        val c = b.controller.captureUsbUiConsent()?.takeIf { it.serviceSessionId == sessionId } ?: return null
        val selection = b.controller.captureUsbCompressedSelection()?.takeIf { it.nativeProjection && !it.metadataOnly } ?: return null
        val source = b.controller.captureUsbUiSource()?.takeIf { it == selection.source } ?: return null
        if (!playout.matches(c,provision.deviceKey,source,selection.signature,provision.wireSubslotBytes,provision.serviceIntervalMicros)) return null
        return playout.scopeSha256()
    }
    /** Localhost relay only, never default ports or automatic provisioning. */
    internal fun installNativeUsbQualificationLoopback(sessionId: String, deviceKey: String,
        serviceIntervalMicros: Int, wireSubslotBytes: Int, trustedVolumeKey: java.security.PublicKey,
        calibrationId: String, safeLimitDb: Double, hardwareCeilingDb: Double, volumePort: Int,
        trustedPlayoutKey: java.security.PublicKey, playoutPort: Int): Boolean {
        if (volumePort == playoutPort) return false
        val volume = runCatching { org.michimusic.player.wave2.Wave2LoopbackVolumeInstrument(volumePort) }.getOrNull() ?: return false
        val playout = runCatching { org.michimusic.player.wave2.Wave2LoopbackPlayoutInstrument(playoutPort) }.getOrNull() ?: return false
        return installNativeUsbQualificationInstrument(sessionId,deviceKey,serviceIntervalMicros,wireSubslotBytes,
            trustedVolumeKey,calibrationId,safeLimitDb,hardwareCeilingDb,volume::exchange,trustedPlayoutKey,playout::exchange)
    }
    /** Trusted local lab operator only: signed offline characterization of an independently
     * limited non-listening fixture. Not an ordinary user safety certificate or IPC API. */
    @Synchronized internal fun usbCharacterizationChallenge(sessionId: String): String? =
        uiBinding()?.takeIf { it.sessionId == sessionId && it.usbProvision == null }?.characterizationNonce

    @Synchronized internal fun installUsbUiCharacterization(sessionId: String,
        payload: Wave2UsbCharacterizationGrant.Payload, signature: ByteArray,
        trustedKey: java.security.PublicKey): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val b = uiBinding()?.takeIf { it.sessionId == sessionId && it.usbProvision == null } ?: return false
        if (payload.bindingNonce != b.characterizationNonce) return false
        val consent = b.controller.captureTier2LabConsent() ?: return false
        val source = b.controller.captureUsbUiSource() ?: return false
        val now = android.os.SystemClock.elapsedRealtime()
        val grant = Wave2UsbCharacterizationGrant.verify(payload, signature, trustedKey, now) ?: return false
        val ceiling = payload.ceilingQ88 / 256.0
        if (consent.serviceSessionId != sessionId || !grant.matches(consent, payload.deviceKey, source,
                payload.wireSubslot, payload.intervalMicros, ceiling)) { grant.revoke(); return false }
        b.characterizationNonce = java.util.UUID.randomUUID().toString()
        b.usbProvision = UsbProvision(payload.deviceKey, payload.intervalMicros, payload.wireSubslot, ceiling, null, grant)
        return true
    }
    internal fun installUsbUiLoopbackInstrument(sessionId: String, deviceKey: String,
        serviceIntervalMicros: Int, wireSubslotBytes: Int, port: Int, trustedKey: java.security.PublicKey,
        calibrationId: String, safeLimitDb: Double, hardwareCeilingDb: Double): Boolean {
        val instrument = runCatching { org.michimusic.player.wave2.Wave2LoopbackVolumeInstrument(port) }.getOrNull() ?: return false
        return installUsbUiInstrument(sessionId, deviceKey, serviceIntervalMicros, wireSubslotBytes,
            trustedKey, calibrationId, safeLimitDb, hardwareCeilingDb, instrument::exchange)
    }
    /** Explicit trusted lab provisioning, not a public UI or IPC endpoint.
     * The exchange must reach the independent instrument; no default transport.
     * Pinning a calibration/key is the lab operator's responsibility. */
    @Synchronized internal fun installTier2UiInstrument(sessionId: String,
        trustedKey: java.security.PublicKey, calibrationId: String, safeLimitDb: Double,
        exchange: (Wave2CalibratedVolumeProbe.Challenge) -> Wave2CalibratedVolumeProbe.Response?): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val b = uiBinding()?.takeIf { it.sessionId == sessionId && it.uiProbe == null } ?: return false
        val c = b.controller.captureTier2LabConsent()?.takeIf { it.serviceSessionId == sessionId } ?: return false
        val probe = runCatching { Wave2CalibratedVolumeProbe(c, trustedKey, calibrationId,
            safeLimitDb, android.os.SystemClock::elapsedRealtime, exchange) }.getOrNull() ?: return false
        b.uiProbe = probe
        return true
    }

    /** Explicit lab-only transport. No port, key or calibration default. */
    internal fun installTier2UiLoopbackInstrument(sessionId: String, port: Int,
        trustedKey: java.security.PublicKey, calibrationId: String, safeLimitDb: Double): Boolean {
        val instrument = runCatching { org.michimusic.player.wave2.Wave2LoopbackVolumeInstrument(port) }.getOrNull() ?: return false
        return installTier2UiInstrument(sessionId, trustedKey, calibrationId, safeLimitDb, instrument::exchange)
    }
    /** Lab fixture only. No UI, Intent, persisted value or software-volume proxy installs this probe.
     * Call on Main, after service binding; only one instrument per owner is accepted. */
    @Synchronized internal fun installTier2UiProbe(sessionId: String,
        probe: org.michimusic.player.wave2.Wave2LabVolumeSafetyProbe): Boolean {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val b = uiBinding()?.takeIf { it.sessionId == sessionId && it.uiProbe == null } ?: return false
        b.uiProbe = probe
        return true
    }
    suspend fun captureTier2Consent(): Wave2Tier2OwnerRuntime.Context? = withContext(Dispatchers.Main.immediate) {
        val b = binding ?: return@withContext null
        if (!enabled()) return@withContext null
        b.controller.captureTier2LabConsent()?.takeIf { binding === b && it.serviceSessionId == b.sessionId }
    }
    suspend fun prepareUsb(entry: org.michimusic.player.wave2.Wave2UsbLabEntry): Boolean = withContext(Dispatchers.Main.immediate) {
        val b = binding ?: return@withContext false
        if (!usbAdmissionEnabled(entry) || b.sessionId != entry.consent.serviceSessionId) return@withContext false
        b.controller.prepareUsbFromLab(entry) && binding === b
    }
    suspend fun prepareTier2(entry: Wave2Tier2LabEntry): Boolean = withContext(Dispatchers.Main.immediate) {
        val b = binding ?: return@withContext false
        if (!enabled() || b.sessionId != entry.consent.serviceSessionId) return@withContext false
        if (android.os.Build.VERSION.SDK_INT < 34) return@withContext false
        b.controller.prepareTier2FromLab(entry) && binding === b
    }
}
