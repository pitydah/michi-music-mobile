package org.michimusic.link.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

@Serializable
data class ServerInfoDto(
    val service: String = "",
    val name: String = "",
    @SerialName("server_id") val serverId: String = "",
    @SerialName("server_boot_id") val serverBootId: String = "",
    @SerialName("michi_home_id") val michiHomeId: String = "",
    @SerialName("receiver_id") val receiverId: String = "",
    @SerialName("device_type") val deviceType: String? = null,
    val ready: Boolean? = null,
    @SerialName("tls_ready") val tlsReady: Boolean? = null,
    @SerialName("tls_port") val tlsPort: Int? = null,
    @SerialName("deployment_platform") val deploymentPlatform: String? = null,
    val commit: String? = null,
    val discovery: ServerDiscoverySummaryDto? = null,
    val server: String = "",
    @SerialName("server_alias") val serverAlias: String = "",
    @SerialName("server_device_id") val serverDeviceId: String = "",
    @SerialName("michi_link_version") val michiLinkVersion: String = "",
    val version: String = "1.0",
    @SerialName("api_version") val apiVersion: String = "",
    val roles: List<String> = emptyList(),
    val features: Map<String, JsonElement>? = null,
    @SerialName("identity_scheme") val identityScheme: String? = null,
    @SerialName("michi_id") val michiId: String? = null,
    @SerialName("public_key") val publicKey: String? = null,
    val auth: AuthInfoDto? = null,
    val audio: AudioCapabilitiesDto? = null,
) {
    val effectiveServerId: String get() = serverId.ifEmpty { serverDeviceId.ifEmpty { server } }
    val effectiveName: String get() = name.ifEmpty { serverAlias.ifEmpty { server } }
    val effectiveAuthStrategy: PairingStrategy get() {
        val s = auth?.strategy ?: return PairingStrategy.LEGACY
        return when (s.uppercase()) {
            "PLAYER_PASSWORD", "PASSWORD" -> PairingStrategy.PLAYER_PASSWORD
            "SERVER_CODE", "CODE", "PIN" -> PairingStrategy.SERVER_CODE
            "RECEIVER_BUTTON" -> PairingStrategy.RECEIVER_BUTTON
            "ED25519_CHALLENGE" -> PairingStrategy.ED25519_CHALLENGE
            "HOME_MEMBERSHIP" -> PairingStrategy.HOME_MEMBERSHIP
            else -> PairingStrategy.LEGACY
        }
    }
    val effectiveTokenRefresh: Boolean get() {
        if (auth?.tokenRefresh == true) return true
        val f = features ?: return false
        val tr = f["token_refresh"]
        return tr?.let { parseBool(it) } ?: false
    }
    /**
     * MIM-03: `null` means the server did not send a features field (historical
     * cache may be kept); an empty list means the server explicitly declared no
     * features and the cache must be cleared. Never collapse these two cases.
     */
    val verifiedFeatures: List<String>?
        get() = features
            ?.filter { (key, value) ->
                // KR-17: only a real JSON boolean can verify a canonical
                // capability. Legacy string tolerance stays confined to
                // `effectiveTokenRefresh`; a quoted "true" must never enter
                // the effective feature set through a cache or fallback.
                val primitive = value as? JsonPrimitive
                primitive != null && !primitive.isString && primitive.booleanOrNull == true
            }
            ?.keys
            ?.toList()

    val effectiveFeatures: List<String> get() = verifiedFeatures.orEmpty()

    /**
     * MP03: a tri-state reading of one advertised feature. A missing key is not
     * a `false` declaration, and a malformed value must not be guessed.
     */
    fun featureDeclaration(key: String): FeatureDeclaration {
        val element = features?.get(key) ?: return FeatureDeclaration.ABSENT
        val primitive = element as? JsonPrimitive ?: return FeatureDeclaration.INVALID
        // KR-17: the canonical capability contract is a JSON boolean. A string
        // "true"/"false" is legacy metadata, not a canonical declaration, and
        // must be a contract mismatch instead of silently enabling a feature.
        if (primitive.isString) return FeatureDeclaration.INVALID
        val declared = primitive.booleanOrNull ?: return FeatureDeclaration.INVALID
        return if (declared) FeatureDeclaration.ENABLED else FeatureDeclaration.DISABLED
    }
}

/** Whether a feature key was absent, explicitly enabled/disabled, or malformed. */
enum class FeatureDeclaration { ABSENT, ENABLED, DISABLED, INVALID }

@Serializable
data class ServerDiscoverySummaryDto(
    @SerialName("whisker_enabled") val whiskerEnabled: Boolean? = null,
    @SerialName("mdns_enabled") val mdnsEnabled: Boolean? = null,
    @SerialName("multicast_group") val multicastGroup: String? = null,
    @SerialName("multicast_port") val multicastPort: Int? = null,
    @SerialName("mdns_service_type") val mdnsServiceType: String? = null,
)

@Serializable
data class AuthInfoDto(
    val strategy: String = "",
    val required: Boolean = true,
    @SerialName("token_refresh") val tokenRefresh: Boolean = false,
    @SerialName("auth_methods") val authMethods: List<String> = emptyList(),
    @SerialName("requires_pairing") val requiresPairing: Boolean = true,
)

private fun parseBool(el: JsonElement): Boolean {
    val primitive = el as? JsonPrimitive ?: return false
    primitive.booleanOrNull?.let { return it }
    return when (primitive.contentOrNull?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> false
    }
}

@Serializable
data class AudioCapabilitiesDto(
    val transports: List<String> = emptyList(),
    val codecs: List<String> = emptyList(),
    @SerialName("sample_rates") val sampleRates: List<Int> = emptyList(),
    @SerialName("bit_depths") val bitDepths: List<Int> = emptyList(),
    val channels: List<Int> = emptyList(),
    @SerialName("packet_ms") val packetMs: List<Int> = emptyList(),
    @SerialName("payload_types") val payloadTypes: List<Int> = emptyList(),
    @SerialName("buffer_ms_min") val bufferMsMin: Int? = null,
    @SerialName("buffer_ms_max") val bufferMsMax: Int? = null,
)
