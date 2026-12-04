package org.michimusic.r275wired

import org.junit.Test
import org.michimusic.player.Wave2R275WiredManualStallTest

fun main() {
    val instance=Wave2R275WiredManualStallTest()
    var count=0
    for(method in instance.javaClass.declaredMethods.sortedBy {it.name}) {
        if(method.getAnnotation(Test::class.java)==null) continue
        try { method.invoke(instance); println("PASS ${method.name}");count++ }
        catch(error: java.lang.reflect.InvocationTargetException) { throw error.targetException }
    }
    check(count==7) {"expected 7 runtime bridge tests, got $count"}
    println("MEGA_WAVE_R275_WIRED_JVM=$count/$count PASS (Android NOT_RUN)")
}
