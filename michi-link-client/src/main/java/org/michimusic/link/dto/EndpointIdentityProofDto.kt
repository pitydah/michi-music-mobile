package org.michimusic.link.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** R1.7 public endpoint proof-of-possession request. */
@Serializable
data class EndpointIdentityProofRequest(
    @SerialName("client_nonce") val clientNonce: String,
)

@Serializable
data class EndpointIdentityProofResponse(
    @SerialName("identity_scheme") val identityScheme: String = "",
    @SerialName("proof_domain") val proofDomain: String = "",
    @SerialName("michi_id") val michiId: String = "",
    @SerialName("public_key") val publicKey: String = "",
    @SerialName("server_boot_id") val serverBootId: String = "",
    @SerialName("client_nonce") val clientNonce: String = "",
    @SerialName("issued_at_ms") val issuedAtMs: Long = 0L,
    val signature: String = "",
)
