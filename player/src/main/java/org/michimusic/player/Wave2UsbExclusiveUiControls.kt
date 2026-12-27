package org.michimusic.player

import android.os.SystemClock
import android.content.Context
import org.michimusic.player.wave2.Wave2UsbProductionAdmission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.michimusic.player.wave2.Wave2Tier2OwnerRuntime
import org.michimusic.player.wave2.Wave2UsbLabEntry
import org.michimusic.player.wave2.Wave2UsbPcmInputContract
import org.michimusic.player.wave2.Wave2UsbPcmDirectGate

/** Ordinary in-process UI command surface for the single playback owner. Distribution
 * remains hard NO-GO; production admission is independently gated.
 * An offer is not a USB claim; no hardware is touched by inspect/snapshot. */
object Wave2UsbExclusiveUiControls {
    enum class Status { DISTRIBUTION_BLOCKED, LAB_UNAVAILABLE, IDLE, PREPARING, PREPARED, REVOKED }
    class Offer internal constructor(
        internal val binding: Wave2ExclusiveLabAccess.Binding,
        internal val provision: Wave2ExclusiveLabAccess.UsbProvision,
        internal val consent: Wave2Tier2OwnerRuntime.Context,
        internal val source: Wave2UsbPcmInputContract,
        issuedAt: Long,
        internal val compressedSelection: org.michimusic.player.wave2.Wave2UsbCompressedSelection? = null,
    ) {
        internal val ticket = Wave2Tier2ConsentTicket(issuedAt)
        val sampleRateHz get() = source.sampleRateHz
        val channels get() = source.channelCount
        val validBits get() = source.encoding.validBits
        val wireBits get() = provision.wireSubslotBytes * 8
        val ceilingDb get() = provision.hardwareCeilingDb
        val intervalMicros get() = provision.serviceIntervalMicros
        val offlineCharacterization get() = provision.characterization != null
        val production get() = provision.registerAdmission != null
        val cadence get() = provision.registerAdmission?.cadence?.name
        val requiresImplicitCapture get() = cadence == "IMPLICIT"
        val deviceLabel get() = provision.registerAdmission?.let {
            "VID ${it.vendorId.toString(16).padStart(4, '0')} / PID ${it.productId.toString(16).padStart(4, '0')} · ${it.deviceKey}"
        }
    }
    data class Inspection(val offer: Offer?, val explanation: String)
    enum class VolumeAction { LOWER, RAISE, MUTE, UNMUTE }
    data class VolumeSnapshot(val rawQ88: Int, val pending: Boolean, val muteSupported: Boolean, val message: String?)
    data class Snapshot(val status: Status, val offer: Offer? = null,
        val transport: org.michimusic.player.wave2.Wave2UsbTransportObservation? = null,
        val volume: VolumeSnapshot? = null, val interruption: String? = null,
        val terminalPcm: org.michimusic.player.wave2.Wave2UsbTerminalPcmReceipt? = null,
        val independentPlayoutUs: Long? = null)
    private class Attempt(val offer: Offer, val entry: Wave2UsbLabEntry) {
        var preparing = true
        var accepted = false
        var cancelled = false
        var recovering = false
    }
    private var attempt: Attempt? = null
    private var permissionRequest: Any? = null
    fun canRequestHostPermission(): Boolean = Wave2UsbProductionAdmission.ordinaryAdmissionEnabled()
    /** Permission alone never inspects, prepares or resumes. A fresh offer is mandatory. */
    suspend fun requestHostPermission(context: Context): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!canRequestHostPermission() || permissionRequest != null) return@withContext false
        val b = liveBinding() ?: return@withContext false
        if (attempt?.offer?.binding === b) return@withContext false
        val consent = b.controller.captureUsbUiConsent() ?: return@withContext false
        // Android permission grants no PCM authority. A short-lived decoder
        // observation cannot be required throughout the system dialog.
        // Inspect the source again after permission; no PCM is admitted here.
        val token = Any()
        permissionRequest = token
        fun live() = permissionRequest === token && liveBinding() === b && attempt?.offer?.binding !== b &&
            b.controller.captureUsbUiConsent() == consent
        try {
            Wave2UsbProductionAdmission.requestHostPermission(context, ::live) && live()
        } finally { if (permissionRequest === token) permissionRequest = null }
    }
    // NO-GO is not user preference, an Intent, a developer option or a persisted flag.
    // The existing debug-lab build gate remains enforced again in the controller/factory.
    private fun liveBinding() = Wave2ExclusiveLabAccess.usbBinding()
    private fun current(offer: Offer): Boolean = liveBinding() === offer.binding &&
        offer.binding.usbProvision === offer.provision &&
        offer.provision.matches(offer.consent, offer.source, SystemClock.elapsedRealtime()) &&
        offer.binding.controller.captureUsbUiConsent() == offer.consent &&
        offer.binding.controller.captureUsbUiSource() == offer.source &&
        offer.binding.controller.captureUsbCompressedSelection() === offer.compressedSelection

    suspend fun inspect(context: Context? = null): Inspection = withContext(Dispatchers.Main.immediate) {
        if (!Wave2ExclusiveLabAccess.usbEnabled()) return@withContext Inspection(null,
            "La salida USB exclusiva no está disponible en esta versión de la aplicación.")
        val b = liveBinding() ?: return@withContext Inspection(null, "Servicio de reproducción no vinculado.")
        if (permissionRequest != null) return@withContext Inspection(null, "Solicitud de permiso USB pendiente.")
        if (attempt?.offer?.binding === b) return@withContext Inspection(null, "Ya existe una sesión USB exclusiva.")
        val c = b.controller.captureUsbUiConsent() ?: return@withContext Inspection(null, "Ruta USB o propietario no vigente.")
        val source = b.controller.captureUsbUiSource() ?: run {
            val diagnostic = b.controller.inspectCompressedDecoderPcm()
            if (liveBinding() !== b || attempt?.offer?.binding === b || b.controller.captureUsbUiConsent() != c)
                return@withContext Inspection(null, "Cambió la sesión durante el diagnóstico PCM.")
            b.controller.captureUsbUiSource() ?: return@withContext Inspection(null, diagnostic ?: "Se requiere PCM entero raw o FLAC/ALAC compatible (incluida proyección nativa validada) en modo Transparente. Reproducir la pista actual sin repetición para observar el decoder; no se iniciará USB.")
        }
        val selection = b.controller.captureUsbCompressedSelection()
        var provision = b.usbProvision
        if (Wave2UsbProductionAdmission.ordinaryAdmissionEnabled() && (provision == null || provision.registerAdmission != null)) {
            val app = context?.applicationContext ?: return@withContext Inspection(null, "Contexto USB no disponible.")
            val selected = withContext(Dispatchers.IO) {
                runCatching { Wave2UsbProductionAdmission.inspect(app, c, source) { liveBinding() === b } }.getOrNull()
            } ?: return@withContext Inspection(null, "No hay un único DAC autorizado con perfil PCM y volumen UAC compatible.")
            if (liveBinding() !== b || attempt?.offer?.binding === b || b.controller.captureUsbUiConsent() != c ||
                b.controller.captureUsbUiSource() != source || b.controller.captureUsbCompressedSelection() !== selection) { selected.revoke(); return@withContext Inspection(null, "Cambió la sesión.") }
            val candidate = Wave2ExclusiveLabAccess.UsbProvision(selected.deviceKey, selected.intervalMicros,
                selected.wireSubslot, selected.ceilingDb, null, registerAdmission = selected)
            if (!Wave2ExclusiveLabAccess.publishRegisterProvision(b, candidate)) {
                selected.revoke(); return@withContext Inspection(null, "Cambió la autorización.")
            }
            provision = candidate
        }
        val selectedProvision = provision ?: return@withContext Inspection(null, "Sin autorización USB disponible.")
        if ((source.hasTrim || selection?.rawExact == true) && selectedProvision.registerAdmission == null)
            return@withContext Inspection(null, "El recorte PCM requiere admisión operativa ordinaria; el protocolo instrumental no lo autoriza.")
        if (Wave2ExclusiveLabAccess.nativeUsbQualificationEnabled() &&
            (selection == null || !selection.nativeProjection || selection.metadataOnly ||
                selectedProvision.signedPlayout?.matches(c,selectedProvision.deviceKey,source,selection.signature,
                    selectedProvision.wireSubslotBytes,selectedProvision.serviceIntervalMicros) != true))
            return@withContext Inspection(null, "La calificación nativa requiere instrumento de playout y volumen vinculado a la pista observada.")
        if (!selectedProvision.matches(c, source, SystemClock.elapsedRealtime()) || !Wave2UsbPcmDirectGate.wireLayoutMatches(
                source.encoding, selectedProvision.wireSubslotBytes, source.encoding.validBits))
            return@withContext Inspection(null, "La autorización no coincide con la ruta o el formato.")
        Inspection(Offer(b, selectedProvision, c, source, SystemClock.elapsedRealtime(), selection),
            if (selectedProvision.registerAdmission != null) "Oferta USB Exclusive experimental (debug local): detener y preparar con control UAC. No inicia Play ni certifica SPL o playout físico."
            else "Oferta de laboratorio: detener y preparar. No inicia Play ni certifica el DAC.")
    }

    /** Two separate user choices: startup attenuation and optional ISO IN cadence capture.
     * Implicit feedback remains denied by default, including in the lab. */
    suspend fun confirm(offer: Offer, allowImplicitFeedbackCapture: Boolean = false): Boolean = withContext(Dispatchers.Main.immediate) {
        if (permissionRequest != null) return@withContext false
        if (offer.production && offer.requiresImplicitCapture != allowImplicitFeedbackCapture) return@withContext false
        if (attempt?.offer?.binding === offer.binding || !current(offer) || !offer.ticket.consume(SystemClock.elapsedRealtime()))
            return@withContext false
        val p = offer.provision
        val entry = Wave2UsbLabEntry(offer.consent, p.deviceKey, offer.source, p.serviceIntervalMicros, p.probe,
            allowImplicitFeedbackCapture = allowImplicitFeedbackCapture, wireSubslotBytes = p.wireSubslotBytes,
            startupAttenuationCeilingDb = p.hardwareCeilingDb, characterization = p.characterization,
            registerAdmission = p.registerAdmission, compressedSelection = offer.compressedSelection, signedPlayout = p.signedPlayout)
        if (!Wave2ExclusiveLabAccess.usbAdmissionEnabled(entry)) { entry.revoke(); return@withContext false }
        val a = Attempt(offer, entry)
        attempt = a
        try {
            val safe = withContext(Dispatchers.IO) {
                val probe = p.probe
                if (probe != null) {
                    val sample = runCatching { probe.read() }.getOrNull()
                    sample?.matches(offer.consent.deviceAddress, SystemClock.elapsedRealtime(), p.deviceKey) == true
                } else p.matches(offer.consent, offer.source, SystemClock.elapsedRealtime())
            }
            if (!safe || a.cancelled || attempt !== a || !current(offer) || !offer.ticket.isFresh(SystemClock.elapsedRealtime()))
                return@withContext false
            a.accepted = offer.binding.controller.prepareUsbFromLab(entry) && !a.cancelled && attempt === a &&
                liveBinding() === offer.binding && offer.binding.usbProvision === p
            a.accepted
        } finally {
            a.preparing = false
            if (!a.accepted) {
                entry.revoke()
                offer.binding.controller.cancelUsbFromUi(entry)
                if (attempt === a && !offer.binding.controller.ownsUsbUiEntry(entry)) attempt = null
            }
        }
    }

    suspend fun snapshot(): Snapshot = withContext(Dispatchers.Main.immediate) {
        if (!Wave2ExclusiveLabAccess.usbEnabled()) return@withContext Snapshot(Status.DISTRIBUTION_BLOCKED)
        val b = liveBinding() ?: return@withContext Snapshot(Status.LAB_UNAVAILABLE)
        val a = attempt?.takeIf { it.offer.binding === b } ?: return@withContext Snapshot(Status.IDLE)
        Snapshot(when {
            a.cancelled -> Status.REVOKED
            a.preparing -> Status.PREPARING
            a.accepted && b.usbProvision === a.offer.provision && b.controller.isUsbUiEntryCurrent(a.entry) -> Status.PREPARED
            else -> Status.REVOKED
        }, a.offer, if (a.accepted && !a.cancelled && b.controller.isUsbUiEntryCurrent(a.entry))
            a.entry.transportSnapshot(SystemClock.elapsedRealtime()) else null,
            if (a.accepted && !a.cancelled && b.usbProvision === a.offer.provision && b.controller.isUsbUiEntryCurrent(a.entry))
                a.entry.volumeUi(SystemClock.elapsedRealtime())?.let { VolumeSnapshot(it.raw, it.pending, it.muteSupported, it.message) }
            else null, a.entry.interruptionReason(),
            if (b.controller.ownsUsbUiEntry(a.entry)) a.entry.terminalPcmSnapshot() else null,
            if (a.accepted && !a.cancelled && b.usbProvision === a.offer.provision && b.controller.isUsbUiEntryCurrent(a.entry))
                a.entry.independentPlayoutSnapshot(SystemClock.elapsedRealtime()) else null)
    }
    /** User gesture only, exact accepted attempt. No player.volume or Android mixer write. */
    suspend fun requestVolume(expected: Offer, action: VolumeAction, expectedRaw: Int): Boolean = withContext(Dispatchers.Main.immediate) {
        val a = attempt?.takeIf { it.offer === expected && it.offer.binding === liveBinding() &&
            it.accepted && !it.cancelled && !it.preparing && it.offer.binding.usbProvision === it.offer.provision &&
            it.offer.binding.controller.isUsbUiEntryCurrent(it.entry) } ?: return@withContext false
        a.entry.queueVolume(org.michimusic.player.wave2.Wave2UacActiveVolume.Action.valueOf(action.name),
            expectedRaw, SystemClock.elapsedRealtime())
    }
    suspend fun revoke(expected: Offer) = withContext(Dispatchers.Main.immediate) {
        val a = attempt?.takeIf { it.offer === expected && it.offer.binding === liveBinding() } ?: return@withContext
        a.cancelled = true
        a.accepted = false
        a.entry.revoke()
        a.offer.binding.controller.cancelUsbFromUi(a.entry)
        if (!a.offer.binding.controller.ownsUsbUiEntry(a.entry)) attempt = null
    }
    internal fun hasPendingAuthorizedResume(): Boolean = liveBinding()?.controller?.isUsbResumePending() == true

    /** Internal continuation of an already origin-checked Play, NOT a public Play API.
     * Implicit ISO IN always requires a new specific consent in Signal Truth. */
    internal suspend fun reprepareForAuthorizedPlay(controller: PlayerController, previous: Wave2UsbLabEntry,
        anchor: PlayerController.UsbReentryAnchor, context: Context): Wave2UsbLabEntry? =
        rebuildForAuthorizedContinuation(controller, previous, anchor, context, false)

    internal suspend fun reprepareForAlbumContinuation(controller: PlayerController, previous: Wave2UsbLabEntry,
        anchor: PlayerController.UsbReentryAnchor, context: Context): Wave2UsbLabEntry? =
        rebuildForAuthorizedContinuation(controller, previous, anchor, context, true)

    private suspend fun rebuildForAuthorizedContinuation(controller: PlayerController, previous: Wave2UsbLabEntry,
        anchor: PlayerController.UsbReentryAnchor, context: Context, albumBoundary: Boolean): Wave2UsbLabEntry? =
        withContext(Dispatchers.Main.immediate) {
            val old = attempt?.takeIf { it.entry === previous && it.offer.binding.controller === controller &&
                it.offer.binding === liveBinding() && it.accepted && !it.cancelled && !it.preparing && !it.recovering &&
                it.offer.production && !it.offer.requiresImplicitCapture } ?: return@withContext null
            if ((!albumBoundary && anchor.differentOccurrence) ||
                (albumBoundary && !controller.isUsbAlbumReentryAuthorized(previous, anchor)) ||
                controller.captureUsbReentryAnchor(previous, albumBoundary) != anchor) return@withContext null
            if (!reprepareInternal(old.offer, context, allowImplicitFeedbackCapture = false,
                    allowDifferentOccurrence = albumBoundary, albumBoundary = albumBoundary)) return@withContext null
            attempt?.takeIf { it !== old && it.offer.binding === old.offer.binding && it.offer.binding === liveBinding() &&
                it.accepted && !it.cancelled && !it.preparing && !it.recovering && controller.isUsbUiEntryCurrent(it.entry) }?.entry
        }
    /** Fresh consent for the current occurrence and exact descriptor, no Android fallback.
     * The button explicitly names ISO IN if required. Every rebuild obtains a new
     * admission; old offers, volume commands and transport evidence remain revoked. */
    suspend fun reprepare(expected: Offer, context: Context, allowImplicitFeedbackCapture: Boolean,
        allowDifferentOccurrence: Boolean = true): Boolean =
        reprepareInternal(expected, context, allowImplicitFeedbackCapture, allowDifferentOccurrence, false)

    private suspend fun reprepareInternal(expected: Offer, context: Context, allowImplicitFeedbackCapture: Boolean,
        allowDifferentOccurrence: Boolean, albumBoundary: Boolean): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val old = attempt?.takeIf { it.offer === expected && it.offer.binding === liveBinding() &&
                it.accepted && !it.cancelled && !it.preparing && !it.recovering && it.entry.interruptionReason() != null && expected.production &&
                expected.requiresImplicitCapture == allowImplicitFeedbackCapture } ?: return@withContext false
            if (permissionRequest != null) return@withContext false
            val b = expected.binding
            if (b.controller.isUsbAlbumBoundaryPending() != albumBoundary) return@withContext false
            val anchor = b.controller.captureUsbReentryAnchor(old.entry, allowDifferentOccurrence) ?: return@withContext false
            if (albumBoundary && !b.controller.isUsbAlbumReentryAuthorized(old.entry, anchor)) return@withContext false
            val original = expected.provision.registerAdmission ?: return@withContext false
            old.recovering = true
            var fresh: Attempt? = null
            var prepared = false
            try {
                prepared = b.controller.reprepareUsbFromUi(old.entry, anchor) { target ->
                    val selected = withContext(Dispatchers.IO) {
                        Wave2UsbProductionAdmission.inspect(context.applicationContext, anchor.consent, target.source) {
                            liveBinding() === b
                        }
                    } ?: return@reprepareUsbFromUi null
                    if (attempt !== old || old.cancelled || liveBinding() !== b ||
                        (b.usbProvision != null && b.usbProvision !== expected.provision) ||
                        !selected.canReplace(original, anchor.differentOccurrence)) { selected.revoke(); return@reprepareUsbFromUi null }
                    val provision = Wave2ExclusiveLabAccess.UsbProvision(selected.deviceKey, selected.intervalMicros,
                        selected.wireSubslot, selected.ceilingDb, null, registerAdmission = selected)
                    if (!Wave2ExclusiveLabAccess.publishRegisterProvision(b, provision)) {
                        selected.revoke(); return@reprepareUsbFromUi null
                    }
                    val offer = Offer(b, provision, anchor.consent, target.source, SystemClock.elapsedRealtime(), target.compressedSelection)
                    check(offer.ticket.consume(SystemClock.elapsedRealtime()))
                    val entry = Wave2UsbLabEntry(anchor.consent, provision.deviceKey, target.source, provision.serviceIntervalMicros,
                        null, allowImplicitFeedbackCapture = allowImplicitFeedbackCapture, wireSubslotBytes = provision.wireSubslotBytes,
                        startupAttenuationCeilingDb = provision.hardwareCeilingDb, registerAdmission = selected,
                        compressedSelection = target.compressedSelection)
                    fresh = Attempt(offer, entry).also { attempt = it }
                    entry
                }
                prepared
            } finally {
                old.recovering = false
                fresh?.let { a ->
                    a.preparing = false
                    a.accepted = prepared && !a.cancelled && attempt === a && liveBinding() === b
                    if (!a.accepted) {
                        a.entry.revoke()
                        b.controller.cancelUsbFromUi(a.entry)
                        // If no replacement was published, retain the old terminal UI
                        // identity; never revive its admission. Allow explicit Android recovery.
                        if (attempt === a && b.controller.canRestoreUsbUiAfterReentry(old.entry)) {
                            Wave2ExclusiveLabAccess.retireUsbProvision(b, a.offer.provision)
                            attempt = old
                        }
                    }
                }
            }
        }
    /** Separate user action: only a revoked exact attempt can recover to Android.
     * No Play here, no new USB lease, no re-use of the old provision. */
    suspend fun recoverAndroid(expected: Offer): Boolean = withContext(Dispatchers.Main.immediate) {
        val a = attempt?.takeIf { it.offer === expected && it.offer.binding === liveBinding() &&
            !it.preparing && !it.recovering && !it.offer.binding.controller.isUsbUiEntryCurrent(it.entry) }
            ?: return@withContext false
        a.recovering = true
        try {
            if (!a.offer.binding.controller.recoverAndroidAfterUsbFromUi(a.entry)) return@withContext false
            if (attempt !== a || liveBinding() !== a.offer.binding) return@withContext false
            Wave2ExclusiveLabAccess.retireUsbProvision(a.offer.binding, a.offer.provision)
            attempt = null
            true
        } finally { a.recovering = false }
    }
    internal fun onUnbind(binding: Wave2ExclusiveLabAccess.Binding) {
        attempt?.takeIf { it.offer.binding === binding }?.entry?.revoke()
        if (attempt?.offer?.binding === binding) attempt = null
    }
}
