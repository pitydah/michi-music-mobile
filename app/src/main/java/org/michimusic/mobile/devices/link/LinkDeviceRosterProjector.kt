package org.michimusic.mobile.devices.link

import java.net.URI
import org.michimusic.core.models.DeviceAccessState
import org.michimusic.core.models.DeviceAuthorization
import org.michimusic.core.models.DeviceIdentityEvidence
import org.michimusic.core.models.DeviceAvailability
import org.michimusic.core.models.DiscoveredPeer
import org.michimusic.core.models.SyncConnectionState
import org.michimusic.core.models.UnifiedDevice
import org.michimusic.core.devices.AirCatCapabilityPolicy
import org.michimusic.link.PairedDeviceRead
import org.michimusic.link.PairedDeviceRegistry

/** Pure roster projection with no sockets, pairing or credential exposure. */
internal class LinkDeviceRosterProjector(
    private val registry: PairedDeviceRegistry,
    private val homeAuthorized: (sourceMichiId: String) -> Boolean = { false },
    private val homeAuthenticated: (sourceMichiId: String) -> Boolean = { false },
) {
    fun project(
        peers: List<DiscoveredPeer>,
        connectionStates: Map<String, SyncConnectionState>,
    ): List<UnifiedDevice> {
        // KR-20: a corrupt/unreadable registry is not an empty registry. Use
        // the typed read; when it fails, keep the last confirmed snapshot and
        // never append discovered peers as "unpaired" (that would invite a
        // destructive re-pairing while credentials may still exist).
        val registered = registry.getAllDevices()
        // KR-20: getAllDevices() refreshes the typed read state. A corrupt or
        // unreadable registry may still return the last confirmed snapshot; it
        // must never be treated as "no devices" or the discovered peers would
        // be offered as new pairings.
        val registryRead = runCatching { registry.readState.value }.getOrNull()
        val unified = mutableListOf<UnifiedDevice>()

        registered.forEach { reg ->
            val previousEndpoint = runCatching { URI(reg.lastUrl) }.getOrNull()
            val hostFromUrl = previousEndpoint?.host.orEmpty()
            val portFromUrl = previousEndpoint?.port?.takeIf { it in 1..65535 } ?: 8400
            // A32: even a signed announce is a PRESENCE hint, not a proof that
            // its datagram origin controls the currently pinned HTTPS endpoint.
            // Never route an already enrolled device to a new IP/port solely
            // because UDP was relayed or replayed within the announce window.
            // A31: even a matching legacy device_id or IP is only a discovery
            // hint. Never let an unsigned UDP announcement rewrite a paired
            // device's cached name or endpoint. Ed25519 identity MUST match
            // the immutable Michi ID pinned during enrolment.
            val pinnedId = reg.effectiveMichiId
            val dPeer = peers.firstOrNull { candidate ->
                pinnedId.isNotBlank() &&
                    candidate.identityTrust in setOf("VERIFIED", "SERVER_VERIFIED") &&
                    candidate.michiId == pinnedId
            }
            val verifiedPeer = dPeer?.takeIf { it.identityTrust == "SERVER_VERIFIED" }
            unified.add(
                UnifiedDevice(
                    id = reg.deviceId,
                    canonicalMichiId = pinnedId.takeIf { it.isNotBlank() },
                    discoveryTrust = dPeer?.identityTrust.orEmpty(),
                    discoverySources = dPeer?.discoverySource?.split('+')?.filter { it.isNotBlank() }.orEmpty(),
                    endpoints = dPeer?.endpoints.orEmpty(),
                    lastSeenMs = dPeer?.lastSeenMs ?: 0L,
                    serverTlsReady = dPeer?.serverTlsReady,
                    serverTlsPort = dPeer?.serverTlsPort,
                    serverReady = dPeer?.serverReady,
                    deploymentPlatform = dPeer?.deploymentPlatform,
                    discoveryStatus = dPeer?.discoveryStatus,
                    name = dPeer?.alias ?: reg.deviceName,
                    ip = hostFromUrl,
                    port = portFromUrl,
                    connectionState = connectionStates[reg.deviceId]
                        ?: if (dPeer != null) SyncConnectionState.DISCONNECTED else SyncConnectionState.OFFLINE,
                    isPaired = true,
                    deviceType = verifiedPeer?.deviceType?.takeIf { it.isNotBlank() }
                        ?: reg.serviceType.ifBlank { dPeer?.deviceType?.takeIf { it.isNotBlank() } ?: "unknown" },
                    roles = verifiedPeer?.roles?.ifEmpty { reg.roles } ?: reg.roles,
                    features = (
                        (verifiedPeer?.advertisedFeatures?.filterValues { it }?.keys?.toList()
                            ?: reg.features) +
                            (verifiedPeer?.advertisedFeatures?.filterValues { it }?.keys
                                ?: AirCatCapabilityPolicy.enabledFeatureKeys(reg.featuresMap))
                        ).distinct(),
                    isRevoked = reg.isRevoked,
                    accessState = registeredAccess(
                        reg.effectiveMichiId,
                        reg.isRevoked,
                        connectionStates[reg.deviceId],
                        verifiedPeer != null || reg.featuresMap.isNotEmpty(),
                        signed = verifiedPeer?.discoverySource?.contains("whisker") == true,
                    ),
                )
            )
        }
        if (registryRead is PairedDeviceRead.Corrupt ||
            registryRead is PairedDeviceRead.Unavailable
        ) {
            return unified
        }

        peers.filter { candidate ->
            // A matching verified Michi ID is authoritative for the roster
            // even when a firmware migration changes its legacy device_id.
            // A mismatching Michi ID is never silently associated by IP.
            // UI deduplication below still avoids two equal display IDs.
            registered.none { reg ->
                val pinnedId = reg.effectiveMichiId
                pinnedId.isNotBlank() &&
                    candidate.identityTrust in setOf("VERIFIED", "SERVER_VERIFIED") &&
                    candidate.michiId == pinnedId
            }
        }.forEach { peer ->
            val identityProven = peer.identityTrust in setOf("VERIFIED", "SERVER_VERIFIED") &&
                peer.michiId.isNotBlank()
            val capabilitiesProven = peer.identityTrust == "SERVER_VERIFIED" &&
                peer.michiId.isNotBlank()
            val deviceId = peer.michiId.ifBlank { peer.deviceId.ifBlank { "${peer.ip}:${peer.port}" } }
            unified.add(
                UnifiedDevice(
                    id = deviceId,
                    canonicalMichiId = peer.michiId.takeIf { identityProven },
                    discoveryTrust = peer.identityTrust,
                    discoverySources = peer.discoverySource.split('+').filter { it.isNotBlank() },
                    endpoints = peer.endpoints,
                    lastSeenMs = peer.lastSeenMs,
                    serverTlsReady = peer.serverTlsReady,
                    serverTlsPort = peer.serverTlsPort,
                    serverReady = peer.serverReady,
                    deploymentPlatform = peer.deploymentPlatform,
                    discoveryStatus = peer.discoveryStatus,
                    name = peer.alias,
                    ip = peer.ip,
                    port = peer.port,
                    connectionState = SyncConnectionState.DISCONNECTED,
                    isPaired = false,
                    deviceType = peer.deviceType,
                    // Discovery never assigns functional capabilities. Only a
                    // verified /server/info payload can populate roles/features.
                    roles = if (capabilitiesProven) peer.roles else emptyList(),
                    features = if (capabilitiesProven) {
                        (peer.advertisedFeatures.filterValues { it }.keys.toList() +
                            peer.advertisedFeatures.filterValues { it }.keys).distinct()
                    } else emptyList(),
                    accessState = DeviceAccessState(
                        availability = DeviceAvailability.DISCOVERED,
                        identityVerified = identityProven,
                        identityEvidence = when {
                            capabilitiesProven && peer.discoverySource.contains("whisker") ->
                                DeviceIdentityEvidence.SIGNED_ANNOUNCE
                            capabilitiesProven -> DeviceIdentityEvidence.SELF_CONSISTENT
                            identityProven -> DeviceIdentityEvidence.SIGNED_ANNOUNCE
                            peer.michiId.isNotBlank() -> DeviceIdentityEvidence.ANNOUNCED
                            else -> DeviceIdentityEvidence.NONE
                        },
                        capabilitiesVerified = capabilitiesProven,
                        authorization = if (identityProven) {
                            DeviceAuthorization.DISCOVERED_IDENTITY
                        } else {
                            DeviceAuthorization.NONE
                        },
                    ),
                )
            )
        }
        return unified.distinctBy { it.id }
    }

    private fun registeredAccess(
        sourceMichiId: String,
        revoked: Boolean,
        connection: SyncConnectionState?,
        capabilitiesVerified: Boolean,
        signed: Boolean,
    ): DeviceAccessState {
        val availability = when (connection) {
            SyncConnectionState.CONNECTED,
            SyncConnectionState.CONNECTING,
            SyncConnectionState.PAIRING,
            SyncConnectionState.PAIRING_REQUIRED,
            SyncConnectionState.PAIRED,
            -> DeviceAvailability.REACHABLE
            SyncConnectionState.OFFLINE,
            SyncConnectionState.DISCONNECTED,
            SyncConnectionState.DISCOVERING,
            -> DeviceAvailability.OFFLINE
            SyncConnectionState.ERROR,
            SyncConnectionState.AUTH_ERROR,
            SyncConnectionState.UNAUTHORIZED,
            SyncConnectionState.REVOKED,
            null,
            -> DeviceAvailability.UNKNOWN
        }
        val home = sourceMichiId.isNotBlank() && homeAuthorized(sourceMichiId)
        val authenticated = !revoked && sourceMichiId.isNotBlank() && home &&
            homeAuthenticated(sourceMichiId)
        val legacyAuthenticated = !revoked && !home &&
            connection == SyncConnectionState.CONNECTED
        val authorization = when {
            revoked -> DeviceAuthorization.REVOKED
            home && authenticated -> DeviceAuthorization.HOME_AUTHENTICATED
            home -> DeviceAuthorization.HOME_ENROLLED
            legacyAuthenticated || connection == SyncConnectionState.PAIRED ->
                DeviceAuthorization.LEGACY_PAIRED
            else -> DeviceAuthorization.NONE
        }
        return DeviceAccessState(
            availability = availability,
            identityVerified = sourceMichiId.isNotBlank(),
            identityEvidence = when {
                revoked -> DeviceIdentityEvidence.NONE
                home && authenticated -> DeviceIdentityEvidence.HOME_MEMBERSHIP
                home -> DeviceIdentityEvidence.SELF_CONSISTENT
                signed -> DeviceIdentityEvidence.SIGNED_ANNOUNCE
                sourceMichiId.isNotBlank() -> DeviceIdentityEvidence.LEGACY_PAIRED
                else -> DeviceIdentityEvidence.NONE
            },
            homeAuthorized = home,
            authenticated = authenticated || legacyAuthenticated,
            capabilitiesVerified = capabilitiesVerified,
            authorization = authorization,
        )
    }
}
