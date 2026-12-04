package org.michimusic.player.wave2


enum class UacSpecVersion { UAC1, UAC2 }

data class UacVolumeRange(val minRawQ88: Int, val maxRawQ88: Int, val resRawQ88: Int) {
    val minDb: Double get() = Wave2UacVolumeCodec.rawToDb(minRawQ88)
    val maxDb: Double get() = Wave2UacVolumeCodec.rawToDb(maxRawQ88)
    val stepDb: Double get() = resRawQ88.coerceAtLeast(1) / 256.0
}

data class UacFeatureUnitTarget(
    val specVersion: UacSpecVersion,
    val audioControlInterface: Int,
    val featureUnitId: Int,
    val supportsMasterVolume: Boolean,
    val channelNumbers: List<Int>,
    val supportsMute: Boolean,
    val range: UacVolumeRange,
)

data class UacControlPacket(
    val bmRequestType: Int,
    val bRequest: Int,
    val wValue: Int,
    val wIndex: Int,
    val data: ByteArray,
)

/** Clean-room USB-IF UAC 1.0/2.0 Q8.8 (1/256 dB). Prohibido forzar 0 dB al conectar. */
object Wave2UacVolumeCodec {
    const val REQ_TYPE_CLASS_IFACE_OUT = 0x21
    const val UAC1_SET_CUR = 0x01
    const val UAC2_CUR = 0x01
    const val FU_VOLUME_CONTROL = 0x02
    const val SILENCE_RAW_Q88 = -32_768

    fun rawToDb(rawSigned16: Int): Double {
        val s16 = rawSigned16.toShort().toInt()
        return if (s16 == SILENCE_RAW_Q88) Double.NEGATIVE_INFINITY else s16 / 256.0
    }

    fun quantizeDbToRaw(targetDb: Double, range: UacVolumeRange, safeCeilingDb: Double = 0.0): Int {
        require(targetDb.isFinite() && safeCeilingDb.isFinite() && safeCeilingDb <= 0.0)
        require(range.minRawQ88 in -32767..32767 && range.maxRawQ88 in range.minRawQ88..32767 &&
            range.resRawQ88 in 1..65535)
        val ceiling = kotlin.math.floor(safeCeilingDb * 256.0).coerceAtLeast(-32768.0).toInt()
        val effectiveMax = minOf(ceiling, range.maxRawQ88)
        require(effectiveMax >= range.minRawQ88) { "No volume step below safe ceiling" }
        val clamped = (targetDb * 256.0).coerceIn(range.minRawQ88.toDouble(), effectiveMax.toDouble())
        val step = range.resRawQ88
        val maxStep = (effectiveMax - range.minRawQ88) / step
        // Never select a louder grid point than requested. A request below the
        // hardware minimum has no representable safe value and must fail.
        require(targetDb * 256.0 >= range.minRawQ88) { "No volume step at or below requested attenuation" }
        val lower = kotlin.math.floor((clamped - range.minRawQ88) / step).toInt().coerceIn(0, maxStep)
        return range.minRawQ88 + lower * step
    }

    fun parseUac2VolumeRange(payload: ByteArray): UacVolumeRange? {
        // Only a single unambiguous subrange is currently supported. Do not silently pick the first.
        if (payload.size != 8 || payload[0].toInt() != 1 || payload[1].toInt() != 0) return null
        val minRaw = ((payload[2].toInt() and 0xFF) or (payload[3].toInt() shl 8)).toShort().toInt()
        val maxRaw = ((payload[4].toInt() and 0xFF) or (payload[5].toInt() shl 8)).toShort().toInt()
        val resRaw = (payload[6].toInt() and 0xFF) or ((payload[7].toInt() and 0xFF) shl 8)
        return if (minRaw > SILENCE_RAW_Q88 && minRaw <= maxRaw && resRaw > 0) UacVolumeRange(minRaw, maxRaw, resRaw) else null
    }

