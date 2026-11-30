package org.michimusic.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MichiLabCaPolicyTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private val validPem = """
        -----BEGIN CERTIFICATE-----
        MIIC/DCCAeSgAwIBAgIUEkZ7XJuND4EhZIdyXY3tBoWxvZcwDQYJKoZIhvcNAQEL
        BQAwHjEcMBoGA1UEAwwTTWljaGkgQnVpbGQgVGVzdCBDQTAeFw0yNjExMzAwMTE5
        MzlaFw0zNjExMjcwMTE5MzlaMB4xHDAaBgNVBAMME01pY2hpIEJ1aWxkIFRlc3Qg
        Q0EwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDZsWDaE4NtrFnzSUKt
        MIZlYzWYG2YtVzFIXO8cyDRQj54/iZ74QDjh1GWR6hMEfI6ErBaJy0BtEywUv70/
        e3ZLqsQnIW7Nl1ISzVYDQ1pcJPhV4iB1fqbgduq6zL8PcC6jL97zhRD0kWMZaBEt
        mVSLvht2UAIeR/3ta+ajXhfUlNFGgub+2hFx0L+tGAgJZkVQe9cRqMIZr+yV+l3k
        XnUhx1YCAHbXHgJu2Jm0UXUnATBQOCcm+aA9Ft3SZ/6Bf2nWwlY1GqJqNyPe4XcA
        74/TUgYrLybUqB9QcTUBilUUiH18T5g2lUasc8DVvMDSvWDSMsEqNvoWSFvTAX8k
        R8bdAgMBAAGjMjAwMB0GA1UdDgQWBBQG8I9Fa7mcczGY1I0vNON4ISU1rzAPBgNV
        HRMBAf8EBTADAQH/MA0GCSqGSIb3DQEBCwUAA4IBAQDNlvxumkfNBBPkkxSGsPHf
        UP2HvfW6kET2QrBUKSEUxEUQIJaH6tB9pguzFg7JMUkiNrqs0ve+Mv1ViHlQZJlX
        CfdwCOrd2HYGft1t5ExOMwdQu3L1akwjig+ee+9OjbCIeDAb1KWvjQUvPibGSajN
        C+yupYMfr91tuU+FyhJU/fce/ek+4kzkbmWp5KqPNiX5o8zMGGo4YhWBf1kCrKxN
        Qfmb6LjQIyy7fZ7giO1z/ey3r47KWldt7zNPUioAqjv4iMy7GXCAxdeLz2aMnR/h
        uwO68//un6weETYUsOaqnb+6hCdKTl4KHiCiulIwGx4h1m7dyyvtTNeN/teYjosP
        -----END CERTIFICATE-----
    """.trimIndent()

    @Test
    fun `a valid public CA is accepted with a stable digest`() {
        val file = temporary.newFile("ca.crt").apply { writeText(validPem) }
        val loaded = MichiLabCaPolicy.load(file).getOrThrow()
        assertEquals(64, loaded.sha256.length)
        assertEquals(loaded.sha256, MichiLabCaPolicy.load(file).getOrThrow().sha256)
    }

    @Test
    fun `a private key or malformed PEM is rejected`() {
        val key = temporary.newFile("key.pem").apply {
            writeText("-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n")
        }
        val malformed = temporary.newFile("bad.crt").apply {
            writeText("-----BEGIN CERTIFICATE-----\nnot-a-cert\n-----END CERTIFICATE-----\n")
        }
        assertTrue(MichiLabCaPolicy.load(key).isFailure)
        assertTrue(MichiLabCaPolicy.load(malformed).isFailure)
    }

    @Test
    fun `a missing file is rejected`() {
        assertTrue(MichiLabCaPolicy.load(File(temporary.root, "missing.crt")).isFailure)
    }

    @Test
    fun `the debug override keeps system anchors and adds only the raw lab CA`() {
        val xml = MichiLabCaPolicy.networkSecurityConfig()
        assertTrue(xml.contains("<debug-overrides>"))
        assertTrue(xml.contains("<certificates src=\"system\" />"))
        assertTrue(xml.contains("<certificates src=\"@raw/michi_lab_ca\" />"))
    }
}
