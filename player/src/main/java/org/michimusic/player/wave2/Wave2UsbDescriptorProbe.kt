package org.michimusic.player.wave2

/**
 * Pure defensive USB configuration descriptor scanner. This is NOT a UAC driver,
 * a format-negotiation result, or evidence of support for any PCM rate.
 * Raw bytes should come from an explicitly permitted UsbDeviceConnection.
 */
object Wave2UsbDescriptorProbe {
    data class Alternate(val interfaceNumber: Int, val alternateSetting: Int, val isoOutEndpoints: Int)
    data class Result(
        val structurallyValid: Boolean,
        val audioStreamingAlternates: List<Alternate>,
        val uacSpecBcd: Int?,
        val reason: String,
    ) {
        val potentialUacStreamingDevice: Boolean
            get() = structurallyValid && audioStreamingAlternates.any { it.isoOutEndpoints > 0 }
    }

    fun inspect(bytes: ByteArray): Result {
        if (bytes.size !in 2..16_384) return invalid("Empty or oversized descriptors")
        var offset = 0
        var audioControl = false
        var candidate: Pair<Int, Int>? = null
        var isoOut = 0
        var version: Int? = null
        val output = mutableListOf<Alternate>()
        fun flushCandidate() {
            candidate?.let { (number, setting) ->
                if (isoOut > 0) output += Alternate(number, setting, isoOut)
            }
            candidate = null
            isoOut = 0
        }
        while (offset < bytes.size) {
            if (offset + 2 > bytes.size) return invalid("Truncated descriptor header")
            val length = bytes[offset].toInt() and 0xFF
            val type = bytes[offset + 1].toInt() and 0xFF
            if (length < 2 || offset + length > bytes.size) return invalid("Malformed descriptor length")
            when (type) {
                4 -> { // USB standard INTERFACE, 9 bytes minimum
                    if (length < 9) return invalid("Truncated interface descriptor")
                    flushCandidate()
                    val number = bytes[offset + 2].toInt() and 0xFF
                    val alternate = bytes[offset + 3].toInt() and 0xFF
                    val interfaceClass = bytes[offset + 5].toInt() and 0xFF
                    val interfaceSubclass = bytes[offset + 6].toInt() and 0xFF
                    audioControl = interfaceClass == 1 && interfaceSubclass == 1
                    if (interfaceClass == 1 && interfaceSubclass == 2 && alternate != 0) {
                        candidate = number to alternate
                    }
                }
                5 -> { // USB standard ENDPOINT, >= 7 bytes
                    if (length < 7) return invalid("Truncated endpoint descriptor")
                    val address = bytes[offset + 2].toInt() and 0xFF
                    val attributes = bytes[offset + 3].toInt() and 0xFF
                    if (candidate != null && (address and 0x80) == 0 && (attributes and 3) == 1) {
                        isoOut++
                    }
                }
                0x24 -> { // Class-specific interface descriptor; AC header subtype 1.
                    if (audioControl && length >= 5 && (bytes[offset + 2].toInt() and 0xFF) == 1) {
                        version = (bytes[offset + 3].toInt() and 0xFF) or
                            ((bytes[offset + 4].toInt() and 0xFF) shl 8)
                    }
                }
            }
            offset += length
        }
        flushCandidate()
        return Result(true, output, version, if (output.isEmpty())
            "No candidate isochronous audio OUT interface" else "Candidates only; full UAC probe required")
    }

    private fun invalid(reason: String) = Result(false, emptyList(), null, reason)
}
