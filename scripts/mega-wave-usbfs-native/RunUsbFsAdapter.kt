package org.michimusic.player.wave2

private class AuthorizedHost : Wave2UsbExclusiveHostPort {
    var pair: Wave2UsbImplicitCadenceSpec? = null
    override fun claimedImplicitCadence() = pair
    var permission = true
    var connected = true
    var file: Int? = 41
    var generation = 1L
    override fun claimGeneration() = generation
    override fun hasPermission(deviceKey: String) = permission && deviceKey == "usb:one"
    override fun attached(deviceKey: String) = connected && deviceKey == "usb:one"
    override fun claim(deviceKey: String, configuration: Int, interfaceNumber: Int,
        alternate: Int, endpointAddress: Int): Boolean = true
    override fun authorizedFileDescriptor(): Int? = file.takeIf { connected && permission }
    var streamingInterface: Int? = 2
    override fun claimedStreamingInterfaceNumber() = streamingInterface
    override fun control(): Wave2Uac2ControlPort? = null
    override fun release() {}
}
private class SimulatedUsbFs : Wave2UsbFsNativePort {
    var implicit = false
    var armCalls=0
    var cadence:IntArray?=intArrayOf()
    var onPreview:(()->Unit)?=null
    override val supportsImplicitFeedback get()=implicit
    override fun armImplicit(handle:Long,spec:Wave2UsbImplicitCadenceSpec,packets:Int,outFrameBytes:Int):Boolean { armCalls++; return implicit && packets==8 && outFrameBytes==4 }
    override fun implicitPreview(handle:Long,limit:Int):IntArray? { onPreview?.invoke(); return cadence }
    override fun sealImplicitInput(handle:Long)=implicit
    var receiptSupport = false
    var closeLedger: LongArray? = null
    override val supportsTerminalReceipt get() = receiptSupport
    override fun closeReceipt(handle: Long): LongArray? { close(handle); return closeLedger }
    var loaded = true
    var batch = false
    var batchStatus = 1
    var fixed = false
    var batchLengths: IntArray? = null
    var terminalBatch = false
    var frameContract = 0
    var sealCalls = 0
    override fun configureFrameBytes(handle:Long, bytes:Int):Boolean { frameContract=bytes; return true }
    override fun sealInput(handle:Long):Boolean { sealCalls++; return true }
    override fun feedbackObservation(handle:Long):LongArray? = longArrayOf(rawFeedback, 100L)
    var fixedConfig: List<Int>? = null
    override val supportsBatch get() = batch
    override val supportsFixedRate get() = fixed
    override fun configureFixedRate(handle: Long, rate: Int, interval: Int, frameBytes: Int): Boolean { fixedConfig=listOf(rate,interval,frameBytes); return fixed }
    override fun submitBatchStatus(handle: Long, pcm: ByteArray, offset: Int, lengths: IntArray, terminal: Boolean): Int { batchLengths=lengths.copyOf(); terminalBatch=terminal; return batchStatus }
    var speed = 3
    var offeredHandle = 77L
    var opened = 0
    var submitted = 0
    var closed = 0
    var submitOk = true
    var report: IntArray? = null
    var clock: LongArray? = null
    var onClock: (() -> Unit)? = null
    override fun clockSnapshot(handle: Long): LongArray? { onClock?.invoke(); return clock }
    override fun fault(handle: Long) = report
    var throwOnSubmit = false
    var rawFeedback = (1L shl 32) or 0x00060000L
    var feedbackArmed = 0
    var canArm = true
    var onOpen: (() -> Unit)? = null
    override val libraryLoaded get() = loaded
    override fun observedSpeed(authorizedFd: Int): Int = if (authorizedFd == 41) speed else 0
    override fun open(authorizedFd: Int, endpointOut: Int, maxPayloadBytes: Int, interfaceNumber: Int): Long {
        opened++
        if (authorizedFd != 41 || endpointOut != 1 || maxPayloadBytes != 256 || interfaceNumber != 2) return 0L
        onOpen?.invoke()
        return offeredHandle
    }
    override fun submit(handle: Long, pcm: ByteArray, offset: Int, count: Int): Boolean {
        if (throwOnSubmit) error("fake native fault")
        submitted++
        return handle == offeredHandle && offset + count <= pcm.size && submitOk
    }
    override fun close(handle: Long) { if (handle == offeredHandle) closed++ }
    override fun armFeedback(handle: Long, endpointIn: Int, wordBytes: Int): Boolean {
        feedbackArmed++
        return canArm && handle == offeredHandle && endpointIn == 0x81 && wordBytes == 4
    }
    override fun feedbackSnapshot(handle: Long): Long = if (handle == offeredHandle) rawFeedback else 0L
}
fun main() {
    var checks=0
    fun ok(title:String, value:Boolean) { if (!value) error("USBFS_PORT_FAIL:$title");checks++ }
    val timing=Wave2UsbFsTiming
    ok("FS 1ms", timing.serviceIntervalMicros(2,1)==1000)
    ok("FS two frames",timing.serviceIntervalMicros(2,2)==2000)
    ok("HS 125us",timing.serviceIntervalMicros(3,1)==125)
    ok("HS eight frames",timing.serviceIntervalMicros(3,4)==1000)
    ok("SS 125us",timing.serviceIntervalMicros(5,1)==125)
    ok("SS+ 125us",timing.serviceIntervalMicros(6,1)==125)
    ok("no low speed",timing.serviceIntervalMicros(1,1)==null)
    ok("no wireless speed",timing.serviceIntervalMicros(4,1)==null)
    ok("no unknown speed",timing.serviceIntervalMicros(0,1)==null)
    ok("reject exponent zero",timing.serviceIntervalMicros(3,0)==null)
    ok("reject exponent 17",timing.serviceIntervalMicros(3,17)==null)
    ok("reject interval too long",timing.serviceIntervalMicros(2,16)==null)
    val h=AuthorizedHost()
    val n=SimulatedUsbFs()
    val port=Wave2AndroidUsbIsoTransportPort(h,n)
    ok("native candidate available",port.nativeIsoAvailable)
    ok("native feedback mechanism available",port.supportsExplicitFeedback)
    ok("reported interval after claim",port.observedServiceIntervalMicros(2,1,1,4)==1000)
    ok("reject timing for foreign interface",port.observedServiceIntervalMicros(3,1,1,4)==null)
    ok("reject invalid endpoint",port.observedServiceIntervalMicros(2,1,129,1)==null)
    ok("reject wrong alternate",port.observedServiceIntervalMicros(2,0,1,1)==null)
    h.file=null
    ok("no speed without authorized fd",port.observedServiceIntervalMicros(2,1,1,4)==null)
    ok("no begin before claimed fd",!port.begin("usb:one",1,256,1000,44100,2,2))
    h.file=41
    ok("foreign key rejected",!port.begin("usb:other",1,256,1000,44100,2,2))
    h.streamingInterface=null
    ok("no native open without claimed interface",!port.begin("usb:one",1,256,1000,44100,2,2))
    h.streamingInterface=256
    ok("invalid interface rejected",!port.begin("usb:one",1,256,1000,44100,2,2))
    h.streamingInterface=2
    ok("native opens",port.begin("usb:one",1,256,1000,44100,2,2))
    ok("single active session",!port.begin("usb:one",1,256,1000,44100,2,2))
    ok("cannot query interval in active session",port.observedServiceIntervalMicros(2,1,1,4)==null)
    ok("feedback endpoint armed from claimed session",port.configureExplicitFeedback(0x81,4))
    ok("duplicate feedback arm forbidden",!port.configureExplicitFeedback(0x81,4))
    ok("feedback snapshot from native ring",port.latestFeedbackWord()==n.rawFeedback)
    ok("PCM accepted by native queue",port.submit(ByteArray(256),0,176))
    ok("one native submission",n.submitted==1)
    ok("wire frame contract installed",n.frameContract==4)
    ok("timestamped native feedback",port.latestFeedbackObservation { 200L } == (n.rawFeedback to 100L))
    ok("one-packet explicit EOS uses batch ABI",port.submitBatchWithResult(ByteArray(4),0,intArrayOf(4),true)==Wave2UsbIsoSubmitResult.ACCEPTED && n.terminalBatch)
    ok("empty EOS reaches native seal",port.sealInput() && n.sealCalls==1)
    ok("invalid buffer closes session",!port.submit(ByteArray(8),7,8))
    ok("native was closed",n.closed==1)
    ok("repeat stop no close",run { port.stop();n.closed==1 })
    ok("re-open after stop",port.begin("usb:one",1,256,1000,44100,2,2))
    h.permission=false
    ok("revocation prevents further PCM",!port.submit(ByteArray(256),0,176))
    ok("revocation releases native",n.closed==2)
    h.permission=true
    ok("can reconnect after authority",port.begin("usb:one",1,256,1000,44100,2,2))
    ok("wrong feedback word width rejected",!port.configureExplicitFeedback(0x81,3))
    ok("wrong feedback endpoint rejected",!port.configureExplicitFeedback(0x01,4))
    n.submitOk=false
    ok("native ioctl rejection propagated",!port.submit(ByteArray(256),0,176))
    ok("native submit failure closes",n.closed==3)
    n.submitOk=true
    ok("can re-open after transport error",port.begin("usb:one",1,256,1000,44100,2,2))
    n.throwOnSubmit=true
    ok("native throw caught",!port.submit(ByteArray(256),0,176))
    ok("native throw closes",n.closed==4)
    n.throwOnSubmit=false
    n.onOpen={h.connected=false}
    ok("disconnect during native open rejects",!port.begin("usb:one",1,256,1000,44100,2,2))
    ok("disconnect closes provisional handle",n.closed==5)
    h.connected=true;n.onOpen=null
    ok("reopen before interface change",port.begin("usb:one",1,256,1000,44100,2,2))
    h.streamingInterface=3
    ok("changed claimed interface revokes PCM",!port.submit(ByteArray(256),0,176) && n.closed==6)
    h.streamingInterface=2
    ok("reopen before fd change",port.begin("usb:one",1,256,1000,44100,2,2))
    h.file=42
    ok("changed fd revokes PCM",!port.submit(ByteArray(256),0,176) && n.closed==7)
    h.file=41
    ok("reopen before generation change",port.begin("usb:one",1,256,1000,44100,2,2))
    h.generation++
    ok("same fd and interface new generation revoke PCM",!port.submit(ByteArray(256),0,176) && n.closed==8)
    ok("open before terminal report",port.begin("usb:one",1,256,1000,44100,2,2))
    n.submitOk=false; n.report=intArrayOf(3,0,1,-71,0)
    ok("packet fault stops PCM",!port.submit(ByteArray(256),0,176))
    ok("terminal packet diagnostics survive native close",port.terminalFaultDetail()?.contains("packet=-71")==true)
    port.stop(); ok("idempotent stop retains fault",port.terminalFaultDetail()!=null)
    n.submitOk=true; n.report=null
    ok("new claim clears old fault",port.begin("usb:one",1,256,1000,44100,2,2) && port.terminalFaultDetail()==null)
    ok("arm feedback before failure",port.configureExplicitFeedback(0x81,4))
    n.rawFeedback=0L; n.report=intArrayOf(4,0,0,0,3)
    ok("failed feedback harvest is terminal",port.latestFeedbackWord()==null && port.terminalFaultDetail()?.contains("kind=4")==true)
    n.loaded=false
    ok("library absence is unavailable",!port.nativeIsoAvailable)
    ok("no transport when library missing",!port.begin("usb:one",1,256,1000,44100,2,2))
    run {
        val hh=AuthorizedHost(); val nn=SimulatedUsbFs(); val pp=Wave2AndroidUsbIsoTransportPort(hh,nn)
        ok("receipt session",pp.begin("usb:one",1,256,1000,44100,2,2))
        nn.clock=longArrayOf(176,0,0,1,10)
        ok("one native snapshot decoded",pp.clockReceipt()==Wave2UsbHostClockReceipt(176,0,0,1,10))
        nn.clock=longArrayOf(176,176,20,0,25)
        ok("reap snapshot forwarded",pp.clockReceipt()==Wave2UsbHostClockReceipt(176,176,20,0,25))
        nn.onClock={hh.permission=false}
        ok("permission lost during snapshot",pp.clockReceipt()==null && nn.closed==1)
        hh.permission=true; nn.onClock=null
        ok("new receipt session",pp.begin("usb:one",1,256,1000,44100,2,2))
        nn.clock=longArrayOf(0,0,0,17,1)
        ok("invalid pending count closes transport",pp.clockReceipt()==null && nn.closed==2)
    }
    run {
        val hh=AuthorizedHost(); val nn=SimulatedUsbFs(); nn.batch=true; nn.fixed=true
        val pp=Wave2AndroidUsbIsoTransportPort(hh,nn)
        ok("HS batch opens",pp.begin("usb:one",1,256,125,44100,2,2))
        ok("eight intervals per HS URB",pp.packetsPerUrb==8)
        ok("fixed native rate configured",pp.configureFixedRateScheduling() && nn.fixedConfig==listOf(44100,125,4))
        ok("fixed excludes feedback",!pp.configureExplicitFeedback(0x81,4))
        val lengths=intArrayOf(20,24,20,24,20,24,20,24)
        nn.batchStatus=0
        ok("batch backpressure",pp.submitBatchWithResult(ByteArray(176),0,lengths,false)==Wave2UsbIsoSubmitResult.BACKPRESSURE && nn.closed==0)
        nn.batchStatus=1
        ok("batch retried unchanged",pp.submitBatchWithResult(ByteArray(176),0,lengths,false)==Wave2UsbIsoSubmitResult.ACCEPTED && nn.batchLengths!!.contentEquals(lengths))
        ok("misaligned batch closes",pp.submitBatchWithResult(ByteArray(176),0,intArrayOf(20,21),false)==Wave2UsbIsoSubmitResult.FATAL && nn.closed==1)
    }
    run {
        val hh=AuthorizedHost();val nn=SimulatedUsbFs().apply { batch=true;implicit=true }
        val pp=Wave2AndroidUsbIsoTransportPort(hh,nn)
        val spec=Wave2UsbImplicitCadenceSpec(3,0x82,32,4,44100,125)
        ok("implicit port opens",pp.begin("usb:one",1,256,125,44100,2,2))
        ok("claim proof mandatory",!pp.configureImplicitFeedback(spec) && nn.armCalls==0)
        hh.pair=spec
        ok("mismatched interval denied",!pp.configureImplicitFeedback(spec.copy(intervalMicros=250)))
        ok("implicit arm bound",pp.configureImplicitFeedback(spec) && nn.armCalls==1)
        ok("explicit and fixed excluded",!pp.configureExplicitFeedback(0x81,4) && !pp.configureFixedRateScheduling())
        ok("no cadence yet",pp.previewImplicitCadence()?.isEmpty()==true)
        nn.cadence=intArrayOf(20,24)
        ok("cadence exact",pp.previewImplicitCadence()?.contentEquals(intArrayOf(20,24))==true)
        ok("single implicit terminal uses batch API",pp.submitBatchWithResult(ByteArray(4),0,intArrayOf(4),true)==Wave2UsbIsoSubmitResult.ACCEPTED && nn.batchLengths!!.contentEquals(intArrayOf(4)))
        ok("seal implicit",pp.sealImplicitInput())
        nn.onPreview={hh.pair=null}
        ok("pair revoked during JNI preview",pp.previewImplicitCadence()==null && nn.closed==1)
        hh.pair=spec;nn.onPreview=null
        ok("reopen implicit",pp.begin("usb:one",1,256,125,44100,2,2)&&pp.configureImplicitFeedback(spec))
        nn.cadence=intArrayOf(21)
        ok("invalid JNI length terminal",pp.previewImplicitCadence()==null && nn.closed==2)
    }
    run {
        val h=AuthorizedHost(); val n=SimulatedUsbFs().apply { receiptSupport=true }
        val p=Wave2AndroidUsbIsoTransportPort(h,n)
        val good=longArrayOf(192,64,64,32,32,0,0,75,9,76,32)
        ok("terminal typed wire ledger",Wave2UsbNativeTerminalReceipt.parse(good,4)?.unreapedWireBytes==32L)
        ok("reject unaligned",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[2]=63 },4)==null)
        ok("reject missing partition",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[2]=60 },4)==null)
        ok("reject false clean",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[6]=1 },4)==null)
        ok("reject prefix above full",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[5]=68 },4)==null)
        ok("reject overflow partition",Wave2UsbNativeTerminalReceipt.parse(longArrayOf(4,Long.MAX_VALUE-3,4,0,0,0,0,4,0,0,0),4)==null)
        ok("packet actual may be unaligned",Wave2UsbNativeTerminalReceipt.parse(good,4)?.packetReportedOkBytes==75L)
        ok("reject old ABI receipt",Wave2UsbNativeTerminalReceipt.parse(good.copyOf(7),4)==null)
        ok("reject packet partition deficit",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[7]-- },4)==null)
        ok("reject packet partition overflow",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[8]=Long.MAX_VALUE },4)==null)
        ok("reject packet credit below full URB",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[7]=63; this[8]+=12L },4)==null)
        ok("reject packet unknown below unreaped",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[10]--; this[8]++ },4)==null)
        ok("reject packet remainder below cancellation",Wave2UsbNativeTerminalReceipt.parse(good.copyOf().apply { this[9]=63; this[8]+=13L },4)==null)
        ok("receipt session begins",p.begin("usb:one",1,256,125,48000,2,2))
        n.closeLedger=longArrayOf(192,64,64,64,0,64,1,96,16,80,0); p.stop()
        ok("receipt stored",p.terminalNativeReceipt()?.fullCompletionWireBytes==64L && n.closed==1)
        p.stop(); ok("stop idempotent",p.terminalNativeReceipt()?.cleanupConfirmed==true && n.closed==1)
        ok("new begin clears old receipt",p.begin("usb:one",1,256,125,48000,2,2) && p.terminalNativeReceipt()==null)
        n.closeLedger=null; p.stop(); ok("null close receipt never retried",n.closed==2 && p.terminalNativeReceipt()==null)
    }
    println("MEGA_WAVE_USBFS_PORT_JVM=$checks/$checks PASS")
}
