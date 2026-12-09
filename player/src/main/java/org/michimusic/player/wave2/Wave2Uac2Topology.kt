package org.michimusic.player.wave2

/**
 * R11: defensive, bounded parsing of *declared* USB Audio Class 2.0 playback topology.
 * This parser never opens USB, claims an interface, selects an alternate, negotiates a
 * clock, or asserts that exclusive playback is possible. All unsigned fields are read
 * explicitly because Kotlin Byte is signed. No vendor/product allow-list is used.
 */
object Wave2Uac2Topology {
    private const val MAX_BYTES = 65_536
    private const val MAX_DESCRIPTORS = 2_048
    private const val MAX_ALTERNATES = 64

    data class ClockSource(
        val id: Int,
        val attributes: Int,
        val controls: Int,
    ) {
        /** Source exists; control direction and current sample rate are not proven. */
        val frequencyControlReadable: Boolean get() = (controls and 0x03) == 1 || (controls and 0x03) == 3
    }

    /** Narrow USB UAC2 subset: explicitly marked implicit-feedback DATA IN, direct clock source,
     * separate interface, same service interval. A descriptor is not a claim or capture consent. */
    data class ImplicitInAlternate(val configurationValue: Int, val interfaceNumber: Int,
        val alternateSetting: Int, val endpointAddress: Int, val maxPayloadBytes: Int,
        val intervalExponent: Int, val terminalLink: Int, val clockSourceId: Int,
        val channelCount: Int, val subslotBytes: Int, val validBits: Int) {
        val bytesPerPcmFrame: Int get() = channelCount * subslotBytes
    }

    data class IsoOutAlternate(
        val configurationValue: Int,
        val interfaceNumber: Int,
        val alternateSetting: Int,
        val endpointAddress: Int,
        val maxPayloadBytes: Int,
        val intervalExponent: Int,
        val terminalLink: Int,
        val clockSourceId: Int,
        val channelCount: Int,
        val subslotBytes: Int,
        val validBits: Int,
        val endpointSyncType: Int,
        val feedbackEndpointAddress: Int?,
        val feedbackPacketBytes: Int?,
        val implicitFeedback: ImplicitInAlternate? = null,
    ) {
        val bytesPerPcmFrame: Int get() = channelCount * subslotBytes
        /** A descriptor is not proof that the selected rate or clock can run. */
        val requiresClockNegotiation: Boolean get() = true
    }

    data class Result(
        val valid: Boolean,
        val declaredUac2: Boolean,
        val alternates: List<IsoOutAlternate>,
        val clocks: Map<Int, ClockSource>,
        val controlInterfaceNumber: Int?,
        val error: String?,
        val masterVolumeByTerminal: Map<Int, Wave2Uac2MasterVolumeTarget> = emptyMap(),
    ) {
        val isTransportReady: Boolean get() = false // Descriptors do not prove PCM sink or native ownership.
    }

    private data class MutableAlternate(
        val config: Int, val number: Int, val alt: Int, val declaredEndpoints: Int,
        val protocol: Int,
        var terminal: Int = 0, var channels: Int = 0,
        var pcm: Boolean = false, var formatSeen: Boolean = false,
        var subslot: Int = 0, var bits: Int = 0,
        var endpoint: Int = -1, var payload: Int = 0, var interval: Int = 0,
        var sync: Int = 0, var feedback: Int? = null,
        var feedbackBytes: Int? = null, var actualEndpoints: Int = 0,
        var implicitIn: Int = -1, var implicitPayload: Int = 0, var implicitInterval: Int = 0,
    )

