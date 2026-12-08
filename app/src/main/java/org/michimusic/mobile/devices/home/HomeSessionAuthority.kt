package org.michimusic.mobile.devices.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.michimusic.link.LinkClient
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** MIM-07: the one lifecycle every Home-authorized operation must consult. */
enum class HomeSessionPhase {
    NOT_ENROLLED,
    ENROLLED_OFFLINE,
    AUTHENTICATING,
    AUTHENTICATED,
    BACKOFF,
    REVOKED,
    MEMBERSHIP_STALE,
    MEMBERSHIP_STORE_CORRUPT,
    TLS_ERROR,
    IDENTITY_MISMATCH,
    ERROR,
}

data class HomeSessionState(
    val phase: HomeSessionPhase = HomeSessionPhase.NOT_ENROLLED,
    val homeId: String? = null,
    val serverMichiId: String? = null,
    val generation: Long = 0L,
    val expiresAtMonotonicMs: Long = 0L,
    val roles: Set<String> = emptySet(),
    val lastError: String? = null,
    val retryAtMonotonicMs: Long = 0L,
)

/**
 * A read-only lease over a client whose `michi_home_*` token was installed by
 * the coordinator only after membership + server-signature verification.
 * The authority owns the client; callers must never close it.
 */
data class HomeSessionLease(
    val client: LinkClient,
    val homeId: String,
    val serverMichiId: String,
    val clientMichiId: String,
    val canonicalOrigin: String,
    val tlsSpkiSha256: String,
    val generation: Long,
    val expiresAtMonotonicMs: Long,
    /** Membership certificate serial bound to this token; never reuse across serials. */
    val membershipSerial: Long = 0L,
    /**
     * Canonical fingerprint of the exact certificate that authorized this
     * token. Serial and roles alone are not unique: a reissued certificate can
     * keep both while changing any signed field.
     */
    val membershipFingerprint: String = "",
    val roles: Set<String>,
    /** Trust-anchor epoch; changes on invalidate/revoke even if session generation is reused. */
    val trustGeneration: Long = 0L,
) {
    fun isValid(nowMonotonicMs: Long): Boolean = nowMonotonicMs < expiresAtMonotonicMs

    /** MIM04-06: the full trust tuple, never just Home or an IP. */
    fun matches(anchor: AirCatHomeAnchor): Boolean =
        homeId == anchor.homeId &&
            serverMichiId == anchor.sourceMichiId &&
            canonicalOrigin == anchor.pinnedBaseUrl.trimEnd('/') &&
            tlsSpkiSha256 == anchor.tlsSpkiSha256
}

class HomeSessionException(val code: String, message: String) : Exception(message)

/**
 * A02/KR-09: the authentication seam consumed by the trust screen, so a UI
 * state holder can be exercised for cancellation and late-result fencing
 * without constructing the production network stack. [HomeSessionAuthority]
 * remains the only production implementation.
 */
interface HomeSessionAuthenticator {
    suspend fun ensureAuthenticated(anchor: AirCatHomeAnchor): Result<HomeSessionLease>

    fun clearRevocation(homeId: String)
}

/**
 * MIM-07: single authority for Home authentication.
 *
 * - One in-flight auth per authority (Mutex); concurrent callers reuse the
 *   published session instead of starting a reauth storm.
 * - The token lives only in the LinkClient's memory and is never written to the
 *   legacy registry or TokenStore.
 * - A monotonic deadline plus a generation counter discards stale responses.
 * - Transient failures get bounded exponential backoff with jitter; identity,
 *   TLS and membership failures do not loop.
 * - MEMBER_REVOKED invalidates the session AND the persisted membership, so a
 *   later call cannot silently resurrect the old grant.
 */
