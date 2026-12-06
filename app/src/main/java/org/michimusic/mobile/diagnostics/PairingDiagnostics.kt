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
    private const val CODE_REGEX = "^[A-Z][A-Z0-9_]{0,63}$"
    private val OPERATION_REGEX = "^[A-Za-z0-9]{1,48}$".toRegex()
    private val UUID_REGEX =
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$".toRegex()
    private val PATH_SEGMENT_REGEX = "^[A-Za-z0-9._~-]+$".toRegex()

    enum class Phase {
        DISCOVERY,
        SERVER_SELECTION,
        PREPARATION,
        QR_RECEIVED,
        QR_VALIDATED,
        ANCHOR_REGISTERED,
        HOME_REQUEST_STARTED,
        HOME_REQUEST_SENT,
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
        UUID.randomUUID().toString().replace("-", "").take(12)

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
        return withoutQuery.split('/').joinToString("/") { segment ->
            when {
                segment.isEmpty() -> segment
                UUID_REGEX.matches(segment) -> "{id}"
                segment.length > 16 -> "{id}"
                !PATH_SEGMENT_REGEX.matches(segment) -> "{invalid}"
                else -> segment
            }
        }
    }

    fun sanitizeContractCode(code: String): String =
        if (code.matches(CODE_REGEX.toRegex())) code else "INVALID_CODE"

    fun sanitizeOperationId(operationId: String): String =
        operationId.takeIf { OPERATION_REGEX.matches(it) } ?: "invalid-op"

    fun emit(event: Event) {
        val line = event.toLogLine()
        synchronized(lock) {
            if (recent.size >= MAX_EVENTS) recent.removeFirst()
            recent.addLast(line)
        }
        runCatching { sink(line) }
    }

    /** Copy of the bounded buffer, oldest first. */
    fun snapshot(): List<String> = synchronized(lock) { recent.toList() }

    fun clearForTest() {
        synchronized(lock) { recent.clear() }
    }

    private fun sanitizeOrigin(origin: String): String =
        if (origin.matches("^o_[0-9a-f]{12}$".toRegex())) origin else originId(origin)
}
