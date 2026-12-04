package org.michimusic.player.wave2

import org.junit.Test

fun main() {
    val suite = Wave2CueOwnedQueuePolicyTest()
    val tests = suite.javaClass.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
    for (method in tests) {
        method.invoke(suite)
        println("PASS CUE_OWNED_QUEUE_${method.name}")
    }
    require(tests.size == 20) { "CUE owned queue inventory changed: ${tests.size}" }
    println("MEGA_WAVE_CUE_OWNED_QUEUE_JVM=${tests.size}/${tests.size}_PASS")
}
