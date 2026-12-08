package org.michimusic.mobile.diagnostics

import android.util.Log
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.UUID

/**
 * MIM-07/KR-07/D-004: structured pairing and interoperability diagnostics.
 *
 * This logger is deliberately allowlist-only: every field is an enum, a number,
 * a sanitised path, a sanitised contract code or a pseudonymised origin. There is
 * no free-form message or exception-text parameter, so a PIN, token, cookie,
 * Authorization header, password, private key, QR payload or server response
 * cannot reach logcat through this seam.
 *
 * Log lines are emitted with the stable tag [TAG] and a bounded in-memory ring
 * buffer keeps the most recent events for on-device evidence. Correlation is
 * local: the operation id groups Mobile-side phases, while the origin pseudonym
 * plus timestamp lets an operator correlate with Micro Server logs without a
 * new wire header.
 */
object PairingDiagnostics {
    const val TAG = "MichiInterop"

    private const val MAX_EVENTS = 256
    private const val MAX_PATH_LENGTH = 200
    private const val ORIGIN_HEX_LENGTH = 12
    private val OPERATION_REGEX = "^op_[0-9a-f]{12}$".toRegex()
    private val UUID_REGEX =
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$".toRegex()
    private val PATH_SEGMENT_REGEX = "^[A-Za-z0-9._~-]+$".toRegex()

    /**
     * KR-23: only contract paths this app actually instruments are loggable.
     * Dynamic segments are normalised to `{id}` before matching. An unknown
     * path is replaced wholesale, so a short PIN or token cannot survive just
     * because its syntax is convenient.
     */
    private val KNOWN_PATHS = setOf(
        "/api/v1/pair/start",
        "/api/v1/pair/confirm",
        "/api/v1/pair/status",
        "/api/v1/pair/cancel",
        "/api/v1/server/info",
        "/api/v1/auth/challenge",
        "/api/v1/auth/session",
        "/api/v1/home/enrollment/request",
        "/api/v1/home/enrollment/requests",
        "/api/v1/home/enrollment/requests/{id}",
        "/api/v1/home/enrollment/{id}/status",
        "/api/v1/devices/{id}",
        "/api/v1/devices/{id}/token",
        "/api/v1/devices/{id}/revoke",
        "/api/v1/playback/state",
    )

    /**
     * KR-23: known internal and contract codes. Shape alone is not safe:
     * a server-controlled token such as `ABCDEFGHIJKLMNOP` matches the old
     * regex. Unknown values are categorised and never copied.
     */
    private val KNOWN_CODES = setOf(
        "INVALID_PIN",
        "BAD_PIN",
        "PAIRING_REJECTED",
        "PAIRING_REQUIRED",
        "PAIRING_EXPIRED",
        "PAIRING_NOT_FOUND",
        "QR_EXPIRED",
        "SESSION_EXPIRED",
        "SESSION_CONSUMED",
        "SESSION_STALE",
        "RATE_LIMITED",
        "UNAUTHORIZED",
        "FORBIDDEN",
        "INVALID_CREDENTIALS",
        "NETWORK_ERROR",
        "ENROLLMENT_NOT_FOUND",
        "ENROLLMENT_REJECTED",
        "ENROLLMENT_EXPIRED",
        "ENROLLMENT_SUPERSEDED",
        "NO_PENDING_ENROLLMENT",
        "PENDING_IDENTITY_MISMATCH",
        "PENDING_PERSISTENCE_FAILED",
        "MEMBERSHIP_PERSISTENCE_FAILED",
        "MEMBERSHIP_STORE_CORRUPT",
        "MEMBERSHIP_STORE_UNAVAILABLE",
        "MEMBERSHIP_STALE",
        "MEMBER_REVOKED",
        "NOT_ENROLLED",
        "BACKOFF",
        "STALE_SESSION",
        "SERVER_AUTH_REJECTED",
        "UNTRUSTED_CHALLENGE",
        "TLS_PIN_INVALID",
        "TLS_REQUIRED",
        "TLS_TRUST_FAILED",
        "IDENTITY_CHANGED",
        "IDENTITY_MISMATCH",
        "IDENTITY_UNAVAILABLE",
        "INVALID_ANCHOR",
        "INVALID_ARGUMENT",
        "QUEUE_DEGRADED",
        "SCHEDULING_FAILED",
        "LOCAL_ERROR",
        "LOCAL_CANCELLATION",
        "LOCAL_EXCEPTION",
        "LOCAL_PERSISTENCE_FAILED",
        "HTTP_404",
        "HTTP_410",
        "INTERNAL_ERROR",
        "UNRECOGNIZED_CODE",
    )

