package org.michimusic.player.wave2

import java.nio.charset.StandardCharsets
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Distribution remains NO-GO. Instrument provisioning belongs to qualification;
 * this constant does not authorize listening or turn a lab receipt into production authority. */
internal object Wave2Tier2ProductionReleaseGate {
    fun approved(): Boolean = false
}

/** Immutable deployment-reviewed public configuration; never accept a key/ceiling from
 * a playback preference, Intent, instrument response, or trust-on-first-use. */
internal class Wave2Tier2InstrumentProvision private constructor(
    val digest: String,
    private val port: Int,
    val calibrationId: String,
    private val address: String,
    private val ceilingQ88: Int,
    private val key: ECPublicKey,
    val profile: Tier2MixerProfileSpec,
) {
    internal data class Scope(val provisionSha256: String, val profile: Tier2MixerProfileSpec) {
        fun valid() = provisionSha256.matches(Regex("[0-9a-f]{64}")) &&
            profile.isBitPerfectBehavior && profile.channelIndexMask == 0 &&
            profile.sampleRateHz in 8000..384000 && profile.encoding in setOf(2,21,22) &&
            profile.channelMask in setOf(4,12)
    }
    private val scope = Scope(digest, profile)
    fun matches(context: Wave2Tier2OwnerRuntime.Context) = context.valid() && context.deviceAddress == address
    fun owns(probe: Wave2LabVolumeSafetyProbe?, context: Wave2Tier2OwnerRuntime.Context,
        expected: Tier2MixerProfileSpec = profile): Boolean = expected == profile && matches(context) &&
        probe is Wave2CalibratedVolumeProbe && probe.belongsToTier2(context, scope)
    fun open(context: Wave2Tier2OwnerRuntime.Context, now: () -> Long): Wave2CalibratedVolumeProbe? {
        if (!matches(context)) return null
        return runCatching {
            val transport = Wave2LoopbackVolumeInstrument(port)
            Wave2CalibratedVolumeProbe(context, key, calibrationId, ceilingQ88 / 256.0,
                now, transport::exchange, tier2Scope = scope)
        }.getOrNull()
    }
    companion object {
        private const val MAX_BYTES = 4096
        private val token = Regex("[A-Za-z0-9._-]{1,128}")
        private val integer = Regex("-?(0|[1-9][0-9]{0,8})")
        private val base64 = Regex("[A-Za-z0-9+/]+={0,2}")
        private fun decode(value: String, max: Int): ByteArray {
            require(value.length in 4..(max*2) && base64.matches(value))
            val bytes = Base64.getDecoder().decode(value)
            require(bytes.size in 1..max && Base64.getEncoder().encodeToString(bytes) == value)
            return bytes
        }
        private fun number(value: String): Int { require(integer.matches(value)); return value.toInt() }
        /** Nine ordered LF-separated lines plus terminal LF. The expected digest is
         * provided by the distribution reviewer, not embedded in the untrusted file. */
        fun parse(encoded: String, expectedSha256: String): Wave2Tier2InstrumentProvision? = runCatching {
            require(expectedSha256.matches(Regex("[0-9a-f]{64}")))
            val raw = decode(encoded, MAX_BYTES)
            val digest = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it.toInt() and 255) }
            require(digest == expectedSha256)
            val text = String(raw, StandardCharsets.US_ASCII)
            require(raw.all { it.toInt() == 10 || it.toInt() in 32..126 } && text.endsWith('\n'))
            val fields = text.dropLast(1).split('\n')
            require(fields.size == 9 && fields[0] == "Michi/Wave2/Tier2Provision/v1")
            val port = number(fields[1]); require(port in 1024..65535)
            val calibration = fields[2]; require(token.matches(calibration))
            val ceiling = number(fields[3]); require(ceiling in -32767..-1)
            val addressRaw = decode(fields[4], 512)
            require(addressRaw.all { it.toInt() in 33..126 })
            val address = String(addressRaw, StandardCharsets.US_ASCII)
            val rate = number(fields[5]); val encoding = number(fields[6]); val mask = number(fields[7])
            val profile = Tier2MixerProfileSpec(rate, encoding, mask, true, 0)
            require(Scope(digest, profile).valid())
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(fields[8], 256))) as ECPublicKey
            val p256 = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
                .getParameterSpec(ECParameterSpec::class.java)
            require(key.params.curve == p256.curve && key.params.generator == p256.generator &&
                key.params.order == p256.order && key.params.cofactor == p256.cofactor)
            Wave2Tier2InstrumentProvision(digest, port, calibration, address, ceiling, key, profile)
        }.getOrNull()
    }
}
