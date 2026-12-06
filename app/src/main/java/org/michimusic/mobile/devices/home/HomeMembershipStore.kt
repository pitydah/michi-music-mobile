package org.michimusic.mobile.devices.home

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.michimusic.link.home.HomeMembershipDto

/**
 * MIM-05/06 durable, Keystore-backed state for an authorized Home membership.
 *
 * It stores ONLY:
 *  - the pending enrollment request id + claim token (needed to resume polling), and
 *  - the root-signed membership certificate of THIS device.
 *
 * It never stores a `michi_home_*` session token: those are short-lived and stay
 * in memory in [org.michimusic.link.LinkClient]. The file is excluded from
 * Android backup/device transfer because its MasterKey is device-bound.
 *
 * A transient Keystore failure is NEVER allowed to delete the encrypted store.
 * The store becomes STORAGE_UNAVAILABLE and fails closed; only an explicit
 * operator recovery call may remove a confirmed-corrupt store.
 */
class HomeMembershipStore internal constructor(
    context: Context,
    private val prefsFactory: () -> SharedPreferences,
    private val deletePrefs: () -> Unit,
) : HomeMembershipPersistence {
    constructor(context: Context) : this(
        context,
        { createPrefs(context.applicationContext) },
        { context.applicationContext.deleteSharedPreferences(PREFS) },
    )

    private companion object {
        const val PREFS = "michi_home_membership_secure"
        const val SEQUENCE_KEY = "store_sequence"
        const val INIT_RETRY_MS = 30_000L
        val mutationLock = Any()

        fun createPrefs(context: Context): SharedPreferences {
            val key = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            return EncryptedSharedPreferences.create(
                context, PREFS, key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }

    private val json = Json { ignoreUnknownKeys = false }
    private sealed interface PrefsState {
        data class Ready(val prefs: SharedPreferences) : PrefsState
        data class Unavailable(val message: String) : PrefsState
    }
    private var prefsState: PrefsState? = null
    private var nextInitAttemptMs: Long = 0L
    @Volatile var lastInitializationError: String? = null
        private set

    private fun currentPrefs(): SharedPreferences? = synchronized(mutationLock) {
        val state = prefsState
        if (state is PrefsState.Ready) return state.prefs
        val now = System.nanoTime() / 1_000_000L
        if (state is PrefsState.Unavailable && now < nextInitAttemptMs) return null
        return try {
            val created = prefsFactory()
            prefsState = PrefsState.Ready(created)
            nextInitAttemptMs = 0L
            lastInitializationError = null
            created
        } catch (error: Exception) {
            lastInitializationError = error.message ?: error.javaClass.simpleName
            prefsState = PrefsState.Unavailable(lastInitializationError.orEmpty())
            nextInitAttemptMs = now + INIT_RETRY_MS
            null
        }
    }

    /**
     * Explicit recovery for a confirmed-corrupt store, never called on a
     * transient Keystore failure. It removes only this app's encrypted prefs.
     */
    fun recoverCorruptedStorageAfterUserConfirmation(): Boolean = synchronized(mutationLock) {
        deletePrefs()
        prefsState = null
        nextInitAttemptMs = 0L
        lastInitializationError = null
        currentPrefs() != null
    }

    @Serializable
    data class PendingEnrollment(
        @SerialName("request_id") val requestId: String,
        @SerialName("claim_token") val claimToken: String,
        @SerialName("home_id") val homeId: String,
        @SerialName("source_michi_id") val sourceMichiId: String,
        @SerialName("device_name") val deviceName: String,
        @SerialName("requested_roles") val requestedRoles: List<String>,
        @SerialName("expires_at") val expiresAt: String = "",
        @SerialName("created_at_millis") val createdAtMillis: Long,
        val sequence: Long = 0L,
    )

    @Serializable
    data class LastEnrollmentOutcome(
        @SerialName("home_id") val homeId: String,
        val status: String,
        @SerialName("stored_at_millis") val storedAtMillis: Long,
        /**
         * Request this outcome belongs to. Empty only for legacy rows written
         * before the field existed; such a row has no provable causation.
         */
        @SerialName("request_id") val requestId: String = "",
        val sequence: Long = 0L,
    )

    @Serializable
    data class MembershipRecord(
        @SerialName("home_id") val homeId: String,
        @SerialName("source_michi_id") val sourceMichiId: String,
        val membership: HomeMembershipDto,
        @SerialName("stored_at_millis") val storedAtMillis: Long,
        @SerialName("enrollment_request_id") val enrollmentRequestId: String = "",
        val sequence: Long = 0L,
    )

    override fun savePending(pending: PendingEnrollment): Boolean = synchronized(mutationLock) {
        if (pending.requestId.isBlank() || pending.claimToken.isBlank() ||
            pending.claimToken.length !in 16..512) return false
        val prefs = currentPrefs() ?: return false
        val sequence = nextSequence(prefs) ?: return false
        prefs.edit()
            .putString(pendingKey(pending.homeId), json.encodeToString(pending.copy(sequence = sequence)))
            .commit()
    }

    override fun savePendingAndResetOutcome(pending: PendingEnrollment): Boolean =
        synchronized(mutationLock) {
            if (pending.requestId.isBlank() || pending.claimToken.isBlank() ||
                pending.claimToken.length !in 16..512) return@synchronized false
            val prefs = currentPrefs() ?: return@synchronized false
            val sequence = nextSequence(prefs) ?: return@synchronized false
            prefs.edit()
                .putString(pendingKey(pending.homeId), json.encodeToString(pending.copy(sequence = sequence)))
                .remove(outcomeKey(pending.homeId))
                .commit()
        }

    override fun loadPending(homeId: String): PendingEnrollment? = synchronized(mutationLock) {
        read<PendingEnrollment>(pendingKey(homeId))
    }

    override fun readPendingState(homeId: String): PendingRead = synchronized(mutationLock) {
        when (val result = readResult<PendingEnrollment>(pendingKey(homeId))) {
            is ReadResult.Found -> {
                val pending = result.value
                if (pending.homeId == homeId && pending.sourceMichiId.isNotBlank()) {
                    PendingRead.Found(pending)
                } else {
                    PendingRead.Corrupt
                }
            }
            ReadResult.Absent -> PendingRead.Absent
            ReadResult.Corrupt -> PendingRead.Corrupt
            ReadResult.Unavailable -> PendingRead.StorageUnavailable
        }
    }

    override fun clearPending(homeId: String): Boolean = synchronized(mutationLock) {
        val prefs = currentPrefs() ?: return false
        prefs.edit().remove(pendingKey(homeId)).commit()
    }

    override fun clearPendingIf(homeId: String, expectedRequestId: String): Boolean =
        synchronized(mutationLock) {
            if (expectedRequestId.isBlank()) return false
            val prefs = currentPrefs() ?: return false
            val current = (readResult<PendingEnrollment>(pendingKey(homeId)) as? ReadResult.Found)?.value
                ?: return false
            if (current.requestId != expectedRequestId) return false
            prefs.edit().remove(pendingKey(homeId)).commit()
        }

    override fun saveMembership(record: MembershipRecord): Boolean = synchronized(mutationLock) {
        if (record.homeId != record.membership.homeId) return false
        val prefs = currentPrefs() ?: return false
        val sequence = nextSequence(prefs) ?: return false
        prefs.edit()
            .putString(membershipKey(record.homeId), json.encodeToString(record.copy(sequence = sequence)))
            .commit()
    }

    override fun saveMembershipIf(
        homeId: String,
        expectedRequestId: String,
        record: MembershipRecord,
    ): MembershipWriteResult = synchronized(mutationLock) {
        val prefs = currentPrefs() ?: return@synchronized MembershipWriteResult.STORAGE_FAILED
        val pending = when (val result = readResult<PendingEnrollment>(pendingKey(homeId))) {
            is ReadResult.Found -> result.value
            ReadResult.Absent -> null
            ReadResult.Corrupt, ReadResult.Unavailable ->
                return@synchronized MembershipWriteResult.STORAGE_FAILED
        }
        val current = when (val result = readResult<MembershipRecord>(membershipKey(homeId))) {
            is ReadResult.Found -> result.value
            ReadResult.Absent -> null
            ReadResult.Corrupt, ReadResult.Unavailable ->
                return@synchronized MembershipWriteResult.STORAGE_FAILED
        }
        val outcome = when (val result = readResult<LastEnrollmentOutcome>(outcomeKey(homeId))) {
            is ReadResult.Found -> result.value
            ReadResult.Absent, ReadResult.Corrupt, ReadResult.Unavailable -> null
        }
        val plan = planMembershipApproval(
            homeId = homeId,
            expectedRequestId = expectedRequestId,
            record = record,
            pending = pending,
            current = current,
            outcome = outcome,
        )
        if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
        val next = prefs.getLong(SEQUENCE_KEY, 0L) + 1L
        val editor = prefs.edit()
            .putLong(SEQUENCE_KEY, next)
            .putString(membershipKey(homeId), json.encodeToString(record.copy(sequence = next)))
        if (plan.clearPending) editor.remove(pendingKey(homeId))
        if (plan.clearOutcome) editor.remove(outcomeKey(homeId))
        if (editor.commit()) MembershipWriteResult.SAVED else MembershipWriteResult.STORAGE_FAILED
    }

    override fun saveTerminalEnrollmentIf(
        homeId: String,
        expectedRequestId: String,
        outcome: LastEnrollmentOutcome,
    ): MembershipWriteResult = synchronized(mutationLock) {
        val prefs = currentPrefs() ?: return@synchronized MembershipWriteResult.STORAGE_FAILED
        val pending = when (val result = readResult<PendingEnrollment>(pendingKey(homeId))) {
            is ReadResult.Found -> result.value
            ReadResult.Absent -> null
            ReadResult.Corrupt, ReadResult.Unavailable ->
                return@synchronized MembershipWriteResult.STORAGE_FAILED
        }
        val current = when (val result = readResult<MembershipRecord>(membershipKey(homeId))) {
            is ReadResult.Found -> result.value
            ReadResult.Absent -> null
            ReadResult.Corrupt, ReadResult.Unavailable ->
                return@synchronized MembershipWriteResult.STORAGE_FAILED
        }
        val existing = when (val result = readResult<LastEnrollmentOutcome>(outcomeKey(homeId))) {
            is ReadResult.Found -> result.value
            ReadResult.Absent -> null
            // A corrupt or indeterminate outcome is never overwritten.
            ReadResult.Corrupt, ReadResult.Unavailable ->
                return@synchronized MembershipWriteResult.STORAGE_FAILED
        }
        val plan = planTerminalEnrollment(
            homeId = homeId,
            expectedRequestId = expectedRequestId,
            outcome = outcome,
            pending = pending,
            current = current,
            existing = existing,
        )
        if (plan.result != MembershipWriteResult.SAVED) return@synchronized plan.result
        if (!plan.clearPending) return@synchronized MembershipWriteResult.SAVED
        val next = prefs.getLong(SEQUENCE_KEY, 0L) + 1L
        val editor = prefs.edit()
            .putLong(SEQUENCE_KEY, next)
            .putString(outcomeKey(homeId), json.encodeToString(outcome.copy(sequence = next)))
            .remove(pendingKey(homeId))
        if (editor.commit()) MembershipWriteResult.SAVED else MembershipWriteResult.STORAGE_FAILED
    }

    override fun loadMembership(homeId: String): MembershipRecord? = synchronized(mutationLock) {
        (readResult<MembershipRecord>(membershipKey(homeId)) as? ReadResult.Found)?.value
            ?.takeIf { it.homeId == homeId && it.membership.homeId == homeId }
    }

    override fun readMembershipState(homeId: String): MembershipRead = synchronized(mutationLock) {
        when (val result = readResult<MembershipRecord>(membershipKey(homeId))) {
            is ReadResult.Found -> {
                val record = result.value
                if (record.homeId == homeId && record.membership.homeId == homeId) {
                    MembershipRead.Found(record)
                } else {
                    MembershipRead.Corrupt
                }
            }
            ReadResult.Absent -> MembershipRead.Absent
            ReadResult.Corrupt -> MembershipRead.Corrupt
            ReadResult.Unavailable -> MembershipRead.StorageUnavailable
        }
    }

    /** Explicit revocation/identity loss: never re-enroll silently. */
    override fun saveLastOutcome(outcome: HomeMembershipStore.LastEnrollmentOutcome): Boolean =
        synchronized(mutationLock) {
            if (outcome.homeId.isBlank() || outcome.status.isBlank()) return false
            val prefs = currentPrefs() ?: return false
            val sequence = nextSequence(prefs) ?: return false
            prefs.edit()
                .putString(outcomeKey(outcome.homeId), json.encodeToString(outcome.copy(sequence = sequence)))
                .commit()
        }

    override fun loadLastOutcome(homeId: String): HomeMembershipStore.LastEnrollmentOutcome? =
        synchronized(mutationLock) {
            read<HomeMembershipStore.LastEnrollmentOutcome>(outcomeKey(homeId))
                ?.takeIf { it.homeId == homeId }
        }

    override fun clearLastOutcome(homeId: String): Boolean = synchronized(mutationLock) {
        val prefs = currentPrefs() ?: return false
        prefs.edit().remove(outcomeKey(homeId)).commit()
    }

    override fun clearMembership(homeId: String): Boolean = synchronized(mutationLock) {
        val prefs = currentPrefs() ?: return false
        prefs.edit()
            .remove(membershipKey(homeId))
            .remove(pendingKey(homeId))
            .remove(outcomeKey(homeId))
            .commit()
    }

    override fun clearMembershipIf(
        homeId: String,
        expected: HomeMembershipDto,
    ): MembershipClearResult = synchronized(mutationLock) {
        val prefs = currentPrefs() ?: return@synchronized MembershipClearResult.STORAGE_FAILED
        when (val currentResult = readResult<MembershipRecord>(membershipKey(homeId))) {
            ReadResult.Absent -> return@synchronized MembershipClearResult.CLEARED
            ReadResult.Corrupt, ReadResult.Unavailable ->
                return@synchronized MembershipClearResult.STORAGE_FAILED
            is ReadResult.Found -> {
                val current = currentResult.value
                if (current.homeId != homeId || current.membership.homeId != homeId) {
                    return@synchronized MembershipClearResult.STORAGE_FAILED
                }
                if (current.membership != expected) {
                    return@synchronized MembershipClearResult.SUPERSEDED
                }
                // Never delete a pending request or terminal outcome that was
                // created after the certificate being invalidated. A late
                // STALE/REVOKED response for N must not erase re-enrollment P2.
                val pendingResult = readResult<PendingEnrollment>(pendingKey(homeId))
                val outcomeResult = readResult<LastEnrollmentOutcome>(outcomeKey(homeId))
                val removePending = when (pendingResult) {
                    is ReadResult.Found -> {
                        val pending = pendingResult.value
                        (current.sequence > 0L && pending.sequence > 0L &&
                            pending.sequence <= current.sequence) ||
                            (current.enrollmentRequestId.isNotBlank() &&
                                pending.requestId == current.enrollmentRequestId)
                    }
                    ReadResult.Absent -> true
                    ReadResult.Corrupt, ReadResult.Unavailable -> false
                }
                val removeOutcome = when (outcomeResult) {
                    is ReadResult.Found -> current.sequence > 0L &&
                        outcomeResult.value.sequence > 0L &&
                        outcomeResult.value.sequence <= current.sequence
                    ReadResult.Absent -> true
                    ReadResult.Corrupt, ReadResult.Unavailable -> false
                }
                val editor = prefs.edit().remove(membershipKey(homeId))
                if (removePending) editor.remove(pendingKey(homeId))
                if (removeOutcome) editor.remove(outcomeKey(homeId))
                if (editor.commit()) MembershipClearResult.CLEARED
                else MembershipClearResult.STORAGE_FAILED
            }
        }
    }

    fun clearAll(): Boolean = synchronized(mutationLock) {
        val prefs = currentPrefs() ?: return false
        prefs.edit().clear().commit()
    }

    private fun nextSequence(prefs: SharedPreferences): Long? {
        val next = prefs.getLong(SEQUENCE_KEY, 0L) + 1L
        return if (prefs.edit().putLong(SEQUENCE_KEY, next).commit()) next else null
    }

    private sealed interface ReadResult<out T> {
        data class Found<T>(val value: T) : ReadResult<T>
        data object Absent : ReadResult<Nothing>
        data object Corrupt : ReadResult<Nothing>
        data object Unavailable : ReadResult<Nothing>
    }

    private inline fun <reified T> readResult(key: String): ReadResult<T> {
        val prefs = currentPrefs() ?: return ReadResult.Unavailable
        return try {
            val raw = prefs.getString(key, null) ?: return ReadResult.Absent
            try {
                ReadResult.Found(json.decodeFromString<T>(raw))
            } catch (_: Exception) {
                ReadResult.Corrupt
            }
        } catch (_: Exception) {
            ReadResult.Unavailable
        }
    }

    private inline fun <reified T> read(key: String): T? =
        (readResult<T>(key) as? ReadResult.Found)?.value

    private fun membershipKey(homeId: String) = "membership:$homeId"
    private fun pendingKey(homeId: String) = "pending:$homeId"
    private fun outcomeKey(homeId: String) = "outcome:$homeId"
}
