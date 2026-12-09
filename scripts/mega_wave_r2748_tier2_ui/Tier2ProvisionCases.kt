package org.michimusic.player

import org.michimusic.player.wave2.*
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** Host-only ephemeral key, simulated signer. NOT evidence of acoustic calibration. */
fun tier2ProvisionCases() {
    val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val b64 = Base64.getEncoder()
    val fields = listOf("Michi/Wave2/Tier2Provision/v1", "18091", "host-test-only", "-7680",
        b64.encodeToString("dac".toByteArray()), "48000", "2", "12", b64.encodeToString(key.public.encoded))
    fun digest(raw: ByteArray) = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun bytes(f: List<String>) = f.joinToString("\n", postfix = "\n").toByteArray(Charsets.US_ASCII)
    fun parse(f: List<String>) = bytes(f).let { Wave2Tier2InstrumentProvision.parse(b64.encodeToString(it), digest(it)) }
    val c = Wave2Tier2OwnerRuntime.Context(1,"s",3,4,7,"dac")
    val provision = requireNotNull(parse(fields))
    check(provision.matches(c)); check(!provision.matches(c.copy(deviceAddress="other")))
    check(provision.profile == Tier2MixerProfileSpec(48000,2,12,true,0))
    check(Wave2Tier2InstrumentProvision.parse(b64.encodeToString(bytes(fields)), "0".repeat(64)) == null)
    check(parse(fields + "extra") == null)
    for ((i,bad) in listOf(1 to "0", 2 to "", 3 to "0", 4 to "?", 5 to "0", 6 to "4", 7 to "99", 8 to "AQ==")) {
        check(parse(fields.toMutableList().also { it[i] = bad }) == null)
    }
    val scope = Wave2Tier2InstrumentProvision.Scope(provision.digest, provision.profile)
    fun signed(challenge: Wave2CalibratedVolumeProbe.Challenge): Wave2CalibratedVolumeProbe.Response {
        val r = Wave2CalibratedVolumeProbe.Response(-45.0,true,true,byteArrayOf())
        return r.copy(signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key.private); update(Wave2CalibratedVolumeProbe.signedBytes(challenge,r))
        }.sign())
    }
    fun probe(transform: (Wave2CalibratedVolumeProbe.Challenge) -> Wave2CalibratedVolumeProbe.Challenge) =
        Wave2CalibratedVolumeProbe(c,key.public,"host-test-only",-30.0,{ 1000L }, { signed(transform(it)) }, tier2Scope=scope)
    val good = probe { it }
    check(provision.owns(good,c)); check(!provision.owns(good,c,scope.profile.copy(sampleRateHz=96000)))
    check(good.read() != null)
    check(probe { it.copy(tier2Scope=null) }.read() == null)
    check(probe { it.copy(tier2Scope=scope.copy(provisionSha256="0".repeat(64))) }.read() == null)
    check(probe { it.copy(tier2Scope=scope.copy(profile=scope.profile.copy(encoding=21))) }.read() == null)
    good.revoke(); check(!provision.owns(good,c)); check(good.read() == null)
    check(!Wave2Tier2ProductionReleaseGate.approved())
    println("TIER2_PROVISION_CASES=PASS (ephemeral host keys; NOT physical instrument)")
}
