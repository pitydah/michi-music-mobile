package org.michimusic.mobile.devices.home

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.home.HomeMembershipDto
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HomeMembershipStoreStateTest {
    private val homeId = "h".repeat(43)
    private val context = RuntimeEnvironment.getApplication()
    private val plain = context.getSharedPreferences("r1732-state-test", 0)
    private val json = Json { ignoreUnknownKeys = false }
    private var deletes = 0
    private var failInit = false
    private val store by lazy {
        HomeMembershipStore(
            context,
            prefsFactory = {
                if (failInit) error("transient keystore")
                plain
            },
            deletePrefs = {
                deletes += 1
                plain.edit().clear().commit()
            },
        )
    }

    @After
    fun clear() {
        plain.edit().clear().commit()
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

    private fun record(
        recordHomeId: String = homeId,
        memberHomeId: String = homeId,
        storedAt: Long = 1L,
        serial: Long = 1L,
    ) = HomeMembershipStore.MembershipRecord(
        homeId = recordHomeId,
        sourceMichiId = "s".repeat(43),
        membership = membership().copy(homeId = memberHomeId, serial = serial),
        storedAtMillis = storedAt,
    )

    @Test
    fun `found absent corrupt and unavailable are distinct`() {
        assertTrue(store.saveMembership(record()))
        assertEquals(MembershipRead.Found(record().copy(sequence = 1L)), store.readMembershipState(homeId))
        assertEquals(MembershipRead.Absent, store.readMembershipState("x".repeat(43)))

        plain.edit().putString("membership:$homeId", "not-json").commit()
        assertEquals(MembershipRead.Corrupt, store.readMembershipState(homeId))

        val unavailable = HomeMembershipStore(
            context,
            prefsFactory = { error("transient keystore") },
            deletePrefs = { error("must not delete") },
        )
        assertEquals(MembershipRead.StorageUnavailable, unavailable.readMembershipState(homeId))
    }

    @Test
    fun `home id inconsistency is corrupt and clear never reports deleted`() {
        plain.edit().putString(
            "membership:$homeId",
            json.encodeToString(record(recordHomeId = "other".repeat(43))),
        ).commit()
        assertEquals(MembershipRead.Corrupt, store.readMembershipState(homeId))
        assertEquals(
            MembershipClearResult.STORAGE_FAILED,
            store.clearMembershipIf(homeId, membership()),
        )
        assertTrue(plain.contains("membership:$homeId"))
    }

    @Test
    fun `transient init failure never deletes and explicit recovery is bounded`() {
        failInit = true
        assertEquals(MembershipRead.StorageUnavailable, store.readMembershipState(homeId))
        assertEquals(0, deletes)
        assertEquals(false, store.clearMembership(homeId))

        failInit = false
        assertTrue(store.recoverCorruptedStorageAfterUserConfirmation())
        assertEquals(1, deletes)
        assertEquals(MembershipRead.Absent, store.readMembershipState(homeId))
    }

    @Test
    fun `sequence causality replaces wall clock for newer pending and outcome`() {
        assertTrue(store.saveMembership(record(storedAt = 1_000L)))
        assertTrue(
            store.savePending(
                HomeMembershipStore.PendingEnrollment(
                    requestId = "p2-newer",
                    claimToken = "claim-token-0123456789abcdef",
                    homeId = homeId,
                    sourceMichiId = "s".repeat(43),
                    deviceName = "P2",
                    requestedRoles = listOf("mobile_player"),
                    createdAtMillis = 1L,
                    sequence = 999L,
                ),
            ),
        )
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 1L, sequence = 999L),
            ),
        )
        assertEquals(
            MembershipClearResult.CLEARED,
            store.clearMembershipIf(homeId, membership()),
        )
        assertEquals("p2-newer", store.loadPending(homeId)?.requestId)
        assertEquals("rejected", store.loadLastOutcome(homeId)?.status)
    }

    @Test
    fun `newer membership wins over stale N and pending clear is request scoped`() {
        assertTrue(store.saveMembership(record(serial = 1L)))
        assertTrue(store.saveMembership(record(serial = 2L)))
        assertEquals(
            MembershipClearResult.SUPERSEDED,
            store.clearMembershipIf(homeId, membership(serial = 1L)),
        )
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)

        assertTrue(
            store.savePending(
                HomeMembershipStore.PendingEnrollment(
                    "p1", "claim-token-0123456789abcdef", homeId, "s".repeat(43),
                    "P1", listOf("mobile_player"), createdAtMillis = 1L,
                ),
            ),
        )
        assertTrue(
            store.savePending(
                HomeMembershipStore.PendingEnrollment(
                    "p2", "claim-token-0123456789abcdef", homeId, "s".repeat(43),
                    "P2", listOf("mobile_player"), createdAtMillis = 1L,
                ),
            ),
        )
        assertEquals(false, store.clearPendingIf(homeId, "p1"))
        assertEquals("p2", store.loadPending(homeId)?.requestId)
    }


    @Test
    fun `approved membership write is request fenced and uses one sequence`() {
        assertTrue(store.saveMembership(record(serial = 1L)))
        assertTrue(
            store.savePending(
                HomeMembershipStore.PendingEnrollment(
                    requestId = "n-request",
                    claimToken = "claim-token-0123456789abcdef",
                    homeId = homeId,
                    sourceMichiId = "s".repeat(43),
                    deviceName = "N",
                    requestedRoles = listOf("mobile_player"),
                    createdAtMillis = 1L,
                ),
            ),
        )
        assertTrue(store.saveLastOutcome(HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 1L)))
        val approved = record(serial = 2L).copy(enrollmentRequestId = "n-request")

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveMembershipIf(homeId, "n-request", approved),
        )
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
        assertNull(store.loadPending(homeId))
        assertNull(store.loadLastOutcome(homeId))
        // Starting at sequence 3, the approval advances it exactly once and
        // commits the certificate/pending/outcome in the same durable write.
        assertEquals(4L, plain.getLong("store_sequence", 0L))
    }

    @Test
    fun `late approval cannot replace a newer request or its outcome`() {
        assertTrue(
            store.savePending(
                HomeMembershipStore.PendingEnrollment(
                    requestId = "n-request",
                    claimToken = "claim-token-0123456789abcdef",
                    homeId = homeId,
                    sourceMichiId = "s".repeat(43),
                    deviceName = "N",
                    requestedRoles = listOf("mobile_player"),
                    createdAtMillis = 1L,
                ),
            ),
        )
        assertTrue(
            store.saveMembership(
                record(serial = 3L).copy(enrollmentRequestId = "newer-request"),
            ),
        )
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "approved", 2L),
            ),
        )

        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveMembershipIf(
                homeId,
                "n-request",
                record(serial = 2L).copy(enrollmentRequestId = "n-request"),
            ),
        )
        assertEquals(3L, store.loadMembership(homeId)?.membership?.serial)
        assertEquals("newer-request", store.loadMembership(homeId)?.enrollmentRequestId)
        assertEquals("approved", store.loadLastOutcome(homeId)?.status)
    }

    @Test
    fun `failed approved commit never reports saved`() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        val pending = HomeMembershipStore.PendingEnrollment(
            requestId = "n-request",
            claimToken = "claim-token-0123456789abcdef",
            homeId = homeId,
            sourceMichiId = "s".repeat(43),
            deviceName = "N",
            requestedRoles = listOf("mobile_player"),
            createdAtMillis = 1L,
        )
        every { prefs.getString("membership:$homeId", any()) } returns null
        every { prefs.getString("pending:$homeId", any()) } returns json.encodeToString(pending)
        every { prefs.getString("outcome:$homeId", any()) } returns null
        every { prefs.getLong("store_sequence", 0L) } returns 7L
        every { prefs.edit() } returns editor
        every { editor.putLong(any(), any()) } returns editor
        every { editor.putString(any(), any()) } returns editor
        every { editor.remove(any<String>()) } returns editor
        every { editor.commit() } returns false
        val failing = HomeMembershipStore(context, { prefs }, { error("must not delete") })

        assertEquals(
            MembershipWriteResult.STORAGE_FAILED,
            failing.saveMembershipIf(
                homeId,
                "n-request",
                record(serial = 2L).copy(enrollmentRequestId = "n-request"),
            ),
        )
    }

    @Test
    fun `commit failure never reports durable clear`() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { prefs.getString("membership:$homeId", any()) } returns json.encodeToString(record())
        every { prefs.getString("pending:$homeId", any()) } returns null
        every { prefs.getString("outcome:$homeId", any()) } returns null
        every { prefs.edit() } returns editor
        every { editor.remove(any<String>()) } returns editor
        every { editor.commit() } returns false
        val failing = HomeMembershipStore(context, { prefs }, { error("must not delete") })

        assertEquals(
            MembershipClearResult.STORAGE_FAILED,
            failing.clearMembershipIf(homeId, membership()),
        )
    }

}