class HomeSessionAuthority(
    private val coordinator: HomeEnrollmentCoordinator,
    private val membershipStore: HomeMembershipPersistence,
    private val identityProvider: suspend () -> MichiSigner?,
    private val clientFactory: (AirCatHomeAnchor, String) -> LinkClient = { anchor, clientMichiId ->
        LinkClient(anchor.pinnedBaseUrl, clientDeviceId = clientMichiId)
            .pinnedAirCatSession(anchor.tlsSpkiSha256)
    },
    private val monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : HomeSessionAuthenticator {
    private val authMutex = Mutex()
    /** Guards generation check + lease publication against invalidation/revocation. */
    private val stateLock = Any()
    private val generation = AtomicLong(0L)
    private val trustEpoch = AtomicLong(0L)
    private val _state = MutableStateFlow(HomeSessionState())
    val state: StateFlow<HomeSessionState> = _state.asStateFlow()

    @Volatile private var activeAnchor: AirCatHomeAnchor? = null
    @Volatile private var activeClient: LinkClient? = null
    @Volatile private var activeLease: HomeSessionLease? = null
    @Volatile private var revokedHomeIds: Set<String> = emptySet()
    @Volatile private var failedAttempts: Int = 0
    @Volatile private var retryAtMonotonicMs: Long = 0L

    fun currentLease(nowMonotonicMs: Long = monotonicClock()): HomeSessionLease? =
        activeLease?.takeIf { it.isValid(nowMonotonicMs) }

    fun isAuthorized(homeId: String, nowMonotonicMs: Long = monotonicClock()): Boolean =
        currentLease(nowMonotonicMs)?.homeId == homeId

    /** MIM-07: authorization is Home + verified membership roles, never presence. */
    fun authorizedLease(
        homeId: String,
        requiredRoles: Set<String> = emptySet(),
        nowMonotonicMs: Long = monotonicClock(),
    ): HomeSessionLease? = currentLease(nowMonotonicMs)?.takeIf { lease ->
        lease.homeId == homeId && requiredRoles.all { it in lease.roles }
    }

    /**
     * Returns a verified session or a typed failure. A second caller waits for
     * the first auth and then observes the published lease; it does not issue a
     * duplicate challenge.
     */
    override suspend fun ensureAuthenticated(anchor: AirCatHomeAnchor): Result<HomeSessionLease> {
        validateAnchor(anchor)?.let { return failure("INVALID_ANCHOR", it) }
        if (anchor.homeId in revokedHomeIds) {
            return failure("MEMBER_REVOKED", "La membresía de este Home fue revocada")
        }
        return withContext(ioDispatcher) {
            authMutex.withLock {
                currentCoroutineContext().ensureActive()
                val now = monotonicClock()
                val identity = identityProvider()
                    ?: return@withLock failure(
                        "IDENTITY_UNAVAILABLE", "La identidad local no está disponible",
                    )
                if (now < retryAtMonotonicMs) {
                    return@withLock failure(
                        "BACKOFF",
                        "Reintento Home en ${retryAtMonotonicMs - now} ms",
                    )
                }
                val membershipRead = membershipStore.readMembershipState(anchor.homeId)
                if (membershipRead is MembershipRead.Corrupt) {
                    invalidateLocked(
                        anchor.homeId,
                        "Almacenamiento local de membresía corrupto",
                        clearMembership = false,
                    )
                    _state.value = HomeSessionState(
                        phase = HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT,
                        homeId = anchor.homeId,
                        serverMichiId = anchor.sourceMichiId,
                        generation = generation.get(),
                        lastError = "El almacenamiento local de membresía está corrupto",
                    )
                    return@withLock failure(
                        "MEMBERSHIP_STORE_CORRUPT",
                        "El almacenamiento local de membresía está corrupto; no se autoriza",
                    )
                }
                if (membershipRead is MembershipRead.StorageUnavailable) {
                    invalidateLocked(
                        anchor.homeId,
                        "Almacenamiento local de membresía no disponible",
                        clearMembership = false,
                    )
                    failedAttempts = (failedAttempts + 1).coerceAtMost(8)
                    retryAtMonotonicMs = monotonicClock() + backoffMs(failedAttempts)
                    _state.value = HomeSessionState(
                        phase = HomeSessionPhase.BACKOFF,
                        homeId = anchor.homeId,
                        serverMichiId = anchor.sourceMichiId,
                        generation = generation.get(),
                        lastError = "El almacenamiento local de membresía no está disponible",
                        retryAtMonotonicMs = retryAtMonotonicMs,
                    )
                    return@withLock failure(
                        "MEMBERSHIP_STORE_UNAVAILABLE",
                        "El almacenamiento local de membresía no está disponible; no se autoriza",
                    )
                }
                val membership = (membershipRead as? MembershipRead.Found)?.record?.membership
                val currentMembership = membership != null &&
                    membership.homeId == anchor.homeId &&
                    membership.deviceMichiId == identity.michiId &&
                    membership.devicePublicKey == identity.publicKeyBase64Url
                activeLease?.takeIf { lease ->
                    lease.matches(anchor) && lease.isValid(now) &&
                        lease.clientMichiId == identity.michiId &&
                        lease.trustGeneration == trustEpoch.get() &&
                        activeAnchor == anchor && activeClient != null &&
                        activeClient?.isHomeSessionValid(wallClock()) == true &&
                        currentMembership &&
                        lease.membershipSerial == membership.serial &&
                        lease.membershipFingerprint == membershipCertificateFingerprint(membership) &&
                        lease.roles == membership.roles.toSet()
                }?.let { return@withLock Result.success(it) }

                // A regenerated local identity or replaced membership can never
                // inherit the old token. Drop the transport before any retry.
                if (activeLease?.clientMichiId?.let { it != identity.michiId } == true) {
                    invalidateLocked(
                        anchor.homeId,
                        "La identidad local cambió; se requiere nueva membresía",
                        clearMembership = false,
                    )
                    return@withLock failure(
                        "IDENTITY_CHANGED",
                        "La identidad local cambió; no se reutiliza la sesión anterior",
                    )
                }
                closeActive()
                if (now < retryAtMonotonicMs) {
                    return@withLock failure(
                        "BACKOFF",
                        "Reintento Home en ${retryAtMonotonicMs - now} ms",
                    )
                }
                if (anchor.homeId in revokedHomeIds) {
                    return@withLock failure("MEMBER_REVOKED", "La membresía de este Home fue revocada")
                }

                val requestGeneration = generation.incrementAndGet()
                _state.value = HomeSessionState(
                    phase = HomeSessionPhase.AUTHENTICATING,
                    homeId = anchor.homeId,
                    serverMichiId = anchor.sourceMichiId,
                    generation = requestGeneration,
                )
                val client = try {
                    clientFactory(anchor, identity.michiId).also {
                        it.homeAnchorRequired = true
                        it.pinnedServerMichiId = anchor.sourceMichiId
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    return@withLock failGeneration(
                        requestGeneration, "TLS_TRUST_FAILED",
                        error.message ?: "No se pudo crear el transporte Home",
                        HomeSessionPhase.TLS_ERROR, permanent = true,
                    )
                }

                val outcome = try {
                    coordinator.authenticate(anchor, client)
                } catch (cancelled: CancellationException) {
                    client.close()
                    throw cancelled
                } catch (error: Throwable) {
                    client.close()
                    return@withLock failGeneration(
                        requestGeneration, "NETWORK_ERROR",
                        error.message ?: "Fallo de red durante la autenticación Home",
                        HomeSessionPhase.BACKOFF, permanent = false,
                    )
                }

                if (requestGeneration != generation.get()) {
                    client.close()
                    return@withLock failure("STALE_SESSION", "La respuesta de autenticación quedó obsoleta")
                }
                if (anchor.homeId in revokedHomeIds) {
                    client.close()
                    return@withLock failure("MEMBER_REVOKED", "La membresía de este Home fue revocada")
                }

                when (outcome) {
                    is HomeEnrollmentCoordinator.AuthOutcome.Authenticated -> {
                        if (!client.isHomeSessionValid(wallClock())) {
                            client.close()
                            return@withLock failGeneration(
                                requestGeneration, "TOKEN_NOT_VERIFIED",
                                "El cliente no publicó un token Home verificado",
                                HomeSessionPhase.ERROR, permanent = false,
                            )
                        }
                        val authenticatedMembership = membership
                        if (authenticatedMembership == null) {
                            client.close()
                            return@withLock failGeneration(
                                requestGeneration, "NOT_ENROLLED",
                                "La autenticación no tiene una membresía local verificable",
                                HomeSessionPhase.ENROLLED_OFFLINE, permanent = false,
                            )
                        }
                        // A newer enrollment may have replaced the certificate
                        // while /auth/session was in flight. The token was
                        // issued for the old certificate, so it must not be
                        // published under any successor, even one that keeps
                        // the same serial and roles.
                        val certificateFingerprint =
                            membershipCertificateFingerprint(authenticatedMembership)
                        val refreshedRead = try {
                            membershipStore.readMembershipState(anchor.homeId)
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            MembershipRead.StorageUnavailable
                        }
                        // G03: an unreadable/corrupt store is not "no membership";
                        // report the storage truth so the UI never recommends a
                        // destructive re-link.
                        when (refreshedRead) {
                            is MembershipRead.Corrupt -> {
                                client.close()
                                return@withLock failGeneration(
                                    requestGeneration, "MEMBERSHIP_STORE_CORRUPT",
                                    "La membresía guardada está dañada; no se publicó el token",
                                    HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT, permanent = false,
                                )
                            }
                            is MembershipRead.StorageUnavailable -> {
                                client.close()
                                return@withLock failGeneration(
                                    requestGeneration, "MEMBERSHIP_STORE_UNAVAILABLE",
                                    "El almacenamiento seguro de membresías no está disponible; no se publicó el token",
                                    HomeSessionPhase.ERROR, permanent = false,
                                )
                            }
                            else -> Unit
                        }
                        val refreshedMembership =
                            (refreshedRead as? MembershipRead.Found)?.record?.membership
                        if (refreshedMembership == null ||
                            membershipCertificateFingerprint(refreshedMembership) != certificateFingerprint
                        ) {
                            client.close()
                            return@withLock failGeneration(
                                requestGeneration, "MEMBERSHIP_SUPERSEDED",
                                "La membresía cambió durante la autenticación; se requiere una sesión nueva",
                                HomeSessionPhase.BACKOFF, permanent = false,
                            )
                        }
                        val expiresAt = now + outcome.expiresInSeconds * 1_000L
                        val lease = HomeSessionLease(
                            client = client,
                            homeId = anchor.homeId,
                            serverMichiId = anchor.sourceMichiId,
                            clientMichiId = identity.michiId,
                            canonicalOrigin = anchor.pinnedBaseUrl.trimEnd('/'),
                            tlsSpkiSha256 = anchor.tlsSpkiSha256,
                            generation = requestGeneration,
                            expiresAtMonotonicMs = expiresAt,
                            membershipSerial = authenticatedMembership.serial,
                            membershipFingerprint = certificateFingerprint,
                            roles = authenticatedMembership.roles.toSet(),
                            trustGeneration = trustEpoch.get(),
                        )
                        var rejection: String? = null
                        val published = synchronized(stateLock) {
                            // Re-check the store under the publication lock: an
                            // enrollment can land between the recheck above and
                            // this point, and the token must never be published
                            // under a certificate it did not authenticate.
                            val stillCurrent =
                                (membershipStore.readMembershipState(anchor.homeId)
                                    as? MembershipRead.Found)
                                    ?.record
                                    ?.membership
                                    ?.let {
                                        membershipCertificateFingerprint(it) == certificateFingerprint
                                    } == true
                            when {
                                requestGeneration != generation.get() -> {
                                    rejection = "STALE_SESSION"
                                    false
                                }
                                anchor.homeId in revokedHomeIds -> {
                                    rejection = "MEMBER_REVOKED"
                                    false
                                }
                                !stillCurrent -> {
                                    rejection = "MEMBERSHIP_SUPERSEDED"
                                    false
                                }
                                else -> {
                                    activeAnchor = anchor
                                    activeClient = client
                                    activeLease = lease
                                    failedAttempts = 0
                                    retryAtMonotonicMs = 0L
                                    _state.value = HomeSessionState(
                                        phase = HomeSessionPhase.AUTHENTICATED,
                                        homeId = anchor.homeId,
                                        serverMichiId = anchor.sourceMichiId,
                                        generation = requestGeneration,
                                        expiresAtMonotonicMs = expiresAt,
                                        roles = lease.roles,
                                    )
                                    true
                                }
                            }
                        }
                        if (!published) {
                            client.close()
                            return@withLock when (rejection) {
                                "MEMBERSHIP_SUPERSEDED" -> failGeneration(
                                    requestGeneration, "MEMBERSHIP_SUPERSEDED",
                                    "La membresía cambió antes de publicar la sesión; se requiere una sesión nueva",
                                    HomeSessionPhase.BACKOFF, permanent = false,
                                )
                                "MEMBER_REVOKED" -> failure(
                                    "MEMBER_REVOKED", "La membresía de este Home fue revocada",
                                )
                                else -> failure(
                                    "STALE_SESSION", "La sesión quedó obsoleta antes de publicarse",
                                )
                            }
                        }
                        Result.success(lease)
                    }

                    is HomeEnrollmentCoordinator.AuthOutcome.Failure -> {
                        client.close()
                        when (outcome.code) {
                            "MEMBER_REVOKED" -> {
                                // A concurrent re-enrollment may have replaced
                                // the certificate while this old request was in
                                // flight. Revoke only the exact certificate the
                                // server refused; otherwise preserve the newer
                                // one and retry with it.
                                when (membership?.let {
                                    membershipStore.clearMembershipIf(anchor.homeId, it)
                                } ?: MembershipClearResult.CLEARED) {
                                    MembershipClearResult.CLEARED -> {
                                        revokeLocked(
                                            anchor.homeId,
                                            "La membresía fue revocada por el Home",
                                            clearMembership = false,
                                        )
                                        failure("MEMBER_REVOKED", "La membresía de este Home fue revocada")
                                    }
                                    MembershipClearResult.SUPERSEDED -> failGeneration(
                                        requestGeneration, "MEMBERSHIP_SUPERSEDED",
                                        "Una membresía más reciente reemplazó la revocada; reintentando",
                                        HomeSessionPhase.BACKOFF, permanent = false,
                                    )
                                    MembershipClearResult.STORAGE_FAILED -> failGeneration(
                                        requestGeneration, "MEMBERSHIP_PERSISTENCE_FAILED",
                                        "No se pudo borrar de forma durable la membresía revocada; no se autoriza",
                                        HomeSessionPhase.BACKOFF, permanent = false,
                                    )
                                }
                            }
                            "MEMBERSHIP_STALE" -> {
                                // The server has a newer membership serial. The
                                // local certificate can never be reused; clear it
                                // and require a fresh administrative QR, but do
                                // not label the membership as revoked. Compare
                                // and clear so a concurrent newer enrollment is
                                // never deleted by this stale response.
                                when (membership?.let {
                                    membershipStore.clearMembershipIf(anchor.homeId, it)
                                } ?: MembershipClearResult.CLEARED) {
                                    MembershipClearResult.CLEARED -> {
                                        _state.value = HomeSessionState(
                                            phase = HomeSessionPhase.MEMBERSHIP_STALE,
                                            homeId = anchor.homeId,
                                            serverMichiId = anchor.sourceMichiId,
                                            generation = requestGeneration,
                                            lastError = outcome.message,
                                        )
                                        failure(outcome.code, outcome.message)
                                    }
                                    MembershipClearResult.SUPERSEDED -> failGeneration(
                                        requestGeneration, "MEMBERSHIP_SUPERSEDED",
                                        "Una membresía más reciente reemplazó la obsoleta; reintentando",
                                        HomeSessionPhase.BACKOFF, permanent = false,
                                    )
                                    MembershipClearResult.STORAGE_FAILED -> failGeneration(
                                        requestGeneration, "MEMBERSHIP_PERSISTENCE_FAILED",
                                        "No se pudo borrar de forma durable la membresía obsoleta; no se autoriza",
                                        HomeSessionPhase.BACKOFF, permanent = false,
                                    )
                                }
                            }
                            "MEMBERSHIP_STORE_CORRUPT" -> {
                                // The server's durable membership store is
                                // corrupt and refused the session. Keep the
                                // local certificate for diagnosis/recovery, do
                                // not publish a lease, and do not hammer the
                                // server: a long bounded backoff applies.
                                failedAttempts = 0
                                retryAtMonotonicMs = monotonicClock() + 60_000L
                                _state.value = HomeSessionState(
                                    phase = HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT,
                                    homeId = anchor.homeId,
                                    serverMichiId = anchor.sourceMichiId,
                                    generation = requestGeneration,
                                    lastError = outcome.message,
                                    retryAtMonotonicMs = retryAtMonotonicMs,
                                )
                                failure(outcome.code, outcome.message)
                            }
                            "NOT_ENROLLED", "NO_PENDING_ENROLLMENT" -> {
                                _state.value = HomeSessionState(
                                    phase = HomeSessionPhase.ENROLLED_OFFLINE,
                                    homeId = anchor.homeId,
                                    serverMichiId = anchor.sourceMichiId,
                                    generation = requestGeneration,
                                    lastError = outcome.message,
                                )
                                failure(outcome.code, outcome.message)
                            }
                            "IDENTITY_CHANGED", "IDENTITY_MISMATCH", "UNTRUSTED_CHALLENGE" -> {
                                _state.value = HomeSessionState(
                                    phase = HomeSessionPhase.IDENTITY_MISMATCH,
                                    homeId = anchor.homeId,
                                    serverMichiId = anchor.sourceMichiId,
                                    generation = requestGeneration,
                                    lastError = outcome.message,
                                )
                                failure(outcome.code, outcome.message)
                            }
                            "TLS_REQUIRED", "TLS_PIN_INVALID", "TLS_TRUST_FAILED" -> {
                                _state.value = HomeSessionState(
                                    phase = HomeSessionPhase.TLS_ERROR,
                                    homeId = anchor.homeId,
                                    serverMichiId = anchor.sourceMichiId,
                                    generation = requestGeneration,
                                    lastError = outcome.message,
                                )
                                failure(outcome.code, outcome.message)
                            }
                            "REVOCATION_STORE_UNAVAILABLE", "MEMBERSHIP_STORE_UNAVAILABLE",
                            "SESSION_STORE_UNAVAILABLE", "NETWORK_ERROR", "BACKOFF" -> {
                                // Temporary server persistence/session-store
                                // failures are retryable and must never erase
                                // the local membership or look like revocation.
                                failGeneration(
                                    requestGeneration, outcome.code, outcome.message,
                                    HomeSessionPhase.BACKOFF, permanent = false,
                                )
                            }
                            else -> failGeneration(
                                requestGeneration, outcome.code, outcome.message,
                                HomeSessionPhase.ERROR, permanent = false,
                            )
                        }
                    }
                }
            }
        }
    }

    /** Explicit revocation: cancels reauth, closes transport and wipes membership. */
    fun onMemberRevoked(homeId: String) {
        revoke(homeId, "La membresía fue revocada por el Home", clearMembership = true)
    }

    @Synchronized
    fun invalidate(homeId: String? = null, reason: String = "Sesión Home invalidada", clearMembership: Boolean = false) {
        synchronized(stateLock) {
            generation.incrementAndGet()
            trustEpoch.incrementAndGet()
            closeActive()
            retryAtMonotonicMs = 0L
            failedAttempts = 0
            if (clearMembership && homeId != null) runCatching { membershipStore.clearMembership(homeId) }
            _state.value = HomeSessionState(
                phase = if (clearMembership) HomeSessionPhase.NOT_ENROLLED else HomeSessionPhase.ERROR,
                homeId = homeId ?: _state.value.homeId,
                serverMichiId = _state.value.serverMichiId,
                generation = generation.get(),
                lastError = reason,
            )
        }
    }

    /** Re-enrollment starts a new authority lifecycle only after an explicit QR. */
    @Synchronized
    override fun clearRevocation(homeId: String) {
        revokedHomeIds = revokedHomeIds - homeId
        if (_state.value.homeId == homeId && _state.value.phase == HomeSessionPhase.REVOKED) {
            _state.value = _state.value.copy(
                phase = HomeSessionPhase.NOT_ENROLLED,
                lastError = null,
                retryAtMonotonicMs = 0L,
            )
        }
    }

    @Synchronized
    private fun revoke(homeId: String?, reason: String, clearMembership: Boolean) {
        revokeLocked(homeId, reason, clearMembership)
    }

    /** Only invalidates if the failed request used the current session generation. */
    fun invalidateIfGeneration(
        homeId: String,
        expectedGeneration: Long,
        reason: String = "Sesión Home invalidada",
    ) {
        synchronized(stateLock) {
            if (_state.value.homeId != homeId || _state.value.generation != expectedGeneration) return
            generation.incrementAndGet()
            trustEpoch.incrementAndGet()
            closeActive()
            _state.value = HomeSessionState(
                phase = HomeSessionPhase.ERROR,
                homeId = homeId,
                generation = generation.get(),
                lastError = reason,
            )
        }
    }

    private fun invalidateLocked(homeId: String, reason: String, clearMembership: Boolean) {
        synchronized(stateLock) {
            generation.incrementAndGet()
            trustEpoch.incrementAndGet()
            closeActive()
            if (clearMembership) runCatching { membershipStore.clearMembership(homeId) }
            _state.value = HomeSessionState(
                phase = if (clearMembership) HomeSessionPhase.NOT_ENROLLED else HomeSessionPhase.ERROR,
                homeId = homeId,
                serverMichiId = _state.value.serverMichiId,
                generation = generation.get(),
                lastError = reason,
            )
        }
    }

    private fun revokeLocked(homeId: String?, reason: String, clearMembership: Boolean) {
        synchronized(stateLock) {
            generation.incrementAndGet()
            trustEpoch.incrementAndGet()
            closeActive()
            retryAtMonotonicMs = 0L
            failedAttempts = 0
            if (homeId != null) {
                revokedHomeIds = revokedHomeIds + homeId
                if (clearMembership) runCatching { membershipStore.clearMembership(homeId) }
                _state.value = HomeSessionState(
                    phase = HomeSessionPhase.REVOKED,
                    homeId = homeId,
                    serverMichiId = _state.value.serverMichiId,
                    generation = generation.get(),
                    lastError = reason,
                )
            } else {
                _state.value = HomeSessionState(
                    phase = HomeSessionPhase.ERROR,
                    generation = generation.get(),
                    lastError = reason,
                )
            }
        }
    }

    private fun failGeneration(
        requestGeneration: Long,
        code: String,
        message: String,
        phase: HomeSessionPhase,
        permanent: Boolean,
    ): Result<HomeSessionLease> {
        if (permanent) {
            retryAtMonotonicMs = 0L
        } else {
            failedAttempts = (failedAttempts + 1).coerceAtMost(8)
            retryAtMonotonicMs = monotonicClock() + backoffMs(failedAttempts)
        }
        _state.value = HomeSessionState(
            phase = phase,
            homeId = _state.value.homeId,
            serverMichiId = _state.value.serverMichiId,
            generation = requestGeneration,
            lastError = message,
            retryAtMonotonicMs = retryAtMonotonicMs,
        )
        return failure(code, message)
    }

    private fun backoffMs(attempt: Int): Long {
        val exponent = (attempt - 1).coerceIn(0, 5)
        val base = 500L shl exponent
        val capped = base.coerceAtMost(30_000L)
        return capped + random.nextLong(0L, 250L)
    }

    private fun closeActive() {
        activeClient?.close()
        activeClient = null
        activeLease = null
        activeAnchor = null
    }

    private fun validateAnchor(anchor: AirCatHomeAnchor): String? = when {
        anchor.homeId != anchor.authorityMichiId -> "El home_id no coincide con la autoridad"
        !anchor.pinnedBaseUrl.startsWith("https://") -> "Se requiere HTTPS"
        anchor.tlsSpkiSha256.length != 51 || !anchor.tlsSpkiSha256.startsWith("sha256/") ->
            "Pin SPKI inválido"
        else -> null
    }

    private fun failure(code: String, message: String): Result<HomeSessionLease> =
        Result.failure(HomeSessionException(code, message))
}
