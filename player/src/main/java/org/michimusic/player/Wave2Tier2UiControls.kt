package org.michimusic.player

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.michimusic.player.wave2.Tier2MixerProfileSpec
import org.michimusic.player.wave2.Wave2CalibratedVolumeProbe
import org.michimusic.player.wave2.Wave2LabVolumeSafetyProbe
import org.michimusic.player.wave2.Wave2Tier2LabEntry
import org.michimusic.player.wave2.Wave2Tier2OwnerRuntime

/** In-process UI facade. Consent is not evidence of hardware attenuation.
 * All mutations are confined to Main; the external probe is read on IO. */
object Wave2Tier2UiControls {
    enum class Status { UNAVAILABLE, IDLE, PREPARING, HAL_CONFIRMED, REVOKED }
    class Offer internal constructor(
        val profile: Tier2MixerProfileSpec,
        internal val binding: Wave2ExclusiveLabAccess.Binding,
        internal val consent: Wave2Tier2OwnerRuntime.Context,
        internal val probe: Wave2LabVolumeSafetyProbe,
        internal val issuedAt: Long,
    ) {
        internal val oneShot = Wave2Tier2ConsentTicket(issuedAt)
        fun isFresh(): Boolean = oneShot.isFresh(SystemClock.elapsedRealtime())
    }
    data class Inspection(val offers: List<Offer>, val explanation: String)
    data class Snapshot(val status: Status, val offer: Offer? = null,
        val qualificationBlocked: Boolean = false, val qualificationCleanupPending: Boolean = false)
    private class Attempt(val offer: Offer, val entry: Wave2Tier2LabEntry) {
        var preparing = true
        var accepted = false
        var cancelled = false
    }
    private var attempt: Attempt? = null

    private fun liveBinding() = Wave2ExclusiveLabAccess.tier2Binding()
    private fun probeMatches(probe: Wave2LabVolumeSafetyProbe, consent: Wave2Tier2OwnerRuntime.Context) =
        probe !is Wave2CalibratedVolumeProbe || probe.belongsTo(consent)
    private fun isCurrent(offer: Offer) = liveBinding() === offer.binding &&
        offer.binding.uiProbe === offer.probe && probeMatches(offer.probe, offer.consent) &&
        offer.binding.controller.captureTier2LabConsent() == offer.consent &&
        Wave2ExclusiveLabAccess.tier2ProfileAllowed(offer.profile) &&
        offer.binding.controller.tier2UiProfileAllowed(offer.profile)

    /** A no-audio diagnostic is also an explicit, time-limited action. Bind
     * the dialog to the exact controller, manager and media occurrence BEFORE
     * the user confirms; a route id alone cannot distinguish queued tracks. */
    class QualificationOffer internal constructor(
        val profile: Tier2MixerProfileSpec,
        internal val manager: UsbDacManager,
        internal val binding: Wave2ExclusiveLabAccess.Binding,
        internal val context: Wave2Tier2OwnerRuntime.Context,
        issuedAt: Long,
    ) {
        internal val ticket = Wave2Tier2ConsentTicket(issuedAt)
        fun isFresh(): Boolean = ticket.isFresh(SystemClock.elapsedRealtime())
    }

    fun offerQualification(manager: UsbDacManager, profile: Tier2MixerProfileSpec,
        routeGeneration: Long, deviceId: Int): QualificationOffer? {
        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
        val b = Wave2ExclusiveLabAccess.tier2QualificationBinding() ?: return null
        if (PlayerDependencies.usbDacManager !== manager || manager.manualStallRouteGeneration != routeGeneration ||
            !profile.isBitPerfectBehavior || profile.encoding !in setOf(2,21,22) ||
            profile.sampleRateHz !in 8_000..384_000 || profile.channelMask !in setOf(4,12) || profile.channelIndexMask != 0) return null
        val c = manager.captureTier2LabConsentContext()?.takeIf {
            it.serviceSessionId == b.sessionId && it.routeGeneration == routeGeneration && it.deviceId == deviceId
        } ?: return null
        return QualificationOffer(profile, manager, b, c, SystemClock.elapsedRealtime())
    }

    suspend fun qualifyHal(offer: QualificationOffer): org.michimusic.player.wave2.Tier2HalQualification =
        withContext(Dispatchers.Main.immediate) {
            val rejected = org.michimusic.player.wave2.Tier2HalQualification.REJECTED
            if (android.os.Build.VERSION.SDK_INT < 34) return@withContext rejected
            val b = offer.binding
            val manager = offer.manager
            fun bindingCurrent() = Wave2ExclusiveLabAccess.tier2QualificationBinding() === b &&
                PlayerDependencies.usbDacManager === manager && manager.manualStallRouteGeneration == offer.context.routeGeneration
            if (!bindingCurrent() || manager.captureTier2LabConsentContext() != offer.context ||
                !offer.ticket.consume(SystemClock.elapsedRealtime())) return@withContext rejected
            b.controller.qualifyTier2Hal(offer.profile, offer.context.routeGeneration, offer.context.deviceId, ::bindingCurrent)
        }

    /** Independent cleanup-only command, available without lab entitlement.
     * Never reuse an offer or consent as a cleanup receipt. */
    suspend fun recoverQualification(manager: UsbDacManager): Boolean = withContext(Dispatchers.Main.immediate) {
        val b = Wave2ExclusiveLabAccess.tier2QualificationBinding() ?: return@withContext false
        if (PlayerDependencies.usbDacManager !== manager || !b.controller.hasPendingHalQualificationCleanup()) return@withContext false
        b.controller.recoverHalQualificationCleanup(manager) {
            Wave2ExclusiveLabAccess.tier2QualificationBinding() === b && PlayerDependencies.usbDacManager === manager
        }
    }

