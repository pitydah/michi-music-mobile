package org.michimusic.player.wave2

private var n = 0
private fun checkCase(label: String, value: Boolean) {
    if (!value) error("USB_EXCLUSIVE_TEST_FAIL: $label")
    n++
}
private fun desc(vararg bytes: Int) = bytes.map { it.toByte() }.toByteArray()
private fun concatenated(vararg entries: ByteArray) = entries.fold(byteArrayOf()) { a, b -> a + b }
private fun fixture(
    clockId: Int = 4, terminalId: Int = 3, channels: Int = 2,
    subslot: Int = 3, bits: Int = 24, packetRaw: Int = 768,
    bInterval: Int = 1, alt: Int = 1, endpointDirection: Int = 1, endpointAttributes: Int = 9,
): ByteArray = concatenated(
    desc(9, 2, 0, 0, 2, 1, 0, 0x80, 50),
    desc(9, 4, 0, 0, 0, 1, 1, 0x20, 0),
    desc(9, 0x24, 1, 0, 2, 0, 0, 0, 0),
    desc(8, 0x24, 0x0a, clockId, 1, 3, 0, 0),
    desc(17, 0x24, 2, terminalId, 1, 1, 0, clockId, channels, 3, 0, 0, 0, 0, 0, 0, 0),
    desc(9, 4, 1, alt, 1, 1, 2, 0x20, 0),
    desc(16, 0x24, 1, terminalId, 0, 1, 1, 0, 0, 0, channels, 3, 0, 0, 0, 0),
    desc(6, 0x24, 2, 1, subslot, bits),
    desc(7, 5, endpointDirection, endpointAttributes, packetRaw and 255, packetRaw shr 8, bInterval),
)

private class FakeControl : Wave2Uac2ControlPort {
    var mute = 0
    var muteWrites = 0
    var muteMismatch = false
    var afterMuteWrite: () -> Unit = {}
    var volume = -20 * 256
    var volumeWrites = 0
    var afterVolumeRead: () -> Unit = {}
    var volumeMismatch = false
    var volumeRangeCount = 1
    var afterVolumeWrite: () -> Unit = {}
    var current = 44_100
    var count = 1
    var minRate = 44_100
    var maxRate = 96_000
    var step = 100
    var failCount = false
    var failFull = false
    var failRead = false
    var failSet = false
    var mismatchReadback = false
    var readbackCalls = 0
    var setCalls = 0
    var lastType = 0
    var lastIndex = 0
    private fun write32(out: ByteArray, offset: Int, num: Int) {
        for (i in 0..3) out[offset + i] = (num ushr (8 * i)).toByte()
    }
    override fun transfer(requestType: Int, request: Int, value: Int, index: Int,
                          buffer: ByteArray, timeoutMs: Int): Int {
        lastType = requestType
        lastIndex = index
        if (value == 0x100 && index == 0x500) {
            check(buffer.size == 1 && timeoutMs == 500 && request == 1)
            if (requestType == 0xA1) { buffer[0] = mute.toByte(); return 1 }
            if (requestType == 0x21) {
                muteWrites++
                if (!muteMismatch) mute = buffer[0].toInt()
                afterMuteWrite()
                return 1
            }
            return -1
        }
        if (value == 0x200) {
            check(index == 0x500 && timeoutMs == 500)
            fun put16(offset: Int, value: Int) { buffer[offset] = value.toByte(); buffer[offset+1] = (value shr 8).toByte() }
            if (requestType == 0xA1 && request == 2) {
                put16(0, volumeRangeCount)
                if (buffer.size == 8) { put16(2, -16000); put16(4, 1536); put16(6, 128) }
                return buffer.size
            }
            if (requestType == 0xA1 && request == 1) { put16(0, volume); afterVolumeRead(); return 2 }
            if (requestType == 0x21 && request == 1) {
                volumeWrites++
                if (!volumeMismatch) volume = ((buffer[0].toInt() and 255) or (buffer[1].toInt() shl 8)).toShort().toInt()
                afterVolumeWrite()
                return 2
            }
            return -1
        }
        if (timeoutMs != 500 || value != 0x100) error("wrong UAC clock control request")
        if (requestType == 0xA1 && request == 2) {
            if (buffer.size == 2) {
                if (failCount) return -1
                buffer[0] = count.toByte(); buffer[1] = 0
                return 2
            }
            if (failFull) return -1
            buffer[0] = count.toByte(); buffer[1] = 0
            if (buffer.size >= 14) {
                write32(buffer, 2, minRate)
                write32(buffer, 6, maxRate)
                write32(buffer, 10, step)
            }
            return buffer.size
        }
        if (requestType == 0xA1 && request == 1) {
            if (failRead) return -1
            readbackCalls++
            write32(buffer, 0, if (mismatchReadback && readbackCalls > 1) 44_100 else current)
            return 4
        }
        if (requestType == 0x21 && request == 1) {
            setCalls++
            if (failSet) return -1
            current = (0..3).fold(0) { a,i -> a or ((buffer[i].toInt() and 255) shl (8*i)) }
            return 4
        }
        return -1
    }
}