    fun buildSetVolumePackets(target: UacFeatureUnitTarget, rawQ88: Int): List<UacControlPacket> {
        require(target.featureUnitId in 1..255 && target.audioControlInterface in 0..255 && rawQ88 in -32768..32767)
        require(target.supportsMasterVolume || (target.channelNumbers.isNotEmpty() && target.channelNumbers.distinct() == target.channelNumbers && target.channelNumbers.all { it in 1..255 }))
        val bReq = if (target.specVersion == UacSpecVersion.UAC2) UAC2_CUR else UAC1_SET_CUR
        val channels = if (target.supportsMasterVolume) listOf(0) else target.channelNumbers
        val wIndex = ((target.featureUnitId and 0xFF) shl 8) or (target.audioControlInterface and 0xFF)
        val le = byteArrayOf((rawQ88 and 0xFF).toByte(), ((rawQ88 ushr 8) and 0xFF).toByte())
        return channels.map { ch ->
            UacControlPacket(REQ_TYPE_CLASS_IFACE_OUT, bReq, (FU_VOLUME_CONTROL shl 8) or (ch and 0xFF), wIndex, le.copyOf())
        }
    }
}

enum class UsbDacQuirkFlag {
    REQUIRE_ALT0_ON_TEARDOWN,
    SKIP_CLOCK_RATE_READBACK,
    SKIP_CLOCK_VALID_CHECK,
    CONTROL_TRANSFER_DELAY_MS,
    POST_SET_INTERFACE_DELAY_MS,
    TOLERATE_HOST_DRIVEN_RATE_SET_FAIL,
    REQUIRE_SAFE_VOLUME_HEADROOM,
    PREFER_ANDROID_ROUTING_OVER_USBFS,
}

data class UsbDacQuirkProfile(
    val vendorId: Int,
    val productId: Int?,
    val productNameContains: String? = null,
    val flags: Set<UsbDacQuirkFlag>,
)

object Wave2UsbDacQuirksCatalog {
    private val baseline = setOf(UsbDacQuirkFlag.REQUIRE_ALT0_ON_TEARDOWN)
    private val profiles = listOf(
        UsbDacQuirkProfile(0x05AC, 0x110A, "Apple", baseline + UsbDacQuirkFlag.PREFER_ANDROID_ROUTING_OVER_USBFS),
        UsbDacQuirkProfile(0x05AC, 0x110B, "Apple", baseline + UsbDacQuirkFlag.PREFER_ANDROID_ROUTING_OVER_USBFS),
        UsbDacQuirkProfile(
            0x2FC6, null, "DS2",
            baseline + setOf(UsbDacQuirkFlag.SKIP_CLOCK_VALID_CHECK, UsbDacQuirkFlag.SKIP_CLOCK_RATE_READBACK, UsbDacQuirkFlag.POST_SET_INTERFACE_DELAY_MS),
        ),
        UsbDacQuirkProfile(
            0x2FC6, null, "Dawn",
            baseline + setOf(UsbDacQuirkFlag.REQUIRE_SAFE_VOLUME_HEADROOM, UsbDacQuirkFlag.CONTROL_TRANSFER_DELAY_MS),
        ),
    )

    fun resolve(vendorId: Int, productId: Int, productName: String?): Set<UsbDacQuirkFlag> {
        val name = productName.orEmpty()
        return profiles.filter {
            it.vendorId == vendorId &&
                (it.productId == null || it.productId == productId) &&
                (it.productNameContains == null || name.contains(it.productNameContains, ignoreCase = true))
        }.fold(baseline) { acc, p -> acc + p.flags }
    }
}

/** Feature Unit proven by an unambiguous UAC2 playback descriptor chain. */
data class Wave2Uac2MasterVolumeTarget(val controlInterface: Int, val featureId: Int, val writableMute: Boolean,
    val specVersion: UacSpecVersion = UacSpecVersion.UAC2,
    val stereoChannels: Boolean = false) {
    val volumeChannels: List<Int> get() = if (stereoChannels) listOf(1, 2) else listOf(0)
}

