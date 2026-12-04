package org.michimusic.player

import org.junit.Test

/** Runs the ORIGINAL production JUnit test methods with minimal assertion stubs. */
fun main() {
    val instance = UsbHotplugRendererRecoveryTest()
    val tests = instance.javaClass.declaredMethods
        .filter { it.isAnnotationPresent(Test::class.java) }
        .sortedBy { it.name }
    require(tests.size == 13) { "Missing expected USB recovery regression cases" }
    tests.forEach { method ->
        method.invoke(instance)
        println("PASS USB_RECOVERY_${method.name}")
    }
    println("MEGA_WAVE_USB_RECOVERY_JVM=${tests.size}/${tests.size}_PASS")
}
