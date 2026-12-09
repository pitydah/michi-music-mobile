package org.michimusic.player.wave2

private fun check(ok: Boolean, name: String) { if (!ok) error("USB_R13_FEEDBACK_TEST_FAIL:$name"); Count.n++ }
private object Count { var n = 0 }
private fun feedback(seq: Long, raw: Long) = (seq shl 32) or (raw and 0xffffffffL)
private fun bytes(vararg b: Int) = b.map(Int::toByte).toByteArray()
private fun cat(vararg b: ByteArray) = b.fold(byteArrayOf()) { a, c -> a + c }
private fun fixtureFeedback(feedbackBytes: Int = 4, dataSyncAttr: Int = 5): ByteArray = cat(
    bytes(9,2,0,0,2,1,0,0x80,50),
    bytes(9,4,0,0,0,1,1,0x20,0),
    bytes(9,0x24,1,0,2,0,0,0,0),
    bytes(8,0x24,0x0a,4,1,3,0,0),
    bytes(17,0x24,2,3,1,1,0,4,2,3,0,0,0,0,0,0,0),
    bytes(9,4,1,1,2,1,2,0x20,0),
    bytes(16,0x24,1,3,0,1,1,0,0,0,2,3,0,0,0,0),
    bytes(6,0x24,2,1,3,24),
    bytes(7,5,1,dataSyncAttr,0,3,1),
    bytes(7,5,0x81,0x11,feedbackBytes,0,1),
)
private class FakeClock : Wave2Uac2ControlPort {
    override fun transfer(requestType: Int, request: Int, value: Int, index: Int,
                          buffer: ByteArray, timeoutMs: Int): Int {
        if (requestType!=0xa1 || value!=0x100 || index!=0x400) return -1
        fun w32(off: Int, v: Int) { repeat(4) { buffer[off+it] = (v ushr (8*it)).toByte() } }
        return when {
            request==2 && buffer.size==2 -> {buffer[0]=1;buffer[1]=0;2}
            request==2 && buffer.size==14 -> {buffer[0]=1; buffer[1]=0; w32(2,48000);w32(6,48000);w32(10,0);14}
            request==1 && buffer.size==4 -> {w32(0,48000);4}
            else -> -1
        }
    }
}
private class FeedbackHost : Wave2UsbExclusiveHostPort {
    val ctrl = FakeClock()
    var allowed = true
    var claims = 0
    var released = 0
    var correct = true
    override fun hasPermission(deviceKey: String)=allowed && deviceKey=="dac"
    override fun attached(deviceKey: String)=allowed && deviceKey=="dac"
    override fun claim(deviceKey: String, configuration: Int, interfaceNumber: Int,
        alternate: Int, endpointAddress: Int): Boolean { claims++;return allowed && endpointAddress==1 }
    override fun claimedFeedbackEndpointMatches(endpointIn: Int, wordBytes: Int) = correct && endpointIn==0x81 && wordBytes==4
    override fun control() = ctrl
    override fun release() { released++ }
}
private class FeedbackIso : Wave2UsbIsoTransportPort {
    override val nativeIsoAvailable = true
    override val supportsExplicitFeedback = true
    var word = 0L
    var arm = true
    var armed = 0
    var submitted = 0
    var acceptedBytes = 0
    var speed = 3
    var interval = 1000
    var batchLimit = 1
    var backpressure = false
    var lastBatch = intArrayOf()
    override val packetsPerUrb get() = batchLimit
    override val supportsFixedRateScheduling = true
    override fun submitBatchWithResult(pcm: ByteArray, offset: Int, lengths: IntArray, terminal: Boolean): Wave2UsbIsoSubmitResult {
        lastBatch=lengths.copyOf()
        if (backpressure) return Wave2UsbIsoSubmitResult.BACKPRESSURE
        return if (submit(pcm,offset,lengths.sum())) Wave2UsbIsoSubmitResult.ACCEPTED else Wave2UsbIsoSubmitResult.FATAL
    }
    override fun observedServiceIntervalMicros(interfaceNumber:Int,alternate:Int,endpointAddress:Int,
        intervalExponent:Int):Int? = interval
    override fun begin(deviceKey:String, endpointAddress:Int, maxPayload:Int, intervalMicros:Int,
        sampleRateHz:Int, channels:Int, subslotBytes:Int):Boolean = true
    override fun configureExplicitFeedback(endpointIn: Int, wordBytes: Int): Boolean {
        armed++;return arm && endpointIn==0x81 && wordBytes==4
    }
    override fun latestFeedbackWord():Long?=word.takeIf{it!=0L}
    override fun observedUsbSpeed()=speed
    override fun submit(pcmBytes:ByteArray,offset:Int,count:Int):Boolean {submitted++;acceptedBytes=count;return true}
    override fun completedPcmBytes() = 0L
    override fun stop() {}
}
fun main() {
    fun p(rate:Int=48000, speed:Int=3, bytes:Int=6, interval:Int=1000, cap:Int=768) =
        Wave2Uac2FeedbackPacer(rate,bytes,interval,cap,speed)
    val hs=p()
    check(hs.wordBytes==4,"HS word width")
    check(!hs.hasObservedFeedback,"no invented feedback")
    check(hs.next(768)==null,"no PCM before live feedback")
    check(!hs.observe(0),"zero feedback rejected")
    check(!hs.observe(feedback(1,0)),"zero raw rejected")
    check(!hs.observe(feedback(1,0x30000)),"clock too slow rejected")
    check(!hs.observe(feedback(1,0x70000)),"clock too fast rejected")
    check(hs.observe(feedback(1,0x60000)),"exact 48k 16.16 observation")
    check(!hs.observe(feedback(1,0x60000)),"duplicate observation")
    check(!hs.observe(feedback(0,0x60000)),"sequence zero")
    check(hs.hasObservedFeedback,"valid receipt")
    check(hs.next(10)==null && hs.packetNumber==0L,"short PCM does not advance")
    val accepted=hs.next(768)!!
    check(accepted.frames==48 && accepted.bytes==288 && accepted.number==0L,"exact HS feedback paced PCM")
    check(hs.packetNumber==1L,"count accepted packet")
    check(!hs.observe(feedback(0,0x60000)),"sequence rollback")
    check(hs.observe(feedback(2,0x60000)),"new receipt accepted")
    var sum=0
    repeat(20) {sum+=hs.next(768)!!.frames}
    check(sum==960,"consistent 16.16 pacing")
    val fsRaw=(44_100L*1000L*(1 shl 14)/1_000_000L)
    val fs=p(44100,2,4,1000,768)
    check(fs.wordBytes==3,"FS word width")
    check(fs.observe(feedback(1,fsRaw)),"10.14 FS feedback accepted")
    var total=0
    repeat(10) { total+=fs.next(768)!!.frames }
    check(total in 440..441,"44.1k fractional feedback accumulates")
    check(!fs.observe(feedback(2,0x1000000)),"non-24-bit FS feedback rejected")
    val half=p(48000,3,4,125,256)
    check(half.observe(feedback(1,0x60000)),"125us service observes 16.16")
    check(half.next(256)!!.frames==6,"microframe pacing")
    val narrow=p(48000,3,6,1000,200)
    check(narrow.observe(feedback(1,0x60000)),"narrow max payload feedback accepted")
    check(narrow.next(768)==null && narrow.packetNumber==0L,"overflow refuses packet")
    val age=p()
    check(age.observe(feedback(1,0x60000)),"stale setup")
    repeat(32){check(age.next(768)!=null,"fresh feedback during budget $it")}
    check(age.next(768)==null,"feedback expires after 32ms")
    check(age.observe(feedback(2,0x60000)),"new feedback resumes bounded pacing")
    check(age.next(768)!=null,"recovery after new clock sample")
    check(runCatching{p(speed=1)}.isFailure,"low speed forbidden")
    check(runCatching{p(speed=2,interval=500)}.isFailure,"invalid FS alignment forbidden")
    check(runCatching{p(cap=0)}.isFailure,"no endpoint payload")

    val t=Wave2Uac2Topology.inspect(fixtureFeedback())
    check(t.valid && t.alternates.size==1,"async topology valid")
    check(t.alternates.single().feedbackPacketBytes==4,"feedback packet width parsed")
    check(t.alternates.single().feedbackEndpointAddress==0x81,"IN endpoint parsed")
    check(!Wave2Uac2Topology.inspect(fixtureFeedback(feedbackBytes=2)).valid,"short IN packet rejected")
    check(!Wave2Uac2Topology.inspect(fixtureFeedback(feedbackBytes=5)).valid,"oversized IN packet rejected")
    val host=FeedbackHost()
    val iso=FeedbackIso()
    var now=0L
    val engine=Wave2UsbExclusiveEngine(host,iso) { now }
    val req=Wave2UsbExclusiveRequest("dac",42L,true,true,48000,2,3,24,1000)
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"async explicit-feedback alternate prepared")
    check(iso.armed==0,"no feedback during stopped preparation")
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted,"no PCM before observed feedback")
    check(iso.submitted==0 && iso.armed==1,"first PCM arms feedback without fabricated OUT")
    iso.word=feedback(1,0x60000)
    val result=engine.submit(ByteArray(768),0,768,"dac",42)
    check(result.accepted && result.bytesConsumed==288,"feedback-paced PCM accepted by transport")
    check(iso.submitted==1,"one native PCM submit")
    val exact=Wave2UsbPcmInputContract(48000,2,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
    check(engine.submitExactDecodedPcm(ByteArray(768),0,768,"dac",42,exact).accepted,
        "exact decoded PCM passes exclusive contract")
    check(!engine.submitExactDecodedPcm(ByteArray(768),0,768,"dac",43,exact).accepted,
        "stale decoded PCM lease rejected")
    check(!engine.submitExactDecodedPcm(ByteArray(768),1,767,"dac",42,exact).accepted,
        "unaligned PCM cannot cross USB sink")
    check(engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"unaligned PCM revokes session")
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"rearm after malformed PCM")
    check(!engine.submit(ByteArray(768),0,768,"dac",43).accepted,"queue epoch gate")
    check(!engine.submitExactDecodedPcm(ByteArray(768),0,768,"dac",42,
        exact.copy(processorCount=1)).accepted,"DSP-modified decoded PCM revokes session")
    check(engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"DSP mismatch fails closed")
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"re-arm after decoded contract failure")
    check(!engine.submit(ByteArray(768),0,768,"other",42).accepted,"device identity gate")
    host.allowed=false
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted,"detach invalidates")
    check(engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"revocation closes")
    host.allowed=true
    host.correct=false
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.REJECTED,"mismatched claimed endpoint blocked")
    host.correct=true
    iso.arm=false
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"feedback arm deferred")
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted && engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"unarmable feedback blocked on first PCM")
    iso.arm=true
    iso.speed=1
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.REJECTED,"unknown speed blocked")
    iso.speed=3
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"new explicit session can prepare")
    engine.shutdown()
    iso.word=0L; now=0L
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"deadline startup prepared")
    now=10_000_000_000L
    check(engine.completedPcmBytes("dac",42)==0L && engine.state.phase==Wave2UsbExclusivePhase.PREPARED,"long paused preparation remains live")
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted,"first PCM starts startup deadline")
    now=10_499_000_000L
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted && engine.state.phase==Wave2UsbExclusivePhase.PREPARED,"bounded startup waits")
    now=10_500_000_000L; iso.word=feedback(1,0x60000)
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted && engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"late feedback cannot resurrect startup")
    now=0L; iso.word=0L
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"fresh session")
    iso.word=feedback(1,0x60000)
    check(engine.submit(ByteArray(768),0,768,"dac",42).accepted,"valid feedback before timeout")
    now=33_000_000L
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted && engine.state.phase==Wave2UsbExclusivePhase.PREPARED,"stale feedback backpressure")
    now=250_000_000L; iso.word=feedback(2,0x60000)
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted && engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"late active feedback closes")
    now=0L; iso.word=0L
    check(engine.prepare(req,t).phase==Wave2UsbExclusivePhase.PREPARED,"poll timeout setup")
    check(!engine.submit(ByteArray(768),0,768,"dac",42).accepted,"poll fixture armed")
    now=500_000_000L
    check(engine.completedPcmBytes("dac",42)==null && engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"completion poll closes expired feedback")

    fun source(e: Wave2UsbPcmInputContract.Encoding, count:Int=0, speedNum:Int=1) =
        Wave2UsbPcmInputContract(48000,2,e,count,speedNum,1)
    check(Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED),req),"24-bit packed exact")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE),req),"no upscaling 16 to 24")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE),req),"no implicit 32 to 24")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.FLOAT_32_LE),req.copy(subslotBytes=4,validBits=32)),"no float conversion")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.UNKNOWN),req),"no unknown format")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,count=1),req),"DSP processed not bit-identical")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,speedNum=2),req),"speed-shifted PCM forbidden")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED).copy(sampleRateHz=44100),req),"no hidden SRC")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED).copy(channelCount=1),req),"no channel remix")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED),req.copy(localPlaybackAuthority=false)),"no remote owner")
    check(!Wave2UsbPcmDirectGate.matches(source(Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED),req.copy(userConsented=false)),"no consent")
    val batchFixed = Wave2UsbIsoPcmPacer(44100,2,2,125,256)
    val before = batchFixed.previewBatch(4096,8,false)
    check(before.size == 8 && before.sumOf { it.frames } == 44, "rational 8 interval preview")
    check(batchFixed.packetNumber == 0L && batchFixed.previewBatch(4096,8,false) == before,"batch backpressure preserves phase")
    check(before.all(batchFixed::commit) && batchFixed.packetNumber == 8L,"commit accepted intervals")
    val short = batchFixed.previewBatch(4,8,true)
    check(short.size == 1 && short[0].bytes >= 4,"terminal short preview")
    val batchAsync = p(48000,3,4,125,256)
    check(batchAsync.previewBatch(4096,8,false).isEmpty(),"async batch needs feedback")
    check(batchAsync.observe(feedback(1,0x60000)),"async batch feedback")
    val group = batchAsync.previewBatch(4096,8,false)
    check(group.size == 8 && group.sumOf { it.bytes } == 192 && batchAsync.packetNumber == 0L,"async eight packets no premature advance")
    check(group.all(batchAsync::commit) && batchAsync.packetNumber == 8L,"async commit after accepted group")
    run {
        val h2=FeedbackHost();val i2=FeedbackIso().apply { interval=125;batchLimit=8;word=feedback(1,0x60000) }
        val e2=Wave2UsbExclusiveEngine(h2,i2) { 0L }
        val r2=req.copy(serviceIntervalMicros=125)
        check(e2.prepare(r2,t).phase==Wave2UsbExclusivePhase.PREPARED,"async batch engine prepared")
        i2.backpressure=true
        check(!e2.submit(ByteArray(1020),0,1020,"dac",42).accepted && e2.state.packetsAcceptedByTransport==0L,"engine batch backpressure atomic")
        val saved=i2.lastBatch.copyOf();i2.backpressure=false
        val result2=e2.submit(ByteArray(1020),0,1020,"dac",42)
        check(result2.accepted && result2.bytesConsumed==288 && result2.packetNumber==0L && i2.lastBatch.contentEquals(saved),"engine retries same eight interval plan")
        check(e2.state.packetsAcceptedByTransport==8L,"engine counts service intervals not URBs")
        e2.shutdown()
        val fixed=t.copy(alternates=t.alternates.map { it.copy(endpointSyncType=2,feedbackEndpointAddress=null,feedbackPacketBytes=null) })
        check(e2.prepare(r2,fixed).phase==Wave2UsbExclusivePhase.PREPARED,"adaptive engine uses rational setup")
        val fixedResult=e2.submit(ByteArray(1020),0,1020,"dac",42)
        check(fixedResult.accepted && fixedResult.bytesConsumed==288 && e2.state.packetsAcceptedByTransport==8L,"adaptive engine submits 8 intervals")
        e2.shutdown()
    }
    run {
        var tick=100L
        val pacer=Wave2Uac2FeedbackPacer(48000,4,125,256,3) { tick }
        pacer.arm(); tick+=33_000_000L
        check(!pacer.observe(feedback(1,0x60000),100L),"delayed native submission timestamp not refreshed")
        check(pacer.observe(feedback(2,0x60000),tick),"fresh native timestamp accepted")
        val plan=pacer.previewBatch(4096,8,false)
        tick+=33_000_000L
        check(pacer.commitBatch(plan) && pacer.packetNumber==8L,"accepted batch commits even across freshness deadline")
        check(pacer.previewBatch(4096,8,false).isEmpty(),"no new batch from stale feedback")
    }
    println("MEGA_WAVE_R13_FEEDBACK_PCM_JVM=${Count.n}/${Count.n} PASS")
}
