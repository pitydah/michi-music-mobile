package org.michimusic.link

/**
 * MIM04-06: every request states the authority it is allowed to carry.
 *
 * [PUBLIC] never carries a bearer. [LEGACY_DEVICE] is the segregated
 * SERVER_CODE/device-token authority and is never a substitute for Home.
 * [HOME_SESSION] uses the verified `michi_home_*` lease and fails closed on a
 * Home-anchored client; a purely legacy client may still use its device token
 * for backward compatibility. [ADMIN] is an operator/administrative call.
 */
enum class MichiAuthPolicy {
    PUBLIC,
    LEGACY_DEVICE,
    HOME_SESSION,
    /** UI9 queue mutations: a verified Home lease is mandatory; no legacy fallback. */
    HOME_ONLY,
    ADMIN,
}

internal sealed interface AuthAttachment {
    data class Bearer(val header: String) : AuthAttachment
    data object None : AuthAttachment
    data class Refused(val error: Exception) : AuthAttachment
}
