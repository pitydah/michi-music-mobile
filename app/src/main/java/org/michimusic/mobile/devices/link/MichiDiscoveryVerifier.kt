package org.michimusic.mobile.devices.link

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.link.LinkClient
import org.michimusic.link.dto.ServerInfoDto
import org.michimusic.link.identity.ServerIdentityPolicy

/**
 * MIM04-04: a discovery observation becomes trusted capabilities only after
 * the public `/api/v1/server/info` proves the claimed identity. This verifier
 * never sends a token, never uses a Home lease and never pins TLS.
 */
internal class MichiDiscoveryVerifier {
    suspend fun verify(peer: DiscoveredPeer): MichiIdentityVerification? = withContext(Dispatchers.IO) {
        if (peer.michiId.isBlank() || peer.ip.isBlank()) return@withContext null
        val scheme = if (peer.transport.equals("https", true)) "https" else "http"
        val client = runCatching {
            LinkClient(
                baseUrl = "$scheme://${formatHost(peer.ip)}:${peer.port}",
                clientDeviceId = "",
            )
        }.getOrNull() ?: return@withContext null
        try {
            val infoResult = client.getServerInfo()
            val info = infoResult.getOrNull() ?: return@withContext null
            // R1.6 diagnostics are public and optional: an R1.5 server simply
            // lacks the endpoint, which is not an identity failure.
            val status = client.getDiscoveryStatus().getOrNull()
            val proofAdvertised = info.verifiedFeatures.orEmpty()
                .contains("endpoint_identity_proof_v1")
            val proof = if (proofAdvertised) {
                client.requestEndpointIdentityProof(
                    expectedMichiId = info.michiId.orEmpty(),
                    expectedPublicKey = info.publicKey.orEmpty(),
                    expectedServerBootId = info.serverBootId,
                ).getOrNull()
            } else null
            if (proofAdvertised && proof == null) {
                return@withContext MichiIdentityVerification.Mismatch(
                    peer.michiId, "ENDPOINT_PROOF_FAILED",
                )
            }
            inspect(peer, info, status, proof != null)
        } finally {
            runCatching { client.close() }
        }
    }

    private fun inspect(
        peer: DiscoveredPeer,
        info: ServerInfoDto,
        status: org.michimusic.core.models.MichiDiscoveryStatus?,
        possessionProven: Boolean,
    ): MichiIdentityVerification {
        if (info.identityScheme != ServerIdentityPolicy.SCHEME) {
            return MichiIdentityVerification.Mismatch(peer.michiId, "IDENTITY_SCHEME_REQUIRED")
        }
        if (info.publicKey.isNullOrBlank()) {
            return MichiIdentityVerification.Mismatch(peer.michiId, "PUBLIC_KEY_REQUIRED")
        }
        val refusal = ServerIdentityPolicy.refusal(info)
        if (refusal != null) {
            return MichiIdentityVerification.Mismatch(peer.michiId, refusal)
        }
        val actualId = info.michiId.orEmpty()
        if (actualId != peer.michiId) {
            return MichiIdentityVerification.Mismatch(peer.michiId, "MICHI_ID_MISMATCH")
        }
        if (peer.michiHomeId.isNotBlank() && info.michiHomeId.isNotBlank() &&
            peer.michiHomeId != info.michiHomeId
        ) {
            return MichiIdentityVerification.Mismatch(peer.michiId, "HOME_ID_MISMATCH")
        }
        return MichiIdentityVerification.Verified(
            michiId = actualId,
            serverId = info.effectiveServerId,
            serverBootId = info.serverBootId,
            homeId = info.michiHomeId,
            name = info.effectiveName,
            service = info.service,
            apiVersion = info.apiVersion,
            roles = info.roles,
            features = info.verifiedFeatures.orEmpty().associateWith { true },
            receiverId = extractReceiverId(info),
            deviceType = info.deviceType,
            serverReady = info.ready ?: status?.ready,
            tlsReady = info.tlsReady ?: status?.tlsReady,
            tlsPort = info.tlsPort ?: status?.tlsPort,
            deploymentPlatform = info.deploymentPlatform ?: status?.deploymentPlatform,
            discoveryStatus = status,
            possessionProven = possessionProven,
        )
    }

    private fun extractReceiverId(info: ServerInfoDto): String = info.receiverId

    private fun formatHost(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
}
