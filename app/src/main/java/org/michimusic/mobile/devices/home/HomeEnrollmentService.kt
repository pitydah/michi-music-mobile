package org.michimusic.mobile.devices.home

import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.mobile.devices.aircat.AirCatHomeAnchor

/**
 * C06/KR-05: recovery truth for one enrolled source. A null membership or
 * pending row is ambiguous, so the UI must never infer "absent" from a failed
 * read. This type keeps valid, absent, corrupt, unavailable and identity
 * mismatch distinct so recovery can avoid destructive re-linking advice.
 */
sealed interface HomeEnrollmentRecovery {
    data class Valid(val membership: HomeMembershipDto) : HomeEnrollmentRecovery
    data class Pending(val requestId: String) : HomeEnrollmentRecovery
    data object Absent : HomeEnrollmentRecovery
    data class Corrupt(val detail: String) : HomeEnrollmentRecovery
    data class StorageUnavailable(val detail: String) : HomeEnrollmentRecovery
    data class IdentityMismatch(val detail: String) : HomeEnrollmentRecovery
    data class IdentityUnavailable(val detail: String) : HomeEnrollmentRecovery
}

/**
 * MIM-05.5: the enrollment surface the trust UI may call. The production
 * implementation is [HomeEnrollmentCoordinator]; tests provide a fake without
 * opening a network or the Keystore.
 */
interface HomeEnrollmentService {
    suspend fun requestEnrollment(
        anchor: AirCatHomeAnchor,
        deviceName: String,
        requestedRoles: List<String> = HomeEnrollmentCoordinator.DEFAULT_MOBILE_ROLES,
    ): HomeEnrollmentCoordinator.Outcome

    suspend fun refreshEnrollment(anchor: AirCatHomeAnchor): HomeEnrollmentCoordinator.Outcome

    suspend fun awaitApproval(
        anchor: AirCatHomeAnchor,
        maxAttempts: Int = 150,
        intervalMillis: Long = 2_000,
    ): HomeEnrollmentCoordinator.Outcome

    fun storedMembership(anchor: AirCatHomeAnchor): HomeMembershipDto?

    fun pendingRequest(anchor: AirCatHomeAnchor): HomeMembershipStore.PendingEnrollment?

    /**
     * Typed recovery read used when the trust screen is rebuilt. Production
     * overrides it with [HomeMembershipPersistence.readMembershipState] and
     * [HomeMembershipPersistence.readPendingState]; the default keeps simple
     * test fakes source-compatible.
     */
    suspend fun recoveryState(anchor: AirCatHomeAnchor): HomeEnrollmentRecovery {
        storedMembership(anchor)?.let { return HomeEnrollmentRecovery.Valid(it) }
        pendingRequest(anchor)?.let { return HomeEnrollmentRecovery.Pending(it.requestId) }
        return HomeEnrollmentRecovery.Absent
    }
}