/** Serialized by the experimental engine; never writes on attach or prepares playback. */
object Wave2Uac2MasterVolumeControl {
    sealed interface Result {
        data class Confirmed(val rawQ88: Int) : Result
        data class Rejected(val reason: String, val writeAttempted: Boolean = false) : Result
    }
    fun setVolume(port: Wave2Uac2ControlPort, target: Wave2Uac2MasterVolumeTarget,
                  requestedDb: Double, ceilingDb: Double, attenuateOnly: Boolean = false,
                  authorized: () -> Boolean): Result {
        var attempted = false
        fun rejected(reason: String) = Result.Rejected(reason, attempted)
        if (target.stereoChannels || target.controlInterface !in 0..255 || target.featureId !in 1..255 ||
            !requestedDb.isFinite() || !ceilingDb.isFinite() || ceilingDb > 0.0) return rejected("invalid volume request")
        val index = target.featureId shl 8 or target.controlInterface
        fun transfer(type: Int, request: Int, value: Int, data: ByteArray): Boolean {
            if (!authorized()) return false
            if (type == 0x21) attempted = true
            return port.transfer(type, request, value, index, data, 500) == data.size && authorized()
        }
        fun readCurrent(): Int? {
            val raw = ByteArray(2)
            if (!transfer(0xA1, if (target.specVersion == UacSpecVersion.UAC1) 0x81 else 1, 0x0200, raw)) return null
            return ((raw[0].toInt() and 255) or (raw[1].toInt() shl 8)).toShort().toInt()
        }
        return try {
            val range = if (target.specVersion == UacSpecVersion.UAC1) {
                fun readWord(request: Int, signed: Boolean): Int? {
                    val bytes = ByteArray(2)
                    if (!transfer(0xA1, request, 0x0200, bytes)) return null
                    val word = (bytes[0].toInt() and 255) or ((bytes[1].toInt() and 255) shl 8)
                    return if (signed) word.toShort().toInt() else word
                }
                val min = readWord(0x82, true) ?: return rejected("UAC1 GET_MIN failed")
                val max = readWord(0x83, true) ?: return rejected("UAC1 GET_MAX failed")
                val res = readWord(0x84, false) ?: return rejected("UAC1 GET_RES failed")
                if (min <= Wave2UacVolumeCodec.SILENCE_RAW_Q88 || min > max || res == 0)
                    return rejected("invalid UAC1 volume range")
                UacVolumeRange(min, max, res)
            } else {
                val count = ByteArray(2)
                if (!transfer(0xA1, 2, 0x0200, count) || !count.contentEquals(byteArrayOf(1, 0)))
                    return rejected("unsupported master volume range count")
                val payload = ByteArray(8)
                if (!transfer(0xA1, 2, 0x0200, payload)) return rejected("master volume range unreadable")
                Wave2UacVolumeCodec.parseUac2VolumeRange(payload) ?: return rejected("invalid master volume range")
            }
            val before = readCurrent() ?: return rejected("master volume current unreadable")
            // Never turn digital silence into audible gain as a side-effect of a volume command.
            if (before == Wave2UacVolumeCodec.SILENCE_RAW_Q88) return rejected("master volume is silent")
            if (before !in range.minRawQ88..range.maxRawQ88) return rejected("master volume outside declared range")
            if (attenuateOnly && (before - range.minRawQ88) % range.resRawQ88 != 0)
                return rejected("master volume outside declared step grid")
            val requestedRaw = Wave2UacVolumeCodec.quantizeDbToRaw(requestedDb, range, ceilingDb)
            val desired = if (attenuateOnly) minOf(before, requestedRaw) else requestedRaw
            if (before == desired) {
                if (attenuateOnly && readCurrent() != before) return rejected("startup volume changed during confirmation")
                return Result.Confirmed(before)
            }
            // USB has no compare-and-swap gain operation. Detect an observed
            // concurrent change before SET_CUR, but retain independent safety
            // authority because a hardware button can still race the request.
            if (attenuateOnly && readCurrent() != before) return rejected("startup volume changed before SET_CUR")
            val bytes = byteArrayOf(desired.toByte(), (desired shr 8).toByte())
            if (!transfer(0x21, 1, 0x0200, bytes)) return rejected("master volume SET_CUR not confirmed")
            if (readCurrent() != desired) return rejected("master volume readback mismatch")
            Result.Confirmed(desired)
        } catch (_: Exception) { rejected("master volume control failed") }
    }
}

