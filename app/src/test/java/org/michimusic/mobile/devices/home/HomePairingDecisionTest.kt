package org.michimusic.mobile.devices.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomePairingDecisionTest {

    @Test
    fun `no anchor or no membership requires a fresh Home QR`() {
        assertEquals(
            HomePairingRoute.HOME_ENROLLMENT_QR,
            decideHomePairingRoute(
                hasAnchor = false,
                hasMembership = false,
                revoked = false,
                protectedOperationVerified = false,
            ),
        )
        assertEquals(
            HomePairingRoute.HOME_ENROLLMENT_QR,
            decideHomePairingRoute(
                hasAnchor = true,
                hasMembership = false,
                revoked = false,
                protectedOperationVerified = false,
            ),
        )
    }

    @Test
    fun `an existing membership with a verified protected operation is reused`() {
        assertEquals(
            HomePairingRoute.HOME_SESSION_REUSE,
            decideHomePairingRoute(
                hasAnchor = true,
                hasMembership = true,
                revoked = false,
                protectedOperationVerified = true,
            ),
        )
    }

    @Test
    fun `membership without a verified protected operation is not CONNECTED`() {
        assertEquals(
            HomePairingRoute.HOME_SESSION_RETRY,
            decideHomePairingRoute(
                hasAnchor = true,
                hasMembership = true,
                revoked = false,
                protectedOperationVerified = false,
            ),
        )
    }

    @Test
    fun `revocation wins over any stale membership`() {
        assertEquals(
            HomePairingRoute.HOME_MEMBERSHIP_REVOKED,
            decideHomePairingRoute(
                hasAnchor = true,
                hasMembership = true,
                revoked = true,
                protectedOperationVerified = true,
            ),
        )
    }

    @Test
    fun `unreadable membership storage never recommends a new QR`() {
        assertEquals(
            HomePairingRoute.HOME_SESSION_RETRY,
            decideHomePairingRoute(
                hasAnchor = true,
                membershipRead = MembershipRead.Corrupt,
                revoked = false,
                protectedOperationVerified = false,
            ),
        )
        assertEquals(
            HomePairingRoute.HOME_SESSION_RETRY,
            decideHomePairingRoute(
                hasAnchor = true,
                membershipRead = MembershipRead.StorageUnavailable,
                revoked = false,
                protectedOperationVerified = false,
            ),
        )
    }

    @Test
    fun `absent membership still requires a fresh Home QR`() {
        assertEquals(
            HomePairingRoute.HOME_ENROLLMENT_QR,
            decideHomePairingRoute(
                hasAnchor = true,
                membershipRead = MembershipRead.Absent,
                revoked = false,
                protectedOperationVerified = false,
            ),
        )
    }

    @Test
    fun `revocation wins over unreadable membership storage`() {
        assertEquals(
            HomePairingRoute.HOME_MEMBERSHIP_REVOKED,
            decideHomePairingRoute(
                hasAnchor = true,
                membershipRead = MembershipRead.Corrupt,
                revoked = true,
                protectedOperationVerified = true,
            ),
        )
    }
}
