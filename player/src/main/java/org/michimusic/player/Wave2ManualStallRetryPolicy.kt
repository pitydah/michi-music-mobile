package org.michimusic.player

/**
 * R27.5-A (DT-AUD-003/004/027/035):
 * Contrato puro y fail-closed de reintento MANUAL de un solo intento tras
 * `SUSPECTED_STALL_REQUIRES_USER_ACTION` emitido por `Wave2BufferingStallWatchdog`.
 *
 * Invariantes duros:
 * 1. Jamás dispara autoplay ni acepta callbacks internos (`AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK`).
 * 2. Exige coincidencia exacta de pista, ocurrencia de cola, URI, índice, ownerRevision,
 *    intentGeneration, routeGeneration, routeDeviceId y ausencia de recuperación USB pendiente.
 * 3. El consumidor debe utilizar el latch atómico ManualStallRetryGate; el
 *    evaluador puro por sí solo no impide reutilizar referencias viejas al ticket.
 *    Un ticket expira a los 30 s.
 * 4. Cualquier divergencia antes o durante los pasos stop -> seek -> prepare -> play
 *    revoca el ticket y exige `pause()`.
 */
data class ManualStallPlaybackIdentity(
    val mediaId: String,
    val queueEntryId: String,
    val uri: String,
    val queueIndex: Int,
    val queueGeneration: Long,
    val ownerEndpointId: String,
    val ownerIsLocal: Boolean,
    val ownerRevision: Long,
    val intentGeneration: Long,
    val intentPermitted: Boolean,
    val hasPendingHandoff: Boolean,
    val routeGeneration: Long,
    val routeDeviceId: Int?,
    val isUsbRecoveryRequired: Boolean,
) {
    fun isEligibleForLocalStallRetry(): Boolean =
        mediaId.isNotBlank() &&
            queueEntryId.isNotBlank() &&
            uri.isNotBlank() &&
            queueIndex >= 0 &&
            queueGeneration >= 0L &&
            ownerIsLocal &&
            ownerEndpointId == "local_phone" &&
            ownerRevision >= 0L &&
            intentGeneration >= 0L &&
            intentPermitted &&
            !hasPendingHandoff &&
            routeGeneration >= 0L &&
            routeDeviceId != null && routeDeviceId > 0 &&
            !isUsbRecoveryRequired
}

data class ManualStallRetryTicket(
    val identity: ManualStallPlaybackIdentity,
    val suspectedAtElapsedMs: Long,
    val consumed: Boolean = false,
)

/** Context tuple binding an in-app manual Play lease to the exact owner, route, and occurrence. */
data class ManualPlayLeaseContext(
    val ownerRevision: Long,
    val routeGeneration: Long,
    val attachGeneration: Long,
)

/** Process-local, one-use gesture proof. If the service uses another process, fail closed. */
class ManualStallGestureLease(private val maxAgeMs: Long = 3_000L) {
    init { require(maxAgeMs > 0) }
    private var issuedAtMs: Long? = null
    private var issuedContext: ManualPlayLeaseContext? = null

    @Synchronized fun arm(nowElapsedMs: Long, context: ManualPlayLeaseContext? = null) {
        issuedAtMs = nowElapsedMs.takeIf { it >= 0L }
        issuedContext = if (issuedAtMs != null) context else null
    }

    @Synchronized fun consume(nowElapsedMs: Long, expectedContext: ManualPlayLeaseContext? = null): Boolean {
        val issued = issuedAtMs
        val bound = issuedContext
        issuedAtMs = null  // consume before any callback can re-enter
        issuedContext = null
        val fresh = issued != null && nowElapsedMs >= issued && nowElapsedMs - issued <= maxAgeMs
        if (!fresh) return false
        if (bound != expectedContext) return false
        return true
    }

    @Synchronized fun invalidate() {
        issuedAtMs = null
        issuedContext = null
    }
}

