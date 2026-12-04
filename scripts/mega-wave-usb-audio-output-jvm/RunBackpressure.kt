package org.michimusic.player.wave2

private object C { var n = 0; fun yes(b:Boolean,name:String){if(!b)error("R14_USB_BACKPRESSURE:$name");n++} }
private fun ok(b:Boolean,name:String)=C.yes(b,name)
private fun buf(vararg n:Int)=n.map(Int::toByte).toByteArray()
private fun cat(vararg a:ByteArray)=a.fold(byteArrayOf()){p,v->p+v}
private fun feedbackFixture(subslot:Int=3,bits:Int=24)=cat(
    buf(9,2,0,0,2,1,0,0x80,50),buf(9,4,0,0,0,1,1,0x20,0),
    buf(9,0x24,1,0,2,0,0,0,0),buf(8,0x24,0x0a,4,1,3,0,0),
    buf(17,0x24,2,3,1,1,0,4,2,3,0,0,0,0,0,0,0),
    buf(9,4,1,1,2,1,2,0x20,0),buf(16,0x24,1,3,0,1,1,0,0,0,2,3,0,0,0,0),
    buf(6,0x24,2,1,subslot,bits),buf(7,5,1,5,0,3,1),buf(7,5,0x81,0x11,4,0,1))
private class Clock:Wave2Uac2ControlPort {
 override fun transfer(requestType:Int,request:Int,value:Int,index:Int,
     buffer:ByteArray,timeoutMs:Int):Int{
     if(requestType!=0xa1||value!=0x100||index!=0x400)return -1
     fun w(off:Int,v:Int){repeat(4){buffer[off+it]=(v ushr(8*it)).toByte()}}
     return when {
         request==2&&buffer.size==2->{buffer[0]=1;buffer[1]=0;2}
         request==2&&buffer.size==14->{buffer[0]=1;buffer[1]=0;w(2,48000);w(6,48000);w(10,0);14}
         request==1&&buffer.size==4->{w(0,48000);4}
         else->-1
     }
 }
}
private class Host:Wave2UsbExclusiveHostPort {
    val clock=Clock();var allowed=true;var closeCount=0
    override fun hasPermission(deviceKey:String)=allowed&&deviceKey=="dac"
    override fun attached(deviceKey:String)=allowed&&deviceKey=="dac"
    override fun claim(deviceKey:String,configuration:Int,interfaceNumber:Int,
        alternate:Int,endpointAddress:Int)=allowed&&endpointAddress==1
    override fun control()=clock
    override fun claimedFeedbackEndpointMatches(endpointIn:Int,wordBytes:Int)=endpointIn==0x81&&wordBytes==4
    override fun release(){closeCount++}
}
private class Iso:Wave2UsbIsoTransportPort {
    override val nativeIsoAvailable=true
    override val supportsExplicitFeedback=true
    var result=Wave2UsbIsoSubmitResult.BACKPRESSURE
    var calls=0
    var size=0
    val payload=ArrayList<Byte>()
    var completed=0L
    var receipt:Wave2UsbHostClockReceipt?=null
    var ledger: Wave2UsbNativeTerminalReceipt? = null
    override fun terminalNativeReceipt()=ledger
    override fun clockReceipt()=receipt
    var feedback=(1L shl 32) or 0x60000L
    var revokeOnAccept:(()->Unit)?=null
    override fun observedServiceIntervalMicros(interfaceNumber:Int,alternate:Int,endpointAddress:Int,
        intervalExponent:Int)=1000
    override fun begin(deviceKey:String,endpointAddress:Int,maxPayload:Int,intervalMicros:Int,
        sampleRateHz:Int,channels:Int,subslotBytes:Int): Boolean { ledger=null; return true }
    override fun configureExplicitFeedback(endpointIn:Int,wordBytes:Int)=true
    override fun latestFeedbackWord()=feedback
    override fun observedUsbSpeed()=3
    override fun submit(pcmBytes:ByteArray,offset:Int,count:Int)=result==Wave2UsbIsoSubmitResult.ACCEPTED
    override fun submitWithResult(pcmBytes:ByteArray,offset:Int,count:Int):Wave2UsbIsoSubmitResult {
        calls++;size=count
        if(result==Wave2UsbIsoSubmitResult.ACCEPTED){payload.addAll(pcmBytes.slice(offset until offset+count));revokeOnAccept?.invoke()}
        return result
    }
    override fun completedPcmBytes()=completed
    override fun stop(){}
}
fun main(){
    val p=Wave2UsbIsoPcmPacer(44100,2,3,1000,768)
    val first=p.propose(768)!!
    ok(first.frames==44&&first.number==0L&&first.bytes==264,"44.1k first fractional plan")
    repeat(12){ok(p.propose(768)==first&&p.packetNumber==0L,"fixed clock uncommitted $it")}
    ok(!p.commit(first.copy(number=9))&&p.packetNumber==0L,"reject stale fixed-clock commit")
    ok(p.commit(first)&&p.packetNumber==1L,"commit once")
    ok(!p.commit(first),"cannot double-commit same fixed-clock proposal")
    var total=first.frames
    repeat(9) {val next=p.propose(768)!!;ok(p.commit(next),"fixed commit $it");total+=next.frames}
    ok(total==441,"441 frames over 10 milliseconds without backpressure drift")

    var now=100L
    val f=Wave2Uac2FeedbackPacer(48000,6,1000,768,3){now}
    ok(f.observe((1L shl 32) or 0x60000L),"async observed")
    val candidate=f.propose(768)!!
    repeat(15){ok(f.propose(768)==candidate&&f.packetNumber==0L,"async uncommitted $it")}
    ok(!f.commit(candidate.copy(number=1))&&f.packetNumber==0L,"async wrong packet number")
    ok(f.commit(candidate)&&f.packetNumber==1L,"async commit accepted")
    ok(!f.commit(candidate),"async double commit forbidden")
    now+=32_000_000L
    ok(f.propose(768)==null,"async clock expires even with no traffic")

    val topology=Wave2Uac2Topology.inspect(feedbackFixture())
    ok(topology.valid,"strict async topology")
    val host=Host();val iso=Iso();val engine=Wave2UsbExclusiveEngine(host,iso)
    val req=Wave2UsbExclusiveRequest("dac",42L,true,true,48000,2,3,24,1000)
    ok(engine.prepare(req,topology).phase==Wave2UsbExclusivePhase.PREPARED,"prepared ISO")
    val pcm=ByteArray(768)
    repeat(12){
        val accepted=engine.submit(pcm,0,768,"dac",42L)
        ok(!accepted.accepted&&engine.state.phase==Wave2UsbExclusivePhase.PREPARED&&
            engine.state.packetsAcceptedByTransport==0L,"native ring-full preserves session $it")
        ok(iso.size==288,"native ring-full proposal always same 48-frame PCM $it")
    }
    iso.result=Wave2UsbIsoSubmitResult.ACCEPTED
    val once=engine.submit(pcm,0,768,"dac",42L)
    ok(once.accepted&&once.bytesConsumed==288&&once.packetNumber==0L,"first true packet 0 after retries")
    ok(engine.state.packetsAcceptedByTransport==1L,"accepted counter not inflated")
    iso.result=Wave2UsbIsoSubmitResult.BACKPRESSURE
    repeat(4){ok(!engine.submit(pcm,0,768,"dac",42).accepted,"post-accept ring full $it")}
    iso.result=Wave2UsbIsoSubmitResult.ACCEPTED
    val two=engine.submit(pcm,0,768,"dac",42)
    ok(two.accepted&&two.packetNumber==1L,"second true packet 1 after retries")
    iso.result=Wave2UsbIsoSubmitResult.FATAL
    ok(!engine.submit(pcm,0,768,"dac",42).accepted,"fatal return refused")
    ok(engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"fatal USBFS closes ownership")
    ok(engine.prepare(req,topology).phase==Wave2UsbExclusivePhase.PREPARED,"explicit new prepare")
    iso.result=Wave2UsbIsoSubmitResult.ACCEPTED
    iso.revokeOnAccept={host.allowed=false}
    ok(!engine.submit(pcm,0,768,"dac",42).accepted,"authority lost mid native transfer")
    ok(engine.state.phase==Wave2UsbExclusivePhase.REJECTED,"revoked after native return")
    run {
        val h=Host(); val i=Iso(); val e=Wave2UsbExclusiveEngine(h,i){100L}
        ok(e.prepare(req,topology).phase==Wave2UsbExclusivePhase.PREPARED,"staging prepared")
        val port=Wave2UsbExclusiveEnginePcmPort(e)
        val fmt=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
        val data=ByteArray(294){it.toByte()}
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        ok(port.submitExact(data.copyOfRange(0,12),12,"dac",42,fmt).bytesConsumed==12&&i.calls==0,"subpacket staged")
        i.result=Wave2UsbIsoSubmitResult.BACKPRESSURE
        ok(port.submitExact(data.copyOfRange(12,288),276,"dac",42,fmt).bytesConsumed==276&&i.payload.isEmpty(),"ring full preserves staged data")
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        ok(port.completedPcmBytes()==0L&&i.payload.size==288,"poll pumps without claiming completion")
        ok(port.submitExact(data.copyOfRange(288,294),6,"dac",42,fmt).bytesConsumed==6&&i.payload.size==288,"tail staged")
        i.result=Wave2UsbIsoSubmitResult.BACKPRESSURE
        ok(port.beginDrain()&&i.payload.size==288,"EOS backpressure")
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        ok(port.completedPcmBytes()==0L&&i.payload.toByteArray().contentEquals(data),"short final whole frame exactly once")
        i.completed=294
        ok(port.completedPcmBytes()==294L&&i.payload.size==294,"terminal completion exact")
        ok(!e.submitExactDecodedPcm(data,0,288,"dac",42,fmt).accepted,"engine terminal rejects subsequent PCM")
        port.close();ok(port.cleanupConfirmed(),"verified cleanup")
    }
    run {
        val h=Host();val i=Iso();val e=Wave2UsbExclusiveEngine(h,i){100L}
        e.prepare(req,topology);val p=Wave2UsbExclusiveEnginePcmPort(e)
        val fmt=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
        val full=ByteArray(6144)
        ok(p.submitExact(full,full.size,"dac",42,fmt).bytesConsumed==6144,"bounded staging full")
        ok(!p.submitExact(full,6,"dac",42,fmt).accepted,"bounded staging backpressure")
        h.allowed=false;ok(!p.prepared("dac",42)&&i.payload.isEmpty(),"revoked before staged data reaches USB")
        p.close();ok(p.cleanupConfirmed(),"rejected state had confirmed cleanup")
    }
    run {
        val h=Host();val i=Iso();var t=100L;val e=Wave2UsbExclusiveEngine(h,i){t}
        e.prepare(req,topology);val port=Wave2UsbExclusiveEnginePcmPort(e)
        val fmt=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        ok(port.submitExact(ByteArray(288),288,"dac",42,fmt).accepted,"whole final interval admitted")
        ok(port.beginDrain(),"empty staging EOS seals engine")
        t+=1_000_000_000L;i.completed=288
        ok(port.completedPcmBytes()==288L,"completed EOS does not need future feedback to plan nonexistent PCM")
        ok(!e.submitExactDecodedPcm(ByteArray(288),0,288,"dac",42,fmt).accepted,"sealed full packet forbids more PCM")
        port.close()
    }
    // Native PCM32 projection to the descriptor wire width; counters in source domain.
    for ((encoding,subslot) in listOf(Wave2UsbPcmInputContract.Encoding.NATIVE_16_IN_32_LE to 2,
            Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE to 3,Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE to 4)) {
        val h=Host();val i=Iso();val e=Wave2UsbExclusiveEngine(h,i){100L}
        val fmt=Wave2UsbPcmInputContract(48000,2,encoding,0);val request=req.copy(subslotBytes=subslot,validBits=encoding.validBits)
        val topo=Wave2Uac2Topology.inspect(feedbackFixture(subslot,encoding.validBits))
        ok(e.prepare(request,topo).phase==Wave2UsbExclusivePhase.PREPARED,"native layout prepared")
        val port=Wave2UsbExclusiveEnginePcmPort(e);val sourceFrame=8;val wireFrame=2*subslot
        val samples=ByteArray(49*sourceFrame){n->if(n%4<encoding.nativePaddingBytes) 0 else (n*73+129).toByte()}
        val expected=samples.toList().chunked(4).flatMap{it.takeLast(subslot)}.toByteArray();val before=samples.copyOf()
        i.receipt=Wave2UsbHostClockReceipt(0,0,0,0,10)
        ok(port.submitExact(samples,samples.size,"dac",42,fmt).bytesConsumed==samples.size,"native input staging credit")
        ok(i.payload.isEmpty(),"backpressure no wire bytes")
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED;i.receipt=Wave2UsbHostClockReceipt((48*wireFrame).toLong(),0,0,1,20)
        ok(port.clockReceipt()?.submittedBytes==48L*sourceFrame,"native repack submitted source bytes")
        ok(i.payload.toByteArray().contentEquals(expected.copyOfRange(0,48*wireFrame)),"native exact wire bytes including negatives")
        ok(port.beginDrain(),"native short final drain")
        i.completed=expected.size.toLong();i.receipt=Wave2UsbHostClockReceipt(i.completed,i.completed,30,0,20_000_030)
        ok(port.completedPcmBytes()==samples.size.toLong(),"native completion source credit")
        ok(port.clockReceipt()?.submittedBytes==samples.size.toLong()&&port.clockReceipt()?.completedBytes==samples.size.toLong(),"native terminal source clock")
        ok(i.payload.toByteArray().contentEquals(expected)&&samples.contentEquals(before),"native final wire exact and source immutable")
        i.completed++;ok(port.completedPcmBytes()==null,"misaligned native wire count rejected")
        port.close();ok(port.submittedBytesAtClose()==samples.size.toLong(),"native terminal source ledger")
        val h2=Host();val i2=Iso();val e2=Wave2UsbExclusiveEngine(h2,i2){100L};e2.prepare(request,topo)
        val p2=Wave2UsbExclusiveEnginePcmPort(e2);val bad=samples.copyOf().also{it[it.size-4]=1}
        ok(!p2.submitExact(bad,bad.size,"dac",42,fmt).accepted && i2.calls==0 && !p2.prepared("dac",42),"invalid native padding cannot stage")
        ok(!p2.submitExact(samples,samples.size,"dac",42,fmt).accepted,"no native resurrection");p2.close()
    }
    ok(Wave2UsbPcmDirectGate.sourceByteCount(Long.MAX_VALUE-1,4,2)==null,"native shrink source counter overflow")
    ok(Wave2UsbPcmDirectGate.sourceByteCount(6,8,6)==8L,"native shrink exact source frames")
    // End-to-end decoded source bytes -> staging -> engine -> simulated native wire -> Media3 receipt.
    for ((encoding,subslot) in listOf(
        Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE to 2,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED to 3,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED to 4,
        Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE to 4)) {
        val h=Host(); val i=Iso(); val e=Wave2UsbExclusiveEngine(h,i){100L}
        val fmt=Wave2UsbPcmInputContract(48000,2,encoding,0)
        val request=req.copy(subslotBytes=subslot,validBits=encoding.validBits)
        val topo=Wave2Uac2Topology.inspect(feedbackFixture(subslot,encoding.validBits))
        ok(e.prepare(request,topo).phase==Wave2UsbExclusivePhase.PREPARED,"prepared $encoding/$subslot")
        val port=Wave2UsbExclusiveEnginePcmPort(e)
        val sourceFrame=2*encoding.storageBytes; val wireFrame=2*subslot
        val samples=ByteArray(49*sourceFrame){(it*73+129).toByte()}
        val expected=if (subslot==encoding.storageBytes) samples else samples.toList().chunked(3)
            .flatMap { listOf(0.toByte())+it }.toByteArray()
        val before=samples.copyOf()
        i.receipt=Wave2UsbHostClockReceipt(0,0,0,0,10)
        ok(port.clockReceipt()==i.receipt,"origin before first source $encoding/$subslot")
        ok(port.submitExact(samples,samples.size,"dac",42,fmt).bytesConsumed==samples.size,"admitted source bytes $encoding/$subslot")
        ok(i.payload.isEmpty()&&e.state.packetsAcceptedByTransport==0L,"full native ring preserves stage $encoding/$subslot")
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        i.receipt=Wave2UsbHostClockReceipt((48*wireFrame).toLong(),0,0,1,20)
        ok(port.clockReceipt()?.submittedBytes==48L*sourceFrame,"submitted source bytes $encoding/$subslot")
        ok(i.payload.toByteArray().contentEquals(expected.copyOfRange(0,48*wireFrame)),"exact wire prefix $encoding/$subslot")
        ok(port.beginDrain(),"drain $encoding/$subslot")
        i.completed=expected.size.toLong()
        i.receipt=Wave2UsbHostClockReceipt(i.completed,i.completed,30,0,20_000_030)
        ok(i.payload.toByteArray().contentEquals(expected)&&samples.contentEquals(before),"final wire payload and source immutability $encoding/$subslot")
        ok(port.completedPcmBytes()==samples.size.toLong(),"legacy completion source domain $encoding/$subslot")
        val receipt=port.clockReceipt()!!
        ok(receipt.submittedBytes==samples.size.toLong()&&receipt.completedBytes==samples.size.toLong()&&receipt.lastReapNs==30L,"atomic translated receipt $encoding/$subslot")
        val operational=Wave2UsbOperationalClock(48000,sourceFrame)
        ok(operational.read(receipt,samples.size.toLong())==1020L,"clock converges in source frames $encoding/$subslot")
        i.completed++
        ok(port.completedPcmBytes()==null,"misaligned wire completion rejected $encoding/$subslot")
        i.receipt=i.receipt!!.copy(completedBytes=i.completed)
        ok(port.clockReceipt()==null,"misaligned receipt rejected $encoding/$subslot")
        port.close()
    }
    // Early sealing through the actual engine port is separate from Media3 EOS.
    for(natural in listOf(false,true)){
        val h=Host();val i=Iso();val e=Wave2UsbExclusiveEngine(h,i){100L}
        val fmt=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
        ok(e.prepare(req,Wave2Uac2Topology.inspect(feedbackFixture())).phase==Wave2UsbExclusivePhase.PREPARED,"known tail prepared")
        val bridge=Wave2UsbDecodedPcmBridge(Wave2UsbExclusiveEnginePcmPort(e),"dac",42,fmt)
        val bytes=ByteArray(49*6){(it*17).toByte()};val b=java.nio.ByteBuffer.allocateDirect(bytes.size).order(java.nio.ByteOrder.nativeOrder()).put(bytes).also{it.flip()}
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        ok(bridge.write(b,1,0).status==Wave2UsbDecodedPcmBridge.Status.COMPLETE&&i.payload.size==48*6,"known tail staged")
        ok(bridge.sealCompleteInput()&&i.payload.toByteArray().contentEquals(bytes),"known tail submitted before EOS")
        if(natural)ok(bridge.beginDrain(),"natural drain after early seal")
        bridge.close()
        ok(bridge.terminalPcmReceipt()?.drainAccepted==natural,"only natural drain qualifies")
        ok(bridge.terminalPcmReceipt()?.submittedFramesLowerBound==49L,"all frames retained at close")
    }
    // R27.93: direct submission accounting without polling, and old port identity.
    for ((encoding,subslot) in listOf(
        Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE to 2,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED to 3,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED to 4,
        Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE to 4)) {
        val h=Host(); val i=Iso(); val e=Wave2UsbExclusiveEngine(h,i){100L}
        val fmt=Wave2UsbPcmInputContract(48000,2,encoding,0)
        val request=req.copy(subslotBytes=subslot,validBits=encoding.validBits)
        val topo=Wave2Uac2Topology.inspect(feedbackFixture(subslot,encoding.validBits))
        ok(e.prepare(request,topo).phase==Wave2UsbExclusivePhase.PREPARED,"ledger prepared")
        val port=Wave2UsbExclusiveEnginePcmPort(e)
        ok(runCatching { Wave2UsbExclusiveEnginePcmPort(e) }.isFailure,"duplicate PCM port denied")
        val frame=2*encoding.storageBytes
        val b=Wave2UsbDecodedPcmBridge(port,"dac",42,fmt)
        val input=java.nio.ByteBuffer.allocateDirect(49*frame).order(java.nio.ByteOrder.nativeOrder())
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        ok(b.write(input,1,0).bytesAccepted==49*frame,"49 accepted")
        ok(i.payload.size==48*2*subslot,"48 submitted in wire domain")
        val wire=48L*2*subslot
        val ledger=Wave2UsbNativeTerminalReceipt(wire,wire,0,0,0,0,true,wire,0,0,0)
        i.ledger=ledger
        b.close()
        val r=b.terminalPcmReceipt()!!
        ok(r.nativeTerminal==ledger && r.completedFramesLowerBound==0L,"wire ledger retained separate from clock/source")
        ok(r.acceptedFrames==49L && r.submittedFramesLowerBound==48L && r.completedFramesLowerBound==0L,"close without clock poll")
        ok(r.discardedStagingFrames==1L && r.submittedNotConfirmedFrames==48L && r.unclassifiedAcceptedFrames==0L,"ledger exact partition")
        ok(r.portCleanupConfirmed && port.submittedBytesAtClose()==48L*frame,"confirmed close in source domain")
        ok(e.prepare(request,topo).phase==Wave2UsbExclusivePhase.PREPARED,"same key epoch fresh prepare")
        val fresh=Wave2UsbExclusiveEnginePcmPort(e)
        ok(!port.prepared("dac",42)&&fresh.prepared("dac",42),"old port cannot revive")
        port.close();ok(fresh.prepared("dac",42),"old close cannot kill new port")
        fresh.close()
        ok(fresh.cleanupConfirmed(),"new close acknowledged")
        ok(fresh.nativeTerminalReceipt()==null && port.nativeTerminalReceipt()==ledger,"old receipt isolated from successor")
    }
    run {
        val h=Host();val i=Iso();val e=Wave2UsbExclusiveEngine(h,i){100L}
        e.prepare(req,topology);val old=Wave2UsbExclusiveEnginePcmPort(e)
        e.prepare(req,topology);val next=Wave2UsbExclusiveEnginePcmPort(e)
        ok(!old.prepared("dac",42)&&old.completedPcmBytes()==null&&old.clockReceipt()==null&&!old.beginDrain(),"stale port cannot access new generation")
        old.close();ok(old.cleanupConfirmed()&&next.prepared("dac",42),"delayed first close preserves new generation")
        next.close()
    }
    run {
        val h=Host();val i=Iso();val e=Wave2UsbExclusiveEngine(h,i){100L}
        e.prepare(req,topology);val p=Wave2UsbExclusiveEnginePcmPort(e)
        val fmt=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
        i.result=Wave2UsbIsoSubmitResult.ACCEPTED
        p.submitExact(ByteArray(288),288,"dac",42,fmt)
        i.receipt=Wave2UsbHostClockReceipt(0,0,0,0,10)
        ok(p.clockReceipt()==null,"native submitted disagreement rejected")
        i.completed=294;ok(p.completedPcmBytes()==null,"completion beyond direct submissions rejected")
        p.close()
    }
    ok(!Wave2UsbPcmDirectGate.wireLayoutMatches(Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE,4,24),"never drop 8 significant bits")
    ok(!Wave2UsbPcmDirectGate.wireLayoutMatches(Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,4,16),"reject unsupported wire expansion")
    ok(Wave2UsbPcmDirectGate.sourceByteCount(Long.MAX_VALUE,6,8)==null,"unaligned huge count rejected")
    ok(Wave2UsbPcmDirectGate.sourceByteCount(-8,6,8)==null,"negative count rejected")
    ok(Wave2UsbPcmDirectGate.sourceByteCount(Long.MAX_VALUE-7,6,8)==((Long.MAX_VALUE-7)/8)*6,"large aligned source count exact")
    // Complete wire ledger may strengthen a stale clock lower bound, never grant playout.
    for (width in listOf(2,3,4,6,8)) {
        val frames=48L;val wire=frames*width
        val native=Wave2UsbNativeTerminalReceipt(wire,wire,0,0,0,wire,true,wire,0,0,0)
        val r=Wave2UsbTerminalPcmReceipt(frames,frames,0,0,frames,false,true,0,native,drainAccepted=true)
        ok(r.completeHostTransferForContinuation(width),"complete wire ledger $width")
        val exact=r.copy(exactDrainedFrames=frames)
        ok(exact.completeExactHostTransferForContinuation(width,frames),"exact drained source budget $width")
        for (bad in listOf(null,0L,frames-1,frames+1))
            ok(!exact.completeExactHostTransferForContinuation(width,bad),"wrong expected exact budget $width/$bad")
        ok(!r.completeExactHostTransferForContinuation(width,frames),"ordinary receipt not exact $width")
        ok(!exact.copy(drainAccepted=false).completeExactHostTransferForContinuation(width,frames),"early seal not EOS $width")
        ok(!exact.copy(exactDrainedFrames=frames+1).completeExactHostTransferForContinuation(width,frames),"mismatched exact drain $width")
        ok(r.copy(completedFramesLowerBound=frames,unconfirmedFrames=0).completeHostTransferForContinuation(width),"current clock lower bound $width")
        val bad=listOf(r.copy(drainAccepted=false),r.copy(acceptedFrames=0),r.copy(acceptedFrames=Long.MAX_VALUE),r.copy(portCleanupConfirmed=false),
            r.copy(unacknowledgedWritePossible=true),r.copy(unacknowledgedFramesUpperBound=1),r.copy(discardedStagingFrames=1),
            r.copy(submittedFramesLowerBound=frames-1),r.copy(completedFramesLowerBound=frames+1),r.copy(unconfirmedFrames=0),
            r.copy(nativeTerminal=null),r.copy(nativeTerminal=native.copy(cleanupConfirmed=false)),
            r.copy(nativeTerminal=native.copy(submittedWireBytes=wire+width)),r.copy(nativeTerminal=native.copy(fullCompletionWireBytes=wire-width)),
            r.copy(nativeTerminal=native.copy(contiguousWireBytes=wire-width)),r.copy(nativeTerminal=native.copy(packetReportedOkBytes=wire-width)),
            r.copy(nativeTerminal=native.copy(zeroCancellationWireBytes=width.toLong())),r.copy(nativeTerminal=native.copy(otherReapedWireBytes=width.toLong())),
            r.copy(nativeTerminal=native.copy(unreapedWireBytes=width.toLong())),r.copy(nativeTerminal=native.copy(packetReportedErrorBytes=width.toLong())),
            r.copy(nativeTerminal=native.copy(packetReportedRemainderBytes=width.toLong())),r.copy(nativeTerminal=native.copy(packetUnknownBytes=width.toLong())))
        bad.forEachIndexed { idx, receipt -> ok(!receipt.completeHostTransferForContinuation(width),"invalid boundary receipt $width/$idx") }
        ok(!r.completeHostTransferForContinuation(1)&&!r.completeHostTransferForContinuation(33),"invalid wire frame width")
    }
    ok(C.n>=80,"at least 80 policy checks")
    println("MEGA_WAVE_R14_BACKPRESSURE_JVM=${C.n}/${C.n} PASS")
}
