package org.michimusic.mobile.devices.link

import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.MichiDiscoveryStatus
import org.michimusic.core.models.MichiEndpointHint

/**
 * MIM04-04: convergence is by cryptographic identity, never by name, IP, port
 * or interface. Whisker supplies the signed identity; mDNS only locates; a
 * verified `/server/info` promotes a provisional record to SERVER_VERIFIED.
 */
sealed interface MichiIdentityVerification {
    data class Verified(
        val michiId: String,
        val serverId: String = "",
        val serverBootId: String = "",
        val homeId: String = "",
        val name: String = "",
        val service: String = "",
        val apiVersion: String = "",
        val roles: List<String> = emptyList(),
        val features: Map<String, Boolean> = emptyMap(),
        val receiverId: String = "",
        val deviceType: String? = null,
        val serverReady: Boolean? = null,
        val tlsReady: Boolean? = null,
        val tlsPort: Int? = null,
        val deploymentPlatform: String? = null,
        val discoveryStatus: MichiDiscoveryStatus? = null,
        val possessionProven: Boolean = false,
    ) : MichiIdentityVerification

    data class Mismatch(val michiId: String, val reason: String) : MichiIdentityVerification
}

object MichiDiscoveryConvergence {
    const val TTL_MS = 90_000L

    /**
     * Legacy/entity-map overload. MIM06-01 callers must prefer the
     * per-observation overload below so evidence is not reused across endpoints.
     */
    fun converge(
        whisker: List<DiscoveredPeer>,
        mdns: List<DiscoveredPeer>,
        verified: Map<String, MichiIdentityVerification>,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = TTL_MS,
    ): List<DiscoveredPeer> = converge(
        whisker = whisker,
        mdns = mdns,
        verificationFor = { peer -> verified[peer.michiId] },
        nowMs = nowMs,
        ttlMs = ttlMs,
    )

    fun converge(
        whisker: List<DiscoveredPeer>,
        mdns: List<DiscoveredPeer>,
        verificationFor: (DiscoveredPeer) -> MichiIdentityVerification?,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = TTL_MS,
    ): List<DiscoveredPeer> {
        // Whisker is periodic and expires by TTL. mDNS is event-driven: a live
        // service stays until onServiceLost/stop clears it, not because a 90 s
        // timer elapsed without a repeated resolve.
        val all = whisker.filter { nowMs - it.lastSeenMs in -5_000..ttlMs } + mdns
        val groups = linkedMapOf<String, MutableList<DiscoveredPeer>>()
        all.forEach { peer ->
            val key = when {
                peer.identityTrust == "VERIFIED" && peer.michiId.isNotBlank() -> "id:${peer.michiId}"
                peer.michiId.isNotBlank() -> "hint:${peer.michiId}"
                peer.deviceId.isNotBlank() -> "legacy:${peer.deviceId}"
                else -> "endpoint:${peer.ip}:${peer.port}"
            }
            groups.getOrPut(key) { mutableListOf() }.add(peer)
        }

        // A mDNS hint for an identity already proven by a signed Whisker announce
        // belongs to the same entity even before /server/info completes.
        val signedIds = groups.filterKeys { it.startsWith("id:") }.keys.map { it.removePrefix("id:") }.toSet()
        signedIds.forEach { id ->
            val hint = groups.remove("hint:$id") ?: return@forEach
            groups.getOrPut("id:$id") { mutableListOf() }.addAll(hint)
        }

        return groups.values.mapNotNull { observations ->
            mergeGroup(observations, verificationFor)
        }
            .distinctBy { peer ->
                when {
                    peer.identityTrust == "SERVER_VERIFIED" && peer.michiId.isNotBlank() -> "id:${peer.michiId}"
                    peer.identityTrust == "VERIFIED" && peer.michiId.isNotBlank() -> "id:${peer.michiId}"
                    peer.michiId.isNotBlank() -> "hint:${peer.michiId}"
                    else -> "legacy:${peer.deviceId}:${peer.ip}:${peer.port}"
                }
            }
    }

