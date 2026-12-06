package org.michimusic.mobile.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.dto.PairingStrategy

class ServerPinCapabilityPolicyTest {
    @Test
    fun `definitive micro server v1 with SERVER_CODE is an unknown attemptable capability`() {
        assertEquals(
            ServerPinCapability.UNKNOWN,
            ServerPinCapabilityPolicy.evaluate(
                service = "michi-micro-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "v1",
            ),
        )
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
        assertEquals(
            ServerPinCapability.UNSUPPORTED,
            ServerPinCapabilityPolicy.evaluate(
                service = "michi-micro-server",
                strategy = PairingStrategy.HOME_MEMBERSHIP,
                apiVersion = "v1",
            ),
        )
        assertFalse(
            ServerPinCapabilityPolicy.canAttemptCanonicalStart(
                service = "michi-micro-server",
                strategy = PairingStrategy.HOME_MEMBERSHIP,
                apiVersion = "v1",
            ),
        )
    }

    @Test
    fun `a server without the canonical API is a contract mismatch`() {
        assertEquals(
            ServerPinCapability.CONTRACT_MISMATCH,
            ServerPinCapabilityPolicy.evaluate(
                service = "michi-micro-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "",
            ),
        )
        assertEquals(
            ServerPinCapability.UNSUPPORTED,
            ServerPinCapabilityPolicy.evaluate(
                service = "other-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "v1",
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

    @Test
    fun `an explicit disabled capability is unsupported`() {
        assertEquals(
            ServerPinCapability.UNSUPPORTED,
            ServerPinCapabilityPolicy.evaluate(
                service = "michi-micro-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "v1",
                explicitCapability = false,
            ),
        )
    }

    @Test
    fun `an explicitly negotiated capability is supported`() {
        assertEquals(
            ServerPinCapability.SUPPORTED,
            ServerPinCapabilityPolicy.evaluate(
                service = "michi-micro-server",
                strategy = PairingStrategy.SERVER_CODE,
                apiVersion = "v1",
                explicitCapability = true,
            ),
        )
    }

    @Test
    fun `unknown is attemptable but never reported as supported`() {
        val capability = ServerPinCapabilityPolicy.evaluate(
            service = "michi-micro-server",
            strategy = PairingStrategy.SERVER_CODE,
            apiVersion = "v1",
        )
        assertTrue(capability.isAttemptable)
        assertEquals(ServerPinCapability.UNKNOWN, capability)
    }
}
