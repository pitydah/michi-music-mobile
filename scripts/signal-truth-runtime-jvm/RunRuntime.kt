package org.michimusic.player
import org.junit.Test
fun main() {
    val suites = listOf(SignalTruthRuntimeWiringTest(), SignalTruthPcmTapHeartbeatTest(), SignalTruthQueueEntryPolicyTest())
    val cases = suites.flatMap { instance ->
        instance.javaClass.methods.filter { it.getAnnotation(Test::class.java) != null }
            .map { instance to it }
    }.sortedBy { it.second.name }
    require(cases.size == 29) { "Expected 11 tracker + 7 PCM tap + 11 queue-owner tests, found ${cases.size}" }
    for ((instance, method) in cases) {
        try { method.invoke(instance); println("PASS " + method.name) }
        catch (e: java.lang.reflect.InvocationTargetException) {
            throw AssertionError("FAIL ${method.name}", e.targetException)
        }
    }
    println("SIGNAL_TRUTH_RUNTIME_JVM=${cases.size}/${cases.size}_PASS")
}