/** Independent UAC2 master mute; no writes on attach. */
object Wave2Uac2MasterMuteControl {
    sealed interface Result {
        data class Confirmed(val muted: Boolean) : Result
        data class Rejected(val reason: String, val writeAttempted: Boolean = false) : Result
    }
    fun setMute(port: Wave2Uac2ControlPort, target: Wave2Uac2MasterVolumeTarget,
                muted: Boolean, ceilingDb: Double, authorized: () -> Boolean): Result {
        var attempted = false
        fun reject(reason: String) = Result.Rejected(reason, attempted)
        if (target.stereoChannels || !target.writableMute || target.controlInterface !in 0..255 || target.featureId !in 1..255 ||
            !ceilingDb.isFinite() || ceilingDb > 0.0) return reject("unsupported master mute or ceiling")
        val index = target.featureId shl 8 or target.controlInterface
        fun transfer(type: Int, value: Int, bytes: ByteArray): Boolean {
            if (!authorized()) return false
            if (type == 0x21) attempted = true
            val request = if (type == 0xA1 && target.specVersion == UacSpecVersion.UAC1) 0x81 else 1
            return port.transfer(type, request, value, index, bytes, 500) == bytes.size && authorized()
        }
        fun readMute(): Boolean? {
            val bytes = ByteArray(1)
            if (!transfer(0xA1, 0x0100, bytes)) return null
            return when (bytes[0].toInt()) { 0 -> false; 1 -> true; else -> null }
        }
        fun gainSafe(): Boolean {
            val bytes = ByteArray(2)
            if (!transfer(0xA1, 0x0200, bytes)) return false
            val raw = ((bytes[0].toInt() and 255) or (bytes[1].toInt() shl 8)).toShort().toInt()
            return raw != Wave2UacVolumeCodec.SILENCE_RAW_Q88 && raw.toDouble() <= kotlin.math.floor(ceilingDb * 256.0)
        }
        return try {
            val before = readMute() ?: return reject("master mute current unreadable")
            if (!muted && !gainSafe()) return reject("unmute gain unsafe or unknown")
            if (before != muted) {
                if (!transfer(0x21, 0x0100, byteArrayOf(if (muted) 1 else 0))) return reject("master mute SET_CUR not confirmed")
                if (readMute() != muted) return reject("master mute readback mismatch")
            }
            if (!muted && !gainSafe()) return reject("master gain unsafe after unmute")
            if (!authorized()) return reject("master mute authority lost")
            Result.Confirmed(muted)
        } catch (_: Exception) { reject("master mute control failed") }
    }
}

/** Stopped-owner startup only. A verified register is not an acoustic measurement.
 * Never restore a louder value on failure, never unmute a preexisting mute. */
internal object Wave2UacStartupVolume {
    private const val SILENT = Wave2UacVolumeCodec.SILENCE_RAW_Q88
    private fun UacVolumeRange.containsStep(raw: Int): Boolean =
        minRawQ88 in -32767..32767 && maxRawQ88 in minRawQ88..32767 &&
            resRawQ88 in 1..65535 && raw in minRawQ88..maxRawQ88 &&
            (raw - minRawQ88) % resRawQ88 == 0

    /** Highest shared grid point <= ceiling, including different grid origins.
     * At most 32768 iterations for a nonpositive Q8.8 ceiling. No LCM overflow. */
    fun commonStep(ranges: List<UacVolumeRange>, ceiling: Int): Int? {
        if (ranges.size !in 1..2 || ceiling !in -32767..0 || ranges.any {
            !it.containsStep(it.minRawQ88) }) return null
        val lower = ranges.maxOf { it.minRawQ88 }
        val upper = minOf(ceiling, ranges.minOf { it.maxRawQ88 })
        if (upper < lower) return null
        val grid = ranges.maxBy { it.resRawQ88 }
        var raw = grid.minRawQ88 + ((upper - grid.minRawQ88) / grid.resRawQ88) * grid.resRawQ88
        while (raw >= lower) {
            if (ranges.all { it.containsStep(raw) }) return raw
            raw -= grid.resRawQ88
        }
        return null
    }

