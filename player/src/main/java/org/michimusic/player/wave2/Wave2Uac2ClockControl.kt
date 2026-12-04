package org.michimusic.player.wave2

/** UAC2 sampling-frequency control contract. All calls operate on an *already-authorized*
 * USB connection owned by the caller. GET_RANGE is evidence of advertised support only.
 * A successful SET_CUR/GET_CUR exchange is NOT evidence of an audible USB sink.
 */
fun interface Wave2Uac2ControlPort {
    /** Return the number of bytes written into buffer, or a negative error. */
    fun transfer(requestType: Int, request: Int, value: Int, index: Int,
                 buffer: ByteArray, timeoutMs: Int): Int
}

object Wave2Uac2ClockControl {
    private const val GET_CUR = 0x01
    private const val GET_RANGE = 0x02
    private const val SET_CUR = 0x01
    private const val BM_GET = 0xA1 // DEVICE_TO_HOST | CLASS | INTERFACE
    private const val BM_SET = 0x21 // HOST_TO_DEVICE | CLASS | INTERFACE
    private const val FREQ_CS = 0x0100 // CS_SAM_FREQ_CONTROL << 8
    private const val MAX_RANGES = 32
    private const val TIMEOUT_MS = 500
    private const val MIN_RATE = 8_000L
    private const val MAX_RATE = 384_000L

    data class RateRange(val minimumHz: Long, val maximumHz: Long, val stepHz: Long) {
        fun supports(rate: Long): Boolean = rate in minimumHz..maximumHz &&
            (if (stepHz == 0L) minimumHz == maximumHz && rate == minimumHz
            else (rate - minimumHz) % stepHz == 0L)
    }

    sealed interface RangeResult {
        data class Available(val ranges: List<RateRange>): RangeResult
        data class Rejected(val reason: String): RangeResult
    }

    sealed interface ConfigureResult {
        data class ConfirmedReadback(val sampleRateHz: Int): ConfigureResult
        data class Rejected(val reason: String): ConfigureResult
    }

    private fun uint32(b: ByteArray, i: Int): Long =
        (b[i].toLong() and 0xff) or ((b[i + 1].toLong() and 0xff) shl 8) or
        ((b[i + 2].toLong() and 0xff) shl 16) or ((b[i + 3].toLong() and 0xff) shl 24)

    private fun bytes32(value: Int) = byteArrayOf(
        (value and 0xff).toByte(), ((value ushr 8) and 0xff).toByte(),
        ((value ushr 16) and 0xff).toByte(), ((value ushr 24) and 0xff).toByte(),
    )

    private fun index(clockId: Int, controlInterface: Int): Int {
        require(clockId in 1..255 && controlInterface in 0..255) { "invalid control selector" }
        return (clockId shl 8) or controlInterface
    }

    fun readRanges(port: Wave2Uac2ControlPort, clockId: Int, controlInterface: Int): RangeResult {
        val index = index(clockId, controlInterface)
        val count = ByteArray(2)
        if (port.transfer(BM_GET, GET_RANGE, FREQ_CS, index, count, TIMEOUT_MS) != 2) {
            return RangeResult.Rejected("clock range count unreadable")
        }
        val n = (count[0].toInt() and 255) or ((count[1].toInt() and 255) shl 8)
        if (n !in 1..MAX_RANGES) return RangeResult.Rejected("unbounded clock subrange count")
        val buffer = ByteArray(2 + 12 * n)
        if (port.transfer(BM_GET, GET_RANGE, FREQ_CS, index, buffer, TIMEOUT_MS) != buffer.size) {
            return RangeResult.Rejected("short clock frequency range payload")
        }
        val observedCount = (buffer[0].toInt() and 255) or ((buffer[1].toInt() and 255) shl 8)
        if (observedCount != n) return RangeResult.Rejected("clock range count changed")
        val ranges = ArrayList<RateRange>(n)
        for (i in 0 until n) {
            val off = 2 + 12 * i
            val low = uint32(buffer, off)
            val high = uint32(buffer, off + 4)
            val step = uint32(buffer, off + 8)
            if (low !in MIN_RATE..MAX_RATE || high !in low..MAX_RATE ||
                (step == 0L && low != high) || step > MAX_RATE ||
                (step != 0L && (high - low) % step != 0L)) {
                return RangeResult.Rejected("invalid sample rate range")
            }
            ranges += RateRange(low, high, step)
        }
        return RangeResult.Available(ranges)
    }

    fun readCurrentRate(port: Wave2Uac2ControlPort, clockId: Int, controlInterface: Int): Int? {
        val buffer = ByteArray(4)
        if (port.transfer(BM_GET, GET_CUR, FREQ_CS, index(clockId, controlInterface), buffer, TIMEOUT_MS) != 4) {
            return null
        }
        val value = uint32(buffer, 0)
        return value.takeIf { it in MIN_RATE..MAX_RATE }?.toInt()
    }

    /** Explicit user-scoped configuration only; no automatic request from a descriptor scan. */
    fun configure(
        port: Wave2Uac2ControlPort,
        clock: Wave2Uac2Topology.ClockSource,
        controlInterface: Int,
        requestedHz: Int,
        authorizedRanges: List<RateRange>,
    ): ConfigureResult {
        if (requestedHz.toLong() !in MIN_RATE..MAX_RATE ||
            authorizedRanges.none { it.supports(requestedHz.toLong()) }) {
            return ConfigureResult.Rejected("rate not contained in observed ranges")
        }
        val controls = clock.controls and 0x03
        if (controls != 3) return ConfigureResult.Rejected("clock not explicitly read/write")
        val before = readCurrentRate(port, clock.id, controlInterface)
            ?: return ConfigureResult.Rejected("clock state cannot be backed up")
        if (before == requestedHz) return ConfigureResult.ConfirmedReadback(requestedHz)
        val change = bytes32(requestedHz)
        val i = index(clock.id, controlInterface)
        if (port.transfer(BM_SET, SET_CUR, FREQ_CS, i, change, TIMEOUT_MS) != 4) {
            return ConfigureResult.Rejected("SET_CUR rejected")
        }
        if (readCurrentRate(port, clock.id, controlInterface) != requestedHz) {
            // Best-effort rollback; caller MUST still close the lease and fail closed.
            port.transfer(BM_SET, SET_CUR, FREQ_CS, i, bytes32(before), TIMEOUT_MS)
            return ConfigureResult.Rejected("clock readback mismatch; rollback attempted")
        }
        return ConfigureResult.ConfirmedReadback(requestedHz)
    }
}
