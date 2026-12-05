package org.michimusic.mobile.sync

import org.michimusic.link.dto.PairingStrategy

/**
 * Decides whether a non-Home Micro Server may attempt the canonical R1.7.3
 * `POST /api/v1/pair/start` flow.
 *
 * The definitive R1.7.3.2 server exposes this route publicly, but its
 * `/server/info` payload has no dedicated `pair_start` capability flag. The
 * frozen contract evidence is: `service=michi-micro-server`, `api_version=v1`
 * and `auth.strategy=SERVER_CODE`. A server that does not implement the route
 * fails at runtime and the UI keeps the legacy admin QR available; this policy
 * never starts a session by itself.
 */
internal object ServerPinCapabilityPolicy {
    fun canAttemptCanonicalStart(
        service: String,
        strategy: PairingStrategy,
        apiVersion: String,
    ): Boolean =
        service.equals("michi-micro-server", ignoreCase = true) &&
            strategy == PairingStrategy.SERVER_CODE &&
            apiVersion.equals("v1", ignoreCase = true)
}
