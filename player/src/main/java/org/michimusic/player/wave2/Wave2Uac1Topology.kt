package org.michimusic.player.wave2

/** Conservative UAC1 Type-I PCM playback subset, no descriptor-only hardware proof. */
object Wave2Uac1Topology {
    data class Rates(val discrete: List<Int>, val continuous: IntRange?) {
        fun supports(hz: Int) = hz in 8000..384000 && (hz in discrete || continuous?.contains(hz) == true)
    }
    data class Alternate(val configuration: Int, val interfaceNumber: Int, val alternate: Int,
        val endpoint: Int, val payload: Int, val interval: Int, val sync: Int, val feedback: Int?,
        val channels: Int, val subslot: Int, val bits: Int, val rates: Rates, val samplingFrequencyControl: Boolean,
        val masterVolume: Wave2Uac2MasterVolumeTarget? = null)
    data class Result(val valid: Boolean, val alternates: List<Alternate>, val error: String?)
    private class Candidate(val number: Int, val alt: Int, val count: Int) {
        var terminal = 0; var general = false; var pcm = false; var channels = 0
        var subslot = 0; var bits = 0; var rates: Rates? = null
        var endpoint = 0; var payload = 0; var interval = 0; var sync = 0; var syncAddress = 0
        var feedback: Int? = null; var lastEndpoint = 0; var samplingControl = false
        var seenCsOut = false; var endpoints = 0; var unsupported = false
    }
    fun inspect(bytes: ByteArray): Result {
        fun bad(reason: String) = Result(false, emptyList(), reason)
        if (bytes.size !in 9..65536) return bad("descriptor size")
        fun u(i: Int) = bytes[i].toInt() and 255
        fun le16(i: Int) = u(i) or (u(i+1) shl 8)
        fun le24(i: Int) = le16(i) or (u(i+2) shl 16)
        var config = 0; var configEnd = 0; var ac = false; var acHeader = false; var acNumber: Int? = null; var acEnd = 0
        val collection = mutableSetOf<Int>(); val terminals = mutableMapOf<Int, Int>()
        data class Feature(val source: Int, val volume: Boolean, val mute: Boolean, val channels: Int, val stereoVolume: Boolean)
        data class Output(val source: Int, val physical: Boolean)
        val features = mutableMapOf<Int, Feature>()
        val outputs = mutableMapOf<Int, Output>()
        val entityIds = mutableSetOf<Int>()
        var unsupportedControlGraph = false
        val zero = mutableSetOf<Int>(); val seen = mutableSetOf<Pair<Int, Int>>()
        val candidates = mutableListOf<Candidate>(); var c: Candidate? = null
        var offset = 0; var descriptors = 0
        while (offset < bytes.size) {
            if (++descriptors > 2048 || offset + 2 > bytes.size) return bad("descriptor header")
            val len = u(offset); val type = u(offset+1)
            if (len < 2 || offset+len > bytes.size || (config != 0 && offset+len > configEnd)) return bad("descriptor length")
            when(type) {
                1 -> if (config != 0 || offset != 0 || len < 18) return bad("device descriptor")
                2 -> {
                    if (config != 0 || len < 9 || u(offset+5) == 0) return bad("configuration")
                    config = u(offset+5); configEnd = offset + le16(offset+2)
                    if (configEnd != bytes.size || configEnd < offset+len) return bad("configuration extent")
                    c = null; ac = false
                }
                4 -> {
                    if (config == 0 || len < 9) return bad("interface")
                    val num = u(offset+2); val alt = u(offset+3); val n = u(offset+4)
                    if (!seen.add(num to alt)) return bad("duplicate alternate")
                    val audio = u(offset+5) == 1 && u(offset+7) == 0
                    if (ac && acHeader && offset != acEnd) return bad("AC descriptor extent")
                    ac = audio && u(offset+6) == 1 && alt == 0
                    if (ac) {
                        if (acNumber != null || n != 0) return bad("ambiguous UAC1 control interface")
                        acNumber = num
                    }
                    c = null
                    if (audio && u(offset+6) == 2) {
                        if (alt == 0 && n == 0) zero += num
                        else if (alt > 0 && n in 1..2) {
                            if (candidates.size >= 64) return bad("alternate budget")
                            c = Candidate(num, alt, n).also { candidates += it }
                        }
                    }
                }
                0x24 -> {
                    if (len < 3) return bad("class interface")
                    val sub = u(offset+2)
                    if (ac && sub == 1) {
                        if (acHeader || len < 8 || le16(offset+3) != 0x0100) return bad("AC header")
                        val count = u(offset+7)
                        if (count == 0 || len != 8+count) return bad("AC collection")
                        for (i in 0 until count) if (!collection.add(u(offset+8+i))) return bad("duplicate collection")
                        acEnd = offset + le16(offset+5)
                        if (acEnd < offset+len || acEnd > configEnd) return bad("AC descriptor extent")
                        acHeader = true
                    } else if (ac && sub == 2) {
                        if (!acHeader || offset+len > acEnd || len < 12) return bad("input terminal")
                        val id = u(offset+3)
                        if (id == 0 || !entityIds.add(id) || terminals.put(id, if (le16(offset+4) == 0x0101) u(offset+7) else 0) != null) return bad("duplicate terminal")
                    } else if (ac && sub == 6) {
                        // UAC1 Feature Unit: bControlSize, master bitmap, channel bitmaps, iFeature.
                        if (!acHeader || offset+len > acEnd || len < 8) return bad("feature unit extent")
                        val id=u(offset+3); val src=u(offset+4); val size=u(offset+5)
                        if (id==0 || src==0 || !entityIds.add(id) || size !in 1..4 || (len-7)%size!=0 || len-7<size) return bad("feature unit")
                        val master=u(offset+6)
                        val channels = (len-7)/size-1
                        val stereo = channels == 2 && (u(offset+6+size) and 2 != 0) && (u(offset+6+2*size) and 2 != 0)
                        features[id]=Feature(src, master and 2 != 0, master and 1 != 0, channels, stereo)
                    } else if (ac && sub == 3) {
                        if (!acHeader || offset+len>acEnd || len!=9) return bad("output terminal extent")
                        val id=u(offset+3); val type=le16(offset+4); val src=u(offset+7)
                        if(id==0 || src==0 || !entityIds.add(id)) return bad("output terminal")
                        outputs[id]=Output(src, type ushr 8 in 2..7)
                    } else if (ac && sub != 1) {
                        // Streaming can still work, but do not infer a master control through an unknown graph.
                        unsupportedControlGraph=true
                    }
                    c?.let { a ->
                        if (sub == 1) {
                            if (len != 7 || a.general) return bad("AS general")
                            a.general = true; a.terminal = u(offset+3); a.pcm = le16(offset+5) == 1
                        } else if (sub == 2) {
                            if (len < 8 || a.rates != null) return bad("format type")
                            if (u(offset+3) != 1) a.unsupported = true
                            else {
                                a.channels=u(offset+4); a.subslot=u(offset+5); a.bits=u(offset+6)
                                val n=u(offset+7)
                                if (len != 8 + 3*(if(n==0) 2 else n)) return bad("sample rate extent")
                                val values=(0 until (if(n==0) 2 else n)).map { le24(offset+8+3*it) }
                                if (values.any { it !in 8000..384000 } || (n==0 && values[0]>values[1]) || (n>0 && values.distinct().size!=n)) return bad("sample rates")
                                a.rates=if(n==0) Rates(emptyList(), values[0]..values[1]) else Rates(values.toList(), null)
                            }
                        }
                    }
                }
                5 -> c?.let { a ->
                    if (len != 9 || ++a.endpoints > a.count) return bad("endpoint extent")
                    val ep=u(offset+2); val attr=u(offset+3); val payload=le16(offset+4)
                    if (ep and 0x70 != 0 || ep and 15 == 0 || attr and 3 != 1) a.unsupported=true
                    else if (ep and 0x80 == 0 && attr and 0x30 == 0) {
                        if (a.endpoint != 0) return bad("duplicate OUT")
                        a.endpoint=ep; a.payload=payload; a.interval=u(offset+6); a.sync=(attr shr 2) and 3; a.syncAddress=u(offset+8)
                    } else if (ep and 0x80 != 0 && attr and 0x30 == 0x10 && payload==3 && u(offset+6)==1 && u(offset+8)==0) {
                        if (a.feedback != null) return bad("duplicate feedback")
                        a.feedback=ep
                    } else a.unsupported=true
                    a.lastEndpoint=ep
                }
                0x25 -> c?.let { a ->
                    if (len < 3) return bad("class endpoint")
                    if (a.lastEndpoint == a.endpoint && a.endpoint != 0 && u(offset+2)==1) {
                        if (len != 7 || a.seenCsOut) return bad("OUT control descriptor")
                        a.seenCsOut=true; a.samplingControl=u(offset+3) and 1 != 0
                    }
                }
            }
            offset += len
        }
        if (ac && acHeader && offset != acEnd) return bad("AC descriptor extent")
        if (!acHeader || config==0) return bad("no UAC1 AC header")
        val result=candidates.mapNotNull { a ->
            val rates=a.rates ?: return@mapNotNull null
            if (a.unsupported || !a.pcm || !a.general || a.number !in collection || a.number !in zero ||
                terminals[a.terminal]!=a.channels || a.channels !in 1..8 || a.subslot !in 2..4 || a.bits != a.subslot*8 ||
                a.endpoint !in 1..15 || a.payload !in 1..1023 || a.interval!=1 || a.endpoints!=a.count || !a.seenCsOut ||
                (!a.samplingControl && (rates.continuous != null || rates.discrete.size != 1))) return@mapNotNull null
            if (a.sync==1) {
                if (a.feedback==null || a.syncAddress!=a.feedback || a.count!=2) return@mapNotNull null
            } else if (a.sync !in 2..3 || a.feedback!=null || a.syncAddress!=0 || a.count!=1) return@mapNotNull null
            val feature = features.entries.singleOrNull { it.value.source==a.terminal && it.value.channels==a.channels }
            // Require an isolated, linear USB Input -> Feature Unit -> physical Output chain.
            // Never send controls for another stream, mixer, selector, or ambiguous branch.
            val master = if (!unsupportedControlGraph && feature!=null && (feature.value.volume || feature.value.stereoVolume) &&
                features.size==1 && terminals.size==1 && outputs.size==1 &&
                outputs.values.single().let { it.physical && it.source==feature.key })
                Wave2Uac2MasterVolumeTarget(requireNotNull(acNumber),feature.key,feature.value.mute,UacSpecVersion.UAC1, stereoChannels = !feature.value.volume) else null
            Alternate(config,a.number,a.alt,a.endpoint,a.payload,a.interval,a.sync,a.feedback,a.channels,a.subslot,a.bits,rates,a.samplingControl,master)
        }
        return Result(true,result.toList(),null)
    }
}

/** UAC1 EP_RECIPIENT sampling frequency (24-bit LE); no UAC2 GET_RANGE. */
object Wave2Uac1EndpointClock {
    fun configure(port: Wave2Uac2ControlPort, alternate: Wave2Uac1Topology.Alternate,
        hz: Int, authorized: () -> Boolean): Boolean {
        if (!alternate.samplingFrequencyControl || !alternate.rates.supports(hz) || alternate.endpoint !in 1..15) return false
        fun transfer(type: Int, request: Int, data: ByteArray): Boolean =
            authorized() && port.transfer(type,request,0x0100,alternate.endpoint,data,500)==3 && authorized()
        fun read(): Int? {
            val b=ByteArray(3)
            if (!transfer(0xA2,0x81,b)) return null
            return (b[0].toInt() and 255) or ((b[1].toInt() and 255) shl 8) or ((b[2].toInt() and 255) shl 16)
        }
        return try {
            val old=read() ?: return false
            if (!alternate.rates.supports(old)) return false
            if (old==hz) return true
            transfer(0x22,0x01,ByteArray(3){ (hz ushr (8*it)).toByte() }) && read()==hz
        } catch (_: Exception) { false }
    }
}
