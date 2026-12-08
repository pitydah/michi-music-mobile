package org.michimusic.mobile.devices.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.michimusic.link.LinkClient
import org.michimusic.link.errors.LinkException
import org.michimusic.link.home.HomeAuthSessionRequestDto
import org.michimusic.link.home.HomeAuthTranscript
import org.michimusic.link.home.HomeDeviceAuthChallengeRequestDto
import org.michimusic.link.home.HomeEnrollmentChallengeRequestDto
import org.michimusic.link.home.HomeEnrollmentRequestDto
import org.michimusic.link.home.HomeEnrollmentStatusResponseDto
import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.link.home.HomeMembershipVerifier
import org.michimusic.link.home.HomeRoles
import org.michimusic.link.home.HomeServerSessionVerifier
import org.michimusic.link.home.HomeSessionVerification
import org.michimusic.link.home.HomeVerification
import org.michimusic.link.home.MichiBase64Url
import org.michimusic.link.home.MichiIdentityHash
import org.michimusic.link.identity.MichiSigner
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor
import org.michimusic.mobile.diagnostics.PairingDiagnostics
import java.time.Instant
import java.util.UUID

/**
 * MIM-05/06: authorized Home enrollment and mutual authentication.
 *
 * Security invariants:
 *  - The Home trust anchor (URL, SPKI pin, root public key) comes ONLY from an
 *    operator-confirmed administrative QR already persisted by the AirCat store.
 *  - Every network call runs on an HTTPS client pinned to that anchor.
 *  - A membership certificate is verified against the Home root BEFORE it is
 *    persisted or used; a server session token is published ONLY after the
 *    server membership and `server_signature` verify.
 *  - Admin approval happens in the external WebUI. Mobile never self-enrolls,
 *    never sends an admin password, and never marks itself paired early.
 */
