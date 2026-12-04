package org.michimusic.player.wave2

/**
 * R27.5-E (Responde R27.1-CRIT #7 — DT-AUD-028.CODECS):
 * Validador estructural clean-room (Apache-2.0, basado en la especificación pública Apple ALAC)
 * para `ALACSpecificConfig` recibido desde `Format.initializationData[0]`.

 * Prohibido truncar a ciegas por `size >= 24` o activar ALAC por extensión `.m4a`/`.alac`.
 * Acepta exclusivamente:
 * - Raw `ALACSpecificConfig` de 24 bytes exactos, o
 * - Atom `alac` fullbox de 36 bytes exactos ([size=36(4), "alac"(4), version/flags=0(4), config(24)]).
 */
data class ValidatedAlacMagicCookie(
    val config24Bytes: ByteArray,
    val frameLength: Int,
    val bitDepth: Int,
    val channelCount: Int,
    val sampleRateHz: Int,
    val wasWrappedInFullbox: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ValidatedAlacMagicCookie) return false
        return config24Bytes.contentEquals(other.config24Bytes) &&
            frameLength == other.frameLength &&
            bitDepth == other.bitDepth &&
            channelCount == other.channelCount &&
            sampleRateHz == other.sampleRateHz &&
            wasWrappedInFullbox == other.wasWrappedInFullbox
    }

    override fun hashCode(): Int {
        var res = config24Bytes.contentHashCode()
        res = 31 * res + frameLength
        res = 31 * res + bitDepth
        res = 31 * res + channelCount
        res = 31 * res + sampleRateHz
        res = 31 * res + wasWrappedInFullbox.hashCode()
        return res
    }
}

object Wave2AlacMagicCookieValidator {
    private val allowedBitDepths = setOf(16, 20, 24, 32)

    fun extractAndValidate(rawInitializationData: ByteArray?): ValidatedAlacMagicCookie? {
        if (rawInitializationData == null) return null
        val (config, wrapped) = when (rawInitializationData.size) {
            24 -> rawInitializationData.copyOf() to false
            36 -> {
                val boxSize = u32Be(rawInitializationData, 0)
                val isAlacTag = rawInitializationData[4] == 'a'.code.toByte() &&
                    rawInitializationData[5] == 'l'.code.toByte() &&
                    rawInitializationData[6] == 'a'.code.toByte() &&
                    rawInitializationData[7] == 'c'.code.toByte()
                val versionFlags = u32Be(rawInitializationData, 8)
                if (boxSize != 36L || !isAlacTag || versionFlags != 0L) return null
                rawInitializationData.copyOfRange(12, 36) to true
            }
            else -> return null
        }

        val frameLength = u32Be(config, 0)
        val compatibleVersion = config[4].toInt() and 0xFF
        val bitDepth = config[5].toInt() and 0xFF
        val channels = config[9].toInt() and 0xFF
        val sampleRate = u32Be(config, 20)

        if (frameLength !in 1L..65_536L) return null
        if (compatibleVersion != 0) return null
        if (bitDepth !in allowedBitDepths) return null
        if (channels !in 1..8) return null
        if (sampleRate !in 8_000L..384_000L) return null

        return ValidatedAlacMagicCookie(
            config24Bytes = config,
            frameLength = frameLength.toInt(),
            bitDepth = bitDepth,
            channelCount = channels,
            sampleRateHz = sampleRate.toInt(),
            wasWrappedInFullbox = wrapped,
        )
    }

    private fun u32Be(buf: ByteArray, offset: Int): Long =
        ((buf[offset].toLong() and 0xFF) shl 24) or
            ((buf[offset + 1].toLong() and 0xFF) shl 16) or
            ((buf[offset + 2].toLong() and 0xFF) shl 8) or
            (buf[offset + 3].toLong() and 0xFF)
}
