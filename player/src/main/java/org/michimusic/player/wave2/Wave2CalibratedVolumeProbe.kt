package org.michimusic.player.wave2

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.util.concurrent.atomic.AtomicBoolean

/** Instrument protocol. Debug v1/v2 and reviewed Tier2 v3 bind a trusted instrument key and a
 * calibrated ceiling for this physical chain out of band. No key, calibration,
 * transport, or measurement is synthesized by the application. The instrument
 * must measure AFTER receiving the challenge; a signature authenticates the
 * instrument's assertion, not the physical accuracy of the instrument. */
internal class Wave2CalibratedVolumeProbe(
    private val context: Wave2Tier2OwnerRuntime.Context,
    private val instrumentKey: PublicKey,
    private val calibrationId: String,
    private val safeLimitDb: Double,
    private val now: () -> Long,
    private val exchange: (Challenge) -> Response?,
    private val usbDeviceKey: String? = null,
    private val tier2Scope: Wave2Tier2InstrumentProvision.Scope? = null,
) : Wave2LabVolumeSafetyProbe {
    internal data class Challenge(val context: Wave2Tier2OwnerRuntime.Context,
        val calibrationId: String, val safeLimitDb: Double, val nonce: ByteArray,
        val usbDeviceKey: String? = null, val tier2Scope: Wave2Tier2InstrumentProvision.Scope? = null)
    internal data class Response(val observedDb: Double, val attenuationVerified: Boolean,
        val singleRouteVerified: Boolean, val signature: ByteArray)

    private val revoked = AtomicBoolean(false)
    private val random = SecureRandom()
    init {
        require(instrumentKey is ECPublicKey && instrumentKey.params.curve.field.fieldSize == 256)
        require(calibrationId.isNotBlank() && calibrationId.length <= 128)
        require(context.deviceAddress.isNotBlank() && context.deviceAddress.length <= 512 &&
            context.serviceSessionId.isNotBlank() && context.serviceSessionId.length <= 512 &&
            context.ownerRevision >= 0 && context.mediaEpoch >= 0 && context.routeGeneration >= 0 && context.deviceId > 0)
        require(safeLimitDb.isFinite() && safeLimitDb <= 0.0)
        require(usbDeviceKey == null || (usbDeviceKey.isNotBlank() && usbDeviceKey.length <= 512))
        require(tier2Scope == null || (usbDeviceKey == null && tier2Scope.valid()))
    }

    fun belongsTo(value: Wave2Tier2OwnerRuntime.Context) = !revoked.get() && context == value
    fun belongsToUsb(value: Wave2Tier2OwnerRuntime.Context, key: String) =
        belongsTo(value) && usbDeviceKey != null && usbDeviceKey == key
    fun belongsToTier2(value: Wave2Tier2OwnerRuntime.Context, scope: Wave2Tier2InstrumentProvision.Scope) =
        belongsTo(value) && tier2Scope == scope && usbDeviceKey == null
    fun revoke() { revoked.set(true) }
    /** Only a worker calls read. Serializes challenges; revoke never waits on IO. */
    @Synchronized override fun read(): Wave2LabVolumeSafetyObservation? {
        if (revoked.get()) return null
        val started = now()
        if (started < 0) return null
        val nonce = ByteArray(32).also(random::nextBytes)
        val challenge = Challenge(context, calibrationId, safeLimitDb, nonce, usbDeviceKey, tier2Scope)
        // Keep the verifier's challenge private even if a transport mutates its input.
        val response = runCatching { exchange(challenge.copy(nonce = nonce.copyOf())) }.getOrNull() ?: return null
        val ended = now()
        if (revoked.get() || ended < started || ended - started > MAX_EXCHANGE_MS ||
            !response.observedDb.isFinite() || response.observedDb > safeLimitDb ||
            !response.attenuationVerified || !response.singleRouteVerified || response.signature.size !in 8..128) return null
        val valid = runCatching {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(instrumentKey)
                update(signedBytes(challenge, response))
                verify(response.signature.copyOf())
            }
        }.getOrDefault(false)
        val finished = now()
        if (!valid || revoked.get() || finished < ended || finished - started > MAX_EXCHANGE_MS) return null
        // Earliest possible observation, not receipt time. Slow IO never extends the lease.
        return Wave2LabVolumeSafetyObservation(context.deviceAddress, started, true, true,
            safeLimitDb, response.observedDb, usbDeviceKey)
    }

    companion object {
        const val MAX_EXCHANGE_MS = 1_000L
        /** Canonical big-endian DataOutput encoding, protocol v1. No signature field in payload. */
        internal fun challengeBytes(c: Challenge): ByteArray {
            require(c.nonce.size == 32)
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { d ->
                // USBFS requires exact signed USB Host key, not only Android route address.
                // Preserve v1 byte-for-byte for the existing Tier2 instrument protocol.
                d.writeUTF(when {
                    c.tier2Scope != null -> "Michi/Wave2/CalibratedVolume/v3"
                    c.usbDeviceKey != null -> "Michi/Wave2/CalibratedVolume/v2"
                    else -> "Michi/Wave2/CalibratedVolume/v1"
                })
                d.writeLong(c.context.ownerRevision); d.writeUTF(c.context.serviceSessionId)
                d.writeLong(c.context.mediaEpoch); d.writeLong(c.context.routeGeneration)
                d.writeInt(c.context.deviceId); d.writeUTF(c.context.deviceAddress)
                c.usbDeviceKey?.let { d.writeUTF(it) }
                c.tier2Scope?.let { scope ->
                    require(c.usbDeviceKey == null && scope.valid())
                    d.writeUTF(scope.provisionSha256)
                    with(scope.profile) { d.writeInt(sampleRateHz); d.writeInt(encoding); d.writeInt(channelMask)
                        d.writeInt(channelIndexMask); d.writeBoolean(isBitPerfectBehavior) }
                }
                d.writeUTF(c.calibrationId); d.writeLong(c.safeLimitDb.toBits()); d.write(c.nonce)
            }
            return out.toByteArray()
        }
        internal fun signedBytes(c: Challenge, r: Response): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { d ->
                d.write(challengeBytes(c))
                d.writeLong(r.observedDb.toBits()); d.writeBoolean(r.attenuationVerified); d.writeBoolean(r.singleRouteVerified)
            }
            return out.toByteArray()
        }
    }
}
