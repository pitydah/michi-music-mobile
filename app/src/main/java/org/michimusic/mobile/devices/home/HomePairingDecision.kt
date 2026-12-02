package org.michimusic.mobile.devices.home

/**
 * M71-02: Home is a durable membership, not a QR prompt. Once an anchor and a
 * membership exist, Mobile must try the live session before asking for another
 * enrollment QR. A verified lease is not enough by itself: the caller must also
 * prove a protected operation before publishing CONNECTED.
 */
enum class HomePairingRoute {
    HOME_ENROLLMENT_QR,
    HOME_SESSION_REUSE,
    HOME_SESSION_RETRY,
    HOME_MEMBERSHIP_REVOKED,
}

fun decideHomePairingRoute(
    hasAnchor: Boolean,
    hasMembership: Boolean,
    revoked: Boolean,
    protectedOperationVerified: Boolean,
): HomePairingRoute = when {
    revoked -> HomePairingRoute.HOME_MEMBERSHIP_REVOKED
    !hasAnchor || !hasMembership -> HomePairingRoute.HOME_ENROLLMENT_QR
    protectedOperationVerified -> HomePairingRoute.HOME_SESSION_REUSE
    else -> HomePairingRoute.HOME_SESSION_RETRY
}