    private fun mergeGroup(
        observations: List<DiscoveredPeer>,
        verificationFor: (DiscoveredPeer) -> MichiIdentityVerification?,
    ): DiscoveredPeer? {
        if (observations.isEmpty()) return null
        // A verified endpoint owns the entity projection. A different endpoint
        // of the same identity remains a locator until its own context is
        // verified; it never inherits this verification.
        val verifiedObservation = observations.firstOrNull {
            verificationFor(it) is MichiIdentityVerification.Verified
        }
        val signed = observations.firstOrNull {
            it.identityTrust == "VERIFIED" && it.michiId.isNotBlank()
        }
        val base = verifiedObservation
            ?: signed
            ?: observations.firstOrNull { it.discoverySource == "whisker" }
            ?: observations.first()
        val michiId = base.michiId.ifBlank {
            observations.firstOrNull { it.michiId.isNotBlank() }?.michiId.orEmpty()
        }
        val endpoints = observations.flatMap { peer ->
            listOf(
                MichiEndpointHint(
                    host = peer.ip,
                    port = peer.port,
                    transport = peer.transport,
                    source = peer.discoverySource,
                    lastSeenMs = peer.lastSeenMs,
                ),
            ) + peer.endpoints
        }.distinctBy { "${it.host}:${it.port}:${it.transport}:${it.source}" }
            .sortedWith(compareByDescending<MichiEndpointHint> { it.source == "whisker" }
                .thenByDescending { it.lastSeenMs })

        val verification = verifiedObservation?.let(verificationFor)
            ?: observations.asSequence()
                .mapNotNull(verificationFor)
                .firstOrNull { it is MichiIdentityVerification.Mismatch }
        val sources = observations.map { it.discoverySource }.distinct()
        return when (verification) {
            is MichiIdentityVerification.Verified -> base.copy(
                alias = verification.name.ifBlank { base.alias },
                michiId = verification.michiId,
                identityTrust = "SERVER_VERIFIED",
                service = verification.service.ifBlank { base.service },
                deviceType = verification.deviceType?.takeIf { it.isNotBlank() }
                    ?: verification.service.ifBlank { base.deviceType },
                roles = verification.roles,
                advertisedFeatures = verification.features,
                michiHomeId = verification.homeId.ifBlank { base.michiHomeId },
                verifiedHomeId = verification.homeId,
                serverId = verification.serverId,
                serverBootId = verification.serverBootId,
                receiverId = verification.receiverId,
                apiVersion = verification.apiVersion.ifBlank { base.apiVersion },
                discoverySource = sources.joinToString("+"),
                endpoints = endpoints,
                possessionProven = verification.possessionProven,
                serverReady = verification.serverReady,
                serverTlsReady = verification.tlsReady,
                serverTlsPort = verification.tlsPort,
                deploymentPlatform = verification.deploymentPlatform,
                discoveryStatus = verification.discoveryStatus,
            )
            is MichiIdentityVerification.Mismatch -> base.copy(
                identityTrust = "IDENTITY_MISMATCH",
                michiId = verification.michiId,
                roles = emptyList(),
                advertisedFeatures = emptyMap(),
                discoverySource = sources.joinToString("+"),
                endpoints = endpoints,
            )
            null -> base.copy(
                // mDNS alone is never more than a locator. A signed Whisker
                // observation keeps its identity-only VERIFIED level.
                identityTrust = when {
                    base.identityTrust == "VERIFIED" -> "VERIFIED"
                    michiId.isNotBlank() -> "PROVISIONAL"
                    else -> "UNTRUSTED"
                },
                michiId = michiId,
                roles = emptyList(),
                advertisedFeatures = emptyMap(),
                discoverySource = sources.joinToString("+"),
                endpoints = endpoints,
            )
        }
    }
}