class HomeEnrollmentCoordinator(
    private val identityProvider: suspend () -> MichiSigner?,
    private val membershipStore: HomeMembershipPersistence,
    private val clock: () -> Long = System::currentTimeMillis,
    private val clientFactory: (baseUrl: String, pin: String, clientMichiId: String) -> LinkClient =
        { baseUrl, pin, clientMichiId ->
            LinkClient(baseUrl, clientDeviceId = clientMichiId).pinnedAirCatSession(pin)
        },
) : HomeEnrollmentService {

    sealed interface Outcome {
        data class Pending(
            val requestId: String,
            val expiresAt: String,
            /** KR-29: true when this result came from the durable pending row, not a new POST. */
            val reused: Boolean = false,
        ) : Outcome
        data class EnrolledOffline(val membership: HomeMembershipDto) : Outcome
        data class Rejected(val status: String) : Outcome
        data class Failure(val code: String, val message: String) : Outcome
    }

    sealed interface AuthOutcome {
        data class Authenticated(val expiresInSeconds: Long) : AuthOutcome
        data class Failure(val code: String, val message: String) : AuthOutcome
    }

    override fun storedMembership(anchor: AirCatHomeAnchor): HomeMembershipDto? {
        val record = membershipStore.loadMembership(anchor.homeId) ?: return null
        return verifyMembership(record, anchor)
    }

    private fun verifyMembership(
        record: HomeMembershipStore.MembershipRecord,
        anchor: AirCatHomeAnchor,
    ): HomeMembershipDto? {
        if (record.sourceMichiId != anchor.sourceMichiId) return null
        return record.membership.takeIf {
            HomeMembershipVerifier.verify(
                it, anchor.authorityPublicKeyBase64Url, anchor.homeId,
            ) == HomeVerification.Valid
        }
    }

    override fun pendingRequest(anchor: AirCatHomeAnchor): HomeMembershipStore.PendingEnrollment? =
        membershipStore.loadPending(anchor.homeId)?.takeIf { it.sourceMichiId == anchor.sourceMichiId }

    /**
     * C06/KR-05: never collapse a storage failure into "no membership". The
     * trust screen uses this to show corrupt/unavailable/identity-mismatch
     * states without deleting the durable rows or recommending a re-link.
     */
    override suspend fun recoveryState(anchor: AirCatHomeAnchor): HomeEnrollmentRecovery {
        val identity = try {
            identityProvider()
        } catch (error: Exception) {
            null
        } ?: return HomeEnrollmentRecovery.IdentityUnavailable(
            "La identidad local no está disponible para verificar la membresía",
        )
        val membershipRead = try {
            membershipStore.readMembershipState(anchor.homeId)
        } catch (error: Exception) {
            return HomeEnrollmentRecovery.StorageUnavailable(
                error.message ?: error.javaClass.simpleName,
            )
        }
        when (membershipRead) {
            is MembershipRead.StorageUnavailable -> return HomeEnrollmentRecovery.StorageUnavailable(
                "El almacenamiento seguro de membresías no está disponible",
            )
            MembershipRead.Corrupt -> return HomeEnrollmentRecovery.Corrupt(
                "El registro de membresía está dañado",
            )
            is MembershipRead.Found -> {
                val record = membershipRead.record
                if (record.sourceMichiId != anchor.sourceMichiId ||
                    record.membership.deviceMichiId != identity.michiId
                ) {
                    return HomeEnrollmentRecovery.IdentityMismatch(
                        "La membresía guardada pertenece a otra identidad de dispositivo",
                    )
                }
                val verified = try {
                    verifyMembership(record, anchor)
                } catch (error: Exception) {
                    return HomeEnrollmentRecovery.StorageUnavailable(
                        error.message ?: error.javaClass.simpleName,
                    )
                }
                return if (verified != null) {
                    HomeEnrollmentRecovery.Valid(verified)
                } else {
                    HomeEnrollmentRecovery.Corrupt(
                        "La membresía guardada no verifica contra el ancla Home actual",
                    )
                }
            }
            MembershipRead.Absent -> Unit
        }
        val pendingRead = try {
            membershipStore.readPendingState(anchor.homeId)
        } catch (error: Exception) {
            return HomeEnrollmentRecovery.StorageUnavailable(
                error.message ?: error.javaClass.simpleName,
            )
        }
        return when (pendingRead) {
            is PendingRead.Found -> {
                if (pendingRead.pending.sourceMichiId != anchor.sourceMichiId) {
                    HomeEnrollmentRecovery.IdentityMismatch(
                        "La solicitud pendiente pertenece a otra identidad de dispositivo",
                    )
                } else {
                    HomeEnrollmentRecovery.Pending(pendingRead.pending.requestId)
                }
            }
            PendingRead.StorageUnavailable -> HomeEnrollmentRecovery.StorageUnavailable(
                "El almacenamiento seguro de la solicitud pendiente no está disponible",
            )
            PendingRead.Corrupt -> HomeEnrollmentRecovery.Corrupt(
                "El registro de la solicitud pendiente está dañado",
            )
            PendingRead.Absent -> HomeEnrollmentRecovery.Absent
        }
    }

    /**
     * KR-07: an unexpected throw or cancellation still has to leave a terminal
     * diagnostic event. Without this, logcat would show STARTED with no result
     * and the first divergent transition would be invisible.
     */
    private fun emitTerminalDiagnostic(
        operationId: String,
        origin: String,
        phase: PairingDiagnostics.Phase,
        result: PairingDiagnostics.Result,
        method: PairingDiagnostics.HttpMethod,
        path: String,
        code: String,
        startedAt: Long,
        persistence: PairingDiagnostics.Persistence? = null,
    ) {
        PairingDiagnostics.emit(
            PairingDiagnostics.Event(
                operationId = operationId,
                phase = phase,
                modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                result = result,
                origin = origin,
                method = method,
                path = path,
                contractCode = code,
                durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                persistence = persistence,
            ),
        )
    }

    /** A pending row with a malformed expiry is never treated as reusable. */
    private fun pendingStillValid(pending: HomeMembershipStore.PendingEnrollment): Boolean =
        runCatching { Instant.parse(pending.expiresAt).toEpochMilli() > clock() }.getOrDefault(false)

    /**
     * C06/KR-05: a request/refresh must not treat an unreadable pending row as
     * "no pending" and send a duplicate remote request. The store exposes the
     * typed read so this path can fail closed before the network call.
     */
    private sealed interface PendingLookup {
        data class Found(val pending: HomeMembershipStore.PendingEnrollment) : PendingLookup
        data object Absent : PendingLookup
        data object Corrupt : PendingLookup
        data object Foreign : PendingLookup
        data class Unavailable(val detail: String) : PendingLookup
    }

    private fun readPendingFor(anchor: AirCatHomeAnchor): PendingLookup {
        val read = try {
            membershipStore.readPendingState(anchor.homeId)
        } catch (error: Exception) {
            return PendingLookup.Unavailable(error.message ?: error.javaClass.simpleName)
        }
        return when (read) {
            is PendingRead.Found -> if (read.pending.sourceMichiId == anchor.sourceMichiId) {
                PendingLookup.Found(read.pending)
            } else {
                PendingLookup.Foreign
            }
            PendingRead.Absent -> PendingLookup.Absent
            PendingRead.Corrupt -> PendingLookup.Corrupt
            PendingRead.StorageUnavailable -> PendingLookup.Unavailable(
                "El almacenamiento seguro de solicitudes no está disponible",
            )
        }
    }

    private fun pendingLookupFailure(lookup: PendingLookup): Outcome.Failure? = when (lookup) {
        is PendingLookup.Found, PendingLookup.Absent -> null
        PendingLookup.Foreign -> Outcome.Failure(
            "PENDING_IDENTITY_MISMATCH",
            "Hay una solicitud pendiente guardada para otra identidad; no se envió una solicitud nueva",
        )
        PendingLookup.Corrupt -> Outcome.Failure(
            "MEMBERSHIP_STORE_CORRUPT",
            "El registro de solicitudes está dañado; no se envió una solicitud nueva",
        )
        is PendingLookup.Unavailable -> Outcome.Failure(
            "MEMBERSHIP_STORE_UNAVAILABLE",
            "${lookup.detail}; no se envió una solicitud nueva",
        )
    }

    suspend fun requestEnrollment(
        anchor: AirCatHomeAnchor,
        deviceName: String,
    ): Outcome = requestEnrollment(anchor, deviceName, DEFAULT_MOBILE_ROLES)

    /** Step 1-2: challenge + PoP + 202 pending request. Never grants membership. */
    override suspend fun requestEnrollment(
        anchor: AirCatHomeAnchor,
        deviceName: String,
        requestedRoles: List<String>,
    ): Outcome {
        val operationId = PairingDiagnostics.newOperationId()
        val startedAt = System.nanoTime()
        val origin = PairingDiagnostics.originId(anchor.sourceMichiId)
        PairingDiagnostics.emit(
            PairingDiagnostics.Event(
                operationId = operationId,
                phase = PairingDiagnostics.Phase.HOME_REQUEST_STARTED,
                modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                result = PairingDiagnostics.Result.STARTED,
                origin = origin,
                method = PairingDiagnostics.HttpMethod.POST,
                path = "/api/v1/home/enrollment/request",
            ),
        )
        val outcome = try {
            requestEnrollmentInternal(anchor, deviceName, requestedRoles)
        } catch (cancelled: CancellationException) {
            emitTerminalDiagnostic(
                operationId,
                origin,
                PairingDiagnostics.Phase.CANCELLATION,
                PairingDiagnostics.Result.CANCELLED,
                PairingDiagnostics.HttpMethod.POST,
                "/api/v1/home/enrollment/request",
                "LOCAL_CANCELLATION",
                startedAt,
            )
            throw cancelled
        } catch (error: Exception) {
            emitTerminalDiagnostic(
                operationId,
                origin,
                PairingDiagnostics.Phase.ERROR,
                PairingDiagnostics.Result.FAILED,
                PairingDiagnostics.HttpMethod.POST,
                "/api/v1/home/enrollment/request",
                "LOCAL_EXCEPTION",
                startedAt,
                PairingDiagnostics.Persistence.FAILED,
            )
            throw error
        }
        PairingDiagnostics.emit(
            PairingDiagnostics.Event(
                operationId = operationId,
                phase = when (outcome) {
                    is Outcome.Pending -> if (outcome.reused) {
                        PairingDiagnostics.Phase.HOME_REQUEST_REUSED
                    } else {
                        PairingDiagnostics.Phase.HOME_REQUEST_SENT
                    }
                    is Outcome.EnrolledOffline -> PairingDiagnostics.Phase.MEMBERSHIP_VERIFIED
                    is Outcome.Rejected -> PairingDiagnostics.Phase.APPROVAL
                    is Outcome.Failure -> PairingDiagnostics.Phase.ERROR
                },
                modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                result = if (outcome is Outcome.Failure || outcome is Outcome.Rejected) {
                    PairingDiagnostics.Result.FAILED
                } else {
                    PairingDiagnostics.Result.COMPLETED
                },
                origin = origin,
                method = PairingDiagnostics.HttpMethod.POST,
                path = "/api/v1/home/enrollment/request",
                contractCode = (outcome as? Outcome.Failure)?.code,
                durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                persistence = when (outcome) {
                    is Outcome.Pending, is Outcome.EnrolledOffline ->
                        PairingDiagnostics.Persistence.SAVED
                    is Outcome.Failure -> PairingDiagnostics.Persistence.FAILED
                    is Outcome.Rejected -> null
                },
                crypto = if (outcome is Outcome.Pending && !outcome.reused) {
                    PairingDiagnostics.Crypto.SIGNED
                } else {
                    null
                },
            ),
        )
        return outcome
    }

    private suspend fun requestEnrollmentInternal(
        anchor: AirCatHomeAnchor,
        deviceName: String,
        requestedRoles: List<String>,
    ): Outcome {
        // D-003/A04: validation order is deterministic. An invalid anchor is
        // reported as INVALID_ARGUMENT even when identity is unavailable or a
        // pending row would otherwise short-circuit the call.
        val invalid = validateAnchor(anchor) ?: validateDeviceName(deviceName)
            ?: validateRoles(requestedRoles)
        if (invalid != null) return Outcome.Failure("INVALID_ARGUMENT", invalid)
        val identity = identityProvider()
            ?: return Outcome.Failure("IDENTITY_UNAVAILABLE", "La identidad local no está disponible")
        // KR-11: a live pending row is already the remote request. Reuse it
        // instead of creating a duplicate after a local cancellation or a
        // repeated tap; only an expired or differently-shaped request is replaced.
        // A corrupt/unavailable/foreign row fails closed: sending a new request
        // while the durable truth is unknown could create a second enrollment.
        val pendingLookup = readPendingFor(anchor)
        pendingLookupFailure(pendingLookup)?.let { return it }
        (pendingLookup as? PendingLookup.Found)
            ?.pending
            ?.takeIf {
                it.deviceName == deviceName.trim() &&
                    it.requestedRoles == requestedRoles.distinct() &&
                    pendingStillValid(it)
            }
            ?.let { return Outcome.Pending(it.requestId, it.expiresAt, reused = true) }
        val client = runCatching { newClient(anchor, identity) }.getOrElse {
            return Outcome.Failure("TLS_PIN_INVALID", it.message ?: "No se pudo crear el transporte Home")
        }
        return try {
            val challenge = client.homeEnrollmentChallenge(
                HomeEnrollmentChallengeRequestDto(
                    homeId = anchor.homeId,
                    clientMichiId = identity.michiId,
                    clientPublicKey = identity.publicKeyBase64Url,
                ),
            ).getOrElse { return failure(it) }
            validateChallenge(challenge.homeId, challenge.serverMichiId, challenge.serverPublicKey,
                challenge.challengeId, challenge.challengeNonce, challenge.expiresIn, 600, anchor)
                ?.let { return Outcome.Failure("UNTRUSTED_CHALLENGE", it) }

            val signature = identity.signCanonicalPayload(
                HomeAuthTranscript.enrollmentPop(
                    homeId = anchor.homeId,
                    serverMichiId = challenge.serverMichiId,
                    clientMichiId = identity.michiId,
                    clientPublicKey = identity.publicKeyBase64Url,
                    challengeId = challenge.challengeId,
                    challengeNonce = challenge.challengeNonce,
                ),
            )
            val response = client.homeEnrollmentRequest(
                HomeEnrollmentRequestDto(
                    homeId = anchor.homeId,
                    challengeId = challenge.challengeId,
                    clientMichiId = identity.michiId,
                    clientPublicKey = identity.publicKeyBase64Url,
                    deviceName = deviceName.trim(),
                    deviceType = "mobile",
                    requestedRoles = requestedRoles.distinct(),
                    clientSignature = signature,
                ),
            ).getOrElse { return failure(it) }

            if (response.homeId != anchor.homeId || response.clientMichiId != identity.michiId) {
                return Outcome.Failure("ENROLLMENT_RESPONSE_MISMATCH", "La respuesta no corresponde a este Home")
            }
            if (response.status != "pending") {
                return Outcome.Rejected(response.status)
            }
            if (!isUuid(response.requestId) || response.claimToken.length !in 16..512) {
                return Outcome.Failure("ENROLLMENT_RESPONSE_INVALID", "Solicitud o claim token inválido")
            }
            val pending = HomeMembershipStore.PendingEnrollment(
                requestId = response.requestId,
                claimToken = response.claimToken,
                homeId = anchor.homeId,
                sourceMichiId = anchor.sourceMichiId,
                deviceName = deviceName.trim(),
                requestedRoles = requestedRoles.distinct(),
                expiresAt = response.expiresAt,
                createdAtMillis = clock(),
            )
            if (!membershipStore.savePendingAndResetOutcome(pending)) {
                return Outcome.Failure("PENDING_PERSISTENCE_FAILED", "No se pudo guardar la solicitud pendiente")
            }
            Outcome.Pending(response.requestId, response.expiresAt)
        } finally {
            client.close()
        }
    }

    suspend fun awaitApproval(
        anchor: AirCatHomeAnchor,
    ): Outcome = awaitApproval(anchor, maxAttempts = 150, intervalMillis = 2_000)

    /** Step 7-8: bounded polling; approval is performed externally by the Home admin. */
    override suspend fun awaitApproval(
        anchor: AirCatHomeAnchor,
        maxAttempts: Int,
        intervalMillis: Long,
    ): Outcome {
        if (maxAttempts < 1) return Outcome.Failure("INVALID_ARGUMENT", "maxAttempts debe ser >= 1")
        var last: Outcome = Outcome.Pending("", "")
        repeat(maxAttempts) {
            currentCoroutineContext().ensureActive()
            last = refreshEnrollment(anchor)
            if (last !is Outcome.Pending) return last
            delay(intervalMillis)
        }
        return last
    }

    /** One idempotent status read; persists a verified membership on approval. */
    override suspend fun refreshEnrollment(anchor: AirCatHomeAnchor): Outcome {
        val operationId = PairingDiagnostics.newOperationId()
        val startedAt = System.nanoTime()
        val origin = PairingDiagnostics.originId(anchor.sourceMichiId)
        PairingDiagnostics.emit(
            PairingDiagnostics.Event(
                operationId = operationId,
                phase = PairingDiagnostics.Phase.RECONCILIATION,
                modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                result = PairingDiagnostics.Result.STARTED,
                origin = origin,
                method = PairingDiagnostics.HttpMethod.GET,
                path = "/api/v1/home/enrollment/{id}/status",
            ),
        )
        val outcome = try {
            refreshEnrollmentInternal(anchor)
        } catch (cancelled: CancellationException) {
            emitTerminalDiagnostic(
                operationId,
                origin,
                PairingDiagnostics.Phase.CANCELLATION,
                PairingDiagnostics.Result.CANCELLED,
                PairingDiagnostics.HttpMethod.GET,
                "/api/v1/home/enrollment/{id}/status",
                "LOCAL_CANCELLATION",
                startedAt,
            )
            throw cancelled
        } catch (error: Exception) {
            emitTerminalDiagnostic(
                operationId,
                origin,
                PairingDiagnostics.Phase.ERROR,
                PairingDiagnostics.Result.FAILED,
                PairingDiagnostics.HttpMethod.GET,
                "/api/v1/home/enrollment/{id}/status",
                "LOCAL_EXCEPTION",
                startedAt,
                PairingDiagnostics.Persistence.FAILED,
            )
            throw error
        }
        PairingDiagnostics.emit(
            PairingDiagnostics.Event(
                operationId = operationId,
                phase = when (outcome) {
                    is Outcome.Pending -> PairingDiagnostics.Phase.RECONCILIATION
                    is Outcome.EnrolledOffline -> PairingDiagnostics.Phase.MEMBERSHIP_VERIFIED
                    is Outcome.Rejected -> PairingDiagnostics.Phase.APPROVAL
                    is Outcome.Failure -> PairingDiagnostics.Phase.ERROR
                },
                modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                result = when (outcome) {
                    is Outcome.Pending, is Outcome.EnrolledOffline ->
                        PairingDiagnostics.Result.COMPLETED
                    is Outcome.Rejected, is Outcome.Failure -> PairingDiagnostics.Result.FAILED
                },
                origin = origin,
                method = PairingDiagnostics.HttpMethod.GET,
                path = "/api/v1/home/enrollment/{id}/status",
                contractCode = when (outcome) {
                    is Outcome.Failure -> outcome.code
                    is Outcome.Rejected -> when (outcome.status.lowercase()) {
                        "rejected" -> "ENROLLMENT_REJECTED"
                        "expired" -> "ENROLLMENT_EXPIRED"
                        else -> "ENROLLMENT_TERMINAL"
                    }
                    else -> null
                },
                durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                persistence = when (outcome) {
                    is Outcome.EnrolledOffline, is Outcome.Rejected ->
                        PairingDiagnostics.Persistence.SAVED
                    is Outcome.Failure -> PairingDiagnostics.Persistence.FAILED
                    is Outcome.Pending -> null
                },
                crypto = if (outcome is Outcome.EnrolledOffline) {
                    PairingDiagnostics.Crypto.VERIFIED
                } else {
                    null
                },
            ),
        )
        return outcome
    }

    private suspend fun refreshEnrollmentInternal(anchor: AirCatHomeAnchor): Outcome {
        // D-003: security validation precedes the pending-row lookup, so an
        // invalid or replaced anchor is never reported as NO_PENDING_ENROLLMENT.
        validateAnchor(anchor)?.let { return Outcome.Failure("INVALID_ANCHOR", it) }
        val identity = identityProvider()
            ?: return Outcome.Failure("IDENTITY_UNAVAILABLE", "La identidad local no está disponible")
        val pendingLookup = readPendingFor(anchor)
        pendingLookupFailure(pendingLookup)?.let { return it }
        val pending = (pendingLookup as? PendingLookup.Found)?.pending
            ?: return Outcome.Failure("NO_PENDING_ENROLLMENT", "No hay una solicitud pendiente para este Home")
        val client = runCatching { newClient(anchor, identity) }.getOrElse {
            return Outcome.Failure("TLS_PIN_INVALID", it.message ?: "No se pudo crear el transporte Home")
        }
        return try {
            val status = client.homeEnrollmentStatus(pending.requestId, pending.claimToken)
                .getOrElse { error ->
                    if (error is LinkException.ServerError &&
                        (error.code == "ENROLLMENT_NOT_FOUND" || error.code == "NOT_FOUND")) {
                        return recordTerminal(anchor, pending, "expired")
                    }
                    return failure(error)
                }
            when (status.status) {
                "pending" -> Outcome.Pending(status.requestId, pending.expiresAt)
                "rejected", "expired" -> recordTerminal(anchor, pending, status.status)
                "approved" -> verifyAndStore(anchor, identity, status)
                else -> Outcome.Failure("UNKNOWN_ENROLLMENT_STATUS", "Estado de enrollment no reconocido")
            }
        } finally {
            client.close()
        }
    }

    /**
     * One atomic terminal write. The store fences the expected request against
     * the live pending row, membership and outcome; a stale P1 terminal must
     * never publish rejected state over a newer P2.
     */
    private fun recordTerminal(
        anchor: AirCatHomeAnchor,
        pending: HomeMembershipStore.PendingEnrollment,
        status: String,
    ): Outcome {
        val stored = membershipStore.saveTerminalEnrollmentIf(
            homeId = anchor.homeId,
            expectedRequestId = pending.requestId,
            outcome = HomeMembershipStore.LastEnrollmentOutcome(
                homeId = anchor.homeId,
                status = status,
                storedAtMillis = clock(),
                requestId = pending.requestId,
            ),
        )
        return when (stored) {
            MembershipWriteResult.SAVED -> Outcome.Rejected(status)
            MembershipWriteResult.STORAGE_FAILED -> Outcome.Failure(
                "MEMBERSHIP_PERSISTENCE_FAILED",
                "No se pudo persistir el resultado del enrollment",
            )
            MembershipWriteResult.SUPERSEDED -> {
                // A later request/certificate already won: surface only the
                // live newer pending row, never the request we just lost.
                val newer = pendingRequest(anchor)?.takeIf { it.requestId != pending.requestId }
                if (newer != null) {
                    Outcome.Pending(newer.requestId, newer.expiresAt)
                } else {
                    Outcome.Failure(
                        "ENROLLMENT_SUPERSEDED",
                        "La respuesta terminal pertenece a una solicitud anterior",
                    )
                }
            }
        }
    }

    /**
     * Step 9-12. The caller supplies the pinned client whose lifetime will hold
     * the session token; the token is published only after full verification.
     */
    suspend fun authenticate(
        anchor: AirCatHomeAnchor,
        client: LinkClient,
    ): AuthOutcome {
        val operationId = PairingDiagnostics.newOperationId()
        val startedAt = System.nanoTime()
        val origin = PairingDiagnostics.originId(anchor.sourceMichiId)
        PairingDiagnostics.emit(
            PairingDiagnostics.Event(
                operationId = operationId,
                phase = PairingDiagnostics.Phase.AUTHENTICATION,
                modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                result = PairingDiagnostics.Result.STARTED,
                origin = origin,
                method = PairingDiagnostics.HttpMethod.POST,
                path = "/api/v1/auth/session",
            ),
        )
        val outcome = try {
            authenticateInternal(anchor, client)
        } catch (cancelled: CancellationException) {
            emitTerminalDiagnostic(
                operationId = operationId,
                origin = origin,
                phase = PairingDiagnostics.Phase.CANCELLATION,
                result = PairingDiagnostics.Result.CANCELLED,
                method = PairingDiagnostics.HttpMethod.POST,
                path = "/api/v1/auth/session",
                code = "LOCAL_CANCELLATION",
                startedAt = startedAt,
            )
            throw cancelled
        } catch (error: Exception) {
            emitTerminalDiagnostic(
                operationId = operationId,
                origin = origin,
                phase = PairingDiagnostics.Phase.ERROR,
                result = PairingDiagnostics.Result.FAILED,
                method = PairingDiagnostics.HttpMethod.POST,
                path = "/api/v1/auth/session",
                code = "LOCAL_EXCEPTION",
                startedAt = startedAt,
                persistence = PairingDiagnostics.Persistence.FAILED,
            )
            throw error
        }
        PairingDiagnostics.emit(
            PairingDiagnostics.Event(
                operationId = operationId,
                phase = PairingDiagnostics.Phase.AUTHENTICATION,
                modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                result = if (outcome is AuthOutcome.Authenticated) {
                    PairingDiagnostics.Result.COMPLETED
                } else {
                    PairingDiagnostics.Result.FAILED
                },
                origin = origin,
                method = PairingDiagnostics.HttpMethod.POST,
                path = "/api/v1/auth/session",
                contractCode = (outcome as? AuthOutcome.Failure)?.code,
                durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                crypto = when (outcome) {
                    is AuthOutcome.Authenticated -> PairingDiagnostics.Crypto.VERIFIED
                    is AuthOutcome.Failure -> when (outcome.code) {
                        "SERVER_AUTH_REJECTED", "UNTRUSTED_CHALLENGE" ->
                            PairingDiagnostics.Crypto.INVALID
                        else -> null
                    }
                },
            ),
        )
        return outcome
    }

    private suspend fun authenticateInternal(
        anchor: AirCatHomeAnchor,
        client: LinkClient,
    ): AuthOutcome {
        val identity = identityProvider()
            ?: return AuthOutcome.Failure("IDENTITY_UNAVAILABLE", "La identidad local no está disponible")
        validateAnchor(anchor)?.let { return AuthOutcome.Failure("INVALID_ANCHOR", it) }
        // C06/KR-05: authenticate must not report a corrupt/unreadable store as
        // NOT_ENROLLED (which would invite a destructive re-link). Read the
        // typed state and surface the real, non-destructive condition.
        val membershipRead = try {
            membershipStore.readMembershipState(anchor.homeId)
        } catch (error: Exception) {
            return AuthOutcome.Failure(
                "MEMBERSHIP_STORE_UNAVAILABLE",
                error.message ?: "El almacenamiento de membresías no está disponible",
            )
        }
        val record = when (membershipRead) {
            is MembershipRead.Found -> membershipRead.record
            MembershipRead.Absent -> return AuthOutcome.Failure(
                "NOT_ENROLLED",
                "No hay una membresía verificada para este Home",
            )
            MembershipRead.Corrupt -> return AuthOutcome.Failure(
                "MEMBERSHIP_STORE_CORRUPT",
                "El registro de membresía está dañado; no se borró ningún dato",
            )
            MembershipRead.StorageUnavailable -> return AuthOutcome.Failure(
                "MEMBERSHIP_STORE_UNAVAILABLE",
                "El almacenamiento seguro de membresías no está disponible",
            )
        }
        if (record.sourceMichiId != anchor.sourceMichiId) {
            return AuthOutcome.Failure(
                "MEMBERSHIP_SUPERSEDED",
                "La membresía guardada pertenece a otro origen Home",
            )
        }
        // A record for another device identity is a replaced membership, not a
        // corrupt one: report the identity change before judging its signature.
        if (record.membership.deviceMichiId != identity.michiId ||
            record.membership.devicePublicKey != identity.publicKeyBase64Url) {
            return AuthOutcome.Failure("IDENTITY_CHANGED", "La membresía pertenece a otra identidad local")
        }
        val membership = record.membership.takeIf {
            HomeMembershipVerifier.verify(
                it, anchor.authorityPublicKeyBase64Url, anchor.homeId,
            ) == HomeVerification.Valid
        } ?: return AuthOutcome.Failure(
            "MEMBERSHIP_STORE_CORRUPT",
            "La membresía guardada no verifica contra el ancla Home actual",
        )
        val challenge = client.homeAuthChallenge(
            HomeDeviceAuthChallengeRequestDto(
                clientMichiId = identity.michiId,
                clientPublicKey = identity.publicKeyBase64Url,
                homeId = anchor.homeId,
            ),
        ).getOrElse { return authFailure(it) }
        validateChallenge(null, challenge.serverMichiId, challenge.serverPublicKey,
            challenge.challengeId, challenge.challengeNonce, challenge.expiresIn, 300, anchor)
            ?.let { return AuthOutcome.Failure("UNTRUSTED_CHALLENGE", it) }

        val signature = identity.signCanonicalPayload(
            HomeAuthTranscript.deviceAuth(
                homeId = anchor.homeId,
                serverMichiId = challenge.serverMichiId,
                clientMichiId = identity.michiId,
                challengeId = challenge.challengeId,
                challengeNonce = challenge.challengeNonce,
            ),
        )
        val response = client.homeAuthSession(
            HomeAuthSessionRequestDto(
                challengeId = challenge.challengeId,
                clientMichiId = identity.michiId,
                membership = membership,
                clientSignature = signature,
            ),
        ).getOrElse { return authFailure(it) }

        when (val verification = HomeServerSessionVerifier.verify(
            response = response,
            homeRootPublicKeyBase64Url = anchor.authorityPublicKeyBase64Url,
            expectedHomeId = anchor.homeId,
            expectedServerMichiId = challenge.serverMichiId,
            clientMichiId = identity.michiId,
            challengeId = challenge.challengeId,
        )) {
            is HomeSessionVerification.Invalid ->
                return AuthOutcome.Failure("SERVER_AUTH_REJECTED", verification.reason)
            is HomeSessionVerification.Verified -> {
                client.acceptVerifiedHomeSession(
                    verification.session,
                    clock(),
                    trustSpkiSha256 = anchor.tlsSpkiSha256,
                )
                return AuthOutcome.Authenticated(response.expiresIn)
            }
        }
    }

    private fun verifyAndStore(
        anchor: AirCatHomeAnchor,
        identity: MichiSigner,
        status: HomeEnrollmentStatusResponseDto,
    ): Outcome {
        if (status.homeId != anchor.homeId) {
            return Outcome.Failure("HOME_MISMATCH", "El estado pertenece a otro Home")
        }
        val rootKey = status.homeRootPublicKey
            ?: return Outcome.Failure("MISSING_ROOT_KEY", "El servidor no envió la clave raíz")
        if (rootKey != anchor.authorityPublicKeyBase64Url) {
            return Outcome.Failure("ROOT_KEY_CHANGED", "La raíz Home cambió; se requiere un QR administrativo nuevo")
        }
        val membership = status.membership
            ?: return Outcome.Failure("MISSING_MEMBERSHIP", "Aprobado sin certificado de membresía")
        if (membership.deviceMichiId != identity.michiId ||
            membership.devicePublicKey != identity.publicKeyBase64Url) {
            return Outcome.Failure("IDENTITY_MISMATCH", "La membresía no corresponde a esta identidad")
        }
        when (val verified = HomeMembershipVerifier.verify(membership, rootKey, anchor.homeId)) {
            HomeVerification.Valid -> Unit
            is HomeVerification.Invalid ->
                return Outcome.Failure("INVALID_MEMBERSHIP", verified.reason)
        }
        val record = HomeMembershipStore.MembershipRecord(
            homeId = anchor.homeId,
            sourceMichiId = anchor.sourceMichiId,
            membership = membership,
            storedAtMillis = clock(),
            enrollmentRequestId = status.requestId,
        )
        return when (
            membershipStore.saveMembershipIf(anchor.homeId, status.requestId, record)
        ) {
            MembershipWriteResult.SAVED -> Outcome.EnrolledOffline(membership)
            MembershipWriteResult.SUPERSEDED -> Outcome.Failure(
                "ENROLLMENT_SUPERSEDED",
                "Una solicitud o membresía más reciente reemplazó esta aprobación",
            )
            MembershipWriteResult.STORAGE_FAILED -> Outcome.Failure(
                "MEMBERSHIP_PERSISTENCE_FAILED",
                "No se pudo guardar la membresía de forma durable",
            )
        }
    }

    private fun newClient(anchor: AirCatHomeAnchor, identity: MichiSigner): LinkClient =
        clientFactory(anchor.pinnedBaseUrl, anchor.tlsSpkiSha256, identity.michiId)

    private fun validateAnchor(anchor: AirCatHomeAnchor): String? = when {
        !MichiIdentityHash.isMichiId(anchor.homeId) -> "home_id inválido"
        !MichiIdentityHash.isMichiId(anchor.sourceMichiId) -> "origen inválido"
        anchor.authorityMichiId != anchor.homeId -> "autoridad y home_id no coinciden"
        MichiIdentityHash.deriveMichiId(anchor.authorityPublicKeyBase64Url) != anchor.homeId ->
            "la clave raíz no deriva del home_id"
        anchor.authorityPublicKeyBase64Url.length != 43 ||
            MichiBase64Url.decodeExactly(anchor.authorityPublicKeyBase64Url, 32) == null ->
            "clave raíz inválida"
        !anchor.pinnedBaseUrl.startsWith("https://") -> "se requiere HTTPS"
        anchor.tlsSpkiSha256.length != 51 || !anchor.tlsSpkiSha256.startsWith("sha256/") ->
            "pin SPKI inválido"
        else -> null
    }

    private fun validateDeviceName(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> "nombre de dispositivo requerido"
            trimmed.length > 128 -> "nombre de dispositivo demasiado largo"
            trimmed.any { it.code < 0x20 } -> "nombre de dispositivo contiene controles"
            else -> null
        }
    }

    private fun validateRoles(roles: List<String>): String? = when {
        roles.isEmpty() -> "se requiere al menos un rol"
        roles.distinct().size != roles.size -> "roles duplicados"
        roles.any { it !in HomeRoles.CANONICAL } -> "rol no canónico"
        else -> null
    }

    private fun validateChallenge(
        homeId: String?,
        serverMichiId: String,
        serverPublicKey: String,
        challengeId: String,
        nonce: String,
        expiresIn: Int,
        maxExpiry: Int,
        anchor: AirCatHomeAnchor,
    ): String? = when {
        homeId != null && homeId != anchor.homeId -> "home_id no coincide con el ancla"
        serverMichiId != anchor.sourceMichiId -> "servidor no coincide con el ancla"
        MichiIdentityHash.deriveMichiId(serverPublicKey) != serverMichiId -> "clave del servidor incoherente"
        !isUuid(challengeId) -> "challenge_id inválido"
        nonce.length !in 22..86 || MichiBase64Url.decode(nonce) == null -> "nonce inválido"
        expiresIn !in 1..maxExpiry -> "expiración de challenge inválida"
        else -> null
    }

    private fun isUuid(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)

    private fun failure(error: Throwable): Outcome.Failure {
        val code = when (error) {
            is LinkException.MemberRevoked -> "MEMBER_REVOKED"
            is LinkException.HomeSessionRequired -> "HOME_SESSION_REQUIRED"
            is LinkException.TlsRequired -> "TLS_REQUIRED"
            is LinkException.RevocationStoreUnavailable -> "REVOCATION_STORE_UNAVAILABLE"
            is LinkException.MembershipRejected -> error.code
            is LinkException.ServerError -> error.code
            is LinkException.Unauthorized -> "UNAUTHORIZED"
            is LinkException.Forbidden -> "FORBIDDEN"
            is LinkException.QueueDegraded -> "QUEUE_DEGRADED"
            else -> "NETWORK_ERROR"
        }
        return Outcome.Failure(code, error.message ?: "Fallo de enrollment")
    }

    private fun authFailure(error: Throwable): AuthOutcome.Failure {
        val mapped = failure(error)
        return AuthOutcome.Failure(mapped.code, mapped.message)
    }

    companion object {
        val DEFAULT_MOBILE_ROLES = listOf("mobile_player", "remote_controller", "sync_client")
    }
}
