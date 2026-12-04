package org.michimusic.core.diagnostics

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Process-local pseudonyms, never persisted. HMAC separates namespaces and
 * prevents offline dictionary comparisons without the ephemeral key.
 * This is not anonymization; omit unnecessary fields from exported reports.
 */
class SignalTruthDiagnosticsEphemeralSalt internal constructor(keyBytes: ByteArray) {
    private val key = keyBytes.copyOf().also { require(it.size == 32) }

    constructor() : this(ByteArray(32).also { SecureRandom().nextBytes(it) })

    enum class Namespace(val label: String) { URI("uri"), PATH("path") }

    fun saltedShortHash(namespace: Namespace, rawValue: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update(namespace.label.toByteArray(Charsets.UTF_8))
        mac.update(0.toByte())
        val digest = mac.doFinal(rawValue.toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        val short = buildString(16) {
            for (i in 0 until 8) {
                val v = digest[i].toInt() and 0xff
                append(hex[v ushr 4]); append(hex[v and 15])
            }
        }
        return "<${namespace.label}:$short>"
    }
}
