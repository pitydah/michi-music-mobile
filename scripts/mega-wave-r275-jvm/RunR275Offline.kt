package org.michimusic.r275

import org.junit.Test
import org.michimusic.player.wave2.Wave2R275PlayerPoliciesTest
import org.michimusic.mobile.playback.Wave2R275AppPoliciesTest

fun main() {
    val classes: List<Class<*>> = listOf(
        Wave2R275PlayerPoliciesTest::class.java,
        Wave2R275AppPoliciesTest::class.java,
        R275HardeningTests::class.java,
    )
    var passed = 0
    for (klass in classes) {
        val instance = klass.getDeclaredConstructor().newInstance()
        for (method in klass.declaredMethods.sortedBy { it.name }) {
            if (method.getAnnotation(Test::class.java) == null) continue
            try {
                method.invoke(instance)
                println("PASS ${klass.simpleName}.${method.name}")
                passed++
            } catch (failure: java.lang.reflect.InvocationTargetException) {
                System.err.println("FAIL ${klass.simpleName}.${method.name}: ${failure.targetException}")
                throw failure.targetException
            }
        }
    }
    check(passed >= 18) { "Expected at least 18 R27.5 policy tests; ran $passed" }
    println("MEGA_WAVE_R27_5_POLICY_JVM=$passed/$passed PASS (pure Kotlin, Android NOT_RUN)")
}
