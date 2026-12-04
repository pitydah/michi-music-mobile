package org.michimusic.mobile.playback
import org.junit.Test
fun main() {
    val suites = listOf(SignalTruthRtpSenderReceiptV1Test())
    val methods = suites.flatMap { suite -> suite.javaClass.methods
        .filter { it.getAnnotation(Test::class.java) != null }.map { suite to it } }
    require(methods.size == 9) { "Expected 9 transport tests, found ${methods.size}" }
    methods.sortedBy { it.second.name }.forEach { (suite, test) ->
        try { test.invoke(suite); println("PASS ${test.name}") }
        catch (e: java.lang.reflect.InvocationTargetException) {
            throw AssertionError("FAIL ${test.name}", e.targetException)
        }
    }
    println("SIGNAL_TRUTH_TRANSPORT_JVM=${methods.size}/${methods.size}_PASS")
}
