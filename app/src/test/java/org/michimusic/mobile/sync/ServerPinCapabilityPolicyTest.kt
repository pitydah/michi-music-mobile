package org.michimusic.mobile.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.dto.PairingStrategy

class ServerPinCapabilityPolicyTest {
    @Test
    fun `definitive micro server v1 with SERVER_CODE is attemptable`() {
        assertTrue(
            ServerPinCapabilityPolicy.canAttemptCanonicalStart(
                service = "michi-micro-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "v1",
            ),
        )
    }

    @Test
    fun `home membership never degrades to PIN`() {
        assertFalse(
            ServerPinCapabilityPolicy.canAttemptCanonicalStart(
                service = "michi-micro-server",
                strategy = PairingStrategy.HOME_MEMBERSHIP,
                apiVersion = "v1",
            ),
        )
    }

    @Test
    fun `a server without the canonical API is not assumed compatible`() {
        assertFalse(
            ServerPinCapabilityPolicy.canAttemptCanonicalStart(
                service = "michi-micro-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "",
            ),
        )
        assertFalse(
            ServerPinCapabilityPolicy.canAttemptCanonicalStart(
                service = "other-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "v1",
            ),
        )
    }
}
