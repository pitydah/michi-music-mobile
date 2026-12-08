package org.michimusic.mobile.sync

import org.michimusic.link.dto.PairingStrategy

/** MIM07/M1/M3: explicit, observable pairing flow. */
enum class PairingFlowPhase {
    IDLE,
    VERIFYING_IDENTITY,
    WAITING_FOR_HOME_QR,
    WAITING_FOR_LEGACY_QR,
    WAITING_FOR_PIN,
    STARTING_PAIRING,
    CONFIRMING_PAIRING,
    PAIRED,
    AUTHENTICATED,
    REJECTED,
    EXPIRED,
    CANCELLED,
    ERROR,
}

/** The exact next action a surface must offer; never inferred from a generic flag. */
enum class PairingNextAction {
    HOME_ENROLLMENT_QR,
    HOME_SESSION_RETRY,
    BLOCKED_MEMBERSHIP_REVOKED,
    LEGACY_ADMIN_QR,
    SERVER_PIN,
    RECEIVER_BUTTON,
    ED25519_CHALLENGE,
    PLAYER_PASSWORD,
    CONNECTED,
    BLOCKED_TLS_NOT_CONFIGURED,
    BLOCKED_TLS_UNTRUSTED,
    BLOCKED_IDENTITY,
    BLOCKED_ADMIN_ONLY,
    ERROR,
}

data class PairingPreparation(
    val strategy: PairingStrategy,
    val serverName: String,
    val action: PairingNextAction,
    val serverMichiId: String = "",
    val homeId: String = "",
    val tlsReady: Boolean? = null,
    val message: String = "",
    val pinCapability: ServerPinCapability? = null,
    val pinAlternative: Boolean = false,
)

data class PairingFlowState(
    val phase: PairingFlowPhase = PairingFlowPhase.IDLE,
    val strategy: PairingStrategy? = null,
    val serverName: String = "",
    val serverMichiId: String = "",
    val homeId: String = "",
    val tlsReady: Boolean? = null,
    val action: PairingNextAction? = null,
    val message: String = "",
    val pinCapability: ServerPinCapability? = null,
    val pinAlternative: Boolean = false,
)
