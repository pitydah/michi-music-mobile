package org.michimusic.r2710
import org.junit.Test
import org.michimusic.player.Wave2R2710StallEvidenceTest
import org.michimusic.player.Wave2R275WiredManualStallTest
import org.michimusic.player.Wave2BufferingStallWatchdogTest
fun main() {
    val suites=listOf(Wave2R2710StallEvidenceTest(),Wave2R275WiredManualStallTest(),Wave2BufferingStallWatchdogTest())
    var total=0
    for (suite in suites) for (m in suite.javaClass.declaredMethods.sortedBy { it.name }) {
        if (m.getAnnotation(Test::class.java)==null) continue
        try { m.invoke(suite); println("PASS ${m.name}"); total++ }
        catch(e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
    }
    check(total==37)
    var newCases=0
    fun test(ok:Boolean) { check(ok);newCases++ }
    val policy=org.michimusic.player.Wave2UserTogglePolicy
    test(policy.shouldPause(false,true,true,false,false,false))
    test(!policy.shouldPause(false,true,true,false,false,true))
    test(!policy.shouldPause(false,true,true,false,true,false))
    test(policy.shouldPause(true,true,false,true,true,true))
    test(policy.shouldPause(false,true,false,true,false,false))
    test(!policy.shouldPause(false,false,true,false,false,false))
    test(!policy.shouldPause(false,true,false,false,false,false))
    val gate=org.michimusic.player.ManualStallRetryGate()
    val hint=org.michimusic.player.Wave2ManualStallUiHint
    val identity=org.michimusic.player.ManualStallPlaybackIdentity("m","entry","content://x",0,1,"local_phone",true,1,1,true,false,1,1,false)
    hint.attach(gate)
    test(!hint.hasFreshTicket(100))
    test(gate.offer(identity,100))
    test(hint.hasFreshTicket(100))
    test(!hint.hasFreshTicket(99))
    test(!hint.hasFreshTicket(30101))
    val newer=org.michimusic.player.ManualStallRetryGate()
    hint.attach(newer); newer.offer(identity,200); hint.detach(gate)
    test(hint.hasFreshTicket(201))
    newer.onContextInvalidated(); test(!hint.hasFreshTicket(202))
    hint.detach(newer); test(!hint.hasFreshTicket(202))
    println("R2719_TOGGLE=$newCases/$newCases PASS")
    check(total==37) { "unexpected count $total" }; println("R2710_STALL=$total/$total PASS (host policy; Android NOT_RUN)")
}
