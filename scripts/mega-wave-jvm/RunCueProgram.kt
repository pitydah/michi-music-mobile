package org.michimusic.player.wave2

import org.junit.Test

fun main() {
    val suites = listOf(Wave2CueProgramTest(), Wave2CueSessionReceiptTest())
    var total = 0
    for (suite in suites) {
        val methods = suite.javaClass.declaredMethods
            .filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
        for (method in methods) {
            method.invoke(suite)
            println("PASS CUE_${suite.javaClass.simpleName}_${method.name}")
            total++
        }
    }
    require(total == 28) { "CUE test inventory changed: $total instead of 28" }
    println("MEGA_WAVE_CUE_JVM=$total/$total" + "_PASS")
}