/** Dedicated to the existing in-app human Play entry point; never armed by MediaSession. */
object Wave2InAppManualPlayLease {
    private val lease = ManualStallGestureLease()
    fun arm(nowElapsedMs: Long) = lease.arm(nowElapsedMs, null)
    fun arm(nowElapsedMs: Long, context: ManualPlayLeaseContext) = lease.arm(nowElapsedMs, context)
    fun consume(nowElapsedMs: Long): Boolean = lease.consume(nowElapsedMs, null)
    fun consume(nowElapsedMs: Long, expectedContext: ManualPlayLeaseContext): Boolean =
        lease.consume(nowElapsedMs, expectedContext)
    fun invalidate() = lease.invalidate()
}

/** Result of a real MediaSession Play command while a stall ticket is pending. */
enum class ManualStallPlayOutcome { NO_TICKET, RETRY_SUCCEEDED, RETRY_REJECTED }

enum class ManualStallRetryDecision {
    ALLOW_ONE_SHOT_RETRY,
    REJECT_NO_ACTIVE_TICKET,
    REJECT_ALREADY_CONSUMED,
    REJECT_NON_HUMAN_OR_UNAUTHORIZED_ORIGIN,
    REJECT_TICKET_EXPIRED_OR_CLOCK_REGRESSED,
    REJECT_IDENTITY_OR_ROUTE_CHANGED,
    REJECT_USB_RECOVERY_OR_NON_LOCAL_OWNER,
}

object Wave2ManualStallRetryPolicy {
    const val MAX_TICKET_LIFETIME_MS: Long = 30_000L

    fun issueTicket(
        identity: ManualStallPlaybackIdentity,
        nowElapsedMs: Long,
    ): ManualStallRetryTicket? {
        if (nowElapsedMs < 0L || !identity.isEligibleForLocalStallRetry()) return null
        return ManualStallRetryTicket(identity = identity, suspectedAtElapsedMs = nowElapsedMs, consumed = false)
    }

    fun evaluateManualPlay(
        ticket: ManualStallRetryTicket?,
        origin: PlayCommandOrigin,
        currentIdentity: ManualStallPlaybackIdentity,
        nowElapsedMs: Long,
        maxLifetimeMs: Long = MAX_TICKET_LIFETIME_MS,
    ): Pair<ManualStallRetryDecision, ManualStallRetryTicket?> {
        if (ticket == null) return ManualStallRetryDecision.REJECT_NO_ACTIVE_TICKET to null
        if (ticket.consumed) return ManualStallRetryDecision.REJECT_ALREADY_CONSUMED to ticket
        if (!currentIdentity.isEligibleForLocalStallRetry()) {
            return ManualStallRetryDecision.REJECT_USB_RECOVERY_OR_NON_LOCAL_OWNER to null
        }
        val originAllowed = UsbHotplugMediaSessionPlayPolicy.authorizesSpeakerRecoveryAfterUsbDetach(
            origin = origin,
            isLocalPhoneOwner = currentIdentity.ownerIsLocal && currentIdentity.ownerEndpointId == "local_phone",
            hasPendingHandoff = currentIdentity.hasPendingHandoff,
        )
        if (!originAllowed) {
            return ManualStallRetryDecision.REJECT_NON_HUMAN_OR_UNAUTHORIZED_ORIGIN to ticket
        }
        if (nowElapsedMs < ticket.suspectedAtElapsedMs || ticket.suspectedAtElapsedMs < 0L ||
            maxLifetimeMs <= 0L || nowElapsedMs - ticket.suspectedAtElapsedMs > maxLifetimeMs) {
            return ManualStallRetryDecision.REJECT_TICKET_EXPIRED_OR_CLOCK_REGRESSED to null
        }
        if (!sameIdentityAndRoute(ticket.identity, currentIdentity)) {
            return ManualStallRetryDecision.REJECT_IDENTITY_OR_ROUTE_CHANGED to null
        }
        return ManualStallRetryDecision.ALLOW_ONE_SHOT_RETRY to ticket.copy(consumed = true)
    }

    /** Revalidación obligatoria antes y después de cada mutación stop -> seek -> prepare -> play. */
    fun stepStillAuthorized(
        expected: ManualStallPlaybackIdentity,
        current: ManualStallPlaybackIdentity,
    ): Boolean = current.isEligibleForLocalStallRetry() && sameIdentityAndRoute(expected, current)

