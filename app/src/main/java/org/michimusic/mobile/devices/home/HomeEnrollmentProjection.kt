package org.michimusic.mobile.devices.home

/**
 * MIM05-08: one enrollment fact per authorized surface.
 *
 * The UI is allowed to know what the user must do next; it is never allowed to
 * infer "connected" from `/server/info`, from a stored anchor, or from a
 * discovered peer. Each phase below is backed by an independently checked fact
 * (TLS, verified identity, anchor, pending request, membership, live lease).
 */
enum class HomeEnrollmentSurfacePhase {
    TLS_NOT_CONFIGURED,
    IDENTITY_UNKNOWN,
    NOT_LINKED,
    ANCHORED,
    PENDING_APPROVAL,
    ENROLLED,
    AUTHENTICATING,
    AUTHENTICATED,
    RECONNECTING,
    REJECTED,
    REVOKED,
    STALE,
    STORE_CORRUPT,
    IDENTITY_CHANGED,
    ERROR,
    ;

    /** The one action the surface may offer, or null when nothing is missing. */
    val nextAction: String?
        get() = when (this) {
            TLS_NOT_CONFIGURED -> "Configurá TLS/HTTPS en el servidor"
            IDENTITY_UNKNOWN -> "Verificá la identidad del equipo"
            NOT_LINKED -> "Escaneá el QR administrativo Home"
            ANCHORED -> "Solicitá membresía Home"
            PENDING_APPROVAL -> "Esperá la aprobación en la WebUI"
            ENROLLED -> "Autenticá la sesión Home"
            AUTHENTICATING -> "Autenticando con Home…"
            AUTHENTICATED -> null
            RECONNECTING -> "Reconectando con Home…"
            REJECTED -> "La solicitud fue rechazada; reenrolá desde un QR nuevo"
            REVOKED -> "Reenrolá desde un QR nuevo"
            STALE -> "La membresía local está desactualizada; reenrolá desde un QR nuevo"
            STORE_CORRUPT -> "El almacén de membresías del Home está corrupto; revisá el servidor y reintentá"
            IDENTITY_CHANGED -> "Revisá la identidad/raíz Home"
            ERROR -> "Reintentá la sesión Home"
        }
}

/**
 * Pure projection shared by Devices, AirCat and the session projection.
 * No store, network or Android dependency: every input is already verified.
 */
fun projectHomeEnrollment(
    revoked: Boolean,
    trustFailure: Boolean,
    tlsReady: Boolean?,
    hasVerifiedIdentity: Boolean,
    hasAnchor: Boolean,
    hasPendingRequest: Boolean,
    hasMembership: Boolean,
    homeAuthorized: Boolean,
    authenticated: Boolean,
    sessionPhase: HomeSessionPhase? = null,
    lastEnrollmentStatus: String? = null,
): HomeEnrollmentSurfacePhase = when {
    // A changed identity/root or a revocation always wins over stale success.
    revoked -> HomeEnrollmentSurfacePhase.REVOKED
    trustFailure -> HomeEnrollmentSurfacePhase.IDENTITY_CHANGED
    tlsReady == false -> HomeEnrollmentSurfacePhase.TLS_NOT_CONFIGURED
    sessionPhase == HomeSessionPhase.IDENTITY_MISMATCH ->
        HomeEnrollmentSurfacePhase.IDENTITY_CHANGED
    sessionPhase == HomeSessionPhase.REVOKED -> HomeEnrollmentSurfacePhase.REVOKED
    sessionPhase == HomeSessionPhase.MEMBERSHIP_STALE -> HomeEnrollmentSurfacePhase.STALE
    sessionPhase == HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT ->
        HomeEnrollmentSurfacePhase.STORE_CORRUPT
    sessionPhase == HomeSessionPhase.TLS_ERROR ->
        HomeEnrollmentSurfacePhase.TLS_NOT_CONFIGURED
    !hasVerifiedIdentity -> HomeEnrollmentSurfacePhase.IDENTITY_UNKNOWN
    !hasAnchor -> HomeEnrollmentSurfacePhase.NOT_LINKED
    // A membership is durable proof even when a stale pending row survived a
    // process restart after approval. Never keep asking for approval forever.
    hasMembership && authenticated && homeAuthorized ->
        HomeEnrollmentSurfacePhase.AUTHENTICATED
    hasMembership && sessionPhase == HomeSessionPhase.AUTHENTICATING ->
        HomeEnrollmentSurfacePhase.AUTHENTICATING
    hasMembership && sessionPhase == HomeSessionPhase.BACKOFF ->
        HomeEnrollmentSurfacePhase.RECONNECTING
    hasMembership -> HomeEnrollmentSurfacePhase.ENROLLED
    hasPendingRequest -> HomeEnrollmentSurfacePhase.PENDING_APPROVAL
    lastEnrollmentStatus == "rejected" || lastEnrollmentStatus == "expired" ->
        HomeEnrollmentSurfacePhase.REJECTED
    sessionPhase == HomeSessionPhase.ERROR -> HomeEnrollmentSurfacePhase.ERROR
    else -> HomeEnrollmentSurfacePhase.ANCHORED
}
