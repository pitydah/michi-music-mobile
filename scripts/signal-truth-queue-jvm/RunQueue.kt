package org.michimusic.player
import org.junit.Test
fun main() {
    val cases = SignalTruthQueueMetadataBridgeTest().javaClass.methods.filter {
        it.getAnnotation(Test::class.java)!=null }
    require(cases.size==5) { "Expected 5 queue bridge tests, got ${cases.size}" }
    val suite=SignalTruthQueueMetadataBridgeTest()
    cases.sortedBy { it.name }.forEach { method ->
        try { method.invoke(suite); println("PASS ${method.name}") }
        catch(e:java.lang.reflect.InvocationTargetException){throw AssertionError("FAIL ${method.name}",e.targetException)}
    }
    val total = cases.size + executeResolutionTests()
    println("SIGNAL_TRUTH_QUEUE_METADATA_RESOLUTION_JVM=$total/$total"+"_PASS")
}
