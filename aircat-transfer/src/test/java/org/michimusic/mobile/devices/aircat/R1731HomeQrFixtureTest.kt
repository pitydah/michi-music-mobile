package org.michimusic.mobile.devices.aircat

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** R1.7.3.1 canonical Home QR fixture exported by Micro, not invented by Mobile. */
class R1731HomeQrFixtureTest {
    private val qr = Json { ignoreUnknownKeys = false }
        .decodeFromString<AirCatTrustedEnrollmentQr>(FIXTURE)

    @Test
    fun `canonical ten-field Home QR validates into an anchor`() {
        val anchor = AirCatTrustedEnrollmentPolicy.validate(qr, qr.issuedAtMillis + 1_000)
        assertNotNull(anchor)
        assertEquals(qr.homeId, anchor!!.homeId)
        assertEquals(qr.authorityMichiId, anchor.authorityMichiId)
        assertEquals(qr.authorityPublicKeyBase64Url, anchor.authorityPublicKeyBase64Url)
        assertEquals(qr.sourceMichiId, anchor.sourceMichiId)
        assertEquals(qr.pinnedBaseUrl, anchor.pinnedBaseUrl)
        assertEquals(qr.tlsSpkiSha256, anchor.tlsSpkiSha256)
    }

    @Test
    fun `canonical Home QR rejects an invented nonce and a changed pin`() {
        assertEquals(
            null,
            AirCatTrustedEnrollmentPolicy.validate(
                qr.copy(nonceBase64Url = "invented_nonce_1234"),
                qr.issuedAtMillis + 1_000,
            ),
        )
        assertEquals(
            null,
            AirCatTrustedEnrollmentPolicy.validate(
                qr.copy(tlsSpkiSha256 = "sha256/invalid"),
                qr.issuedAtMillis + 1_000,
            ),
        )
    }

    private companion object {
        const val FIXTURE = """
        {
          "type": "michi.aircat.home.enrollment.v1",
          "homeId": "sYNn4_McHLVpk3GYOmxFesvkfx3wJCbiY_2TMpww1do",
          "authorityMichiId": "sYNn4_McHLVpk3GYOmxFesvkfx3wJCbiY_2TMpww1do",
          "authorityPublicKeyBase64Url": "_zvOo4hJlOtkugEnXAJZzE6GP7nhYGFaTQaV3TmGE6o",
          "sourceMichiId": "_kNYgAkBYajP1JHnVqpsw4lHwKzQdbJA3Dz6wea66U8",
          "pinnedBaseUrl": "https://127.0.0.1:42915",
          "tlsSpkiSha256": "sha256/0rEd1CmYP8ZoKiY2F3gqAS1BXI0hcy7WzKxQ1WYzPhU=",
          "nonceBase64Url": "cqcVNJz1Sfo5ZhBZhfEQA-5mTwkF6zyW",
          "issuedAtMillis": 1796002288553,
          "expiresAtMillis": 1796002888553
        }
        """
    }
}
