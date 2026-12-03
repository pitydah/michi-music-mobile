package org.michimusic.mobile.devices.aircat

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkTransferManager
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.mobile.devices.aircat.port.PeerPairingStatus
import org.michimusic.mobile.devices.aircat.port.PeerTrustPort

/**
 * A Home session never writes its `michi_home_` bearer into the legacy
 * `deviceToken` slot, so the registry token comparison cannot be the only
 * authorization path. The signed grant, enrolled TLS pin and source anchor are
 * verified before this check; the Home session must then authorize the source.
 */
class AirCatHomeSessionPeerTest {
    private val sourceId = "M".repeat(43)

    private class LegacyOnlyTrust : PeerTrustPort {
        override fun status(deviceId: String): PeerPairingStatus = PeerPairingStatus.MISSING
        override fun matchesSessionToken(deviceId: String, presentedToken: String): Boolean = false
    }

    @Test
    fun `a verified home session authorizes the source without a legacy registry token`() = runTest {
        val linkClient = mockk<LinkClient> {
            every { baseUrl } returns "https://lab.example:19743"
            every { deviceToken } returns ""
            every { isHomeSessionValid(any()) } returns true
            every { homeSessionServer } returns sourceId
        }
        val security = mockk<AirCatSignedGrantSecurity> {
            every { enrolledSourceReady(sourceId, any()) } returns true
        }
        // A relaxed mock returns a stub File for musicDir, which the recovery
        // preflight rightly refuses as an invalid root; the peer check must not
        // be validated by its failure.
        val musicRoot = kotlin.io.path.createTempDirectory("aircat-root").toFile()
        val manager = mockk<LinkTransferManager>()
        every { manager.musicDir } returns musicRoot
        try {
            val client = DefaultAirCatTransferClient(
                transferManager = manager,
                pairedDeviceRegistry = mockk<PairedDeviceRegistry>(relaxed = true),
                libraryRepository = mockk<MusicLibraryRepository>(relaxed = true),
                checkpointRepository = FakeTransferCheckpointRepository(),
                peerTrust = LegacyOnlyTrust(),
                signedGrantSecurity = security,
            )

            val recovered = client.recoverIncompleteTransfers(sourceId, linkClient)

            assertTrue(
                "Home session must authorize the source: ${recovered.exceptionOrNull()}",
                recovered.isSuccess,
            )
            assertTrue(recovered.getOrThrow().isEmpty())
        } finally {
            musicRoot.deleteRecursively()
        }
    }

    @Test
    fun `a home session for another server still rejects the source`() = runTest {
        val linkClient = mockk<LinkClient> {
            every { baseUrl } returns "https://lab.example:19743"
            every { deviceToken } returns ""
            every { isHomeSessionValid(any()) } returns true
            every { homeSessionServer } returns "N".repeat(43)
        }
        val client = DefaultAirCatTransferClient(
            transferManager = mockk<LinkTransferManager>(relaxed = true),
            pairedDeviceRegistry = mockk<PairedDeviceRegistry>(relaxed = true),
            libraryRepository = mockk<MusicLibraryRepository>(relaxed = true),
            checkpointRepository = FakeTransferCheckpointRepository(),
            peerTrust = LegacyOnlyTrust(),
            signedGrantSecurity = mockk {
                every { enrolledSourceReady(sourceId, any()) } returns true
            },
        )

        val recovered = client.recoverIncompleteTransfers(sourceId, linkClient)

        assertTrue(recovered.exceptionOrNull() is AirCatException.UnauthorizedPeer)
    }
}