    fun prepare(port: Wave2Uac2ControlPort, target: Wave2Uac2MasterVolumeTarget,
        ceilingDb: Double, authorized: () -> Boolean): Boolean {
        if (!ceilingDb.isFinite() || ceilingDb !in -127.99609375..0.0 ||
            target.controlInterface !in 0..255 || target.featureId !in 1..255) return false
        val ceiling = kotlin.math.floor(ceilingDb * 256.0).toInt()
        val index = target.featureId shl 8 or target.controlInterface
        val cur = if (target.specVersion == UacSpecVersion.UAC1) 0x81 else 1
        val channels = target.volumeChannels
        fun xfer(type: Int, req: Int, value: Int, bytes: ByteArray): Boolean =
            authorized() && port.transfer(type, req, value, index, bytes, 500) == bytes.size && authorized()
        fun word(req: Int, ch: Int, signed: Boolean = true): Int? {
            val b = ByteArray(2)
            if (!xfer(0xA1, req, 0x200 or ch, b)) return null
            val v = (b[0].toInt() and 255) or ((b[1].toInt() and 255) shl 8)
            return if (signed) v.toShort().toInt() else v
        }
        fun range(ch: Int): UacVolumeRange? {
            if (target.specVersion == UacSpecVersion.UAC1) {
                return UacVolumeRange(word(0x82,ch) ?: return null, word(0x83,ch) ?: return null,
                    word(0x84,ch,false) ?: return null)
            }
            val count = ByteArray(2); val payload = ByteArray(8)
            if (!xfer(0xA1,2,0x200 or ch,count) || !count.contentEquals(byteArrayOf(1,0)) ||
                !xfer(0xA1,2,0x200 or ch,payload)) return null
            return Wave2UacVolumeCodec.parseUac2VolumeRange(payload)
        }
        fun readAll(): List<Int>? = channels.map { word(cur,it) ?: return null }
        fun mute(): Boolean? {
            val b = ByteArray(1)
            if (!xfer(0xA1,cur,0x100,b)) return null
            return when (b[0].toInt()) { 0 -> false; 1 -> true; else -> null }
        }
        fun setMute(value: Boolean): Boolean = xfer(0x21,1,0x100,byteArrayOf(if(value) 1 else 0)) && mute() == value
        return try {
            val ranges = channels.map { range(it) ?: return false }
            val before = readAll() ?: return false
            if (ranges.any { !it.containsStep(it.minRawQ88) } ||
                before.indices.any { before[it] != SILENT && !ranges[it].containsStep(before[it]) }) return false
            if (readAll() != before) return false
            // Preserve silence on every channel; a mixed sentinel/finite pair is ambiguous.
            if (before.any { it == SILENT }) return before.all { it == SILENT } && authorized()
            val desired = commonStep(ranges, minOf(ceiling, before.min())) ?: return false
            val final = List(channels.size) { desired }
            if (before == final) return authorized()
            val wasMuted = if (target.writableMute) mute() ?: return false else null
            // If mute is supported, use it around writes. Without mute, only the
            // stopped, zero-PCM owner is allowed by the caller. Never raise any channel.
            if (wasMuted == false && !setMute(true)) return false
            if (readAll() != before || (wasMuted != null && mute() != true)) return false
            for ((i,ch) in channels.withIndex()) {
                if (before[i] == desired) continue
                if (word(cur,ch) != before[i]) return false
                val b = byteArrayOf(desired.toByte(), (desired shr 8).toByte())
                if (!xfer(0x21,1,0x200 or ch,b) || word(cur,ch) != desired) return false
            }
            if (readAll() != final || readAll() != final || (wasMuted != null && mute() != true)) return false
            // Restore only the unmuted state observed before our temporary mute.
            // If anything failed above, leave mute in place and close the claim.
            if (wasMuted == false) {
                val restored = setMute(false) && readAll() == final && mute() == false && authorized()
                if (!restored) { runCatching { if (authorized()) setMute(true) }; return false }
                true
            } else readAll() == final && (wasMuted == null || mute() == wasMuted) && authorized()
        } catch (_: Exception) { false }
    }
}

/** Active control uses the same FU topology and range grid as startup, but never
 * auto-mutes/unmutes. Null means the outcome cannot be confirmed: revoke owner.
 * All USB IO is supplied by the claimed host's bounded worker reservation. */