    fun inspect(bytes: ByteArray): Result {
        fun bad(why: String) = Result(false, false, emptyList(), emptyMap(), null, why)
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return bad("descriptor byte budget exceeded")
        fun u(i: Int) = bytes[i].toInt() and 0xff
        fun w(i: Int) = u(i) or (u(i + 1) shl 8)
        val clockSources = linkedMapOf<Int, ClockSource>()
        val terminalClocks = linkedMapOf<Int, Int>()
        val usbInputTerminals = mutableSetOf<Int>()
        val usbOutputClocks = linkedMapOf<Int, Int>()
        val featureSources = linkedMapOf<Int, Pair<Int, List<Int>>>()
        val terminalChannels = linkedMapOf<Int, Int>()
        val physicalOutputSources = mutableListOf<Int>()
        val entityIds = mutableSetOf<Int>()
        var unknownRoutingEntity = false
        val candidates = mutableListOf<MutableAlternate>()
        val seen = mutableSetOf<Triple<Int, Int, Int>>()
        var config = 0
        var seenConfiguration = false
        var inAudioControl = false
        var current: MutableAlternate? = null
        var total = 0
        var uac2Header = false
        var controlInterfaceNumber: Int? = null
        var offset = 0
        while (offset < bytes.size) {
            if (++total > MAX_DESCRIPTORS || offset + 2 > bytes.size) return bad("descriptor count/header")
            val length = u(offset)
            if (length < 2 || offset + length > bytes.size) return bad("truncated or zero-length descriptor")
            when (u(offset + 1)) {
                2 -> { // CONFIGURATION
                    if (length < 9 || u(offset + 5) == 0) return bad("invalid configuration")
                    // R11 supports exactly one configuration; never cross-link clocks from another.
                    if (seenConfiguration) return bad("multiple USB configurations not yet supported")
                    seenConfiguration = true
                    config = u(offset + 5)
                    current = null
                    inAudioControl = false
                }
                4 -> { // INTERFACE
                    if (length < 9 || config == 0) return bad("interface outside configuration")
                    val klass = u(offset + 5)
                    val subclass = u(offset + 6)
                    val protocol = u(offset + 7)
                    val number = u(offset + 2)
                    val alt = u(offset + 3)
                    inAudioControl = klass == 1 && subclass == 1 && protocol == 0x20
                    if (inAudioControl) {
                        if (controlInterfaceNumber != null && controlInterfaceNumber != number) {
                            return bad("multiple UAC2 control interfaces; unsupported topology")
                        }
                        controlInterfaceNumber = number
                    }
                    current = if (klass == 1 && subclass == 2 && protocol == 0x20 && alt != 0) {
                        if (candidates.size >= MAX_ALTERNATES || !seen.add(Triple(config, number, alt))) {
                            return bad("duplicate or excessive AudioStreaming alternate")
                        }
                        MutableAlternate(config, number, alt, u(offset + 4), protocol).also { candidates += it }
                    } else null
                }
                0x24 -> { // class-specific interface
                    if (length < 3) return bad("short class-specific interface")
                    when (u(offset + 2)) {
                        1 -> {
                            if (inAudioControl) {
                                if (length < 9) return bad("short UAC2 AC header")
                                val bcd = w(offset + 3)
                                if ((bcd shr 8) != 2) return bad("not UAC2 AC header")
                                uac2Header = true
                            } else current?.let { a ->
                                // AS_GENERAL (UAC2), bTerminalLink, bmFormats (LE32), bNrChannels
                                if (length < 16 || a.terminal != 0) return bad("missing/duplicate AS_GENERAL")
                                a.terminal = u(offset + 3)
                                val formatType = u(offset + 5)
                                val formatMask = u(offset + 6) or (u(offset + 7) shl 8) or
                                    (u(offset + 8) shl 16) or (u(offset + 9) shl 24)
                                a.pcm = formatType == 1 && (formatMask and 1) == 1
                                a.channels = u(offset + 10)
                            }
                        }
                        2 -> {
                            if (inAudioControl) {
                                // INPUT_TERMINAL: bTerminalID (3), bCSourceID (7)
                                if (length < 17) return bad("short input terminal")
                                val id = u(offset + 3)
                                val clock = u(offset + 7)
                                if (id == 0 || !entityIds.add(id) || clock == 0 || terminalClocks.putIfAbsent(id, clock) != null) {
                                    return bad("duplicate/invalid input terminal")
                                }
                                terminalChannels[id] = u(offset + 8)
                                if (w(offset + 4) == 0x0101) usbInputTerminals += id
                            } else current?.let { a ->
                                // FORMAT_TYPE: type I (3), subslot (4), bit resolution (5)
                                if (length < 6 || a.formatSeen) return bad("short/duplicate FORMAT_TYPE")
                                a.formatSeen = true
                                if (u(offset + 3) != 1) return bad("unsupported format type")
                                a.subslot = u(offset + 4)
                                a.bits = u(offset + 5)
                            }
                        }
                        3 -> if (inAudioControl) { // OUTPUT_TERMINAL
                            if (length < 12 || !entityIds.add(u(offset + 3)) || u(offset + 3) == 0) return bad("invalid output terminal")
                            val terminalType = w(offset + 4)
                            if (terminalType ushr 8 == 3) physicalOutputSources += u(offset + 7)
                            else {
                                unknownRoutingEntity = true
                                if (terminalType == 0x0101) {
                                    val clock = u(offset + 8)
                                    if (clock == 0) return bad("invalid USB streaming output clock")
                                    usbOutputClocks[u(offset + 3)] = clock
                                }
                            }
                        }
                        6 -> if (inAudioControl) { // FEATURE_UNIT: master bmaControls LE32
                            if (length < 10 || (length - 6) % 4 != 0 || !entityIds.add(u(offset + 3)) || u(offset + 3) == 0)
                                return bad("invalid feature unit")
                            featureSources[u(offset + 3)] = u(offset + 4) to (0 until (length-6)/4).map { u(offset+5+4*it) }
                        }
                        0x0a -> if (inAudioControl) {
                            // CLOCK_SOURCE descriptor: 8 bytes minimum
                            if (length < 8) return bad("short CLOCK_SOURCE")
                            val id = u(offset + 3)
                            if (id == 0 || !entityIds.add(id) || clockSources.putIfAbsent(id,
                                    ClockSource(id, u(offset + 4), u(offset + 5))) != null) {
                                return bad("duplicate/invalid clock source")
                            }
                        }
                        else -> if (inAudioControl) unknownRoutingEntity = true
                    }
                }
                5 -> { // ENDPOINT
                    if (length < 7) return bad("short endpoint")
                    current?.let { a ->
                        a.actualEndpoints++
                        if (a.actualEndpoints > 16) return bad("too many alternate endpoints")
                        val addr = u(offset + 2)
                        val attr = u(offset + 3)
                        val iso = (attr and 3) == 1
                        val out = (addr and 0x80) == 0
                        val usage = (attr shr 4) and 3
                        if (iso && out && usage == 0) {
                            if (a.endpoint != -1) return bad("ambiguous multiple data OUT endpoints")
                            val raw = w(offset + 4)
                            val packet = raw and 0x07ff
                            val transactions = ((raw shr 11) and 3) + 1
                            if ((raw and 0xe000) != 0 || packet !in 1..1024 || transactions > 3) {
                                return bad("invalid ISO max packet size")
                            }
                            a.endpoint = addr
                            a.payload = packet * transactions
                            a.interval = u(offset + 6)
                            a.sync = (attr shr 2) and 3
                        } else if (iso && !out && usage == 2) {
                            // USB endpoint Usage Type 10b: implicit feedback DATA endpoint.
                            // Ordinary capture DATA (00b) is NOT selected by shared clock alone.
                            val raw = w(offset + 4)
                            val packet = raw and 0x07ff
                            val transactions = ((raw shr 11) and 3) + 1
                            if (a.implicitIn != -1 || addr !in 0x81..0x8f ||
                                (attr shr 2 and 3) != 1 || (raw and 0xe000) != 0 ||
                                packet !in 1..1024 || transactions > 3 || u(offset + 6) !in 1..16)
                                return bad("invalid implicit feedback IN endpoint")
                            a.implicitIn = addr
                            a.implicitPayload = packet * transactions
                            a.implicitInterval = u(offset + 6)
                        } else if (iso && !out && usage == 1) {
                            if (a.feedback != null) return bad("multiple feedback endpoints")
                            val raw = w(offset + 4)
                            if ((raw and 0xf800) != 0 || (raw and 0x07ff) !in 3..4 ||
                                u(offset + 6) !in 1..16) return bad("invalid explicit feedback endpoint")
                            a.feedback = addr
                            a.feedbackBytes = raw and 0x07ff
                        }
                    }
                }
            }
            offset += length
        }
        if (!uac2Header) return Result(false, false, emptyList(), clockSources, null, "UAC2 AC header not present")
        val implicitInputs = candidates.mapNotNull { a ->
            if (!a.pcm || !a.formatSeen || a.implicitIn == -1 || a.endpoint != -1 ||
                a.feedback != null || a.actualEndpoints != 1 || a.declaredEndpoints != 1 ||
                a.channels !in 1..8 || a.subslot !in 2..4 || a.bits !in 1..(a.subslot * 8)) return@mapNotNull null
            val clock = usbOutputClocks[a.terminal] ?: return@mapNotNull null
            if (clock !in clockSources) return@mapNotNull null
            ImplicitInAlternate(a.config,a.number,a.alt,a.implicitIn,a.implicitPayload,
                a.implicitInterval,a.terminal,clock,a.channels,a.subslot,a.bits)
        }
        val ready = mutableListOf<IsoOutAlternate>()
        for (a in candidates) {
            if (a.actualEndpoints != a.declaredEndpoints) {
                return bad("interface endpoint count mismatch")
            }
            // Some alternates only advertise a non-PCM format; ignore, do not infer PCM.
            if (!a.pcm || a.endpoint == -1) continue
            if (!a.formatSeen || a.subslot !in 2..4 || a.bits !in 1..(8 * a.subslot) ||
                a.channels !in 1..8 || a.terminal == 0 || a.interval !in 1..16) {
                return bad("incomplete/invalid PCM alternate")
            }
            val clockId = terminalClocks[a.terminal] ?: return bad("unresolved streaming terminal clock")
            if (clockSources[clockId] == null) return bad("unresolved clock source")
            val pair = if (a.sync == 1 && a.feedback == null && a.actualEndpoints == 1 &&
                a.terminal in usbInputTerminals) implicitInputs.singleOrNull { input ->
                    input.configurationValue == a.config && input.interfaceNumber != a.number &&
                        input.clockSourceId == clockId && input.intervalExponent == a.interval
                } else null
            ready += IsoOutAlternate(a.config, a.number, a.alt, a.endpoint, a.payload,
                a.interval, a.terminal, clockId, a.channels, a.subslot, a.bits, a.sync, a.feedback, a.feedbackBytes, pair)
        }
        val masterTargets = if (!unknownRoutingEntity && controlInterfaceNumber != null &&
            terminalClocks.size == 1 && featureSources.size == 1 && physicalOutputSources.size == 1) {
            val (id, sourceAndControls) = featureSources.entries.single()
            val (source, controls) = sourceAndControls
            val master = (controls.first() shr 2 and 3) == 3
            val stereo = !master && terminalChannels[source] == 2 && controls.size == 3 &&
                controls.drop(1).all { (it shr 2 and 3) == 3 } &&
                ready.filter { it.terminalLink == source }.all { it.channelCount == 2 }
            if (source in usbInputTerminals && physicalOutputSources.single() == id && (master || stereo))
                mapOf(source to Wave2Uac2MasterVolumeTarget(controlInterfaceNumber, id,
                    (controls.first() and 3) == 3, stereoChannels = stereo))
            else emptyMap()
        } else emptyMap()
        return Result(true, true, ready, clockSources, controlInterfaceNumber, null, masterTargets)
    }
}
