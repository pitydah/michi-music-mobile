package org.michimusic.player.wave2

import org.junit.Test

fun main() {
    var total = 0
    for (suite in listOf(Wave2CueImportPolicyTest(), Wave2CueExternalPickerTest())) {
    val tests = suite.javaClass.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
    for (method in tests) {
        method.invoke(suite)
        println("PASS CUE_IMPORT_${method.name}")
    }
    total += tests.size
    }
    require(total == 25) { "CUE import test inventory changed: $total" }
    println("MEGA_WAVE_CUE_IMPORT_JVM=$total/${total}_PASS")
}
