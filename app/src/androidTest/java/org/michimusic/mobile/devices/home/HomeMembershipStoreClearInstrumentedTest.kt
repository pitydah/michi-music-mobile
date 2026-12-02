package org.michimusic.mobile.devices.home

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.home.HomeMembershipDto

@RunWith(AndroidJUnit4::class)
class HomeMembershipStoreClearInstrumentedTest {
    private val homeId = "h".repeat(43)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store by lazy { HomeMembershipStore(context) }

    @After
    fun clear() {
        store.clearAll()
    }

    private fun membership(serial: Long = 1L) = HomeMembershipDto(
        homeId = homeId,
        deviceMichiId = "d".repeat(43),
        devicePublicKey = "p".repeat(43),
        deviceType = "mobile",
        roles = listOf("mobile_player"),
        issuedAt = "2026-12-02T00:00:00Z",
        serial = serial,
        signature = "s".repeat(86),
    )

    private fun record(serial: Long = 1L, storedAt: Long = 1L) =
        HomeMembershipStore.MembershipRecord(
            homeId = homeId,
            sourceMichiId = "s".repeat(43),
            membership = membership(serial),
            storedAtMillis = storedAt,
        )

    @Test
    fun newerPendingAndOutcomeSurviveCompareAndClearOfOlderMembership() {
        store.saveMembership(record())
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                requestId = "new-pending",
                claimToken = "claim-token-0123456789abcdef",
                homeId = homeId,
                sourceMichiId = "s".repeat(43),
                deviceName = "P2",
                requestedRoles = listOf("mobile_player"),
                createdAtMillis = 100L,
            ),
        )
        store.saveLastOutcome(
            HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 100L),
        )

        assertEquals(MembershipClearResult.CLEARED, store.clearMembershipIf(homeId, membership()))
        assertNull(store.loadMembership(homeId))
        assertEquals("new-pending", store.loadPending(homeId)?.requestId)
        assertEquals("rejected", store.loadLastOutcome(homeId)?.status)
    }

    @Test
    fun olderPendingIsClearedWithStaleCertificate() {
        store.saveMembership(record(storedAt = 100L))
        store.savePending(
            HomeMembershipStore.PendingEnrollment(
                requestId = "old-pending",
                claimToken = "claim-token-0123456789abcdef",
                homeId = homeId,
                sourceMichiId = "s".repeat(43),
                deviceName = "P1",
                requestedRoles = listOf("mobile_player"),
                createdAtMillis = 1L,
            ),
        )
        assertEquals(MembershipClearResult.CLEARED, store.clearMembershipIf(homeId, membership()))
        assertNull(store.loadPending(homeId))
    }
}
