package org.michimusic.mobile.devices.aircat

import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor

/**
 * Local, identity-preserving endpoint update for an already enrolled Home source.
 *
 * This is deliberately narrower than enrollment: the caller must first prove the
 * candidate origin presents the same pinned TLS SPKI and the same `michi_id` and
 * `home_id` through `server/info`. The store then applies the update only if the
 * exact anchor snapshot still matches, so a concurrent revocation or re-enrollment
 * can never be overwritten by stale network evidence.
 */
interface HomeEndpointRebinder {
    fun rebindEndpointIfUnchanged(expected: AirCatHomeAnchor, newPinnedBaseUrl: String): Boolean
}
