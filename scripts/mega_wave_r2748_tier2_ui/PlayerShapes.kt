package org.michimusic.player
import org.michimusic.player.wave2.*
internal object BuildConfig { var DEBUG = true; var WAVE2_EXCLUSIVE_LAB = true; var WAVE2_NATIVE_LOSSLESS = false; var WAVE2_NATIVE_USB_QUALIFICATION = false; var WAVE2_USB_ORDINARY_OPT_IN = false; var WAVE2_TIER2_PROVISION = ""; var WAVE2_TIER2_PROVISION_SHA256 = "" }
internal object PlayerDependencies { var usbDacManager: Manager? = Manager() }
typealias UsbDacManager = Manager
class Manager { internal var context = Wave2Tier2OwnerRuntime.Context(1,"s",1,1,7,"dac"); internal fun captureTier2LabConsentContext() = context; var manualStallRouteGeneration = 1L; var profiles = listOf(Tier2MixerProfileSpec(48000,2,12,true)); fun inspectTier2Profiles() = profiles }
internal class PlayerController {
    var consent = Wave2Tier2OwnerRuntime.Context(1,"s",1,1,7,"dac")
    var allowed = true
    var preparations = 0
    var qualifications = 0
    var qualificationBlocked = false
    var cleanupPending = false
    var cleanupRetries = 0
    fun hasPendingHalQualificationCleanup() = cleanupPending
    fun halQualificationBlocked() = qualificationBlocked
    suspend fun recoverHalQualificationCleanup(manager: UsbDacManager, current: () -> Boolean): Boolean {
        if (!current() || manager !== PlayerDependencies.usbDacManager || !cleanupPending) return false
        cleanupRetries++; cleanupPending = false; qualificationBlocked = false; return true
    }
    suspend fun qualifyTier2Hal(p: Tier2MixerProfileSpec, generation: Long, device: Int, current: () -> Boolean): Tier2HalQualification {
        if (!current() || generation != consent.routeGeneration || device != consent.deviceId) return Tier2HalQualification.REJECTED
        qualifications++; return Tier2HalQualification.READBACK_AND_CLEAR_CONFIRMED
    }
    var cancellations = 0
    var accepted = true
    var beforePrepare: suspend () -> Unit = {}
    var entry: Wave2Tier2LabEntry? = null
    var usbEntry: Wave2UsbLabEntry? = null
    var usbSource = Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
    fun captureTier2LabConsent() = consent.takeIf { entry == null && usbEntry == null && allowed }
    fun captureUsbUiConsent() = captureTier2LabConsent()
    var sourceAvailable = true
    fun captureUsbUiSource() = usbSource.takeIf { sourceAvailable && captureUsbUiConsent()!=null }
    var compressedSelection: Wave2UsbCompressedSelection? = null
    fun captureUsbCompressedSelection() = compressedSelection?.takeIf { captureUsbUiConsent()!=null && it.fresh(android.os.SystemClock.elapsedRealtime()) }
    suspend fun inspectCompressedDecoderPcm(): String? = null
    fun ownsUsbUiEntry(e:Wave2UsbLabEntry) = usbEntry === e
    fun isUsbUiEntryCurrent(e:Wave2UsbLabEntry) = usbEntry === e && e.current(android.os.SystemClock.elapsedRealtime())
    fun cancelUsbFromUi(e:Wave2UsbLabEntry) { e.revoke(); if (usbEntry === e) cancellations++ }
    fun tier2UiProfileAllowed(p: Tier2MixerProfileSpec) = allowed && p.encoding == 2
    suspend fun prepareTier2FromLab(e: Wave2Tier2LabEntry): Boolean {
        preparations++; entry = e; e.consume(); beforePrepare(); return accepted && e.refreshVolume { android.os.SystemClock.elapsedRealtime() }
    }
    suspend fun prepareUsbFromLab(e: Wave2UsbLabEntry):Boolean {
        preparations++;usbEntry=e; if (!e.consume(precision=true)) return false
        beforePrepare();if (!accepted || !e.refreshVolume { android.os.SystemClock.elapsedRealtime() }) return false
        if (e.nativeQualification && (e.preparationClock(android.os.SystemClock.elapsedRealtime()) != 0L ||
            e.clock(android.os.SystemClock.elapsedRealtime()) != null)) return false
        if (e.descriptorSha256 != null || e.nativeQualification) return e.bindRegisterMonitor(requireNotNull(e.startupAttenuationCeilingDb),
            { android.os.SystemClock.elapsedRealtime() }) { -12000 }
        return true
    }
    // This fixture exercises only UI orchestration. Do not simulate a successful
    // renderer rebuild or claim controller/transport reentry evidence.
    data class UsbReentryAnchor(val consent: Wave2Tier2OwnerRuntime.Context, val positionMs: Long, val cancellation: Long, val queueEpoch: Long, val differentOccurrence: Boolean = false)
    fun isUsbResumePending() = false
    fun captureUsbReentryAnchor(previous: Wave2UsbLabEntry, allowDifferentOccurrence: Boolean = false): UsbReentryAnchor? = null
    fun isUsbAlbumBoundaryPending(): Boolean = false
    fun isUsbAlbumReentryAuthorized(previous: Wave2UsbLabEntry, anchor: UsbReentryAnchor): Boolean = false
    suspend fun reprepareUsbFromUi(previous: Wave2UsbLabEntry, anchor: UsbReentryAnchor,
        freshEntry: suspend (Wave2UsbReentryProfile) -> Wave2UsbLabEntry?): Boolean = false
    fun canRestoreUsbUiAfterReentry(previous: Wave2UsbLabEntry) = false
    var recoveryAccepted = true
    var recoveries = 0
    suspend fun recoverAndroidAfterUsbFromUi(e: Wave2UsbLabEntry): Boolean {
        if (usbEntry !== e || isUsbUiEntryCurrent(e) || !recoveryAccepted) return false
        recoveries++; usbEntry = null; return true
    }
    fun ownsTier2UiEntry(e: Wave2Tier2LabEntry) = entry === e
    fun isTier2UiEntryCurrent(e: Wave2Tier2LabEntry) = entry === e && e.cachedSafetyCurrent(android.os.SystemClock.elapsedRealtime())
    fun cancelTier2FromUi(e: Wave2Tier2LabEntry) { e.revoke(); if (entry === e) cancellations++ }
}