    enum class Phase {
        DISCOVERY,
        SERVER_SELECTION,
        PREPARATION,
        QR_RECEIVED,
        QR_VALIDATED,
        ANCHOR_REGISTERED,
        HOME_REQUEST_STARTED,
        HOME_REQUEST_SENT,
        HOME_REQUEST_REUSED,
        HOME_RESPONSE,
        HOME_PERSISTED,
        APPROVAL,
        MEMBERSHIP_VERIFIED,
        AUTHENTICATION,
        PROTECTED_OPERATION,
        PIN_START,
        PIN_CONFIRM,
        PERSISTENCE,
        RECONCILIATION,
        REVOCATION,
        CANCELLATION,
        ERROR,
    }

    enum class Result {
        STARTED,
        COMPLETED,
        FAILED,
        CANCELLED,
        SKIPPED,
    }

    enum class Modality {
        HOME_MEMBERSHIP,
        PIN,
        DISCOVERY,
        TRANSPORT,
        SSE,
        CONTROL,
        AIRC,
        SYNC,
    }

    enum class Persistence {
        SAVED,
        ABSENT,
        CORRUPT,
        UNAVAILABLE,
        SUPERSEDED,
        FAILED,
    }

    enum class Crypto {
        VERIFIED,
        INVALID,
        SIGNED,
        CHALLENGE_OK,
        CHALLENGE_FAILED,
    }

    enum class HttpMethod {
        GET,
        POST,
        PUT,
        PATCH,
        DELETE,
    }

    /**
     * One structured event. Correlation fields are optional so a phase can be
     * logged before HTTP details or a server origin are known.
     */
    data class Event(
        val operationId: String,
        val phase: Phase,
        val modality: Modality,
        val result: Result,
        val origin: String? = null,
        val epoch: Long? = null,
        val method: HttpMethod? = null,
        val path: String? = null,
        val httpStatus: Int? = null,
        val contractCode: String? = null,
        val durationMs: Long? = null,
        val attempt: Int? = null,
        val persistence: Persistence? = null,
        val crypto: Crypto? = null,
    ) {
        fun toLogLine(): String {
            val safeOperation = sanitizeOperationId(operationId)
            return buildString {
                append("op=").append(safeOperation)
                append(" phase=").append(phase.name)
                append(" modality=").append(modality.name)
                append(" result=").append(result.name)
                origin?.let { append(" origin=").append(sanitizeOrigin(it)) }
                epoch?.let { append(" epoch=").append(it) }
                method?.let { append(" method=").append(it.name) }
                path?.let { append(" path=").append(sanitizePath(it)) }
                httpStatus?.takeIf { it in 100..599 }?.let { append(" status=").append(it) }
                contractCode?.let { append(" code=").append(sanitizeContractCode(it)) }
                durationMs?.takeIf { it >= 0 }?.let { append(" durationMs=").append(it) }
                attempt?.takeIf { it > 0 }?.let { append(" attempt=").append(it) }
                persistence?.let { append(" persistence=").append(it.name) }
                crypto?.let { append(" crypto=").append(it.name) }
            }
        }
    }

