package org.michimusic.mobile.playback

fun main() {
    val testClass = Wave2RtpSessionLeaseCoordinatorTest::class.java
    val instance = testClass.getDeclaredConstructor().newInstance()
    val tests = testClass.declaredMethods.filter { it.getAnnotation(org.junit.Test::class.java) != null }
    tests.sortedBy { it.name }.forEach { m ->
        try { m.invoke(instance); println("PASS ${m.name}") }
        catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
    }
    check(tests.size == 8) { "Expected 8 tests" }
    println("MEGA_WAVE_R27_5_WIRED_B_POLICY_JVM=${tests.size}/${tests.size} PASS")
}