internal object Wave2UacActiveVolume {
    enum class Action { LOWER, RAISE, MUTE, UNMUTE }
    data class Command(val action: Action, val expectedRaw: Int, val issuedAt: Long)
    data class Receipt(val raw: Int, val message: String)
    fun apply(port: Wave2Uac2ControlPort, target: Wave2Uac2MasterVolumeTarget,
        command: Command, ceilingDb: Double, authorized: () -> Boolean): Receipt? {
        if (!ceilingDb.isFinite() || ceilingDb !in -127.99609375..0.0 ||
            target.controlInterface !in 0..255 || target.featureId !in 1..255) return null
        val ceiling = kotlin.math.floor(ceilingDb * 256.0).toInt()
        val index = target.featureId shl 8 or target.controlInterface
        val cur = if (target.specVersion == UacSpecVersion.UAC1) 0x81 else 1
        val channels = target.volumeChannels
        fun transfer(type: Int, request: Int, value: Int, bytes: ByteArray) =
            authorized() && port.transfer(type, request, value, index, bytes, 40) == bytes.size && authorized()
        fun word(req: Int, ch: Int, signed: Boolean = true): Int? {
            val bytes = ByteArray(2)
            if (!transfer(0xA1, req, 0x200 or ch, bytes)) return null
            val raw = (bytes[0].toInt() and 255) or ((bytes[1].toInt() and 255) shl 8)
            return if (signed) raw.toShort().toInt() else raw
        }
        fun readAll(): List<Int>? = channels.map { word(cur, it) ?: return null }
        fun mute(): Boolean? {
            val b = ByteArray(1)
            if (!transfer(0xA1, cur, 0x100, b)) return null
            return when (b[0].toInt()) { 0 -> false; 1 -> true; else -> null }
        }
        fun range(ch: Int): UacVolumeRange? {
            if (target.specVersion == UacSpecVersion.UAC1) {
                val min = word(0x82, ch) ?: return null
                val max = word(0x83, ch) ?: return null
                val res = word(0x84, ch, false) ?: return null
                return if (min in -32767..max && res > 0) UacVolumeRange(min, max, res) else null
            }
            val count = ByteArray(2)
            if (!transfer(0xA1, 2, 0x200 or ch, count) || !count.contentEquals(byteArrayOf(1, 0))) return null
            val payload = ByteArray(8)
            return if (transfer(0xA1, 2, 0x200 or ch, payload)) Wave2UacVolumeCodec.parseUac2VolumeRange(payload) else null
        }
        return try {
            val before = readAll() ?: return null
            val raw = before.first()
            if (before.any { it != raw } || raw !in -32768..ceiling || readAll() != before) return null
            // A stale UI observation never authorizes a new hardware write.
            if (raw != command.expectedRaw) return Receipt(raw, "Registro cambió; repite el gesto")
            val wasMuted = if (target.writableMute) mute() ?: return null else null
            if (command.action == Action.MUTE || command.action == Action.UNMUTE) {
                if (wasMuted == null) return Receipt(raw, "Mute hardware no disponible")
                val desired = command.action == Action.MUTE
                if (!desired && raw == -32768) return Receipt(raw, "Silencio UAC conservado")
                if (readAll() != before || mute() != wasMuted) return null
                if (desired != wasMuted && !transfer(0x21, 1, 0x100, byteArrayOf(if (desired) 1 else 0))) return null
                if (mute() != desired || readAll() != before || !authorized()) return null
                return Receipt(raw, if (desired) "Mute UAC confirmado" else "Desmute UAC explícito confirmado")
            }
            if (raw == -32768) return Receipt(raw, "Silencio UAC conservado")
            val ranges = channels.map { range(it) ?: return null }
            if (ranges.any { raw !in it.minRawQ88..it.maxRawQ88 || (raw - it.minRawQ88) % it.resRawQ88 != 0 }) return null
            val requested = if (command.action == Action.LOWER) raw - 768 else minOf(ceiling, raw + 768)
            val desired = Wave2UacStartupVolume.commonStep(ranges, requested.coerceIn(-32767, 0))
                ?: return Receipt(raw, "Límite de la rejilla UAC")
            if ((command.action == Action.LOWER && desired >= raw) || (command.action == Action.RAISE && desired <= raw))
                return Receipt(raw, "Límite de la rejilla UAC")
            if (readAll() != before || (wasMuted != null && mute() != wasMuted)) return null
            // Stereo SETs are not atomic. A partial or uncertain write is terminal;
            // no compensation that could raise gain and no automatic unmute.
            val expected = before.toMutableList()
            for ((i, ch) in channels.withIndex()) {
                if (readAll() != expected || (wasMuted != null && mute() != wasMuted)) return null
                val bytes = byteArrayOf(desired.toByte(), (desired shr 8).toByte())
                if (!transfer(0x21, 1, 0x200 or ch, bytes) || word(cur, ch) != desired) return null
                expected[i] = desired
            }
            if (readAll() != expected || readAll() != expected || (wasMuted != null && mute() != wasMuted) || !authorized()) return null
            Receipt(desired, "Volumen UAC confirmado")
        } catch (_: Exception) { null }
    }
}