private class FakeHost : Wave2UsbExclusiveHostPort {
    var pair: Wave2UsbImplicitCadenceSpec? = null
    override fun claimedImplicitCadence() = pair
    var permission = true
    var connected = true
    var acquired = 0
    var released = 0
    var permitClaim = true
    var cleanupFailed = false
    val controlFake = FakeControl()
    override fun hasPermission(deviceKey: String) = permission && deviceKey == "usb:1"
    override fun attached(deviceKey: String) = connected && deviceKey == "usb:1"
    override fun claim(deviceKey: String, configuration: Int, interfaceNumber: Int,
        alternate: Int, endpointAddress: Int): Boolean {
        if (!permitClaim || !permission || !connected || deviceKey != "usb:1" ||
            configuration != 1 || interfaceNumber != 1 || alternate != 1 || endpointAddress != 1) return false
        acquired++
        return true
    }
    var generation = 1L
    override fun claimGeneration(): Long = generation
    override fun control(): Wave2Uac2ControlPort = controlFake
    override fun release() { released++ }
    override fun cleanupOutstanding() = cleanupFailed
}
private class FakeIso : Wave2UsbIsoTransportPort {
    override var nativeIsoAvailable = true
    override val supportsExplicitFeedback = false
    override val supportsFixedRateScheduling = true // deterministic host simulation only
    override fun observedServiceIntervalMicros(interfaceNumber: Int, alternate: Int,
        endpointAddress: Int, intervalExponent: Int): Int? =
        if (interfaceNumber==1 && alternate==1 && endpointAddress==1 && intervalExponent==1) 1000 else null
    var beginCalls = 0
    var stopped = 0
    var submitted = 0
    var beginAllowed = true
    var submitAllowed = true
    override fun begin(deviceKey: String, endpointAddress: Int, maxPayload: Int,
        intervalMicros: Int, sampleRateHz: Int, channels: Int, subslotBytes: Int): Boolean {
        beginCalls++
        return beginAllowed && deviceKey == "usb:1" && endpointAddress == 1 &&
            maxPayload == 768 && sampleRateHz == 48_000 && channels == 2 && subslotBytes == 3
    }
    override fun submit(pcmBytes: ByteArray, offset: Int, count: Int): Boolean {
        submitted++
        return submitAllowed && offset >= 0 && count >= 0 && offset + count <= pcmBytes.size
    }
    override fun stop() { stopped++ }
}

private fun req(epoch: Long = 2, hz: Int = 48_000, bits: Int = 24, interval: Int = 1000) =
    Wave2UsbExclusiveRequest("usb:1", epoch, true, true, hz, 2, 3, bits, interval)