    private val lock = Any()
    private val recent = ArrayDeque<String>(MAX_EVENTS)
    private val terminatedOperations = LinkedHashSet<String>()
    private val terminatedOrder = ArrayDeque<String>()
    private val terminalResults = setOf(Result.COMPLETED, Result.FAILED, Result.CANCELLED, Result.SKIPPED)
    private const val MAX_TERMINATED_OPERATIONS = 512

    @Volatile
    private var sink: (String) -> Unit = { line ->
        runCatching { Log.i(TAG, line) }
    }

    /** Test seam: replaces the logcat sink; pass a collector or a no-op. */
    fun setSinkForTest(newSink: (String) -> Unit) {
        sink = newSink
    }

    fun resetSink() {
        sink = { line -> runCatching { Log.i(TAG, line) } }
    }

    fun newOperationId(): String =
        "op_" + UUID.randomUUID().toString().replace("-", "").take(12)

    /**
     * Stable, non-reversible pseudonym for a server/source Michi ID. The raw ID
     * never reaches a log line.
     */
    fun originId(sourceMichiId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sourceMichiId.toByteArray(Charsets.UTF_8))
        return "o_" + digest.take(ORIGIN_HEX_LENGTH / 2)
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Removes query/fragment data and replaces UUIDs or token-like segments
     * before a path is logged. Percent-encoded or otherwise unusual segments are
     * rejected rather than copied.
     */
    fun sanitizePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_PATH_LENGTH) return "/{invalid}"
        val withoutQuery = trimmed.substringBefore('?').substringBefore('#')
        if (!withoutQuery.startsWith("/")) return "/{invalid}"
        val normalized = withoutQuery.split('/').joinToString("/") { segment ->
            when {
                segment.isEmpty() -> segment
                !PATH_SEGMENT_REGEX.matches(segment) -> "{invalid}"
                UUID_REGEX.matches(segment) -> "{id}"
                segment.length > 16 -> "{id}"
                else -> segment
            }
        }
        if ("{invalid}" in normalized) return "/{invalid}"
        return if (normalized in KNOWN_PATHS) normalized else "/{unrecognized}"
    }

    fun sanitizeContractCode(code: String): String = when {
        code in KNOWN_CODES -> code
        code.matches("^[A-Z][A-Z0-9_]{0,63}$".toRegex()) -> "UNRECOGNIZED_CODE"
        else -> "INVALID_CODE"
    }

    fun sanitizeOperationId(operationId: String): String =
        operationId.takeIf { OPERATION_REGEX.matches(it) } ?: "invalid-op"

    /**
     * Emits an event unless its operation already reached a terminal result.
     * KR-23: this is the last line of defence against a late callback reusing an
     * operation id after COMPLETED/FAILED/CANCELLED/SKIPPED was reported.
     * Returns false when the event was suppressed.
     */
    fun emit(event: Event): Boolean {
        val line = event.toLogLine()
        synchronized(lock) {
            if (event.operationId in terminatedOperations) return false
            if (event.result in terminalResults) {
                terminatedOperations.add(event.operationId)
                terminatedOrder.addLast(event.operationId)
                if (terminatedOrder.size > MAX_TERMINATED_OPERATIONS) {
                    terminatedOperations.remove(terminatedOrder.removeFirst())
                }
            }
            if (recent.size >= MAX_EVENTS) recent.removeFirst()
            recent.addLast(line)
        }
        runCatching { sink(line) }
        return true
    }

    /** Copy of the bounded buffer, oldest first. */
    fun snapshot(): List<String> = synchronized(lock) { recent.toList() }

    fun clearForTest() {
        synchronized(lock) {
            recent.clear()
            terminatedOperations.clear()
            terminatedOrder.clear()
        }
    }

    private fun sanitizeOrigin(origin: String): String =
        if (origin.matches("^o_[0-9a-f]{12}$".toRegex())) origin else originId(origin)
}
