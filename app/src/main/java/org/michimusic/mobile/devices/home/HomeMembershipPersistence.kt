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
     * Implementations MUST evaluate the fence and commit the certificate, its
     * sequence, the matching pending row and only a provably related outcome
     * under one lock/transaction. There is deliberately no load-then-write
     * default: a non-atomic fallback is not a valid implementation.
     */
    fun saveMembershipIf(
        homeId: String,
        expectedRequestId: String,
        record: HomeMembershipStore.MembershipRecord,
    ): MembershipWriteResult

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

/**
 * Outcome of the pure H01/H02 approval fence: the write result plus which
 * adjacent rows the caller may remove in the same durable transaction.
 */
internal data class MembershipApprovalPlan(
    val result: MembershipWriteResult,
    val clearPending: Boolean = false,
    val clearOutcome: Boolean = false,
)

/**
 * Shared by the production store and every test seam so a fake cannot accept
 * an approval the real store would reject (or vice versa).
 *
 * Callers pass the already-decoded rows; a corrupt/unreadable row must be
 * reported as [MembershipWriteResult.STORAGE_FAILED] before calling this.
 */
internal fun planMembershipApproval(
    homeId: String,
    expectedRequestId: String,
    record: HomeMembershipStore.MembershipRecord,
    pending: HomeMembershipStore.PendingEnrollment?,
    current: HomeMembershipStore.MembershipRecord?,
    outcome: HomeMembershipStore.LastEnrollmentOutcome?,
): MembershipApprovalPlan {
    if (homeId.isBlank() || expectedRequestId.isBlank() ||
        record.homeId != homeId || record.membership.homeId != homeId ||
        (record.enrollmentRequestId.isNotBlank() &&
            record.enrollmentRequestId != expectedRequestId)
    ) {
        return MembershipApprovalPlan(MembershipWriteResult.STORAGE_FAILED)
    }
    if (pending != null && pending.requestId != expectedRequestId) {
        return MembershipApprovalPlan(MembershipWriteResult.SUPERSEDED)
    }
    if (current != null && (current.homeId != homeId || current.membership.homeId != homeId)) {
        return MembershipApprovalPlan(MembershipWriteResult.STORAGE_FAILED)
    }
    if (current != null && current.membership.serial > record.membership.serial) {
        return MembershipApprovalPlan(MembershipWriteResult.SUPERSEDED)
    }
    // Same serial means same certificate generation: only an exact duplicate
    // is idempotent, a different payload is a conflict.
    if (current != null && current.membership.serial == record.membership.serial &&
        current.membership != record.membership
    ) {
        return MembershipApprovalPlan(MembershipWriteResult.SUPERSEDED)
    }
    // The approval must be backed by the live request that produced it. A
    // certificate bound to an older request is NOT a veto by itself: that
    // request was already superseded by the pending one. When no pending row
    // survives, only an idempotent replay of the stored certificate is
    // accepted; a late approval with no live request is not trust.
    val idempotentReplay = current != null &&
        current.enrollmentRequestId.isNotBlank() &&
        current.enrollmentRequestId == expectedRequestId &&
        current.membership == record.membership
    if (pending == null && !idempotentReplay) {
        return MembershipApprovalPlan(MembershipWriteResult.SUPERSEDED)
    }
    // Only a provably related outcome may be removed: either it belongs to the
    // approved request, or it is a legacy row demonstrably older than the
    // certificate it replaces. An outcome for another request, or one whose
    // causality cannot be proven, is preserved.
    val clearOutcome = outcome != null && (
        outcome.requestId == expectedRequestId ||
            (outcome.requestId.isBlank() && outcome.sequence > 0L &&
                current != null && outcome.sequence <= current.sequence)
        )
    return MembershipApprovalPlan(
        result = MembershipWriteResult.SAVED,
        clearPending = pending != null,
        clearOutcome = clearOutcome,
    )
}
