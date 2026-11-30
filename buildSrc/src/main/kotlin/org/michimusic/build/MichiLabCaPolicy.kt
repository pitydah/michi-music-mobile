package org.michimusic.build

import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * M71-04: one owner for the debug-only lab CA validation. The Gradle task
 * tracks the file content as an input; this helper fails closed on missing,
 * private-key or malformed material.
 */
data class MichiLabCa(
    val file: File,
    val bytes: ByteArray,
    val sha256: String,
)

object MichiLabCaPolicy {
    const val MAX_BYTES = 64 * 1024
    private const val BEGIN = "-----BEGIN CERTIFICATE-----"
    private const val END = "-----END CERTIFICATE-----"

    fun load(file: File): Result<MichiLabCa> {
        if (!file.isFile) {
            return Result.failure(IllegalArgumentException("michiLabCa does not exist: ${file.absolutePath}"))
        }
        if (file.length() <= 0L || file.length() > MAX_BYTES) {
            return Result.failure(IllegalArgumentException("michiLabCa must be a non-empty PEM under $MAX_BYTES bytes"))
        }
        val bytes = file.readBytes()
        val text = bytes.toString(Charsets.UTF_8)
        if ("PRIVATE KEY" in text) {
            return Result.failure(IllegalArgumentException("michiLabCa must contain only a public CA certificate, not a private key"))
        }
        val normalized = text.trim()
        if (!normalized.startsWith(BEGIN) || !normalized.endsWith(END)) {
            return Result.failure(IllegalArgumentException("michiLabCa is not a PEM certificate"))
        }
        val certificate = runCatching {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(bytes.inputStream()) as X509Certificate
        }.getOrElse {
            return Result.failure(IllegalArgumentException("michiLabCa is not a valid X.509 certificate", it))
        }
        if (certificate.basicConstraints < 0) {
            return Result.failure(IllegalArgumentException("michiLabCa is not a CA certificate"))
        }
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return Result.success(MichiLabCa(file, bytes, sha256))
    }

    /**
     * Debug-only trust override. The system anchors remain available and the
     * lab CA is additive; X.509, hostname/SAN and any OkHttp CertificatePinner
     * continue to be enforced by the client.
     */
    fun networkSecurityConfig(): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <network-security-config>
            <domain-config cleartextTrafficPermitted="true">
                <domain includeSubdomains="true">localhost</domain>
                <domain includeSubdomains="true">127.0.0.1</domain>
                <domain includeSubdomains="true">michi.local</domain>
            </domain-config>
            <base-config cleartextTrafficPermitted="true" />
            <debug-overrides>
                <trust-anchors>
                    <certificates src="system" />
                    <certificates src="@raw/michi_lab_ca" />
                </trust-anchors>
            </debug-overrides>
        </network-security-config>
    """.trimIndent() + "\n"
}
