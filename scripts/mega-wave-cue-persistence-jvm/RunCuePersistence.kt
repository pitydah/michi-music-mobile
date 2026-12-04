package org.michimusic.player.wave2

import org.junit.Test

fun main() {
    val suite = Wave2CuePersistencePolicyTest()
    val cases = suite.javaClass.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
    require(cases.size == 12) { "Unexpected cue persistence test inventory: ${cases.size}" }
    cases.forEach { method ->
        method.invoke(suite)
        println("PASS R7_PERSISTENCE_${method.name}")
    }
    println("MEGA_WAVE_R7_CUE_PERSISTENCE_JVM=${cases.size}/${cases.size}_PASS")
}
