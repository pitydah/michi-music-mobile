package org.michimusic.player.wave2

import java.nio.ByteBuffer
import java.nio.ByteOrder

private object Checks { var passed = 0; fun yes(ok: Boolean, label: String) { if (!ok) error("R14_USB_OUTPUT:$label"); passed++ } }
private fun good(x: Boolean, tag: String) = Checks.yes(x, tag)
private val fmt=Wave2UsbPcmInputContract(48_000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
private class FakePort : Wave2UsbPcmPacketPort {
    var allowed=true
    var blocked=false
    var submissions=0
    var closes=0
    var maxBytes=12
    var completed=0L
    var maliciousBytes: Int?=null
    var throwFailure=false
    var onSubmit:(()->Unit)?=null
    var onPrepared:(()->Unit)?=null
    var onCompletion:(()->Unit)?=null
    var malformedBackpressure=false
    var onDrain:(()->Unit)?=null
    val output=ArrayList<Byte>()
    override fun prepared(deviceKey: String, queueEpoch: Long):Boolean { onPrepared?.invoke(); return allowed && deviceKey=="dac" && queueEpoch==9L }
    override fun submitExact(bytes:ByteArray,length:Int,deviceKey:String,queueEpoch:Long,
        format:Wave2UsbPcmInputContract): Wave2UsbExclusiveEngine.PacketAcceptance {
        if (throwFailure) error("failed native USB submit")
        submissions++
        onSubmit?.invoke()
        if (malformedBackpressure) return Wave2UsbExclusiveEngine.PacketAcceptance(false,6,1)
        if (blocked) return Wave2UsbExclusiveEngine.PacketAcceptance(false,0,null)
        val use=maliciousBytes ?: minOf(maxBytes,length)
        if (use in 1..length) output.addAll(bytes.take(use))
        return Wave2UsbExclusiveEngine.PacketAcceptance(true,use,submissions.toLong())
    }
    override fun completedPcmBytes():Long? {onCompletion?.invoke();return completed}
    override fun beginDrain():Boolean {onDrain?.invoke();return true}
    override fun close() { closes++;allowed=false }
}
private fun pcm(n:Int):ByteBuffer=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder()).also { b ->
    repeat(n) { b.put((it and 255).toByte()) }; b.flip()
}
private fun bridge(port:FakePort)=Wave2UsbDecodedPcmBridge(port,"dac",9L,fmt)
fun main(){
    val port=FakePort();val b=bridge(port);val data=pcm(48)
    good(b.write(data,1,1000).status==Wave2UsbDecodedPcmBridge.Status.PARTIAL,"first partial")
    good(data.position()==12,"only accepted moves position")
    good(port.output.size==12 && port.output[0]==0.toByte() && port.output[11]==11.toByte(),"exact PCM first packet")
    good(b.acceptedBytesByHost==12L,"accepted counter")
    good(b.completedFrames()==0L,"no completion receipt without USBFS")
    port.completed=12
    good(b.completedFrames()==2L,"2 frames from actual completed 12 bytes")
    port.blocked=true
    good(b.write(data,1,1000).status==Wave2UsbDecodedPcmBridge.Status.BACKPRESSURE,"backpressure")
    good(data.position()==12 && b.acceptedBytesByHost==12L,"backpressure must not discard bytes")
    good(!b.isRevoked,"temporary backpressure not fatal")
    port.blocked=false
    good(b.write(data,1,1000).bytesAccepted==12,"resumed partial accepted")
    good(data.position()==24,"second packet position")
    good(b.write(data,1,1000).bytesAccepted==12,"third packet")
    good(b.write(data,1,1000).status==Wave2UsbDecodedPcmBridge.Status.COMPLETE,"buffer complete")
    good(data.position()==48 && port.output.toByteArray().contentEquals((0 until 48).map(Int::toByte).toByteArray()),"all bytes exact once")
    good(b.acceptedBytesByHost==48L,"48 accepted")
    port.completed=48
    good(b.completedFrames()==8L,"8 completed frames")
    good(b.write(pcm(6),1,2000).status==Wave2UsbDecodedPcmBridge.Status.COMPLETE,"next buffer allowed")
    good(b.acceptedBytesByHost==54L,"new buffer cumulative count")
    good(port.closes==0,"success never closes")
    b.flush()
    good(b.isRevoked && port.closes==1,"flush revokes whole engine")
    good(b.write(pcm(6),1,3000).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"no auto resume")
    b.close();good(port.closes==1,"idempotent close")

    fun reject(name:String, mutate:(ByteBuffer)->ByteBuffer, units:Int=1,time:Long=1):Unit {
        val p=FakePort();val x=bridge(p)
        good(x.write(mutate(pcm(12)),units,time).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,name)
        good(x.isRevoked && p.closes==1,"$name closed")
    }
    reject("heap buffer",{ByteBuffer.allocate(12).order(ByteOrder.nativeOrder())})
    reject("wrong byte order",{it.order(if(ByteOrder.nativeOrder()==ByteOrder.BIG_ENDIAN) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)})
    reject("non-pcm units",{it},2)
    reject("negative pts",{it},1,-1)
    reject("unaligned count",{it.limit(11)})
    reject("unaligned offset",{it.position(1)})

    run { val p=FakePort();val x=bridge(p);val a=pcm(24)
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.PARTIAL,"pending lease")
        good(x.write(a,1,6).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"timestamp reuse forbidden")
        good(p.closes==1,"timestamp mismatch closes")
    }
    run { val p=FakePort();val x=bridge(p);val a=pcm(24)
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.PARTIAL,"pending identity")
        good(x.write(pcm(12),1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"different buffer forbidden")
    }
    run { val p=FakePort();val x=bridge(p);val a=pcm(24)
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.PARTIAL,"pending external mutation")
        a.position(18)
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"external position mutation forbidden")
    }
    run { val p=FakePort();val x=bridge(p);val a=pcm(24)
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.PARTIAL,"pending external limit")
        a.limit(18)
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"external limit mutation forbidden")
    }
    run { val p=FakePort();val x=bridge(p);p.blocked=true;val a=pcm(24)
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.BACKPRESSURE,"starvation no skip")
        good(a.position()==0,"starvation position 0")
        p.allowed=false
        good(x.write(a,1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"USB revoked during retry")
    }
    run { val p=FakePort();val x=bridge(p);p.maliciousBytes=13
        good(x.write(pcm(12),1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"native overaccept rejected")
    }
    run { val p=FakePort();val x=bridge(p);p.maliciousBytes=5
        good(x.write(pcm(12),1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"partial frames rejected")
    }
    run { val p=FakePort();val x=bridge(p);p.maliciousBytes=0
        good(x.write(pcm(12),1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"zero accepted rejected")
    }
    run { val p=FakePort();val x=bridge(p);p.throwFailure=true
        good(x.write(pcm(12),1,5).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"native exception revokes")
    }
    run { val p=FakePort();val x=bridge(p);p.completed=6
        good(x.completedFrames()==null && x.isRevoked,"cannot count unsent completed samples")
    }
    run { val p=FakePort();val x=bridge(p);p.completed=5
        good(x.completedFrames()==null && x.isRevoked,"unframed completion rejected")
    }
    run { val p=FakePort();val x=bridge(p);p.maxBytes=3072;val a=pcm(6*1100)
        good(x.write(a,1,100).bytesAccepted==3072,"bounded 3072-byte copy")
        good(a.position()==3072,"bounded progress")
        good(x.write(a,1,100).bytesAccepted==3072,"second bounded copy")
        good(x.write(a,1,100).status==Wave2UsbDecodedPcmBridge.Status.COMPLETE,"final remaining frames")
        good(p.output.size==6600,"large PCM preserved without truncation")
        good(p.output.toByteArray().contentEquals((0 until 6600).map {it.toByte()}.toByteArray()),"large PCM no duplicates")
    }
    run { val p=FakePort();val x=bridge(p);val a=pcm(6).asReadOnlyBuffer().order(ByteOrder.nativeOrder())
        good(x.write(a,1,3).status==Wave2UsbDecodedPcmBridge.Status.COMPLETE,"readonly direct permitted")
    }
    run { val p=FakePort();p.allowed=false;val x=bridge(p)
        good(x.write(pcm(12),1,4).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"never accept unprepared lease")
    }
    var ns=1_000_000_000L
    val pacer=Wave2Uac2FeedbackPacer(48000,6,1000,768,3){ns}
    good(pacer.observe((1L shl 32) or 0x60000L),"fresh feedback at monotonic t0")
    ns+=31_999_999L
    good(pacer.next(768)!=null,"feedback just before wall expiry")
    ns+=1L
    good(pacer.next(768)==null,"feedback expires after 32ms independent of packet count")
    ns+=1_000_000L
    good(pacer.observe((2L shl 32) or 0x60000L),"new feedback refreshes time")
    good(pacer.next(768)!=null,"recovered after fresh feedback")
    ns-=2_000_000L
    good(pacer.next(768)==null,"monotonic regression cannot freshen feedback")
    good(Checks.passed>=55,"at least 55 offline cases")
    // Native/host callbacks cannot recursively enter a write or tear down a live call.
    for (mode in 0..3) {
        val p=FakePort(); val x=bridge(p); val b=pcm(12)
        p.onSubmit={
            when(mode) {
                0 -> x.close()
                1 -> good(x.write(b,1,0).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"recursive write rejected")
                2 -> good(x.completedFrames()==null,"recursive completion rejected")
                3 -> b.position(6)
            }
            good(p.closes==0,"no native close inside submit $mode")
        }
        good(x.write(b,1,0).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"callback aborts write $mode")
        good(x.acceptedFramesByHost==0L && p.closes==1,"no credit after callback $mode")
        good(x.terminalPcmReceipt()!!.unacknowledgedWritePossible,"uncertain write preserved $mode")
        good(x.terminalPcmReceipt()!!.unacknowledgedFramesUpperBound==2L,"unacknowledged frame upper bound $mode")
        if(mode!=3) good(b.position()==0,"no caller position advance $mode")
    }
    run {val p=FakePort();val x=bridge(p);p.onPrepared={x.close()}
        good(x.write(pcm(12),1,0).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"revocation inside prepared")
        good(p.submissions==0&&p.closes==1,"no submit after prepared revoke") }
    run {val p=FakePort();val x=bridge(p);p.malformedBackpressure=true
        good(x.write(pcm(12),1,0).status==Wave2UsbDecodedPcmBridge.Status.REVOKED,"malformed backpressure terminal")
        good(x.terminalPcmReceipt()!!.unacknowledgedWritePossible,"malformed receipt cannot imply no transfer") }
    run {val p=FakePort();val x=bridge(p);p.onDrain={x.close();good(p.closes==0,"defer close during drain")}
        good(!x.beginDrain()&&p.closes==1,"revoked drain cannot succeed") }
    run {val p=FakePort();val x=bridge(p);p.onCompletion={x.close()}
        good(x.completedFrames()==null&&p.closes==1,"revoked completion not published") }
    run {val p=FakePort();val x=bridge(p);p.onPrepared={error("permission query")}
        good(x.write(pcm(12),1,0).status==Wave2UsbDecodedPcmBridge.Status.REVOKED && p.closes==1,"permission exception terminal") }
    println("MEGA_WAVE_R14_USB_OUTPUT_JVM=${Checks.passed}/${Checks.passed} PASS")
}
