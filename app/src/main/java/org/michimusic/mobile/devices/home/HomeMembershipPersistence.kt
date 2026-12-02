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

interface HomeMembershipPersistence {
    fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean
    fun loadPending(homeId: String): HomeMembershipStore.PendingEnrollment?
    fun clearPending(homeId: String): Boolean
    fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean
    fun loadMembership(homeId: String): HomeMembershipStore.MembershipRecord?

    /** Distinguishes absent from corrupt/unavailable; default is for test fakes. */
    fun readMembershipState(homeId: String): MembershipRead =
        loadMembership(homeId)?.let { MembershipRead.Found(it) } ?: MembershipRead.Absent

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