fun main() {
    val topology = Wave2Uac2Topology.inspect(fixture())
    checkCase("valid topology", topology.valid && topology.declaredUac2)
    checkCase("single alternate", topology.alternates.size == 1)
    checkCase("control iface", topology.controlInterfaceNumber == 0)
    checkCase("clock id", topology.alternates.single().clockSourceId == 4)
    checkCase("channels", topology.alternates.single().channelCount == 2)
    checkCase("subslot/valid bits", topology.alternates.single().subslotBytes == 3 && topology.alternates.single().validBits == 24)
    checkCase("payload", topology.alternates.single().maxPayloadBytes == 768)
    checkCase("candidate not transport", !topology.isTransportReady)
    checkCase("clock read/write advertised", topology.clocks[4]?.frequencyControlReadable == true)
    checkCase("empty rejects", !Wave2Uac2Topology.inspect(byteArrayOf()).valid)
    checkCase("too many bytes", !Wave2Uac2Topology.inspect(ByteArray(65537)).valid)
    checkCase("truncated header", !Wave2Uac2Topology.inspect(byteArrayOf(9)).valid)
    checkCase("zero length", !Wave2Uac2Topology.inspect(desc(0, 4)).valid)
    checkCase("overshoot", !Wave2Uac2Topology.inspect(desc(9, 4, 0)).valid)
    checkCase("truncated endpoint", !Wave2Uac2Topology.inspect(fixture().dropLast(1).toByteArray()).valid)
    checkCase("no ISO OUT", Wave2Uac2Topology.inspect(fixture(endpointDirection = 0x81)).alternates.isEmpty())
    checkCase("missing clock", !Wave2Uac2Topology.inspect(fixture(clockId = 0)).valid)
    checkCase("PCM invalid channels", !Wave2Uac2Topology.inspect(fixture(channels = 0)).valid)
    checkCase("PCM invalid bits", !Wave2Uac2Topology.inspect(fixture(bits = 31)).valid)
    checkCase("PCM invalid slot", !Wave2Uac2Topology.inspect(fixture(subslot = 1)).valid)
    checkCase("ISO invalid interval", !Wave2Uac2Topology.inspect(fixture(bInterval = 0)).valid)
    checkCase("zero packet", !Wave2Uac2Topology.inspect(fixture(packetRaw = 0)).valid)
    checkCase("duplicate interface", !Wave2Uac2Topology.inspect(fixture() + fixture().copyOfRange(9+9+9+8+17, fixture().size)).valid)
    checkCase("multiple configurations fail closed", !Wave2Uac2Topology.inspect(fixture() + desc(9,2,0,0,2,2,0,0x80,50)).valid)
    checkCase("valid HS transactions", Wave2Uac2Topology.inspect(fixture(packetRaw = 0x0400 or (2 shl 11))).alternates.single().maxPayloadBytes == 3072)
    checkCase("HS 0x1320 is 2400 bytes", Wave2Uac2Topology.inspect(fixture(packetRaw=0x1320)).alternates.single().maxPayloadBytes==2400)
    checkCase("reserved bit 15 rejected", !Wave2Uac2Topology.inspect(fixture(packetRaw=0x8100)).valid)
    checkCase("unsupported ISO mult", !Wave2Uac2Topology.inspect(fixture(packetRaw = 0x0400 or (3 shl 11))).valid)

    val ctrl = FakeControl().apply { minRate = 48_000; maxRate = 48_000; step = 0 }
    val ranges = Wave2Uac2ClockControl.readRanges(ctrl, 4, 0)
    checkCase("clock fixed range", ranges is Wave2Uac2ClockControl.RangeResult.Available && ranges.ranges.single().supports(48_000))
    checkCase("fixed rate disallows 44.1", (ranges as Wave2Uac2ClockControl.RangeResult.Available).ranges.none { it.supports(44100) })
    checkCase("clock selector", ctrl.lastIndex == 0x400 && ctrl.lastType == 0xA1)
    checkCase("range count -1", Wave2Uac2ClockControl.readRanges(FakeControl().apply { count = 0 },4,0) is Wave2Uac2ClockControl.RangeResult.Rejected)
    checkCase("range count bounded", Wave2Uac2ClockControl.readRanges(FakeControl().apply { count = 33 },4,0) is Wave2Uac2ClockControl.RangeResult.Rejected)
    checkCase("unreadable count", Wave2Uac2ClockControl.readRanges(FakeControl().apply { failCount = true },4,0) is Wave2Uac2ClockControl.RangeResult.Rejected)
    checkCase("short range", Wave2Uac2ClockControl.readRanges(FakeControl().apply { failFull = true },4,0) is Wave2Uac2ClockControl.RangeResult.Rejected)
    checkCase("inverted range", Wave2Uac2ClockControl.readRanges(FakeControl().apply { minRate=96_000;maxRate=44_100 },4,0) is Wave2Uac2ClockControl.RangeResult.Rejected)
    checkCase("step must divide", Wave2Uac2ClockControl.readRanges(FakeControl().apply { minRate=48_000;maxRate=96_000;step=7 },4,0) is Wave2Uac2ClockControl.RangeResult.Rejected)
    checkCase("zero step requires fixed", Wave2Uac2ClockControl.readRanges(FakeControl().apply { step=0 },4,0) is Wave2Uac2ClockControl.RangeResult.Rejected)
    checkCase("GET_CUR", Wave2Uac2ClockControl.readCurrentRate(FakeControl(),4,0) == 44_100)
    checkCase("unreadable GET_CUR", Wave2Uac2ClockControl.readCurrentRate(FakeControl().apply { failRead = true },4,0) == null)
    checkCase("SET blocked unsupported rate", Wave2Uac2ClockControl.configure(FakeControl(), Wave2Uac2Topology.ClockSource(4,1,3),0,44_100,ranges.ranges) is Wave2Uac2ClockControl.ConfigureResult.Rejected)
    checkCase("SET blocked read-only", Wave2Uac2ClockControl.configure(FakeControl(), Wave2Uac2Topology.ClockSource(4,1,1),0,48_000,ranges.ranges) is Wave2Uac2ClockControl.ConfigureResult.Rejected)
    checkCase("SET_CUR plus readback", Wave2Uac2ClockControl.configure(ctrl,Wave2Uac2Topology.ClockSource(4,1,3),0,48_000,ranges.ranges) is Wave2Uac2ClockControl.ConfigureResult.ConfirmedReadback)
    checkCase("clock state advanced", ctrl.current == 48_000)
    checkCase("SET_CUR failure", Wave2Uac2ClockControl.configure(FakeControl().apply { failSet=true }, Wave2Uac2Topology.ClockSource(4,1,3),0,48_000,ranges.ranges) is Wave2Uac2ClockControl.ConfigureResult.Rejected)
    checkCase("readback mismatch rollback", FakeControl().apply { mismatchReadback=true }.let { f ->
        Wave2Uac2ClockControl.configure(f,Wave2Uac2Topology.ClockSource(4,1,3),0,48_000,ranges.ranges) is Wave2Uac2ClockControl.ConfigureResult.Rejected && f.current==44_100 })

    val pacer=Wave2UsbIsoPcmPacer(44_100,2,3,1000,768)
    checkCase("short buffer does not advance", pacer.next(5) == null && pacer.packetNumber==0L)
    var frames=0
    repeat(10) { frames += pacer.next(768)!!.frames }
    checkCase("44.1k fractional rate exact", frames==441)
    checkCase("44.1k packet count", pacer.packetNumber==10L)
    val micro = Wave2UsbIsoPcmPacer(44_100,2,3,125,768)
    var microFrames=0
    repeat(80) { microFrames += micro.next(768)!!.frames }
    checkCase("125us exact long-term", microFrames == 441)
    checkCase("96k exceeds 64bytes/1ms", runCatching { Wave2UsbIsoPcmPacer(96_000,2,3,1000,64) }.isFailure)
    checkCase("8ch 384k exceeds physical ISO", runCatching { Wave2UsbIsoPcmPacer(384_000,8,4,1000,3072) }.isFailure)
    checkCase("negative buffers ignored", Wave2UsbIsoPcmPacer(48000,2,2,1000,512).next(-1) == null)

    val noTransportHost=FakeHost()
    val noTransport = Wave2UsbExclusiveEngine(noTransportHost)
    checkCase("native absence rejected", noTransport.prepare(req(),topology).phase == Wave2UsbExclusivePhase.REJECTED)
    checkCase("native absence never claims", noTransportHost.acquired==0)
    val asyncOnlyHost = FakeHost()
    val asyncOnly = object : Wave2UsbIsoTransportPort by FakeIso() {
        override val supportsFixedRateScheduling = false
        override val supportsExplicitFeedback = true
    }
    val asyncOnlyEngine = Wave2UsbExclusiveEngine(asyncOnlyHost, asyncOnly)
    for (sync in listOf(0, 2, 3)) {
        val candidate = Wave2Uac2Topology.inspect(fixture(endpointAttributes = 1 or (sync shl 2)))
        checkCase("unsupported sync $sync cannot claim", asyncOnlyEngine.prepare(req(), candidate).phase == Wave2UsbExclusivePhase.REJECTED && asyncOnlyHost.acquired == 0)
    }
    val host=FakeHost().apply { controlFake.minRate=48_000;controlFake.maxRate=48_000;controlFake.step=0 }
    val iso=FakeIso()
    val engine=Wave2UsbExclusiveEngine(host,iso)
    checkCase("prepare successful simulated", engine.prepare(req(),topology).phase == Wave2UsbExclusivePhase.PREPARED)
    checkCase("host claim", host.acquired==1)
    checkCase("no bitperfect claim", !engine.state.bitPerfectVerified)
    checkCase("native began", iso.beginCalls==1)
    checkCase("stale queue write rejected", !engine.submit(ByteArray(768),0,768,"usb:1",3).accepted)
    checkCase("stale device write rejected", !engine.submit(ByteArray(768),0,768,"usb:2",2).accepted)
    checkCase("valid packet accepted by fake transport", engine.submit(ByteArray(768),0,768,"usb:1",2).accepted)
    checkCase("transport receipt bounded", engine.state.packetsAcceptedByTransport==1L)
    checkCase("invalid byte offset rejected", !engine.submit(ByteArray(768),800,1,"usb:1",2).accepted)
    checkCase("short frame never submitted", !engine.submit(ByteArray(1),0,1,"usb:1",2).accepted)
    checkCase("unaligned low-level input revokes",engine.state.phase==Wave2UsbExclusivePhase.REJECTED)
    checkCase("fresh lease for detach fixture",engine.prepare(req(),topology).phase==Wave2UsbExclusivePhase.PREPARED)
    host.connected = false
    checkCase("detach refuses PCM", !engine.submit(ByteArray(768),0,768,"usb:1",2).accepted)
    checkCase("detach closes", engine.state.phase==Wave2UsbExclusivePhase.REJECTED && host.released > 0)
    checkCase("detach no autoplay", !engine.state.bitPerfectVerified)
    host.connected=true
    checkCase("no local authority", engine.prepare(req().copy(localPlaybackAuthority=false),topology).phase == Wave2UsbExclusivePhase.REJECTED)
    checkCase("no consent", engine.prepare(req().copy(userConsented=false),topology).phase == Wave2UsbExclusivePhase.REJECTED)
    checkCase("no permission", host.let { it.permission=false; val result=engine.prepare(req(),topology); it.permission=true; result.phase==Wave2UsbExclusivePhase.REJECTED })
    checkCase("format wrong", engine.prepare(req(bits=16),topology).phase == Wave2UsbExclusivePhase.REJECTED)
    checkCase("bad interval", engine.prepare(req(interval=1),topology).phase == Wave2UsbExclusivePhase.REJECTED)
    checkCase("native interval not spoofable", engine.prepare(req(interval=125),topology).phase == Wave2UsbExclusivePhase.REJECTED)
    checkCase("asynchronous without feedback rejects", engine.prepare(req(),Wave2Uac2Topology.inspect(fixture(endpointAttributes=5))).phase==Wave2UsbExclusivePhase.REJECTED)
    checkCase("claim fails safely", host.let {it.permitClaim=false; val result=engine.prepare(req(),topology); it.permitClaim=true; result.phase==Wave2UsbExclusivePhase.REJECTED})
    checkCase("begin fails safely", iso.let {it.beginAllowed=false; val result=engine.prepare(req(),topology); it.beginAllowed=true; result.phase==Wave2UsbExclusivePhase.REJECTED})
    checkCase("second prepare", engine.prepare(req(epoch=5),topology).phase==Wave2UsbExclusivePhase.PREPARED)
    iso.submitAllowed=false
    checkCase("native packet rejection closes", !engine.submit(ByteArray(768),0,768,"usb:1",5).accepted && engine.state.phase==Wave2UsbExclusivePhase.REJECTED)
    iso.submitAllowed=true
    checkCase("prepare after failure", engine.prepare(req(epoch=6),topology).phase==Wave2UsbExclusivePhase.PREPARED)
    engine.onDetached("another:device")
    checkCase("different device detach ignored", engine.state.phase==Wave2UsbExclusivePhase.PREPARED)
    engine.onDetached("usb:1")
    checkCase("matching detach closes", engine.state.phase==Wave2UsbExclusivePhase.REJECTED)
    engine.shutdown()
    checkCase("shutdown idempotent", engine.state.phase==Wave2UsbExclusivePhase.CLOSED)
    host.cleanupFailed = true
    engine.shutdown()
    checkCase("unconfirmed cleanup published as FAILED", engine.state.phase == Wave2UsbExclusivePhase.FAILED)
    val claimsBefore = host.acquired
    checkCase("unconfirmed cleanup refuses next prepare", engine.prepare(req(),topology).phase == Wave2UsbExclusivePhase.FAILED && host.acquired == claimsBefore)
    val raw = fixture()
    val split = 9+9+9+8+17
    val feature = desc(18,0x24,6,5,3,15,0,0,0,0,0,0,0,0,0,0,0,0)
    val speaker = desc(12,0x24,3,6,1,3,0,5,4,0,0,0)
    fun topologyWith(feature: ByteArray, output: ByteArray = speaker) = Wave2Uac2Topology.inspect(
        raw.copyOfRange(0,split) + feature + output + raw.copyOfRange(split,raw.size))
    val volumeTopology = topologyWith(feature)
    checkCase("master volume direct topology", volumeTopology.valid && volumeTopology.masterVolumeByTerminal[3] == Wave2Uac2MasterVolumeTarget(0,5,true))
    checkCase("unrelated output cannot authorize volume", topologyWith(feature,speaker.copyOf().apply { this[7]=3 }).masterVolumeByTerminal.isEmpty())
    checkCase("read-only master cannot authorize volume", topologyWith(feature.copyOf().apply { this[5]=4 }).masterVolumeByTerminal.isEmpty())
    val stereoFeature = feature.copyOf().apply { this[5]=3; this[9]=12; this[13]=12 }
    val stereo = topologyWith(stereoFeature)
    checkCase("stereo feature accepted", stereo.masterVolumeByTerminal[3] == Wave2Uac2MasterVolumeTarget(0,5,true,stereoChannels=true))
    checkCase("one read-only channel rejected", topologyWith(stereoFeature.copyOf().apply { this[13]=4 }).masterVolumeByTerminal.isEmpty())
    checkCase("master gesture rejects stereo", Wave2Uac2MasterVolumeControl.setVolume(FakeControl(),stereo.masterVolumeByTerminal.getValue(3),-30.0,-20.0){true} is Wave2Uac2MasterVolumeControl.Result.Rejected)
    checkCase("duplicate entity rejects descriptor", !topologyWith(feature.copyOf().apply { this[3]=4 }).valid)
    checkCase("multi range rejected", Wave2UacVolumeCodec.parseUac2VolumeRange(byteArrayOf(2,0,0,0,0,0,1,0)) == null)
    val offGrid = UacVolumeRange(-1000,1000,300)
    checkCase("ceiling does not create off-grid control", Wave2UacVolumeCodec.quantizeDbToRaw(0.0,offGrid,-0.1) == -100)
    checkCase("volume rounds down not nearest", Wave2UacVolumeCodec.quantizeDbToRaw(-0.1,UacVolumeRange(-2560,0,256)) == -256)
    checkCase("below hardware min rejects", runCatching { Wave2UacVolumeCodec.quantizeDbToRaw(-20.0,UacVolumeRange(-2560,0,256)) }.isFailure)
    checkCase("positive hardware minimum rejects", runCatching { Wave2UacVolumeCodec.quantizeDbToRaw(0.0,UacVolumeRange(1,1000,1)) }.isFailure)
    checkCase("nonfinite volume rejects", runCatching { Wave2UacVolumeCodec.quantizeDbToRaw(Double.NaN,offGrid) }.isFailure)
    val vh = FakeHost().apply { controlFake.minRate=48_000;controlFake.maxRate=48_000;controlFake.step=0 }
    val ve = Wave2UsbExclusiveEngine(vh,FakeIso())
    checkCase("volume session prepared", ve.prepare(req(),volumeTopology).phase == Wave2UsbExclusivePhase.PREPARED)
    checkCase("prepare never writes volume", vh.controlFake.volumeWrites == 0)
    checkCase("stale queue volume denied", ve.setMasterVolumeFromUserGesture("usb:1",3,-25.0,0.0){true} is Wave2Uac2MasterVolumeControl.Result.Rejected && vh.controlFake.volumeWrites == 0)
    checkCase("no user authority denied", ve.setMasterVolumeFromUserGesture("usb:1",2,-25.0,0.0){false} is Wave2Uac2MasterVolumeControl.Result.Rejected && vh.controlFake.volumeWrites == 0)
    checkCase("volume accepted only after readback", ve.setMasterVolumeFromUserGesture("usb:1",2,-25.0,0.0){true} == Wave2Uac2MasterVolumeControl.Result.Confirmed(-6400) && vh.controlFake.volumeWrites == 1)
    checkCase("same volume no repeat write", ve.setMasterVolumeFromUserGesture("usb:1",2,-25.0,0.0){true} == Wave2Uac2MasterVolumeControl.Result.Confirmed(-6400) && vh.controlFake.volumeWrites == 1)
    vh.controlFake.volumeRangeCount=2
    checkCase("ambiguous range no write", ve.setMasterVolumeFromUserGesture("usb:1",2,-24.0,0.0){true} is Wave2Uac2MasterVolumeControl.Result.Rejected && vh.controlFake.volumeWrites == 1)
    vh.controlFake.volumeRangeCount=1
    vh.controlFake.volume=-32768
    checkCase("volume does not unmute silence sentinel", ve.setMasterVolumeFromUserGesture("usb:1",2,-24.0,0.0){true} is Wave2Uac2MasterVolumeControl.Result.Rejected && vh.controlFake.volumeWrites == 1)
    vh.controlFake.volume=-6400
    vh.controlFake.volumeMismatch=true
    checkCase("readback mismatch shuts session", ve.setMasterVolumeFromUserGesture("usb:1",2,-24.0,0.0){true} is Wave2Uac2MasterVolumeControl.Result.Rejected && ve.state.phase == Wave2UsbExclusivePhase.REJECTED)
    vh.controlFake.volumeMismatch=false
    checkCase("new volume session", ve.prepare(req(epoch=4),volumeTopology).phase == Wave2UsbExclusivePhase.PREPARED)
    vh.controlFake.afterVolumeWrite={vh.generation++}
    checkCase("generation ABA during write shuts session", ve.setMasterVolumeFromUserGesture("usb:1",4,-23.0,0.0){true} is Wave2Uac2MasterVolumeControl.Result.Rejected && ve.state.phase == Wave2UsbExclusivePhase.REJECTED)
    run {
        val p = Wave2UsbExclusiveProfilePolicy
        val empty1 = Wave2Uac1Topology.Result(false, emptyList(), "not UAC1")
        val candidate = volumeTopology.alternates.single()
        val profiles = p.advertised(volumeTopology, empty1)
        checkCase("shared profile advertised", profiles.single().let { it.validBits == 24 && it.masterVolumeWritable && it.masterMuteWritable })
        checkCase("shared exact selector", p.selectUac2(volumeTopology, req()) == candidate)
        val ambiguous = volumeTopology.copy(alternates = listOf(candidate, candidate.copy(alternateSetting=2, endpointSyncType=0)))
        checkCase("unsupported sibling not silently filtered", p.selectUac2(ambiguous, req()) == null && p.advertised(ambiguous, empty1).isEmpty())
        checkCase("insufficient wire budget", p.selectUac2(volumeTopology.copy(alternates=listOf(candidate.copy(maxPayloadBytes=1))), req()) == null)
        checkCase("unreadable clock rejected", p.selectUac2(volumeTopology.copy(clocks=volumeTopology.clocks.mapValues { it.value.copy(controls=0) }), req()) == null)
        checkCase("wrong resolution rejected", p.selectUac2(volumeTopology, req(bits=32)) == null)
        val h = FakeHost().apply { controlFake.minRate=48_000;controlFake.maxRate=48_000;controlFake.step=0 }
        val e = Wave2UsbExclusiveEngine(h, FakeIso())
        fun open() = e.prepare(req(), volumeTopology).phase == Wave2UsbExclusivePhase.PREPARED
        checkCase("startup prepared", open())
        checkCase("lower only", e.confirmStartupAttenuation("usb:1", 2, -30.1) { true } && h.controlFake.volume == -7808 && h.controlFake.volumeWrites == 1)
        checkCase("quieter preserved", e.confirmStartupAttenuation("usb:1", 2, -10.0) { true } && h.controlFake.volume == -7808 && h.controlFake.volumeWrites == 1)
        checkCase("temporary mute restored only once", h.controlFake.muteWrites == 2 && h.controlFake.mute == 0)
        checkCase("stale authorization closes", !e.confirmStartupAttenuation("usb:1", 2, -30.0) { false } && e.state.phase == Wave2UsbExclusivePhase.REJECTED)
        checkCase("reopen for sentinel", open()); h.controlFake.volume=-32768
        checkCase("sentinel preserved without write", e.confirmStartupAttenuation("usb:1",2,-30.0){true} && h.controlFake.volumeWrites == 1)
        checkCase("reopen off grid", open()); h.controlFake.volume=-5121
        checkCase("off grid readback rejects", !e.confirmStartupAttenuation("usb:1",2,-30.0){true})
        checkCase("reopen concurrent change", open()); h.controlFake.volume=-5120
        h.controlFake.afterVolumeRead={h.controlFake.volume=-10240}
        val beforeRace=h.controlFake.volumeWrites
        checkCase("changed register before SET_CUR rejects without write", !e.confirmStartupAttenuation("usb:1",2,-30.0){true} && h.controlFake.volumeWrites==beforeRace)
        h.controlFake.afterVolumeRead={}
        checkCase("reopen mismatch", open()); h.controlFake.volume=-5120;h.controlFake.volumeMismatch=true
        checkCase("mismatched write closes", !e.confirmStartupAttenuation("usb:1",2,-30.0){true} && e.state.phase == Wave2UsbExclusivePhase.REJECTED)
        h.controlFake.volumeMismatch=false
        checkCase("reopen below minimum", open());
        checkCase("no representable attenuation rejects", !e.confirmStartupAttenuation("usb:1",2,-100.0){true})
        checkCase("reopen generation", open()); h.controlFake.afterVolumeWrite={h.generation++}
        checkCase("generation lost closes", !e.confirmStartupAttenuation("usb:1",2,-30.0){true} && e.state.phase == Wave2UsbExclusivePhase.REJECTED)
        h.controlFake.afterVolumeWrite={}
        checkCase("without feature prepares original lab", e.prepare(req(),topology).phase == Wave2UsbExclusivePhase.PREPARED)
        checkCase("without feature cannot authorize startup", !e.confirmStartupAttenuation("usb:1",2,-30.0){true})
    }
    val mh = FakeHost().apply { controlFake.minRate=48_000;controlFake.maxRate=48_000;controlFake.step=0 }
    val me = Wave2UsbExclusiveEngine(mh, FakeIso())
    checkCase("mute session prepared", me.prepare(req(),volumeTopology).phase == Wave2UsbExclusivePhase.PREPARED)
    checkCase("prepare never writes mute", mh.controlFake.muteWrites == 0)
    checkCase("stale mute request denied", me.setMasterMuteFromUserGesture("usb:1",3,true,0.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected && mh.controlFake.muteWrites == 0)
    checkCase("unauthorized mute denied", me.setMasterMuteFromUserGesture("usb:1",2,true,0.0){false} is Wave2Uac2MasterMuteControl.Result.Rejected && mh.controlFake.muteWrites == 0)
    checkCase("mute confirmed", me.setMasterMuteFromUserGesture("usb:1",2,true,-6.0){true} == Wave2Uac2MasterMuteControl.Result.Confirmed(true) && mh.controlFake.muteWrites == 1)
    checkCase("redundant mute no write", me.setMasterMuteFromUserGesture("usb:1",2,true,-6.0){true} == Wave2Uac2MasterMuteControl.Result.Confirmed(true) && mh.controlFake.muteWrites == 1)
    mh.controlFake.volume=0
    checkCase("unsafe unmute denied", me.setMasterMuteFromUserGesture("usb:1",2,false,-6.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected && mh.controlFake.muteWrites == 1)
    mh.controlFake.volume=-32768
    checkCase("silent volume unmute denied", me.setMasterMuteFromUserGesture("usb:1",2,false,-6.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected && mh.controlFake.muteWrites == 1)
    mh.controlFake.volume=-20*256
    checkCase("safe unmute confirmed", me.setMasterMuteFromUserGesture("usb:1",2,false,-6.0){true} == Wave2Uac2MasterMuteControl.Result.Confirmed(false) && mh.controlFake.muteWrites == 2)
    mh.controlFake.mute=2
    checkCase("invalid mute byte denied", me.setMasterMuteFromUserGesture("usb:1",2,true,-6.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected && mh.controlFake.muteWrites == 2)
    mh.controlFake.mute=0;mh.controlFake.muteMismatch=true
    checkCase("uncertain mute write closes session", me.setMasterMuteFromUserGesture("usb:1",2,true,-6.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected && me.state.phase == Wave2UsbExclusivePhase.REJECTED)
    mh.controlFake.muteMismatch=false
    checkCase("new mute generation", me.prepare(req(epoch=5),volumeTopology).phase == Wave2UsbExclusivePhase.PREPARED)
    mh.controlFake.afterMuteWrite={mh.generation++}
    checkCase("generation change closes mute session", me.setMasterMuteFromUserGesture("usb:1",5,true,-6.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected && me.state.phase == Wave2UsbExclusivePhase.REJECTED)
    val ro=FakeControl()
    checkCase("read-only mute rejected", Wave2Uac2MasterMuteControl.setMute(ro,Wave2Uac2MasterVolumeTarget(0,5,false),true,0.0){true} is Wave2Uac2MasterMuteControl.Result.Rejected && ro.muteWrites==0)
    run {
        fun implicitFixture(inputAttr:Int=0x25, inputClock:Int=4, inputInterval:Int=1, ambiguous:Boolean=false):ByteArray {
            val f=fixture(endpointAttributes=5)
            val pos=9+9+9+8+17
            val terminal=desc(12,0x24,3,9,1,1,0,8,inputClock,0,0,0)
            fun capture(iface:Int, ep:Int)=concatenated(desc(9,4,iface,1,1,1,2,32,0),
                desc(16,36,1,9,0,1,1,0,0,0,2,3,0,0,0,0),desc(6,36,2,1,2,16),desc(7,5,ep,inputAttr,0,1,inputInterval))
            return f.copyOfRange(0,pos)+terminal+f.copyOfRange(pos,f.size)+capture(2,0x82)+
                (if(ambiguous) capture(3,0x83) else byteArrayOf())
        }
        val topo=Wave2Uac2Topology.inspect(implicitFixture())
        val inAlt=topo.alternates.single().implicitFeedback
        checkCase("unique implicit IN parsed",topo.valid && inAlt?.endpointAddress==0x82 && inAlt.bytesPerPcmFrame==4 && inAlt.interfaceNumber==2)
        for ((label,raw) in listOf("ordinary capture" to implicitFixture(inputAttr=5),
            "foreign clock" to implicitFixture(inputClock=7), "foreign interval" to implicitFixture(inputInterval=2),
            "ambiguous IN" to implicitFixture(ambiguous=true))) {
            val parsed=Wave2Uac2Topology.inspect(raw)
            checkCase("no pair: $label",parsed.alternates.singleOrNull()?.implicitFeedback==null)
        }
        val hh=FakeHost().apply { controlFake.minRate=48_000;controlFake.maxRate=48_000;controlFake.step=0 }
        val spec=Wave2UsbImplicitCadenceSpec(2,0x82,256,4,48000,1000)
        var arms=0; var seals=0; var offered=intArrayOf(); var accepted=false; var submitted=intArrayOf()
        val ii=object:Wave2UsbIsoTransportPort by FakeIso() {
            override val supportsImplicitFeedback=true
            override val packetsPerUrb=2
            override fun configureImplicitFeedback(spec:Wave2UsbImplicitCadenceSpec):Boolean { arms++;return spec==hh.pair }
            override fun previewImplicitCadence()=offered.copyOf()
            override fun sealImplicitInput():Boolean { seals++;return true }
            override fun submitBatchWithResult(pcm:ByteArray, offset:Int,lengths:IntArray,terminal:Boolean):Wave2UsbIsoSubmitResult {
                submitted=lengths.copyOf()
                return if(accepted) Wave2UsbIsoSubmitResult.ACCEPTED else Wave2UsbIsoSubmitResult.BACKPRESSURE
            }
        }
        val ee=Wave2UsbExclusiveEngine(hh,ii)
        checkCase("engine refuses pair without live claim",ee.prepare(req(),topo).phase==Wave2UsbExclusivePhase.REJECTED && arms==0)
        hh.pair=spec
        checkCase("implicit prepare without IN arm",ee.prepare(req(),topo).phase==Wave2UsbExclusivePhase.PREPARED && arms==0)
        checkCase("first write arms but no nominal cadence",!ee.submit(ByteArray(600),0,600,"usb:1",2).accepted && arms==1)
        offered=intArrayOf(288,294)
        checkCase("short ordinary input does not consume cadence",!ee.submit(ByteArray(282),0,282,"usb:1",2).accepted && submitted.isEmpty())
        checkCase("implicit backpressure",!ee.submit(ByteArray(600),0,600,"usb:1",2).accepted && submitted.contentEquals(offered) && ee.state.packetsAcceptedByTransport==0L)
        accepted=true
        val good=ee.submit(ByteArray(600),0,600,"usb:1",2)
        checkCase("retry uses exact IN cadence",good.accepted && good.bytesConsumed==582 && ee.state.packetsAcceptedByTransport==2L && arms==1)
        checkCase("seal stops cadence input",ee.sealPcmInput("usb:1",2) && seals==1)
        checkCase("sealed input cannot accept more",!ee.submit(ByteArray(600),0,600,"usb:1",2).accepted)
        ee.shutdown()
        checkCase("implicit lease can prepare again",ee.prepare(req(),topo).phase==Wave2UsbExclusivePhase.PREPARED)
        hh.pair=null
        checkCase("lost second claim revokes",!ee.submit(ByteArray(600),0,600,"usb:1",2).accepted && ee.state.phase==Wave2UsbExclusivePhase.REJECTED)
    }
    testStartupVolume()
    println("MEGA_WAVE_USB_EXCLUSIVE_OFFLINE_JVM=$n/$n" )
}

private fun testStartupVolume() {
    val l = UacVolumeRange(-10000, 0, 128)
    val r = UacVolumeRange(-10064, 0, 192)
    val target = Wave2Uac2MasterVolumeTarget(0,5,true,stereoChannels=true)
    class StereoPort(val spec: UacSpecVersion, val ranges: List<UacVolumeRange> = listOf(l,r)) : Wave2Uac2ControlPort {
        val raws = ranges.map { it.minRawQ88 + 20 * it.resRawQ88 }.toMutableList()
        var muted = false; var permitted = true; var failAt = -1; var calls = 0
        var mismatchChannel = -1; var invalidMute = false; var changedOnRestore = false
        var revokeAfterWrite = false
        val writes = mutableListOf<Pair<Int,Int>>()
        override fun transfer(requestType:Int,request:Int,value:Int,index:Int,buffer:ByteArray,timeoutMs:Int):Int {
            check(index==0x500 && timeoutMs==500)
            if (++calls==failAt) return -1
            val read=requestType==0xA1
            fun put(off:Int,v:Int){buffer[off]=v.toByte();buffer[off+1]=(v shr 8).toByte()}
            if(value==0x100){
                if(read) { buffer[0]=if(invalidMute) 2 else if(muted) 1 else 0;return 1 }
                muted=buffer[0].toInt()==1;writes+=value to buffer[0].toInt()
                if (!muted && changedOnRestore) raws[1] += ranges[1].resRawQ88
                return 1
            }
            val ch=(value and 255)-1;check(ch in 0..1)
            val rr=ranges[ch]
            if(!read){
                val raw=((buffer[0].toInt() and 255) or (buffer[1].toInt() shl 8)).toShort().toInt()
                check(raw<=raws[ch]);writes+=value to raw
                if(ch!=mismatchChannel) raws[ch]=raw
                if(revokeAfterWrite) permitted=false
                return 2
            }
            when(request){
                0x81,1 -> put(0,raws[ch])
                0x82 -> put(0,rr.minRawQ88)
                0x83 -> put(0,rr.maxRawQ88)
                0x84 -> put(0,rr.resRawQ88)
                2 -> {put(0,1);if(buffer.size==8){put(2,rr.minRawQ88);put(4,rr.maxRawQ88);put(6,rr.resRawQ88)}}
                else -> error("request")
            }
            return buffer.size
        }
        fun prepare(ceiling:Double=-38.0, t:Wave2Uac2MasterVolumeTarget=target.copy(specVersion=spec)) =
            Wave2UacStartupVolume.prepare(this,t,ceiling){permitted}
    }
    val rr=listOf(l,r);val ceiling=-6000
    val oracle=(ceiling downTo -10000).firstOrNull { v -> rr.all { v in it.minRawQ88..it.maxRawQ88 && (v-it.minRawQ88)%it.resRawQ88==0 } }
    checkCase("exact shared grid", Wave2UacStartupVolume.commonStep(rr,ceiling)==oracle && oracle!=null)
    checkCase("disjoint origins rejected", Wave2UacStartupVolume.commonStep(listOf(l,r.copy(minRawQ88=-10063)),ceiling)==null)
    checkCase("below both minima rejected", Wave2UacStartupVolume.commonStep(rr,-11000)==null)
    checkCase("invalid step rejected", Wave2UacStartupVolume.commonStep(listOf(l.copy(resRawQ88=0)),ceiling)==null)
    checkCase("positive ceiling rejected", Wave2UacStartupVolume.commonStep(rr,1)==null)
    val rand=java.util.Random(57)
    repeat(200){
        val a=UacVolumeRange(-1000-rand.nextInt(200),0,1+rand.nextInt(50));val b=UacVolumeRange(-1000-rand.nextInt(200),0,1+rand.nextInt(50))
        val cap=-rand.nextInt(1100)
        val expected=(cap downTo maxOf(a.minRawQ88,b.minRawQ88)).firstOrNull { (it-a.minRawQ88)%a.resRawQ88==0&&(it-b.minRawQ88)%b.resRawQ88==0 }
        checkCase("grid oracle $it", Wave2UacStartupVolume.commonStep(listOf(a,b),cap)==expected)
    }
    for(spec in UacSpecVersion.entries){
        val s=StereoPort(spec);val before=s.raws.toList()
        checkCase("$spec symmetric startup",s.prepare() && s.raws.distinct().size==1 && s.raws[0]<=before.min() && s.raws[0]<=-38*256)
        checkCase("$spec mute around channel writes",s.writes.map{it.first}==listOf(0x100,0x201,0x202,0x100)&&!s.muted)
        val calls=s.calls
        val prior=StereoPort(spec).apply{muted=true}
        checkCase("$spec existing mute preserved",prior.prepare()&&prior.muted&&prior.writes.none{it.first==0x100})
        val noMute=StereoPort(spec);checkCase("$spec stopped no mute",noMute.prepare(t=target.copy(specVersion=spec,writableMute=false))&&noMute.writes.none{it.first==0x100})
        val silence=StereoPort(spec).apply{raws[0]=-32768;raws[1]=-32768}
        checkCase("$spec silence preserved",silence.prepare()&&silence.writes.isEmpty())
        silence.raws[1]=-10064;checkCase("$spec mixed silence rejected",!silence.prepare()&&silence.writes.isEmpty())
        val bad=StereoPort(spec).apply{mismatchChannel=1};checkCase("$spec partial stereo failure leaves mute",!bad.prepare()&&bad.muted)
        val rev=StereoPort(spec).apply{revokeAfterWrite=true};checkCase("$spec revoke stops subsequent writes",!rev.prepare()&&rev.muted&&rev.writes.size==2)
        val invalid=StereoPort(spec).apply{invalidMute=true};checkCase("$spec invalid mute",!invalid.prepare()&&invalid.writes.isEmpty())
        val changed=StereoPort(spec).apply{changedOnRestore=true};checkCase("$spec post restore mismatch remutes",!changed.prepare()&&changed.muted)
        for(i in 1..calls){val f=StereoPort(spec).apply{failAt=i};checkCase("$spec fail transfer $i",!f.prepare())}
    }
}
