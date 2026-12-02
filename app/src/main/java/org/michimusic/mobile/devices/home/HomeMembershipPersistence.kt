package org.michimusic.mobile.devices.home

/**
 * MIM-05/06 storage seam for the enrollment coordinator. It exists so the state
 * machine can be tested without Android Keystore, not as a second authority:
 * the production implementation is [HomeMembershipStore].
 */
sealed interface MembershipRead {
    data class Found(val record: HomeMembershipStore.MembershipRecord) : MembershipRead
    data object Absent : MembershipRead
    data object Corrupt : MembershipRead
    data object StorageUnavailable : MembershipRead
}

enum class MembershipClearResult {
    /** The exact observed certificate and its pending/outcome rows were removed durably. */
    CLEARED,
    /** A different, newer certificate is present; nothing was removed. */
    SUPERSEDED,
    /** The compare matched but the durable write failed; the certificate remains. */
    STORAGE_FAILED,
}

enum class MembershipWriteResult {
    /** The certificate and its sequence/pending/outcome rows were committed durably. */
    SAVED,
    /** A newer request or certificate won; nothing was written or deleted. */
    SUPERSEDED,
    /** The durable write failed; the previous certificate and sequence remain. */
    STORAGE_FAILED,
}

interface HomeMembershipPersistence {
    fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean
    fun loadPending(homeId: String): HomeMembershipStore.PendingEnrollment?
    fun clearPending(homeId: String): Boolean
    fun clearPendingIf(homeId: String, expectedRequestId: String): Boolean
    fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean

    /**
     * Request-fenced membership commit used by enrollment approval.
     *
     * Production overrides this with one durable transaction that writes the
     * membership and its sequence while clearing only the matching pending row
     * and an outcome older than the replaced certificate. The default keeps
     * test seams honest without pretending to be atomic.
     */
    fun saveMembershipIf(
        homeId: String,
        expectedRequestId: String,
        record: HomeMembershipStore.MembershipRecord,
    ): MembershipWriteResult {
        if (homeId.isBlank() || expectedRequestId.isBlank() ||
            record.homeId != homeId || record.membership.homeId != homeId ||
            (record.enrollmentRequestId.isNotBlank() &&
                record.enrollmentRequestId != expectedRequestId)
        ) {
            return MembershipWriteResult.STORAGE_FAILED
        }
        val pending = loadPending(homeId)
        if (pending != null && pending.requestId != expectedRequestId) {
            return MembershipWriteResult.SUPERSEDED
        }
        val current = loadMembership(homeId)
        if (current?.enrollmentRequestId?.isNotBlank() == true &&
            current.enrollmentRequestId != expectedRequestId
        ) {
            return MembershipWriteResult.SUPERSEDED
        }
        if (!saveMembership(record)) return MembershipWriteResult.STORAGE_FAILED
        clearPendingIf(homeId, expectedRequestId)
        // The request fence above already rejected a newer membership/pending;
        // any outcome still present belongs to this approval or an older one.
        clearLastOutcome(homeId)
        return MembershipWriteResult.SAVED
    }

    fun loadMembership(homeId: String): HomeMembershipStore.MembershipRecord?

    /** Implementations MUST distinguish absent from corrupt/unavailable. */
    fun readMembershipState(homeId: String): MembershipRead

    fun clearMembership(homeId: String): Boolean

    /**
     * Atomic compare-and-clear. Implementations MUST compare and remove under
     * one lock/transaction; a load-then-clear default would be racy. Android
     * production is single-process and [HomeMembershipStore] shares a
     * process-wide lock across instances. A newer certificate always wins.
     */
    fun clearMembershipIf(
        homeId: String,
        expected: org.michimusic.link.home.HomeMembershipDto,
    ): MembershipClearResult

    /** Last terminal enrollment result, so a rejection survives a restart. */
    fun saveLastOutcome(outcome: HomeMembershipStore.LastEnrollmentOutcome): Boolean = false
    fun loadLastOutcome(homeId: String): HomeMembershipStore.LastEnrollmentOutcome? = null
    fun clearLastOutcome(homeId: String): Boolean = false
}
