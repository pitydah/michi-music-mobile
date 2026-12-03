package org.michimusic.mobile.devices.home

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.home.HomeMembershipDto

/**
 * The approval fence over the real EncryptedSharedPreferences store: the
 * JVM state tests use the same class with plain preferences, so these cases
 * exercise the Android Keystore-backed path end to end.
 */
@RunWith(AndroidJUnit4::class)
class HomeMembershipStoreApprovalInstrumentedTest {
    private val homeId = "h".repeat(43)
    private val sourceMichiId = "s".repeat(43)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store by lazy { HomeMembershipStore(context) }

    @After
    fun clear() {
        store.clearAll()
    }

    private fun membership(serial: Long = 1L, signature: String = "s".repeat(86)) =
        HomeMembershipDto(
            homeId = homeId,
            deviceMichiId = "d".repeat(43),
            devicePublicKey = "p".repeat(43),
            deviceType = "mobile",
            roles = listOf("mobile_player"),
            issuedAt = "2026-12-02T00:00:00Z",
            serial = serial,
            signature = signature,
        )

    private fun record(
        serial: Long = 1L,
        requestId: String = "",
        signature: String = "s".repeat(86),
    ) = HomeMembershipStore.MembershipRecord(
        homeId = homeId,
        sourceMichiId = sourceMichiId,
        membership = membership(serial, signature),
        storedAtMillis = 1L,
        enrollmentRequestId = requestId,
    )

    private fun pending(requestId: String) = HomeMembershipStore.PendingEnrollment(
        requestId = requestId,
        claimToken = "claim-token-0123456789abcdef",
        homeId = homeId,
        sourceMichiId = sourceMichiId,
        deviceName = "Michi Mobile",
        requestedRoles = listOf("mobile_player"),
        createdAtMillis = 100L,
    )

    private fun outcome(requestId: String) = HomeMembershipStore.LastEnrollmentOutcome(
        homeId = homeId,
        status = "approved",
        storedAtMillis = 200L,
        requestId = requestId,
    )

    @Test
    fun legitimateReEnrollmentReplacesOlderCertificateAndClearsItsOwnPending() {
        store.saveMembership(record(serial = 1L, requestId = "p1"))
        store.savePending(pending("p2"))
        store.saveLastOutcome(outcome("p2"))

        val result = store.saveMembershipIf(homeId, "p2", record(serial = 2L, requestId = "p2"))

        assertEquals(MembershipWriteResult.SAVED, result)
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
        assertEquals("p2", store.loadMembership(homeId)?.enrollmentRequestId)
        assertNull(store.loadPending(homeId))
        assertNull(store.loadLastOutcome(homeId))
    }

    @Test
    fun lateApprovalNeverCrossesALiveNewerPendingRequest() {
        store.saveMembership(record(serial = 1L, requestId = "p1"))
        store.savePending(pending("p3"))
        store.saveLastOutcome(outcome("p3"))

        val result = store.saveMembershipIf(homeId, "p2", record(serial = 2L, requestId = "p2"))

        assertEquals(MembershipWriteResult.SUPERSEDED, result)
        assertEquals(1L, store.loadMembership(homeId)?.membership?.serial)
        assertEquals("p3", store.loadPending(homeId)?.requestId)
        assertEquals("p3", store.loadLastOutcome(homeId)?.requestId)
    }

    @Test
    fun sameSerialWithDifferentCertificateIsSuperseded() {
        store.saveMembership(record(serial = 2L, requestId = "p1"))
        store.savePending(pending("p2"))

        val result = store.saveMembershipIf(
            homeId,
            "p2",
            record(serial = 2L, requestId = "p2", signature = "r".repeat(86)),
        )

        assertEquals(MembershipWriteResult.SUPERSEDED, result)
        assertEquals("s".repeat(86), store.loadMembership(homeId)?.membership?.signature)
        assertEquals("p2", store.loadPending(homeId)?.requestId)
    }
}
