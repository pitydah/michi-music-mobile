package org.michimusic.mobile.devices.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * MIM05-08: the projection is the only place allowed to turn durable facts
 * into a user-facing next action. These cases are the ones the Devices, AirCat
 * and session surfaces must not get wrong.
 */
class HomeEnrollmentProjectionTest {

    private fun project(
        revoked: Boolean = false,
        trustFailure: Boolean = false,
        tlsReady: Boolean? = true,
        identity: Boolean = true,
        anchor: Boolean = true,
        pending: Boolean = false,
        membership: Boolean = false,
        homeAuthorized: Boolean = false,
        authenticated: Boolean = false,
        sessionPhase: HomeSessionPhase? = null,
        lastEnrollmentStatus: String? = null,
    ) = projectHomeEnrollment(
        revoked, trustFailure, tlsReady, identity, anchor, pending, membership,
        homeAuthorized, authenticated, sessionPhase, lastEnrollmentStatus,
    )

    @Test
    fun `revocation and identity change always win over stale success`() {
        assertEquals(
            HomeEnrollmentSurfacePhase.REVOKED,
            project(revoked = true, membership = true, authenticated = true),
        )
        assertEquals(
            HomeEnrollmentSurfacePhase.IDENTITY_CHANGED,
            project(trustFailure = true, membership = true, authenticated = true),
        )
        assertEquals(
            HomeEnrollmentSurfacePhase.IDENTITY_CHANGED,
            project(sessionPhase = HomeSessionPhase.IDENTITY_MISMATCH),
        )
    }

    @Test
    fun `cleartext only is tls not configured before any enrollment action`() {
        assertEquals(
            HomeEnrollmentSurfacePhase.TLS_NOT_CONFIGURED,
            project(tlsReady = false, membership = true),
        )
        assertEquals(
            HomeEnrollmentSurfacePhase.TLS_NOT_CONFIGURED,
            project(sessionPhase = HomeSessionPhase.TLS_ERROR),
        )
    }

    @Test
    fun `identity and anchor are separate facts`() {
        assertEquals(HomeEnrollmentSurfacePhase.IDENTITY_UNKNOWN, project(identity = false))
        assertEquals(HomeEnrollmentSurfacePhase.NOT_LINKED, project(anchor = false, identity = true))
    }

    @Test
    fun `pending never masquerades as a member`() {
        assertEquals(
            HomeEnrollmentSurfacePhase.PENDING_APPROVAL,
            project(pending = true, membership = false),
        )
        assertEquals(
            "Esperá la aprobación en la WebUI",
            project(pending = true).nextAction,
        )
    }

    @Test
    fun `a persisted rejection is visible after restart and asks for a new QR`() {
        assertEquals(
            HomeEnrollmentSurfacePhase.REJECTED,
            project(lastEnrollmentStatus = "rejected"),
        )
        assertEquals(
            "La solicitud fue rechazada; reenrolá desde un QR nuevo",
            project(lastEnrollmentStatus = "rejected").nextAction,
        )
        // A newer membership supersedes an old rejection.
        assertEquals(
            HomeEnrollmentSurfacePhase.ENROLLED,
            project(membership = true, lastEnrollmentStatus = "rejected"),
        )
    }

    @Test
    fun `approval while the app was closed is not stuck pending`() {
        // A stale pending row may survive the process, but the durable
        // membership is the newer proof. Never ask for approval forever.
        assertEquals(
            HomeEnrollmentSurfacePhase.ENROLLED,
            project(pending = true, membership = true),
        )
        assertEquals(
            HomeEnrollmentSurfacePhase.AUTHENTICATED,
            project(
                pending = true,
                membership = true,
                homeAuthorized = true,
                authenticated = true,
                sessionPhase = HomeSessionPhase.AUTHENTICATED,
            ),
        )
    }

    @Test
    fun `session lifecycle is projected without inventing trust`() {
        assertEquals(
            HomeEnrollmentSurfacePhase.AUTHENTICATING,
            project(membership = true, sessionPhase = HomeSessionPhase.AUTHENTICATING),
        )
        assertEquals(
            HomeEnrollmentSurfacePhase.RECONNECTING,
            project(membership = true, sessionPhase = HomeSessionPhase.BACKOFF),
        )
        assertEquals(
            HomeEnrollmentSurfacePhase.ERROR,
            project(membership = false, sessionPhase = HomeSessionPhase.ERROR),
        )
        // A stored membership plus `accessState.authenticated=false` is not a
        // connected Home session; it is a member that still has to authenticate.
        assertEquals(
            HomeEnrollmentSurfacePhase.ENROLLED,
            project(
                membership = true,
                homeAuthorized = true,
                authenticated = false,
                sessionPhase = HomeSessionPhase.AUTHENTICATED,
            ),
        )
    }

    @Test
    fun `only authenticated has no missing action`() {
        HomeEnrollmentSurfacePhase.entries.forEach { phase ->
            if (phase == HomeEnrollmentSurfacePhase.AUTHENTICATED) {
                assertNull(phase.nextAction)
            } else {
                assertNotNull("phase $phase needs an action", phase.nextAction)
            }
        }
    }
    @Test
    fun `corrupt server membership store is a recoverable diagnostic, not reenrollment`() {
        val phase = project(
            membership = true,
            sessionPhase = HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT,
        )
        assertEquals(HomeEnrollmentSurfacePhase.STORE_CORRUPT, phase)
        assertEquals(
            "El almacén de membresías del Home está corrupto; revisá el servidor y reintentá",
            phase.nextAction,
        )
    }

    @Test
    fun `stale membership is distinct from revocation and asks for a fresh QR`() {
        val phase = project(
            membership = true,
            homeAuthorized = true,
            sessionPhase = HomeSessionPhase.MEMBERSHIP_STALE,
        )
        assertEquals(HomeEnrollmentSurfacePhase.STALE, phase)
        assertEquals("La membresía local está desactualizada; reenrolá desde un QR nuevo", phase.nextAction)
    }

}
