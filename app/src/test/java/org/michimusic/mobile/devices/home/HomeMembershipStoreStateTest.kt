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

    private fun pending(requestId: String) = HomeMembershipStore.PendingEnrollment(
        requestId = requestId,
        claimToken = "claim-token-0123456789abcdef",
        homeId = homeId,
        sourceMichiId = "s".repeat(43),
        deviceName = requestId,
        requestedRoles = listOf("mobile_player"),
        createdAtMillis = 1L,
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
    fun `late terminal response never overwrites a newer pending or outcome`() {
        assertTrue(store.savePending(pending("p2")))
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 2L, requestId = "p2"),
            ),
        )
        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 3L, requestId = "p1"),
            ),
        )
        assertEquals("p2", store.loadPending(homeId)?.requestId)
        assertEquals("p2", store.loadLastOutcome(homeId)?.requestId)
    }

    @Test
    fun `terminal response clears only its own pending and records one outcome`() {
        assertTrue(store.savePending(pending("p1")))
        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "expired", 3L, requestId = "p1"),
            ),
        )
        assertEquals(null, store.loadPending(homeId))
        val outcome = store.loadLastOutcome(homeId)!!
        assertEquals("p1", outcome.requestId)
        assertEquals("expired", outcome.status)
        assertTrue(outcome.sequence > 0L)
    }

    @Test
    fun `late terminal response cannot replace a newer certificate`() {
        // The certificate must be causally newer than the pending it outranks:
        // write the pending first, then the approval, then the late P1 terminal.
        assertTrue(store.savePending(pending("p1")))
        assertTrue(
            store.saveMembership(record(serial = 2L).copy(enrollmentRequestId = "p2")),
        )
        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 3L, requestId = "p1"),
            ),
        )
        assertEquals("p2", store.loadMembership(homeId)?.enrollmentRequestId)
        assertEquals("p1", store.loadPending(homeId)?.requestId)
    }

    @Test
    fun `repeated terminal for the same request is idempotent`() {
        assertTrue(store.savePending(pending("p1")))
        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 3L, requestId = "p1"),
            ),
        )
        val first = store.loadLastOutcome(homeId)!!
        val committedSequence = plain.getLong("store_sequence", 0L)

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "expired", 99L, requestId = "p1"),
            ),
        )
        assertEquals(first, store.loadLastOutcome(homeId))
        assertEquals(committedSequence, plain.getLong("store_sequence", 0L))
    }

    @Test
    fun `duplicate terminal replay cannot publish over a newer pending request`() {
        assertTrue(store.savePending(pending("p1")))
        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 3L, requestId = "p1"),
            ),
        )
        val first = store.loadLastOutcome(homeId)!!
        assertTrue(store.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 4L, requestId = "p1"),
            ),
        )
        assertEquals("p2", store.loadPending(homeId)?.requestId)
        assertEquals(first, store.loadLastOutcome(homeId))
    }

    @Test
    fun `older certificate does not veto a legitimate rejection of its successor`() {
        assertTrue(
            store.saveMembership(
                record(serial = 1L).copy(enrollmentRequestId = "p1"),
            ),
        )
        assertTrue(store.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p2",
                HomeMembershipStore.LastEnrollmentOutcome(
                    homeId, "rejected", 5L, requestId = "p2",
                ),
            ),
        )
        assertNull(store.loadPending(homeId))
        assertEquals("p2", store.loadLastOutcome(homeId)?.requestId)
        assertEquals("p1", store.loadMembership(homeId)?.enrollmentRequestId)
    }

    @Test
    fun `older outcome does not veto a legitimate rejection of its successor`() {
        assertTrue(store.savePending(pending("p1")))
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(
                    homeId, "rejected", 1L, requestId = "p1",
                ),
            ),
        )
        assertTrue(store.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p2",
                HomeMembershipStore.LastEnrollmentOutcome(
                    homeId, "rejected", 6L, requestId = "p2",
                ),
            ),
        )
        assertNull(store.loadPending(homeId))
        assertEquals("p2", store.loadLastOutcome(homeId)?.requestId)
    }

    @Test
    fun `starting a new enrollment atomically clears the prior outcome`() {
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(
                    homeId, "rejected", 1L, requestId = "p0",
                ),
            ),
        )
        assertTrue(store.savePendingAndResetOutcome(pending("p1")))

        assertNull(store.loadLastOutcome(homeId))
        assertEquals("p1", store.loadPending(homeId)?.requestId)
        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveTerminalEnrollmentIf(
                homeId,
                "p0",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 2L, requestId = "p0"),
            ),
        )
        assertNull(store.loadLastOutcome(homeId))
        assertEquals("p1", store.loadPending(homeId)?.requestId)
    }

    @Test
    fun `failed terminal commit never reports durable state`() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { prefs.getString("pending:$homeId", any()) } returns json.encodeToString(pending("p1"))
        every { prefs.getString("membership:$homeId", any()) } returns null
        every { prefs.getString("outcome:$homeId", any()) } returns null
        every { prefs.getLong("store_sequence", 0L) } returns 4L
        every { prefs.edit() } returns editor
        every { editor.putLong(any(), any()) } returns editor
        every { editor.putString(any(), any()) } returns editor
        every { editor.remove(any<String>()) } returns editor
        every { editor.commit() } returns false
        val failing = HomeMembershipStore(context, { prefs }, { error("must not delete") })

        assertEquals(
            MembershipWriteResult.STORAGE_FAILED,
            failing.saveTerminalEnrollmentIf(
                homeId,
                "p1",
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 3L, requestId = "p1"),
            ),
        )
        assertNull(failing.loadLastOutcome(homeId))
        assertEquals("p1", failing.loadPending(homeId)?.requestId)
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
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(
                    homeId = homeId,
                    status = "rejected",
                    storedAtMillis = 1L,
                    requestId = "n-request",
                ),
            ),
        )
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

    // H01: the live pending request is the authority for an approval, not the
    // request id frozen into the certificate it replaces.

    @Test
    fun `legitimate re-enrollment replaces a certificate bound to an older request`() {
        assertTrue(store.saveMembership(record(serial = 1L).copy(enrollmentRequestId = "p1")))
        assertTrue(store.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
        assertEquals("p2", store.loadMembership(homeId)?.enrollmentRequestId)
        assertNull(store.loadPending(homeId))
    }

    @Test
    fun `a late approval never crosses a live newer pending request`() {
        assertTrue(store.saveMembership(record(serial = 1L).copy(enrollmentRequestId = "p1")))
        assertTrue(store.savePending(pending("p3")))

        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertEquals(1L, store.loadMembership(homeId)?.membership?.serial)
        assertEquals("p3", store.loadPending(homeId)?.requestId)
    }

    @Test
    fun `same serial with a different certificate is superseded`() {
        assertTrue(store.saveMembership(record(serial = 2L).copy(enrollmentRequestId = "p1")))
        assertTrue(store.savePending(pending("p2")))
        val different = record(serial = 2L).copy(
            enrollmentRequestId = "p2",
            membership = membership(serial = 2L).copy(signature = "x".repeat(86)),
        )

        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveMembershipIf(homeId, "p2", different),
        )
        assertEquals("p1", store.loadMembership(homeId)?.enrollmentRequestId)
        assertTrue(plain.contains("pending:$homeId"))
    }

    @Test
    fun `duplicate approval of the same certificate is idempotent`() {
        val approved = record(serial = 2L).copy(enrollmentRequestId = "p2")
        assertTrue(store.saveMembership(approved))

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveMembershipIf(homeId, "p2", approved),
        )
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
    }

    @Test
    fun `approval without pending or certificate cannot create trust`() {
        assertEquals(
            MembershipWriteResult.SUPERSEDED,
            store.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 1L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertNull(store.loadMembership(homeId))
    }

    // H02: a membership write may only delete an outcome whose relation to the
    // approved request is provable. Sequence is the causality source, never the
    // wall clock.

    @Test
    fun `unrelated newer outcome survives a legitimate approval`() {
        assertTrue(store.saveMembership(record(serial = 1L).copy(enrollmentRequestId = "p1")))
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(
                    homeId = homeId,
                    status = "rejected",
                    storedAtMillis = 2L,
                    requestId = "p3",
                ),
            ),
        )
        assertTrue(store.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertEquals("p3", store.loadLastOutcome(homeId)?.requestId)
        assertEquals("rejected", store.loadLastOutcome(homeId)?.status)
    }

    @Test
    fun `approval clears only the outcome of its own request`() {
        assertTrue(store.saveMembership(record(serial = 1L).copy(enrollmentRequestId = "p1")))
        assertTrue(store.savePending(pending("p2")))
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(
                    homeId = homeId,
                    status = "rejected",
                    storedAtMillis = 2L,
                    requestId = "p2",
                ),
            ),
        )

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertNull(store.loadLastOutcome(homeId))
    }

    @Test
    fun `legacy outcome older than the replaced certificate is cleared`() {
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 1L),
            ),
        )
        assertTrue(store.saveMembership(record(serial = 1L).copy(enrollmentRequestId = "p1")))
        assertTrue(store.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertNull(store.loadLastOutcome(homeId))
    }

    @Test
    fun `two store instances share one durable sequence and fence`() {
        val other = HomeMembershipStore(context, { plain }, { error("must not delete") })
        assertTrue(store.saveMembership(record(serial = 1L).copy(enrollmentRequestId = "p1")))
        assertTrue(other.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SAVED,
            other.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertEquals(2L, store.loadMembership(homeId)?.membership?.serial)
        assertNull(store.loadPending(homeId))
        assertEquals(3L, plain.getLong("store_sequence", 0L))
    }

    @Test
    fun `storage exception during approval fails closed`() {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString("pending:$homeId", any()) } returns null
        every { prefs.getString("membership:$homeId", any()) } throws
            IllegalStateException("keystore lost")
        every { prefs.edit() } returns mockk(relaxed = true)
        val failing = HomeMembershipStore(context, { prefs }, { error("must not delete") })

        assertEquals(
            MembershipWriteResult.STORAGE_FAILED,
            failing.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
    }

    @Test
    fun `legacy outcome of unknown causality is preserved`() {
        assertTrue(store.saveMembership(record(serial = 1L).copy(enrollmentRequestId = "p1")))
        assertTrue(
            store.saveLastOutcome(
                HomeMembershipStore.LastEnrollmentOutcome(homeId, "rejected", 2L),
            ),
        )
        assertTrue(store.savePending(pending("p2")))

        assertEquals(
            MembershipWriteResult.SAVED,
            store.saveMembershipIf(
                homeId,
                "p2",
                record(serial = 2L).copy(enrollmentRequestId = "p2"),
            ),
        )
        assertEquals("rejected", store.loadLastOutcome(homeId)?.status)
        assertEquals("", store.loadLastOutcome(homeId)?.requestId)
    }

}
