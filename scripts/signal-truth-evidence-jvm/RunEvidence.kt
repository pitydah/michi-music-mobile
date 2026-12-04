package org.michimusic.core.models

import org.junit.Test

fun main() {
    val instances = listOf(SignalTruthEvidenceTest(), SignalTruthRuntimeEvidenceGateTest())
    val cases = instances.flatMap { instance -> instance.javaClass.methods
        .filter { it.getAnnotation(Test::class.java) != null }
        .map { instance to it } }.sortedBy { it.second.name }
    require(cases.size == 55) { "Expected 30 contract + 25 runtime gate tests, found ${cases.size}" }
    cases.forEach { (instance, method) ->
        try {
            method.invoke(instance)
            println("PASS ${method.name}")
        } catch (error: java.lang.reflect.InvocationTargetException) {
            throw AssertionError("FAIL ${method.name}", error.targetException)
        }
    }
    println("SIGNAL_TRUTH_EVIDENCE_V1_JVM=${cases.size}/${cases.size}_PASS")
}