    suspend fun inspect(): Inspection = withContext(Dispatchers.Main.immediate) {
        val binding = liveBinding() ?: return@withContext Inspection(emptyList(),
            "Tier 2 exclusivo no disponible en esta compilación. Se conserva la salida Android ordinaria.")
        val consent = binding.controller.captureTier2LabConsent() ?: return@withContext Inspection(emptyList(),
            "Se requiere una ruta USB local confirmada, modo Transparente y una sesión nueva.")
        val probe = Wave2ExclusiveLabAccess.prepareTier2Instrument(binding, consent) ?: return@withContext Inspection(emptyList(),
            "No hay instrumento independiente de atenuación autorizado para esta ruta. No se puede activar Tier 2.")
        if (!probeMatches(probe, consent)) return@withContext Inspection(emptyList(),
            "El instrumento pertenece a otra sesión o ruta. Se requiere una nueva autorización de laboratorio.")
        val manager = PlayerDependencies.usbDacManager ?: return@withContext Inspection(emptyList(), "Sin gestor USB vigente.")
        val profiles = withContext(Dispatchers.IO) { manager.inspectTier2Profiles() }
        if (liveBinding() !== binding || binding.uiProbe !== probe || !probeMatches(probe, consent) ||
            PlayerDependencies.usbDacManager !== manager || binding.controller.captureTier2LabConsent() != consent)
            return@withContext Inspection(emptyList(), "La ruta o la sesión cambió. Consulta de nuevo.")
        val issued = SystemClock.elapsedRealtime()
        val offers = profiles.filter { Wave2ExclusiveLabAccess.tier2ProfileAllowed(it) && binding.controller.tier2UiProfileAllowed(it) }.map { Offer(it, binding, consent, probe, issued) }
        Inspection(offers, if (offers.isEmpty()) "No hay un perfil PCM compatible con el renderer actual y sus controles." else
            "El perfil exige volumen hardware verificado. La confirmación detiene la reproducción; no inicia Play.")
    }

    suspend fun confirm(offer: Offer): Boolean = withContext(Dispatchers.Main.immediate) {
        if (android.os.Build.VERSION.SDK_INT < 34) return@withContext false
        if (attempt?.offer?.binding === offer.binding || !isCurrent(offer) ||
            !offer.oneShot.consume(SystemClock.elapsedRealtime())) return@withContext false
        val entry = Wave2Tier2LabEntry(offer.profile, offer.consent, offer.probe)
        if (!Wave2ExclusiveLabAccess.tier2AdmissionEnabled(entry)) return@withContext false
        val a = Attempt(offer, entry)
        attempt = a
        try {
            // Check real safety evidence before stopping the user's ordinary playback.
            val safe = withContext(Dispatchers.IO) {
                val sample = runCatching { offer.probe.read() }.getOrNull()
                sample?.matches(offer.consent.deviceAddress, SystemClock.elapsedRealtime()) == true
            }
            if (!safe || a.cancelled || attempt !== a || !isCurrent(offer) || !offer.oneShot.isFresh(SystemClock.elapsedRealtime()))
                return@withContext false
            a.accepted = offer.binding.controller.prepareTier2FromLab(entry) && !a.cancelled && attempt === a &&
                liveBinding() === offer.binding && offer.binding.uiProbe === offer.probe
            a.accepted
        } finally {
            a.preparing = false
            if (!a.accepted) {
                entry.revoke()
                offer.binding.controller.cancelTier2FromUi(entry)
                // Allow a fresh inspection after a rejection before the controller was touched.
                if (attempt === a && !offer.binding.controller.ownsTier2UiEntry(entry)) attempt = null
            }
        }
    }

    suspend fun snapshot(): Snapshot = withContext(Dispatchers.Main.immediate) {
        val diagnostic = Wave2ExclusiveLabAccess.tier2QualificationBinding()?.controller
        val blocked = diagnostic?.halQualificationBlocked() == true
        val recoverable = diagnostic?.hasPendingHalQualificationCleanup() == true
        val binding = liveBinding() ?: return@withContext Snapshot(Status.UNAVAILABLE,
            qualificationBlocked = blocked, qualificationCleanupPending = recoverable)
        val a = attempt?.takeIf { it.offer.binding === binding } ?: return@withContext Snapshot(Status.IDLE,
            qualificationBlocked = blocked, qualificationCleanupPending = recoverable)
        val status = when {
            a.cancelled -> Status.REVOKED
            a.preparing -> Status.PREPARING
            a.accepted && binding.uiProbe === a.offer.probe && binding.controller.isTier2UiEntryCurrent(a.entry) -> Status.HAL_CONFIRMED
            else -> Status.REVOKED
        }
        Snapshot(status, a.offer, blocked, recoverable)
    }

    suspend fun status() = snapshot().status

    suspend fun revoke(expected: Offer) = withContext(Dispatchers.Main.immediate) {
        val a = attempt?.takeIf { it.offer === expected && it.offer.binding === liveBinding() } ?: return@withContext
        a.cancelled = true
        a.entry.revoke()
        a.accepted = false
        a.offer.binding.controller.cancelTier2FromUi(a.entry)
        // Invalidate any in-flight preflight; it cannot arm a renderer later.
        if (!a.offer.binding.controller.ownsTier2UiEntry(a.entry)) attempt = null
    }

    internal fun onUnbind(binding: Wave2ExclusiveLabAccess.Binding) {
        attempt?.takeIf { it.offer.binding === binding }?.entry?.revoke()
        if (attempt?.offer?.binding === binding) attempt = null
    }
}
