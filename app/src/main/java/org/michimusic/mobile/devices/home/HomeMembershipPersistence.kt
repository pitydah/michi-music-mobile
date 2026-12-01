package org.michimusic.mobile.devices.home

/**
 * MIM-05/06 storage seam for the enrollment coordinator. It exists so the state
 * machine can be tested without Android Keystore, not as a second authority:
 * the production implementation is [HomeMembershipStore].
 */
interface HomeMembershipPersistence {
    fun savePending(pending: HomeMembershipStore.PendingEnrollment): Boolean
    fun loadPending(homeId: String): HomeMembershipStore.PendingEnrollment?
    fun clearPending(homeId: String): Boolean
    fun saveMembership(record: HomeMembershipStore.MembershipRecord): Boolean
    fun loadMembership(homeId: String): HomeMembershipStore.MembershipRecord?
    fun clearMembership(homeId: String): Boolean

    /**
     * Compare-and-clear: removes the membership only if it is still the exact
     * certificate the caller observed. A concurrent newer enrollment must win.
     */
    fun clearMembershipIf(
        homeId: String,
        expected: org.michimusic.link.home.HomeMembershipDto,
    ): Boolean {
        val current = loadMembership(homeId) ?: return false
        if (current.membership != expected) return false
        return clearMembership(homeId)
    }

    /** Last terminal enrollment result, so a rejection survives a restart. */
    fun saveLastOutcome(outcome: HomeMembershipStore.LastEnrollmentOutcome): Boolean = false
    fun loadLastOutcome(homeId: String): HomeMembershipStore.LastEnrollmentOutcome? = null
    fun clearLastOutcome(homeId: String): Boolean = false
}
