package org.michimusic.player.wave2

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** SAF CUE byte decoder: UTF-8 (optional BOM), UTF-16LE/BE (BOM required).
 * No filesystem access, implicit charset fallback or replacement characters.
 * The caller still validates FILE tokens against its authorized queue.
 */
object Wave2CueTextDecoder {
    const val MAX_BYTES = 256 * 1024

    fun decodeStrict(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val (encoding, offset) = when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
            else -> Charsets.UTF_8 to 0
        }
        if (offset == bytes.size) return null
        return runCatching { decode(bytes, encoding, offset) }.getOrNull()
    }

    private fun decode(bytes: ByteArray, encoding: Charset, offset: Int): String? {
        val decoder = encoding.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val content = decoder.decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
        // Reject hidden BOMs and control codes in FILE/TITLE tokens. CRLF/LF/TAB
        // remain legal; the downstream strict CUE parser rejects unsafe paths.
        if (content.isBlank() || content.length > MAX_BYTES || content.any {
                it == '\uFEFF' || it == '\uFFFD' ||
                    (it.code < 0x20 && it != '\n' && it != '\r' && it != '\t')
            }) return null
        return content
    }
}