    private fun sameIdentityAndRoute(
        a: ManualStallPlaybackIdentity,
        b: ManualStallPlaybackIdentity,
    ): Boolean =
        a.mediaId == b.mediaId &&
            a.queueEntryId == b.queueEntryId &&
            a.uri == b.uri &&
            a.queueIndex == b.queueIndex &&
            a.queueGeneration == b.queueGeneration &&
            a.ownerEndpointId == b.ownerEndpointId &&
            a.ownerIsLocal == b.ownerIsLocal &&
            a.ownerRevision == b.ownerRevision &&
            a.intentGeneration == b.intentGeneration &&
            a.routeGeneration == b.routeGeneration &&
            a.routeDeviceId == b.routeDeviceId
}

/**
 * Estado serializado del ticket manual. No controla ExoPlayer ni provoca reproducción.
 * El consumidor real debe llamar onContextInvalidated() ante pausa, seek, cambio
 * de cola, owner, ruta, epoch o desconexión USB. Las comprobaciones del contrato
 * también deben repetirse ANTES y DESPUÉS de cada mutación del reproductor.
 */
class ManualStallRetryGate {
    private var pending: ManualStallRetryTicket? = null

    @Synchronized fun offer(identity: ManualStallPlaybackIdentity, nowElapsedMs: Long): Boolean {
        pending = Wave2ManualStallRetryPolicy.issueTicket(identity, nowElapsedMs)
        return pending != null
    }

    @Synchronized fun consume(
        origin: PlayCommandOrigin,
        identity: ManualStallPlaybackIdentity,
        nowElapsedMs: Long,
    ): ManualStallRetryDecision {
        val (decision, updated) = Wave2ManualStallRetryPolicy.evaluateManualPlay(
            pending, origin, identity, nowElapsedMs,
        )
        // A successful ticket is removed atomically. A held stale reference
        // cannot bypass this gate on the second command from another callback.
        pending = if (decision == ManualStallRetryDecision.ALLOW_ONE_SHOT_RETRY) null else updated
        return decision
    }

    @Synchronized fun retainCurrent(identity: ManualStallPlaybackIdentity?, nowElapsedMs: Long): Boolean {
        val ticket = pending ?: return false
        if (identity == null || !Wave2ManualStallRetryPolicy.stepStillAuthorized(ticket.identity, identity) ||
            nowElapsedMs < ticket.suspectedAtElapsedMs ||
            nowElapsedMs - ticket.suspectedAtElapsedMs > Wave2ManualStallRetryPolicy.MAX_TICKET_LIFETIME_MS) {
            pending = null
            return false
        }
        return true
    }

    @Synchronized fun onContextInvalidated() { pending = null }
    @Synchronized fun hasPendingTicket(): Boolean = pending != null
    /** UI hint only. The service still validates identity and consumes the ticket on Play. */
    @Synchronized fun hasFreshPendingTicket(nowElapsedMs: Long): Boolean {
        val ticket = pending ?: return false
        return !ticket.consumed && nowElapsedMs >= ticket.suspectedAtElapsedMs &&
            nowElapsedMs - ticket.suspectedAtElapsedMs <= Wave2ManualStallRetryPolicy.MAX_TICKET_LIFETIME_MS
    }
}

/** Process-local UI hint tied to the current PlayerController, never playback authority. */
internal object Wave2ManualStallUiHint {
    private val active = java.util.concurrent.atomic.AtomicReference<ManualStallRetryGate?>()
    fun attach(gate: ManualStallRetryGate) { active.set(gate) }
    fun detach(gate: ManualStallRetryGate) { active.compareAndSet(gate, null) }
    fun hasFreshTicket(nowMs: Long): Boolean {
        val gate = active.get() ?: return false
        return gate.hasFreshPendingTicket(nowMs) && active.get() === gate
    }
}

internal object Wave2UserTogglePolicy {
    /** A live Play intent is cancellable even when Media3 is not yet rendering. */
    fun shouldPause(isPlaying: Boolean, playWhenReady: Boolean, buffering: Boolean,
                    ready: Boolean, usbRecovery: Boolean, freshStallTicket: Boolean): Boolean =
        isPlaying || (!usbRecovery && !(buffering && freshStallTicket) &&
            playWhenReady && (buffering || ready))
}
