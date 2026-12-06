package org.michimusic.mobile.sync

import org.michimusic.link.dto.FeatureDeclaration
import org.michimusic.link.dto.PairingStrategy

/**
 * Explicit capability state for the canonical R1.7.3 `POST /api/v1/pair/start`
 * flow.
 *
 * The frozen R1.7.3.2 server exposes the route publicly, but `/server/info`
 * does not advertise a dedicated pairing-start capability. The service,
 * API version and auth strategy identify a possible candidate only. They are
 * therefore reported as [UNKNOWN], never as a confirmed capability, and the UI
 * may use that uncertainty only for a deliberate, user-selected attempt.
 *
 * [SUPPORTED] and [UNSUPPORTED] are reserved for a future agreed capability
 * flag. This policy never starts a session and never probes the server.
 */
enum class ServerPinCapability {
    SUPPORTED,
    UNKNOWN,
    UNSUPPORTED,
    CONTRACT_MISMATCH;

    /** UNKNOWN may open an explicit attempt; it is not a confirmed capability. */
    val isAttemptable: Boolean
        get() = this == SUPPORTED || this == UNKNOWN
}

internal object ServerPinCapabilityPolicy {
    fun evaluate(
        service: String,
        strategy: PairingStrategy,
        apiVersion: String,
        declaration: FeatureDeclaration = FeatureDeclaration.ABSENT,
    ): ServerPinCapability {
        if (!service.equals("michi-micro-server", ignoreCase = true)) {
            return ServerPinCapability.UNSUPPORTED
        }
        if (strategy != PairingStrategy.SERVER_CODE) {
            return ServerPinCapability.UNSUPPORTED
        }
        if (declaration == FeatureDeclaration.DISABLED) {
            return ServerPinCapability.UNSUPPORTED
        }
        if (declaration == FeatureDeclaration.INVALID) {
            return ServerPinCapability.CONTRACT_MISMATCH
        }
        if (!apiVersion.equals("v1", ignoreCase = true)) {
            return ServerPinCapability.CONTRACT_MISMATCH
        }
        return if (declaration == FeatureDeclaration.ENABLED) {
            ServerPinCapability.SUPPORTED
        } else {
            ServerPinCapability.UNKNOWN
        }
    }

    fun canAttemptCanonicalStart(
        service: String,
        strategy: PairingStrategy,
        apiVersion: String,
        declaration: FeatureDeclaration = FeatureDeclaration.ABSENT,
    ): Boolean = evaluate(service, strategy, apiVersion, declaration).isAttemptable
}
