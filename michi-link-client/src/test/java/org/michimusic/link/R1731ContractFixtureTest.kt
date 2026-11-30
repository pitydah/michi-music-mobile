package org.michimusic.link

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.link.dto.PairConfirmRequestDto
import org.michimusic.link.dto.PairStartRequestDto
import org.michimusic.link.dto.ServerInfoDto
import org.michimusic.link.home.HomeAuthSessionRequestDto
import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.link.identity.PairingQrClassifier
import org.michimusic.link.identity.PairingQrPayload

/**
 * R1.7.3.1 Phase A: canonical fixtures exported by Micro R1.7.3.1, not invented
 * by Mobile. These tests fail if a field name/type or the legacy QR grammar
 * silently drifts away from the server contract.
 */
class R1731ContractFixtureTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `canonical R1_7_3_1 server info fixture parses with Home and TLS capabilities`() {
        val info = json.decodeFromString<ServerInfoDto>(SERVER_INFO_FIXTURE)
        assertEquals("michi-micro-server", info.service)
        assertEquals("9c6232c5e7fea4584e6590476c38aa5311b84e16", info.commit)
        assertEquals("sYNn4_McHLVpk3GYOmxFesvkfx3wJCbiY_2TMpww1do", info.michiHomeId)
        assertEquals(true, info.tlsReady)
        assertEquals(42915, info.tlsPort)
        assertEquals(org.michimusic.link.dto.PairingStrategy.SERVER_CODE, info.effectiveAuthStrategy)
        assertTrue(info.verifiedFeatures.orEmpty().contains("home_tls_spki_pinned"))
        assertTrue(info.verifiedFeatures.orEmpty().contains("endpoint_identity_proof_v1"))
        assertEquals(3, info.roles.size)
        assertEquals("b3951873-84f2-4116-a74f-a74eb7cb5053", info.serverBootId)
    }

    @Test
    fun `canonical R1_7_3_1 legacy QR fixture is accepted strictly`() {
        val classified = PairingQrClassifier.classify(LEGACY_QR_FIXTURE)
        assertTrue(classified is PairingQrPayload.LegacyServerCode)
        val legacy = classified as PairingQrPayload.LegacyServerCode
        assertEquals("652bd3dd-231c-49a9-a928-a582967d55d8", legacy.code)
        assertEquals("https://127.0.0.1:42915", legacy.declaredUrl)
    }

    @Test
    fun `pair start and confirm serialize the exact snake_case fields`() {
        val start = PairStartRequestDto(
            deviceName = "Michi Mobile",
            deviceType = "mobile",
            roles = listOf("remote_controller"),
            authStrategy = "ED25519_CHALLENGE",
            michiId = "M".repeat(43),
            publicKey = "P".repeat(43),
            challengeNonce = "nonce",
            challengeSignature = "signature",
        )
        val startJson = Json.encodeToString(start)
        assertTrue(startJson.contains("\"device_name\""))
        assertTrue(startJson.contains("\"auth_strategy\""))
        assertTrue(startJson.contains("\"challenge_nonce\""))
        assertTrue(startJson.contains("\"challenge_signature\""))

        val confirm = PairConfirmRequestDto(
            sessionId = "550e8400-e29b-41d4-a716-446655440000",
            pin = "123456",
            michiId = "M".repeat(43),
            publicKey = "P".repeat(43),
        )
        val confirmJson = Json.encodeToString(confirm)
        assertTrue(confirmJson.contains("\"session_id\""))
        assertTrue(confirmJson.contains("\"pin\":\"123456\""))
    }

    @Test
    fun `Home membership auth serializes version and roles required by R1_7_3_1`() {
        val membership = HomeMembershipDto(
            version = 1,
            homeId = "H".repeat(43),
            deviceMichiId = "D".repeat(43),
            devicePublicKey = "P".repeat(43),
            deviceType = "mobile",
            roles = listOf("mobile_player"),
            issuedAt = "2026-11-30T00:00:00Z",
            serial = 1,
            signature = "signature",
        )
        val request = HomeAuthSessionRequestDto(
            challengeId = "challenge",
            clientMichiId = "D".repeat(43),
            membership = membership,
            clientSignature = "client-signature",
        )
        val encoded = Json.encodeToString(request)
        assertTrue(encoded.contains("\"version\":1"))
        assertTrue(encoded.contains("\"roles\":[\"mobile_player\"]"))
    }

    private companion object {
        const val LEGACY_QR_FIXTURE =
            """{"code":"652bd3dd-231c-49a9-a928-a582967d55d8","michi":"v1","url":"https://127.0.0.1:42915"}"""

        const val SERVER_INFO_FIXTURE = """
        {
          "service": "michi-micro-server",
          "name": "Michi Micro Server",
          "server_id": "713657d8-a776-483a-a077-d00badf09267",
          "server_boot_id": "b3951873-84f2-4116-a74f-a74eb7cb5053",
          "device_type": "server",
          "ready": true,
          "tls_ready": true,
          "tls_port": 42915,
          "discovery": {
            "whisker_enabled": true,
            "mdns_enabled": true,
            "multicast_group": "224.0.0.167",
            "multicast_port": 53318,
            "mdns_service_type": "_michi-link._tcp.local."
          },
          "version": "1.0.0-rc.4",
          "deployment_platform": "zimaos",
          "commit": "9c6232c5e7fea4584e6590476c38aa5311b84e16",
          "api_version": "v1",
          "identity_scheme": "ed25519-blake3-v1",
          "michi_id": "_kNYgAkBYajP1JHnVqpsw4lHwKzQdbJA3Dz6wea66U8",
          "public_key": "c1e2Dw290M0bTxsB6r-w2blNIFtl8Wjq_frU7j_kg6k",
          "michi_home_id": "sYNn4_McHLVpk3GYOmxFesvkfx3wJCbiY_2TMpww1do",
          "roles": ["music_server", "library_host", "playback_host"],
          "features": {
            "playback": true,
            "queue": true,
            "aircat_original_v1": true,
            "home_tls_spki_pinned": true,
            "aircat_manifest_v1": true,
            "aircat_authorize_v1": true,
            "aircat_original_download_v1": true,
            "endpoint_identity_proof_v1": true
          },
          "auth": {
            "required": true,
            "strategy": "SERVER_CODE",
            "token_refresh": true
          }
        }
        """
    }
}
