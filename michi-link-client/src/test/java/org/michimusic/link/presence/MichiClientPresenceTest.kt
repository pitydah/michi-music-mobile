package org.michimusic.link.presence

import java.util.Base64
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.home.MichiIdentityHash
import org.michimusic.link.identity.MichiSigner

/** ML-006 golden vector and fail-closed profile validation. */
class MichiClientPresenceTest {
    private val seed = ByteArray(32) { 0x44 }
    private val signer = object : MichiSigner {
        private val key = Ed25519PrivateKeyParameters(seed, 0)
        private val public = Ed25519PublicKeyParameters(key.generatePublicKey().encoded, 0)
        override val publicKeyBase64Url: String = base64(public.encoded)
        override val michiId: String = MichiIdentityHash.deriveMichiId(publicKeyBase64Url)!!
        override fun signCanonicalPayload(payload: ByteArray): String {
            val signer = Ed25519Signer()
            signer.init(true, key)
            signer.update(payload, 0, payload.size)
            return base64(signer.generateSignature())
        }
    }
    private val profile = MichiClientPresence.Profile(
        deviceId = "michi-mobile-golden-01",
        name = "Michi Mobile Golden",
        version = "1.7.1",
        generation = 1,
    )
    private val timestamp = 1785974884586L
    private val nonce = "ml006_golden_nonce_0123456789"

    private fun base64(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    @Test
    fun `golden serverless mobile canonical payload and signature are byte exact`() {
        val signed = MichiClientPresence.buildSigned(profile, signer, timestamp, nonce)
        val expected = "michi-link-client-presence-v1\n" +
            """{"api_version":"v1","capabilities":{"aircat_client":true,"foreground_only":true,"remote_control":true},"device_id":"michi-mobile-golden-01","device_type":"mobile","identity_scheme":"ed25519-blake3-v1","michi_id":"jCUTmBb2qirL6vfLttK-fcO2LDnlxaa3RAdunE3_tVI","name":"Michi Mobile Golden","nonce":"ml006_golden_nonce_0123456789","presence_generation":1,"presence_mode":"serverless_client","public_key":"11l5O7wTooGagnx2rbb7qKSa7gB_SfLQmS2ZuCWtLEg","roles":["mobile_player","remote_controller","sync_client"],"service":"michi-mobile","timestamp_ms":1785974884586,"ttl_seconds":60,"type":"client_presence","version":"1.7.1"}"""
        assertEquals(expected, signed.canonicalPayload)
        assertEquals(
            "GjS-n023H7pYlon-eeZxN-UP9OtW9LmwvYn0pPUtnXeBMAitKvxj9Y2t-cCJta-9J-4-3oLHJxLN2v90jZvaDg",
            signed.signature,
        )
        assertTrue(signed.wireJson.contains("\"presence_mode\":\"serverless_client\""))
        assertTrue(signed.wireJson.contains("\"signature\":\"${signed.signature}\""))
        assertFalse(signed.wireJson.contains("\"host\""))
        assertFalse(signed.wireJson.contains("\"port\""))
        assertFalse(signed.wireJson.contains("audio_receiver"))
        assertFalse(signed.wireJson.contains("reachable"))
    }

    @Test
    fun `serverless profile cannot claim an endpoint or receiver role`() {
        val badGeneration = profile.copy(generation = 0)
        assertEquals("PRESENCE_GENERATION_INVALID", MichiClientPresence.refusal(badGeneration))

        val secret = profile.copy(
            capabilities = mapOf("session_token" to true),
        )
        assertEquals("CAPABILITY_SECRET_FORBIDDEN", MichiClientPresence.refusal(secret))

        val empty = profile.copy(capabilities = emptyMap())
        assertEquals("CAPABILITIES_SIZE_INVALID", MichiClientPresence.refusal(empty))

        val invalidId = profile.copy(deviceId = "bad id with spaces")
        assertEquals("DEVICE_ID_INVALID", MichiClientPresence.refusal(invalidId))
    }

    @Test
    fun `nonce validation rejects short and non-url-safe values`() {
        assertTrue(runCatching {
            MichiClientPresence.canonicalPayload(profile, signer, timestamp, "short")
        }.isFailure)
        assertTrue(runCatching {
            MichiClientPresence.canonicalPayload(profile, signer, timestamp, "bad nonce with spaces 123")
        }.isFailure)
    }

    @Test
    fun `wire payload stays below the 2048 byte cap`() {
        val signed = MichiClientPresence.buildSigned(profile, signer, timestamp, nonce)
        assertTrue(signed.wireJson.toByteArray(Charsets.UTF_8).size <= MichiClientPresence.MAX_BYTES)
    }
}
