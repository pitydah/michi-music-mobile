package org.michimusic.link.presence

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.michimusic.link.identity.MichiSigner
import java.util.Base64
import java.util.TreeMap

/**
 * ML-006 / R1.7.1: signed serverless Mobile presence over Whisker.
 *
 * Mobile never invents an HTTP endpoint. A `serverless_client` datagram omits
 * `host`/`port` entirely and proves only LAN Ed25519 key possession; it never
 * grants Home membership, session authentication, or receiver availability.
 */
object MichiClientPresence {
    const val DOMAIN = "michi-link-client-presence-v1"
    const val MAX_BYTES = 2048
    const val DEFAULT_TTL_SECONDS = 60

    private val json = Json { explicitNulls = false; encodeDefaults = true }
    private val forbiddenCapabilityFragments = listOf(
        "token", "secret", "password", "private_key", "claim",
    )
    private val capabilityKey = Regex("^[a-z][a-z0-9_.-]{0,63}$")
    private val deviceIdPattern = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val versionPattern = Regex("^[A-Za-z0-9._+-]{1,64}$")

    data class Profile(
        val deviceId: String,
        val name: String,
        val version: String,
        val generation: Long,
        val capabilities: Map<String, Boolean> = mapOf(
            "aircat_client" to true,
            "foreground_only" to true,
            "remote_control" to true,
        ),
    )

    data class Signed(
        val canonicalPayload: String,
        val signature: String,
        val wireJson: String,
    )

    /** Validation before anything is signed or put on the wire. */
    fun refusal(profile: Profile): String? = when {
        !deviceIdPattern.matches(profile.deviceId) -> "DEVICE_ID_INVALID"
        profile.name.isBlank() || profile.name.length > 128 -> "NAME_INVALID"
        !versionPattern.matches(profile.version) -> "VERSION_INVALID"
        profile.generation < 1L -> "PRESENCE_GENERATION_INVALID"
        profile.capabilities.isEmpty() || profile.capabilities.size > 32 ->
            "CAPABILITIES_SIZE_INVALID"
        profile.capabilities.keys.any { !capabilityKey.matches(it) } ->
            "CAPABILITY_KEY_INVALID"
        profile.capabilities.keys.any { key ->
            forbiddenCapabilityFragments.any { key.contains(it, ignoreCase = true) }
        } -> "CAPABILITY_SECRET_FORBIDDEN"
        else -> null
    }

    /**
     * Canonical payload exactly:
     * `michi-link-client-presence-v1\n` + compact sorted JSON without signature.
     */
    fun canonicalPayload(
        profile: Profile,
        signer: MichiSigner,
        timestampMs: Long,
        nonce: String,
    ): String {
        require(refusal(profile) == null) { refusal(profile) ?: "PRESENCE_INVALID" }
        require(timestampMs >= 0L) { "TIMESTAMP_INVALID" }
        require(nonce.length in 22..64 &&
            nonce.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "NONCE_INVALID" }
        return "$DOMAIN\n${canonicalJson(profile, signer, timestampMs, nonce)}"
    }

    fun buildSigned(
        profile: Profile,
        signer: MichiSigner,
        timestampMs: Long,
        nonce: String,
    ): Signed {
        val canonical = canonicalPayload(profile, signer, timestampMs, nonce)
        val signature = signer.signCanonicalPayload(canonical.toByteArray(Charsets.UTF_8))
        require(signature.length == 86) { "SIGNATURE_INVALID" }
        val body = json.parseToJsonElement(canonical.substringAfter('\n'))
            .let { it as JsonObject }
        val wire = JsonObject(
            body.toMutableMap().apply {
                this["signature"] = JsonPrimitive(signature)
            }.toSortedMap(),
        )
        return Signed(canonical, signature, json.encodeToString(JsonObject.serializer(), wire))
    }

    fun nonce(random: ByteArray = ByteArray(16).also {
        java.security.SecureRandom().nextBytes(it)
    }): String = Base64.getUrlEncoder().withoutPadding().encodeToString(random)

    private fun canonicalJson(
        profile: Profile,
        signer: MichiSigner,
        timestampMs: Long,
        nonce: String,
    ): String {
        val fields = TreeMap<String, kotlinx.serialization.json.JsonElement>()
        fields["api_version"] = JsonPrimitive("v1")
        fields["capabilities"] = canonicalCapabilities(profile)
        fields["device_id"] = JsonPrimitive(profile.deviceId)
        fields["device_type"] = JsonPrimitive("mobile")
        fields["identity_scheme"] = JsonPrimitive("ed25519-blake3-v1")
        fields["michi_id"] = JsonPrimitive(signer.michiId)
        fields["name"] = JsonPrimitive(profile.name)
        fields["nonce"] = JsonPrimitive(nonce)
        fields["presence_generation"] = JsonPrimitive(profile.generation)
        fields["presence_mode"] = JsonPrimitive("serverless_client")
        fields["public_key"] = JsonPrimitive(signer.publicKeyBase64Url)
        fields["roles"] = kotlinx.serialization.json.JsonArray(
            listOf("mobile_player", "remote_controller", "sync_client")
                .map { JsonPrimitive(it) },
        )
        fields["service"] = JsonPrimitive("michi-mobile")
        fields["timestamp_ms"] = JsonPrimitive(timestampMs)
        fields["ttl_seconds"] = JsonPrimitive(DEFAULT_TTL_SECONDS)
        fields["type"] = JsonPrimitive("client_presence")
        fields["version"] = JsonPrimitive(profile.version)
        return json.encodeToString(JsonObject.serializer(), JsonObject(fields))
    }

    private fun canonicalCapabilities(profile: Profile): JsonObject = JsonObject(
        profile.capabilities.toSortedMap().mapValues { JsonPrimitive(it.value) },
    )
}
