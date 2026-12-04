package org.michimusic.player
import org.junit.Test
/** Called by RunQueue; not a standalone main. */
fun executeResolutionTests(): Int {
    val suite=SignalTruthQueueResolutionPolicyTest()
    val cases=suite.javaClass.methods.filter { it.getAnnotation(Test::class.java)!=null }
    require(cases.size==8) { "Expected eight resolver tests, got ${cases.size}" }
    cases.sortedBy { it.name }.forEach { method ->
        try {method.invoke(suite); println("PASS ${method.name}")}
        catch(e:java.lang.reflect.InvocationTargetException){throw AssertionError("FAIL ${method.name}",e.targetException)}
    }
    return cases.size
}
