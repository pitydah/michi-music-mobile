package org.michimusic.player

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

fun main() {
    run {
        var now = 100L; var raw: Int? = -10240; var count=0
        fun expect(ok:Boolean){check(ok);count++}
        fun monitor() = org.michimusic.player.wave2.Wave2UsbRegisterVolumeMonitor(-20.0){raw}
        val m=monitor(); expect(!m.current(now));expect(m.refresh{now});expect(m.current(now))
        now+=500;raw=-7680;expect(m.refresh{now});expect(m.current(now))
        now+=500;raw=-5119;expect(!m.refresh{now});raw=-10240;expect(!m.refresh{now});expect(!m.current(now))
        val expired=monitor();expect(expired.refresh{now});now+=1501;expect(!expired.current(now));expect(!expired.refresh{now})
        val fail=monitor();expect(fail.refresh{now});raw=null;now+=1;expect(!fail.refresh{now});expect(!fail.current(now))
        raw=-32768;val mute=monitor();expect(mute.refresh{now});mute.revoke();expect(!mute.refresh{now})
        raw=-10240;val rollback=monitor();expect(rollback.refresh{now});now--;expect(!rollback.refresh{now})
        val slow=org.michimusic.player.wave2.Wave2UsbRegisterVolumeMonitor(-20.0){now+=501;raw};expect(!slow.refresh{now})
        var delay=0L
        val late=org.michimusic.player.wave2.Wave2UsbRegisterVolumeMonitor(-20.0){now+=delay;raw}
        expect(late.refresh{now});now+=1400;delay=101;expect(!late.refresh{now});expect(!late.current(now))
        val invalid=org.michimusic.player.wave2.Wave2UsbRegisterVolumeMonitor(Double.NaN){raw};expect(!invalid.refresh{now})
        lateinit var race:org.michimusic.player.wave2.Wave2UsbRegisterVolumeMonitor
        race=org.michimusic.player.wave2.Wave2UsbRegisterVolumeMonitor(-20.0){race.revoke();raw};expect(!race.refresh{now});expect(!race.current(now))
        println("USB_REGISTER_MONITOR=$count/$count PASS")
    }

    var checks = 0
    fun verify(condition: Boolean) { check(condition) { "case ${checks + 1}" }; checks++ }
    for (start in listOf(0L, 123L, 1_000_000L, Long.MAX_VALUE - 30_000)) {
        for (offset in listOf(-1L, 0L, 1L, 29_999L, 30_000L)) {
            val t = Wave2Tier2ConsentTicket(start)
            verify(t.isFresh(start + offset) == (offset >= 0))
            verify(t.consume(start + offset) == (offset >= 0))
            verify(t.consume(start + maxOf(0L, offset)) == (offset < 0))
        }
    }
    verify(!Wave2Tier2ConsentTicket(-1L).consume(0))
    verify(!Wave2Tier2ConsentTicket(0L).consume(Long.MAX_VALUE))
    verify(!Wave2Tier2ConsentTicket(100L).consume(30_101L))
    repeat(20) {
        val t = Wave2Tier2ConsentTicket(1_000)
        val start = CountDownLatch(1)
        val won = AtomicInteger()
        val workers = List(8) { thread { start.await(); if (t.consume(1_001)) won.incrementAndGet() } }
        start.countDown(); workers.forEach { it.join() }
        verify(won.get() == 1)
    }
    println("TIER2_CONSENT_TICKET=$checks/$checks PASS")
    facadeCases()
    instrumentCases()
    tier2ProvisionCases()
    loopbackCases()
    usbProductionCases()
    usbOrdinaryAdmissionCases()
    usbIndependentPlayoutCases()
    playoutLoopbackCases()
}
