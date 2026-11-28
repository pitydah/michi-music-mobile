package org.michimusic.core.models

/**
 * MIM-03: availability, identity, Home authorization, authentication and
 * capabilities are orthogonal facts. A peer being reachable, or announcing a
 * signed identity, never implies that it is authorized for a Home operation.
 */
enum class DeviceAvailability {
    UNKNOWN,
    DISCOVERED,
    REACHABLE,
    OFFLINE,
}

/**
 * MIM05-04: how identity was established. A public `/server/info` whose
 * public_key hashes to michi_id is self-consistent, not proof of private-key
 * possession.
 */
enum class DeviceIdentityEvidence {
    NONE,
    ANNOUNCED,
    SELF_CONSISTENT,
    SIGNED_ANNOUNCE,
    LEGACY_PAIRED,
    POSSESSION_PROVEN,
    HOME_MEMBERSHIP,
}

enum class DeviceAuthorization {
    NONE,
    DISCOVERED_IDENTITY,
    LEGACY_PAIRED,
    HOME_ENROLLED,
    HOME_AUTHENTICATED,
    REVOKED,
}

data class DeviceAccessState(
    val availability: DeviceAvailability = DeviceAvailability.UNKNOWN,
    val identityVerified: Boolean = false,
    val identityEvidence: DeviceIdentityEvidence = DeviceIdentityEvidence.NONE,
    val homeAuthorized: Boolean = false,
    val authenticated: Boolean = false,
    val capabilitiesVerified: Boolean = false,
    val authorization: DeviceAuthorization = DeviceAuthorization.NONE,
)
