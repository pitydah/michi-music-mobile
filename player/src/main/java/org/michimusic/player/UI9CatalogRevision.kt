package org.michimusic.player

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Catalog evidence, not proof of bytes. The process-local key prevents exporting the raw
 * catalog digest or a stable cross-session file fingerprint through Media3 metadata. */
internal class UI9CatalogRevision(private val key: ByteArray) {
    private val secret = key.copyOf()
    fun token(size: Long, digest: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        mac.update(ByteBuffer.allocate(12).putLong(size).putInt(digest.length).array())
        // Encode UTF-16 code units explicitly, so malformed surrogate pairs do not alias.
        for (c in digest) {
            mac.update((c.code ushr 8).toByte())
            mac.update(c.code.toByte())
        }
        val hex = "0123456789abcdef"
        return mac.doFinal().joinToString("") { byte ->
            val n = byte.toInt() and 0xff
            "${hex[n ushr 4]}${hex[n and 0xf]}"
        }
    }
    /** Only for the existing app-private playback-state JSON, never Media3 metadata. */
    internal fun privateStateKey(): String = secret.joinToString("") { byte ->
        val n = byte.toInt() and 0xff
        val hex = "0123456789abcdef"
        "${hex[n ushr 4]}${hex[n and 0xf]}"
    }

    companion object {
        val process by lazy { UI9CatalogRevision(ByteArray(32).also { SecureRandom().nextBytes(it) }) }

        internal fun fromPrivateStateKey(value: String?): UI9CatalogRevision? {
            if (!ui9ValidCatalogToken(value)) return null
            val key = requireNotNull(value).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            return UI9CatalogRevision(key)
        }
    }
}
