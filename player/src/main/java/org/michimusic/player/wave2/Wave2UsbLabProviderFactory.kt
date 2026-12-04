package org.michimusic.player.wave2

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider

/** Composition root for the real host/JNI/PCM/Media3 path. Only the stopped
 * PlayerController lab command can call it. All engine mutations, including
 * cleanup of an unused prepared lease, occur on the playback thread. */
@UnstableApi
internal object Wave2UsbLabProviderFactory {
    fun open(context: Context, entry: Wave2UsbLabEntry, expectedRendererPeriodUid: Any, live: () -> Boolean,
        exactSourceFrames: (() -> Long?)? = null, rawOccurrenceProofCurrent: (() -> Boolean)? = null, onRejectedCleanup: (Boolean) -> Unit = {}): Wave2UsbMedia3OutputProvider? {
        // Before engine.prepare there are only scoped descriptor probes. A retained
        // registry reservation still vetoes recovery in the controller.
        onRejectedCleanup(true)
        fun current() = runCatching { org.michimusic.player.Wave2ExclusiveLabAccess.usbAdmissionEnabled(entry) && live() && entry.preparationCurrent(SystemClock.elapsedRealtime()) }.getOrDefault(false)
        fun streamCurrent() = runCatching { current() && entry.current(SystemClock.elapsedRealtime()) }.getOrDefault(false)
        if (!org.michimusic.player.Wave2ExclusiveLabAccess.usbAdmissionEnabled(entry) ||
            !Wave2PrecisionSinkFactory.isPrecisionEnabled() || !current() || (!entry.usesOperationalClock && entry.preparationClock(SystemClock.elapsedRealtime()) != 0L)) return null
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val device = manager.deviceList[entry.deviceKey] ?: return null
        if (!manager.hasPermission(device) || (entry.production && manager.deviceList.size != 1) ||
            !entry.matchesProductionDevice(device.deviceName, device.deviceId, device.vendorId, device.productId)) return null
        var authorization: UsbLabClaimAuthorization? = null
        val host = Wave2AndroidUsbExclusiveHostPort(manager, device,
            labAuthorization = { authorization?.takeIf { current() } })
        val topology = host.inspectTopologiesWithExistingPermission() ?: return null
        val source = entry.source
        val pcm = entry.wireSpec
        if (!pcm.valid() || !Wave2UsbPcmDirectGate.wireLayoutMatches(source.encoding,
                pcm.subslotBytes, pcm.validBits)) return null
        val uac2 = topology.uac2
        val uac1 = topology.uac1
        val req = Wave2UsbExclusiveRequest(entry.deviceKey, entry.consent.mediaEpoch, true, true,
            source.sampleRateHz, source.channelCount, pcm.subslotBytes, pcm.validBits, entry.serviceIntervalMicros)
        // Exact same selection as engine; never resolve descriptor ambiguity by dropping
        // alternatives that lack capture consent or a supported synchronization mode.
        val a2 = Wave2UsbExclusiveProfilePolicy.selectUac2(uac2, req)
        val a1 = if (!uac2.declaredUac2) Wave2UsbExclusiveProfilePolicy.selectUac1(uac1, req) else null
        if ((a1 == null) == (a2 == null) || !current() ||
            (a2?.implicitFeedback != null && !entry.allowImplicitFeedbackCapture)) return null
        val arb = UsbArbitrationRequest(entry.deviceKey, usbExclusiveFeatureFlagEnabled = true,
            isLocalPhoneOwner = true, hasPendingHandoff = false, isTransparentMode = true,
            anyLocalDspActive = false, queueHasActiveItem = true, sourceChannelCount = source.channelCount,
            supportedDacChannelCounts = setOf(source.channelCount), isTier2HalCurrentlyActive = false,
            syncModeSupportedByNativeRing = true)
        authorization = UsbLabClaimAuthorization(arb, entry.consent.ownerRevision, entry.consent.mediaEpoch,
            entry.consent.routeGeneration, 1L, pcm, entry.allowImplicitFeedbackCapture, entry.descriptorSha256)
        if (authorization?.validFor(entry.deviceKey) != true || !current()) return null
        val cadence = (a2?.let(Wave2UsbExclusiveProfilePolicy::cadence)
            ?: a1?.let(Wave2UsbExclusiveProfilePolicy::cadence))?.name ?: return null
        if (!entry.matchesCadence(cadence)) return null
        val engine = Wave2UsbExclusiveEngine(host, Wave2AndroidUsbIsoTransportPort(host))
        var provider: Wave2UsbMedia3OutputProvider? = null
        var installed = false
        try {
            onRejectedCleanup(false)
            val result = if (a2 != null) engine.prepare(req, uac2) else engine.prepareUac1(req, uac1)
            if (result.phase != Wave2UsbExclusivePhase.PREPARED || !current()) return null
            val ceiling = entry.startupAttenuationCeilingDb
            if (ceiling != null) {
                if (!engine.confirmStartupAttenuation(entry.deviceKey, req.queueEpoch, ceiling, ::current) || !current()) return null
                val target = a2?.let { uac2.masterVolumeByTerminal[it.terminalLink] } ?: a1?.masterVolume ?: return null
                val generation = host.claimGeneration() ?: return null
                if (!entry.bindRegisterMonitor(ceiling, { SystemClock.elapsedRealtime() }) {
                    host.readClaimedMasterVolume(target, generation)?.rawQ88
                }) return null
                // Fixed offline fixtures are not authorized to change gain in flight.
                if (entry.production && !entry.bindActiveVolume(target.writableMute) { command ->
                    host.applyClaimedVolume(target, generation, command, ceiling, ::streamCurrent)
                }) return null
            }
            if (!streamCurrent()) return null
            val candidate = Wave2UsbMedia3OutputProvider(AudioTrackAudioOutputProvider.Builder(context).build(),
                onExclusiveLeaseClosed = { entry.revoke(); if (engine.state.phase == Wave2UsbExclusivePhase.PREPARED) engine.shutdown() },
                exclusiveCleanupProof = {
                    engine.state.phase in setOf(Wave2UsbExclusivePhase.CLOSED, Wave2UsbExclusivePhase.REJECTED) &&
                        !host.cleanupOutstanding() && ProcessUsbReclamationRegistry.shared.isQuiescent()
                })
            provider = candidate
            val lease = Wave2UsbMedia3OutputProvider.ExclusiveLease(entry.deviceKey, req.queueEpoch,
                true, true, source.sampleRateHz, source.channelCount, source.encoding.media3Encoding,
                Wave2UsbExclusiveEnginePcmPort.STAGING_BYTES, { if (current()) entry.clock(SystemClock.elapsedRealtime()) else null },
                { Wave2UsbExclusiveEnginePcmPort(engine) }, source,
                operationalClockAuthority = if (entry.usesOperationalClock) ::streamCurrent else null,
                onOperationalReceipt = { receipt, accepted, position ->
                    if (streamCurrent()) entry.observeTransport(accepted, receipt.submittedBytes, receipt.completedBytes,
                        receipt.pendingOut, position, SystemClock.elapsedRealtime(), cadence)
                }, onTerminal = entry::revoke, onTerminalPcmReceipt = entry::observeTerminalPcm,
                expectedRendererPeriodUid = expectedRendererPeriodUid, expectedSourceSignature = entry.compressedSelection?.signature,
                independentClockAuthority = if (!entry.usesOperationalClock) ::streamCurrent else null,
                exactSourceFrames = exactSourceFrames, rawOccurrenceProofCurrent = rawOccurrenceProofCurrent,
                verifiedPlayoutFrames = if (entry.usesSignedPlayout) {
                    { if (streamCurrent()) entry.signedPlayoutFrames(SystemClock.elapsedRealtime()) else null }
                } else null,
                onCorroboratedPlayout = { frames ->
                    if (streamCurrent()) entry.observeCorroboratedPlayout(frames, SystemClock.elapsedRealtime())
                })
            if (!candidate.armFromExplicitPreparedUserLease(lease) || !streamCurrent()) return null
            installed = true
            return candidate
        } finally {
            if (!installed) {
                entry.revoke()
                val providerClosed = runCatching { provider?.release() }.isSuccess
                val engineClosed = runCatching {
                    if (engine.state.phase == Wave2UsbExclusivePhase.PREPARED) engine.shutdown()
                }.isSuccess
                onRejectedCleanup(providerClosed && engineClosed &&
                    engine.state.phase in setOf(Wave2UsbExclusivePhase.CLOSED, Wave2UsbExclusivePhase.REJECTED) &&
                    !host.cleanupOutstanding() && ProcessUsbReclamationRegistry.shared.isQuiescent())
            }
        }
    }
}
