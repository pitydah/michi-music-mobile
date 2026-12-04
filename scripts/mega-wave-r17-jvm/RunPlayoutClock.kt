package org.michimusic.player.wave2

private object R17ClockChecks {
    var count=0
    fun yes(ok:Boolean, label:String){if(!ok) error("R17_CLOCK:$label");count++}
}
fun main(){
    var tick=0L
    val good=Wave2UsbPlayoutClockFence { tick }
    R17ClockChecks.yes(good.read()==0L,"initial time can be zero")
    tick=500
    R17ClockChecks.yes(good.read()==500L,"progress")
    R17ClockChecks.yes(good.read()==500L,"pause plateau allowed")
    tick=700
    R17ClockChecks.yes(good.read()==700L,"forward")
    tick=699
    R17ClockChecks.yes(good.read()==null,"regression rejected")
    R17ClockChecks.yes(good.faulted,"regression sticky")
    tick=900
    R17ClockChecks.yes(good.read()==null,"never resurrect same output")
    val missing=Wave2UsbPlayoutClockFence{null}
    R17ClockChecks.yes(missing.read()==null,"missing evidence")
    R17ClockChecks.yes(missing.faulted,"missing sticky")
    val bad=Wave2UsbPlayoutClockFence{-1L}
    R17ClockChecks.yes(bad.read()==null,"negative evidence")
    R17ClockChecks.yes(bad.faulted,"negative sticky")
    val thrown=Wave2UsbPlayoutClockFence { throw IllegalStateException("clock disconnected") }
    R17ClockChecks.yes(thrown.read()==null,"clock exception fail closed")
    R17ClockChecks.yes(thrown.faulted,"clock error sticky")
    var n=0L
    val independent=Wave2UsbPlayoutClockFence { ++n }
    R17ClockChecks.yes(independent.read()==1L,"per-instance time")
    R17ClockChecks.yes(independent.read()==2L,"per-instance movement")
    independent.invalidate()
    R17ClockChecks.yes(independent.read()==null,"explicit revoke")
    R17ClockChecks.yes(n==2L,"no reading after revocation")
    val high=Wave2UsbPlayoutClockFence { Long.MAX_VALUE }
    R17ClockChecks.yes(high.read()==Long.MAX_VALUE,"no time overflow")
    R17ClockChecks.yes(high.read()==Long.MAX_VALUE,"high monotonic")
    R17ClockChecks.yes(R17ClockChecks.count>=18,"coverage")
    lateinit var revokedInCallback: Wave2UsbPlayoutClockFence
    revokedInCallback=Wave2UsbPlayoutClockFence { revokedInCallback.invalidate(); 42L }
    R17ClockChecks.yes(revokedInCallback.read()==null && revokedInCallback.faulted,"reentrant revoke wins")
    lateinit var recursive: Wave2UsbPlayoutClockFence
    recursive=Wave2UsbPlayoutClockFence { recursive.read(); 42L }
    R17ClockChecks.yes(recursive.read()==null && recursive.faulted,"recursive clock read fails closed")
    val entered=java.util.concurrent.CountDownLatch(1)
    val resume=java.util.concurrent.CountDownLatch(1)
    val result=java.util.concurrent.atomic.AtomicReference<Long?>(-1L)
    val racing=Wave2UsbPlayoutClockFence { entered.countDown(); check(resume.await(5,java.util.concurrent.TimeUnit.SECONDS)); 42L }
    val t=Thread { result.set(racing.read()) }; t.start()
    try {
        check(entered.await(5,java.util.concurrent.TimeUnit.SECONDS))
        racing.invalidate()
    } finally { resume.countDown(); t.join(5000) }
    R17ClockChecks.yes(!t.isAlive && result.get()==null && racing.faulted,"cross-thread revoke before external receipt")
    println("MEGA_WAVE_R17_USB_CLOCK=${R17ClockChecks.count}/${R17ClockChecks.count} PASS")
}
