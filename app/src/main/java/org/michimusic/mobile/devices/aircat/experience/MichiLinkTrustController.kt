package org.michimusic.mobile.devices.aircat.experience

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.michimusic.link.home.HomeEnrollmentPhase
import org.michimusic.mobile.devices.aircat.AirCatHomeTrustAdmin
import org.michimusic.mobile.devices.home.HomeEnrollmentCoordinator
import org.michimusic.mobile.devices.home.HomeEnrollmentRecovery
import org.michimusic.mobile.devices.home.HomeEnrollmentService
import org.michimusic.mobile.devices.home.HomeSessionAuthenticator
import org.michimusic.mobile.devices.home.HomeSessionException
import org.michimusic.mobile.diagnostics.PairingDiagnostics

/**
 * A71-09: owns every transition of the trust screen.
 *
 * The composable never reads the Keystore and never decides that a revocation
 * succeeded; it renders [state] and emits [MichiLinkTrustIntent]. A confirmation
 * always carries the exact snapshot it displayed, and a second confirmation
 * while one is in flight is ignored so a double tap cannot issue two destructive
 * commits.
 */
internal class MichiLinkTrustController(
    private val scope: CoroutineScope,
    private val admin: MichiLinkTrustAdmin,
    private val homeTrust: AirCatHomeTrustAdmin? = null,
    private val enrollment: HomeEnrollmentService? = null,
    private val sessionAuthority: HomeSessionAuthenticator? = null,
) {

    private val _state = MutableStateFlow(
        MichiLinkTrustState(enrollmentAvailable = enrollment != null && homeTrust != null),
    )
    val state: StateFlow<MichiLinkTrustState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var enrollmentJob: Job? = null
    private var loadToken = 0
    private var activeEnrollmentSource: String? = null
    private var enrollmentEpoch = 0L

    private fun beginEnrollment(sourceMichiId: String): Long {
        enrollmentEpoch += 1
        activeEnrollmentSource = sourceMichiId
        enrollmentJob?.cancel()
        return enrollmentEpoch
    }

    private fun enrollmentIsCurrent(epoch: Long, sourceMichiId: String): Boolean =
        epoch == enrollmentEpoch && activeEnrollmentSource == sourceMichiId

    private fun finishEnrollment(epoch: Long) {
        if (epoch == enrollmentEpoch) activeEnrollmentSource = null
    }

    fun dispatch(intent: MichiLinkTrustIntent) {
        when (intent) {
            MichiLinkTrustIntent.Refresh -> if (!_state.value.busy) load()

            is MichiLinkTrustIntent.RequestSourceRevocation -> if (_state.value.canRequest) {
                _state.value = _state.value.copy(
                    pending = MichiLinkTrustPending.Source(intent.source),
                    notice = null,
                )
            }

            is MichiLinkTrustIntent.RequestHomeRevocation -> if (_state.value.canRequest) {
                _state.value = _state.value.copy(
                    pending = MichiLinkTrustPending.Home(intent.home),
                    notice = null,
                )
            }

            MichiLinkTrustIntent.ConfirmRevocation -> confirm()
            MichiLinkTrustIntent.CancelRevocation ->
                _state.value = _state.value.copy(pending = null)
            MichiLinkTrustIntent.DismissNotice ->
                _state.value = _state.value.copy(notice = null)

            is MichiLinkTrustIntent.RequestEnrollment -> requestEnrollment(intent.source)
            is MichiLinkTrustIntent.RefreshEnrollment -> refreshEnrollment(intent.sourceMichiId)
            is MichiLinkTrustIntent.PollEnrollment -> pollEnrollment(intent.sourceMichiId)
            is MichiLinkTrustIntent.AuthenticateEnrollment -> authenticate(intent.sourceMichiId)
            is MichiLinkTrustIntent.CancelEnrollment -> {
                val sourceId = intent.sourceMichiId
                if (activeEnrollmentSource != sourceId) return
                enrollmentEpoch += 1
                activeEnrollmentSource = null
                enrollmentJob?.cancel()
                enrollmentJob = null
                releaseEnrollmentBusy(sourceId)
            }
        }
    }

    /** Publishes one enrollment state and keeps the per-source map in sync. */
    private fun publish(next: MichiLinkTrustState) {
        val enrollmentState = next.enrollment
        val sourceId = enrollmentState.sourceMichiId
        _state.value = next.copy(
            enrollments = if (sourceId.isNullOrBlank()) {
                next.enrollments
            } else {
                next.enrollments + (sourceId to enrollmentState)
            },
        )
    }

    private fun anchorFor(sourceMichiId: String) =
        homeTrust?.anchorForSource(sourceMichiId)

    private fun requestEnrollment(source: org.michimusic.mobile.devices.aircat.AirCatEnrolledHomeSource) {
        if (!_state.value.canEnroll || _state.value.busy) return
        val anchor = anchorFor(source.sourceMichiId) ?: run {
            publish(
                _state.value.copy(
                    enrollment = HomeEnrollmentUiState(
                        sourceMichiId = source.sourceMichiId,
                        phase = HomeEnrollmentPhase.ERROR,
                        message = "El ancla Home local ya no existe; volvé a escanear el QR administrativo",
                    ),
                ),
            )
            return
        }
        val epoch = beginEnrollment(source.sourceMichiId)
        publish(
            _state.value.copy(
                busy = true,
                enrollment = HomeEnrollmentUiState(
                    sourceMichiId = source.sourceMichiId,
                    phase = HomeEnrollmentPhase.ENROLLMENT_PENDING,
                    busy = true,
                    message = "Solicitando membresía…",
                ),
            ),
        )
        enrollmentJob = launchEnrollment(
            epoch,
            source.sourceMichiId,
            PairingDiagnostics.Phase.HOME_REQUEST_STARTED,
        ) {
            enrollment!!.requestEnrollment(anchor, "Michi Music Mobile").toUi(source.sourceMichiId)
        }
    }

    private fun refreshEnrollment(sourceMichiId: String) {
        if (!_state.value.canEnroll || _state.value.busy) return
        val anchor = anchorFor(sourceMichiId) ?: return
        val epoch = beginEnrollment(sourceMichiId)
        publish(
            _state.value.copy(
                busy = true,
                enrollment = _state.value.enrollmentFor(sourceMichiId)
                    ?.copy(busy = true, message = "Consultando aprobación…")
                    ?: HomeEnrollmentUiState(
                        sourceMichiId = sourceMichiId,
                        phase = HomeEnrollmentPhase.ENROLLMENT_PENDING,
                        busy = true,
                        message = "Consultando aprobación…",
                    ),
            ),
        )
        enrollmentJob = launchEnrollment(
            epoch,
            sourceMichiId,
            PairingDiagnostics.Phase.RECONCILIATION,
        ) {
            val outcome = enrollment!!.refreshEnrollment(anchor)
            if (outcome is HomeEnrollmentCoordinator.Outcome.EnrolledOffline) {
                sessionAuthority?.clearRevocation(anchor.homeId)
            }
            outcome.toUi(sourceMichiId)
        }
    }

    private fun pollEnrollment(sourceMichiId: String) {
        if (!_state.value.canEnroll || _state.value.busy) return
        val anchor = anchorFor(sourceMichiId) ?: return
        val epoch = beginEnrollment(sourceMichiId)
        publish(
            _state.value.copy(
                busy = true,
                enrollment = _state.value.enrollmentFor(sourceMichiId)
                    ?.copy(
                        busy = true,
                        phase = HomeEnrollmentPhase.ENROLLMENT_PENDING,
                        message = "Esperando aprobación del administrador…",
                    )
                    ?: HomeEnrollmentUiState(
                        sourceMichiId = sourceMichiId,
                        phase = HomeEnrollmentPhase.ENROLLMENT_PENDING,
                        busy = true,
                        message = "Esperando aprobación del administrador…",
                    ),
            ),
        )
        enrollmentJob = launchEnrollment(
            epoch,
            sourceMichiId,
            PairingDiagnostics.Phase.APPROVAL,
        ) {
            val outcome = enrollment!!.awaitApproval(anchor, maxAttempts = 15, intervalMillis = 2_000)
            when (outcome) {
                is HomeEnrollmentCoordinator.Outcome.EnrolledOffline -> {
                    sessionAuthority?.clearRevocation(anchor.homeId)
                    outcome.toUi(sourceMichiId)
                }
                is HomeEnrollmentCoordinator.Outcome.Pending -> outcome.toUi(sourceMichiId).copy(
                    // C04/D-006: the bounded wait window ending must not look
                    // like a fresh submission or erase a durable request.
                    message = "La espera terminó; la solicitud sigue pendiente y guardada. " +
                        "Consultá el estado o volvé a esperar.",
                )
                else -> outcome.toUi(sourceMichiId)
            }
        }
    }

    private fun authenticate(sourceMichiId: String) {
        if (!_state.value.canEnroll || _state.value.busy) return
        val anchor = anchorFor(sourceMichiId) ?: return
        val authority = sessionAuthority ?: return
        val epoch = beginEnrollment(sourceMichiId)
        publish(
            _state.value.copy(
                busy = true,
                enrollment = _state.value.enrollmentFor(sourceMichiId)
                    ?.copy(
                        busy = true,
                        phase = HomeEnrollmentPhase.ENROLLED_OFFLINE,
                        message = "Autenticando sesión Home…",
                    )
                    ?: HomeEnrollmentUiState(
                        sourceMichiId = sourceMichiId,
                        phase = HomeEnrollmentPhase.ENROLLED_OFFLINE,
                        busy = true,
                        message = "Autenticando sesión Home…",
                    ),
            ),
        )
        enrollmentJob = launchEnrollment(
            epoch,
            sourceMichiId,
            PairingDiagnostics.Phase.AUTHENTICATION,
        ) {
            val result = authority.ensureAuthenticated(anchor)
            val error = result.exceptionOrNull()
            if (result.isSuccess) {
                HomeEnrollmentUiState(
                    sourceMichiId = sourceMichiId,
                    phase = HomeEnrollmentPhase.AUTHENTICATED_ONLINE,
                    message = "Sesión Home verificada en memoria",
                )
            } else {
                val code = (error as? HomeSessionException)?.code
                HomeEnrollmentUiState(
                    sourceMichiId = sourceMichiId,
                    phase = when (code) {
                        "MEMBER_REVOKED" -> HomeEnrollmentPhase.REVOKED
                        "MEMBERSHIP_STALE" -> HomeEnrollmentPhase.STALE
                        "MEMBERSHIP_STORE_CORRUPT" -> HomeEnrollmentPhase.STORE_CORRUPT
                        "TLS_REQUIRED", "TLS_PIN_INVALID", "TLS_TRUST_FAILED",
                        "IDENTITY_CHANGED", "IDENTITY_MISMATCH",
                        "SESSION_STORE_UNAVAILABLE", "MEMBERSHIP_STORE_UNAVAILABLE",
                        "MEMBERSHIP_SUPERSEDED" -> HomeEnrollmentPhase.ERROR
                        else -> HomeEnrollmentPhase.ENROLLED_OFFLINE
                    },
                    message = homeSessionFailureMessage(code, error?.message),
                    // Requesting membership again cannot repair an unreadable
                    // store or a TLS/anchor mismatch; the row stays honest and
                    // the user is directed to the actionable step instead.
                    recoveryBlocked = code in setOf(
                        "TLS_REQUIRED",
                        "TLS_PIN_INVALID",
                        "TLS_TRUST_FAILED",
                        "SESSION_STORE_UNAVAILABLE",
                        "MEMBERSHIP_STORE_UNAVAILABLE",
                        "MEMBERSHIP_STORE_CORRUPT",
                    ),
                )
            }
        }
    }

    /**
     * A02/KR-09, A05/KR-12: one finalization path for every enrollment
     * operation. A result is published only while it still owns the source;
     * cancellation keeps propagating; an unexpected exception becomes a visible
     * error instead of a permanently busy row; the active slot is released
     * after publication, never before another operation could observe it.
     */
    private fun launchEnrollment(
        epoch: Long,
        sourceMichiId: String,
        diagnosticPhase: PairingDiagnostics.Phase,
        block: suspend () -> HomeEnrollmentUiState,
    ): Job = scope.launch {
        val operationId = PairingDiagnostics.newOperationId()
        val startedAt = System.nanoTime()
        val origin = PairingDiagnostics.originId(sourceMichiId)
        fun diagnostic(
            phase: PairingDiagnostics.Phase,
            result: PairingDiagnostics.Result,
            code: String? = null,
        ) {
            PairingDiagnostics.emit(
                PairingDiagnostics.Event(
                    operationId = operationId,
                    phase = phase,
                    modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                    result = result,
                    origin = origin,
                    epoch = epoch,
                    durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                    contractCode = code,
                ),
            )
        }
        diagnostic(diagnosticPhase, PairingDiagnostics.Result.STARTED)
        try {
            val next = block()
            if (!enrollmentIsCurrent(epoch, sourceMichiId)) return@launch
            publish(_state.value.copy(busy = false, enrollment = next))
            diagnostic(
                if (next.phase in setOf(
                        HomeEnrollmentPhase.ERROR,
                        HomeEnrollmentPhase.REJECTED,
                        HomeEnrollmentPhase.REVOKED,
                        HomeEnrollmentPhase.STALE,
                        HomeEnrollmentPhase.STORE_CORRUPT,
                    )
                ) {
                    PairingDiagnostics.Phase.ERROR
                } else {
                    diagnosticPhase
                },
                if (next.phase == HomeEnrollmentPhase.ERROR ||
                    next.phase == HomeEnrollmentPhase.REJECTED ||
                    next.phase == HomeEnrollmentPhase.REVOKED ||
                    next.phase == HomeEnrollmentPhase.STALE ||
                    next.phase == HomeEnrollmentPhase.STORE_CORRUPT
                ) {
                    PairingDiagnostics.Result.FAILED
                } else {
                    PairingDiagnostics.Result.COMPLETED
                },
            )
        } catch (cancelled: CancellationException) {
            diagnostic(
                PairingDiagnostics.Phase.CANCELLATION,
                PairingDiagnostics.Result.CANCELLED,
            )
            throw cancelled
        } catch (error: Exception) {
            if (!enrollmentIsCurrent(epoch, sourceMichiId)) return@launch
            publish(
                _state.value.copy(
                    busy = false,
                    enrollment = HomeEnrollmentUiState(
                        sourceMichiId = sourceMichiId,
                        phase = HomeEnrollmentPhase.ERROR,
                        message = "No se pudo completar la operación de enrollment " +
                            "(${error.javaClass.simpleName})",
                    ),
                ),
            )
            diagnostic(
                PairingDiagnostics.Phase.ERROR,
                PairingDiagnostics.Result.FAILED,
                "LOCAL_EXCEPTION",
            )
        } finally {
            if (enrollmentIsCurrent(epoch, sourceMichiId)) {
                releaseEnrollmentBusy(sourceMichiId)
                finishEnrollment(epoch)
            }
        }
    }

    /** Clears one source's busy flag without touching another source's row. */
    private fun releaseEnrollmentBusy(sourceMichiId: String) {
        val current = _state.value
        val enrollment = current.enrollmentFor(sourceMichiId)?.copy(busy = false)
        val updatedEnrollments = if (enrollment != null) {
            current.enrollments + (sourceMichiId to enrollment)
        } else {
            current.enrollments
        }
        publish(
            current.copy(
                busy = updatedEnrollments.values.any { it.busy },
                enrollment = enrollment ?: current.enrollment,
            ),
        )
    }

    private fun HomeEnrollmentCoordinator.Outcome.toUi(sourceId: String): HomeEnrollmentUiState = when (this) {
        is HomeEnrollmentCoordinator.Outcome.Pending -> HomeEnrollmentUiState(
            sourceMichiId = sourceId,
            phase = HomeEnrollmentPhase.ENROLLMENT_PENDING,
            requestId = requestId,
            message = "Solicitud enviada. Aprobala desde la WebUI del Home.",
        )
        is HomeEnrollmentCoordinator.Outcome.EnrolledOffline -> HomeEnrollmentUiState(
            sourceMichiId = sourceId,
            phase = HomeEnrollmentPhase.ENROLLED_OFFLINE,
            message = "Membresía verificada y guardada; falta autenticar la sesión",
        )
        is HomeEnrollmentCoordinator.Outcome.Rejected -> HomeEnrollmentUiState(
            sourceMichiId = sourceId,
            phase = HomeEnrollmentPhase.REJECTED,
            message = "El Home rechazó o expiró la solicitud ($status)",
        )
        is HomeEnrollmentCoordinator.Outcome.Failure -> HomeEnrollmentUiState(
            sourceMichiId = sourceId,
            phase = when (code) {
                "MEMBER_REVOKED" -> HomeEnrollmentPhase.REVOKED
                "TLS_PIN_INVALID" -> HomeEnrollmentPhase.ERROR
                else -> HomeEnrollmentPhase.ERROR
            },
            message = enrollmentFailureMessage(code, "$code: $message"),
            // A request/refresh that could not read durable state must not
            // re-enable "Solicitar membresía": a second request could duplicate
            // the one already stored or in flight.
            recoveryBlocked = code in enrollmentRecoveryBlockedCodes,
        )
    }

    private val enrollmentRecoveryBlockedCodes = setOf(
        "PENDING_IDENTITY_MISMATCH",
        "MEMBERSHIP_STORE_CORRUPT",
        "MEMBERSHIP_STORE_UNAVAILABLE",
    )

    private fun enrollmentFailureMessage(code: String, fallback: String): String = when (code) {
        "INVALID_ANCHOR", "INVALID_ARGUMENT" ->
            "El ancla Home no es válida o cambió. Volvé a escanear el QR administrativo del Home."
        "PENDING_IDENTITY_MISMATCH" ->
            "Hay una solicitud pendiente guardada para otra identidad. Revisá el estado del Home " +
                "antes de volver a solicitar."
        "MEMBERSHIP_STORE_UNAVAILABLE" ->
            "No se pudo acceder al almacén de solicitudes; no se envió nada. No se borraron datos."
        "MEMBERSHIP_STORE_CORRUPT" ->
            "El almacén de solicitudes está dañado; no se envió nada. No se borraron datos."
        "NO_PENDING_ENROLLMENT" ->
            "No hay una solicitud pendiente para este Home. Solicitá membresía primero."
        "PENDING_PERSISTENCE_FAILED", "MEMBERSHIP_PERSISTENCE_FAILED" ->
            "El Home respondió, pero el resultado no se pudo guardar de forma durable. " +
                "Revisá el estado del Home antes de reintentar."
        "ENROLLMENT_SUPERSEDED" ->
            "Una solicitud más reciente reemplazó esta operación. Consultá el estado actual."
        "IDENTITY_UNAVAILABLE" ->
            "La identidad local no está disponible. Verificá el keystore del dispositivo."
        else -> fallback
    }

    /**
     * C03/D-005: presents an actionable Home message instead of raw exception
     * text. Codes come from [HomeSessionException]; unknown codes keep the
     * sanitized fallback supplied by the authority.
     */
    private fun homeSessionFailureMessage(code: String?, fallback: String?): String = when (code) {
        "NOT_ENROLLED" ->
            "Este dispositivo no tiene una membresía Home guardada. Solicitá membresía al Home."
        "MEMBER_REVOKED" ->
            "El Home revocó la membresía de este dispositivo. Solicitá una nueva membresía."
        "MEMBERSHIP_STALE" ->
            "La membresía guardada quedó desactualizada. Solicitá una nueva membresía."
        "MEMBERSHIP_SUPERSEDED" ->
            "Otra operación reemplazó esta membresía. Volvé a consultar el estado."
        "IDENTITY_CHANGED" ->
            "La identidad del dispositivo cambió y no coincide con la membresía guardada. " +
                "Solicitá una nueva membresía."
        "IDENTITY_MISMATCH" ->
            "La membresía guardada pertenece a otra identidad. No se reenlazó automáticamente."
        "IDENTITY_UNAVAILABLE" ->
            "La identidad local no está disponible. Verificá el keystore del dispositivo."
        "TLS_REQUIRED" ->
            "El Home exige una conexión TLS verificada. Volvé a escanear el QR del Home."
        "TLS_PIN_INVALID" ->
            "El pin TLS del Home no coincide con el ancla guardada. Volvé a escanear el QR del Home."
        "TLS_TRUST_FAILED" ->
            "No se pudo verificar la cadena TLS del Home. Revisá el certificado o volvé a escanear el QR."
        "SESSION_STORE_UNAVAILABLE" ->
            "No se pudo acceder al almacén seguro de sesión. No se borraron credenciales."
        "MEMBERSHIP_STORE_UNAVAILABLE" ->
            "No se pudo acceder al almacén de membresía. No se borraron credenciales."
        "MEMBERSHIP_STORE_CORRUPT" ->
            "El almacén de membresía está dañado. No se reenlazó automáticamente."
        "BACKOFF" ->
            "El Home pidió esperar antes de reintentar. Reintentá en unos segundos."
        "RATE_LIMITED" ->
            "El Home limitó los intentos. Esperá un momento antes de reintentar."
        "UNAUTHORIZED", "HOME_SESSION_REQUIRED" ->
            "El Home requiere una sesión autorizada. Autenticá de nuevo la sesión."
        "SERVER_AUTH_REJECTED", "UNTRUSTED_CHALLENGE" ->
            "El Home rechazó la autenticación. Verificá el ancla y reintentá."
        "STALE_SESSION" ->
            "La sesión anterior ya no es válida. Autenticá de nuevo."
        else -> fallback?.trim()?.takeIf { it.isNotEmpty() }
            ?: "No se pudo autenticar la sesión Home. Reintentá la autenticación."
    }

    private fun load() {
        loadJob?.cancel()
        val token = ++loadToken
        _state.value = _state.value.copy(loading = true, loadFailure = null)
        loadJob = scope.launch {
            val result = try {
                admin.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
            if (token != loadToken) return@launch
            _state.value = result.fold(
                onSuccess = { inventory ->
                    val hydrated = hydratedEnrollments(inventory.sources)
                    _state.value.copy(
                        loading = false,
                        loadFailure = null,
                        homes = inventory.homes,
                        sources = inventory.sources,
                        enrollment = primaryEnrollment(hydrated),
                        enrollments = hydrated,
                    )
                },
                onFailure = {
                    _state.value.copy(
                        loading = false,
                        loadFailure = MichiLinkTrustLoadFailure.KEYSTORE_UNAVAILABLE,
                        homes = emptyList(),
                        sources = emptyList(),
                        pending = null,
                        enrollment = HomeEnrollmentUiState(),
                        enrollments = emptyMap(),
                    )
                },
            )
        }
    }

    /**
     * Rebuilds enrollment truth from the durable store on every screen entry.
     * Without this, navigating away or restarting the process forgets a pending
     * request or an approved membership and invites a duplicate request.
     */
    private suspend fun hydratedEnrollments(
        sources: List<org.michimusic.mobile.devices.aircat.AirCatEnrolledHomeSource>,
    ): Map<String, HomeEnrollmentUiState> {
        val service = enrollment ?: return emptyMap()
        val trust = homeTrust ?: return emptyMap()
        return buildMap {
            for (source in sources) {
                val anchor = try {
                    trust.anchorForSource(source.sourceMichiId)
                } catch (error: Exception) {
                    null
                }
                if (anchor == null) {
                    put(
                        source.sourceMichiId,
                        HomeEnrollmentUiState(
                            sourceMichiId = source.sourceMichiId,
                            phase = HomeEnrollmentPhase.ERROR,
                            message = "No se pudo leer el ancla Home local. " +
                                "No se modificó ningún dato guardado.",
                            recoveryBlocked = true,
                        ),
                    )
                    continue
                }
                val recovery = try {
                    service.recoveryState(anchor)
                } catch (error: Exception) {
                    HomeEnrollmentRecovery.StorageUnavailable(
                        error.message ?: error.javaClass.simpleName,
                    )
                }
                val restored = when (recovery) {
                    is HomeEnrollmentRecovery.Valid -> HomeEnrollmentUiState(
                        sourceMichiId = source.sourceMichiId,
                        phase = HomeEnrollmentPhase.ENROLLED_OFFLINE,
                        message = "Membresía verificada y guardada; falta autenticar la sesión",
                    )
                    is HomeEnrollmentRecovery.Pending -> HomeEnrollmentUiState(
                        sourceMichiId = source.sourceMichiId,
                        phase = HomeEnrollmentPhase.ENROLLMENT_PENDING,
                        requestId = recovery.requestId,
                        message = "Solicitud pendiente de aprobación. Aprobala desde la WebUI del Home.",
                    )
                    is HomeEnrollmentRecovery.Corrupt -> HomeEnrollmentUiState(
                        sourceMichiId = source.sourceMichiId,
                        phase = HomeEnrollmentPhase.ERROR,
                        message = "${recovery.detail}. No se borraron credenciales.",
                        recoveryBlocked = true,
                    )
                    is HomeEnrollmentRecovery.StorageUnavailable -> HomeEnrollmentUiState(
                        sourceMichiId = source.sourceMichiId,
                        phase = HomeEnrollmentPhase.ERROR,
                        message = "${recovery.detail}. No se borraron credenciales.",
                        recoveryBlocked = true,
                    )
                    is HomeEnrollmentRecovery.IdentityMismatch -> HomeEnrollmentUiState(
                        sourceMichiId = source.sourceMichiId,
                        phase = HomeEnrollmentPhase.ERROR,
                        message = "${recovery.detail}. No se reenlazó automáticamente.",
                        recoveryBlocked = true,
                    )
                    is HomeEnrollmentRecovery.IdentityUnavailable -> HomeEnrollmentUiState(
                        sourceMichiId = source.sourceMichiId,
                        phase = HomeEnrollmentPhase.ERROR,
                        message = "${recovery.detail}. No se modificó ningún dato guardado.",
                        recoveryBlocked = true,
                    )
                    HomeEnrollmentRecovery.Absent -> null
                }
                if (restored != null) put(source.sourceMichiId, restored)
            }
        }
    }

    private fun primaryEnrollment(
        enrollments: Map<String, HomeEnrollmentUiState>,
    ): HomeEnrollmentUiState =
        enrollments.values.firstOrNull { it.phase == HomeEnrollmentPhase.ENROLLMENT_PENDING }
            ?: enrollments.values.firstOrNull()
            ?: HomeEnrollmentUiState()

    private fun confirm() {
        val pending = _state.value.pending ?: return
        if (_state.value.busy || _state.value.loading) return
        _state.value = _state.value.copy(busy = true)
        scope.launch {
            val operationId = PairingDiagnostics.newOperationId()
            val startedAt = System.nanoTime()
            val origin = PairingDiagnostics.originId(
                when (pending) {
                    is MichiLinkTrustPending.Source -> pending.expected.sourceMichiId
                    is MichiLinkTrustPending.Home -> pending.expected.homeId
                },
            )
            fun revocationDiagnostic(
                result: PairingDiagnostics.Result,
                code: String? = null,
            ) {
                PairingDiagnostics.emit(
                    PairingDiagnostics.Event(
                        operationId = operationId,
                        phase = if (result == PairingDiagnostics.Result.CANCELLED) {
                            PairingDiagnostics.Phase.CANCELLATION
                        } else {
                            PairingDiagnostics.Phase.REVOCATION
                        },
                        modality = PairingDiagnostics.Modality.HOME_MEMBERSHIP,
                        result = result,
                        origin = origin,
                        durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                        contractCode = code,
                    ),
                )
            }
            revocationDiagnostic(PairingDiagnostics.Result.STARTED)
            val result = try {
                when (pending) {
                    is MichiLinkTrustPending.Source -> admin.revokeSource(pending.expected)
                    is MichiLinkTrustPending.Home -> admin.revokeHome(pending.expected)
                }
            } catch (cancelled: CancellationException) {
                revocationDiagnostic(
                    PairingDiagnostics.Result.CANCELLED,
                    "LOCAL_CANCELLATION",
                )
                throw cancelled
            } catch (error: Exception) {
                // The mutation may have committed before the throw. Re-read the
                // inventory and claim removal only when the exact record is
                // verifiably gone; otherwise the local outcome stays unknown.
                val inventory = try {
                    admin.load().getOrNull()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (readError: Exception) {
                    null
                }
                val confirmedGone = when (pending) {
                    is MichiLinkTrustPending.Source -> inventory?.sources
                        ?.none { it.sourceMichiId == pending.expected.sourceMichiId } == true
                    is MichiLinkTrustPending.Home -> inventory?.homes
                        ?.none { it.homeId == pending.expected.homeId } == true
                }
                MichiLinkTrustAdmin.Revocation(
                    outcome = if (confirmedGone) {
                        MichiLinkTrustOutcome.REVOKED
                    } else {
                        MichiLinkTrustOutcome.PERSISTENCE_ERROR
                    },
                    inventory = inventory,
                )
            }
            revocationDiagnostic(
                if (result.outcome == MichiLinkTrustOutcome.REVOKED) {
                    PairingDiagnostics.Result.COMPLETED
                } else {
                    PairingDiagnostics.Result.FAILED
                },
                result.outcome.name,
            )
            val notice = MichiLinkTrustNotice(
                outcome = result.outcome,
                subject = when (pending) {
                    is MichiLinkTrustPending.Source -> MichiLinkTrustSubject.SOURCE
                    is MichiLinkTrustPending.Home -> MichiLinkTrustSubject.HOME
                },
            )
            val inventory = result.inventory
            _state.value = if (inventory == null) {
                // The mutation may have landed, but the inventory is unreadable,
                // so no row may be drawn from the old snapshot.
                _state.value.copy(
                    busy = false,
                    pending = null,
                    notice = notice,
                    homes = emptyList(),
                    sources = emptyList(),
                    loadFailure = MichiLinkTrustLoadFailure.KEYSTORE_UNAVAILABLE,
                    enrollment = HomeEnrollmentUiState(),
                    enrollments = emptyMap(),
                )
            } else {
                val kept = _state.value.enrollments.filterKeys { sourceId ->
                    inventory.sources.any { it.sourceMichiId == sourceId }
                }
                val primary = _state.value.enrollment
                    .takeIf { kept.containsKey(it.sourceMichiId) }
                    ?: kept.values.firstOrNull()
                    ?: HomeEnrollmentUiState()
                _state.value.copy(
                    busy = false,
                    pending = null,
                    notice = notice,
                    homes = inventory.homes,
                    sources = inventory.sources,
                    loadFailure = null,
                    loading = false,
                    enrollment = primary,
                    enrollments = kept,
                )
            }
        }
    }
}
