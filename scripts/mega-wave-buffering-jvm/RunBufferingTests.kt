package org.michimusic.player

/** Run the real JUnit-annotated policy tests without Android/Gradle. */
fun main() {
    val klass = Wave2BufferingStallWatchdogTest::class.java
    val instance = klass.getDeclaredConstructor().newInstance()
    var count = 0
    for (method in klass.declaredMethods.sortedBy { it.name }) {
        if (method.getAnnotation(org.junit.Test::class.java) == null) continue
        try {
            method.invoke(instance)
            println("PASS BUFFERING_STALL_${method.name}")
            count++
        } catch (exception: java.lang.reflect.InvocationTargetException) {
            System.err.println("FAIL BUFFERING_STALL_${method.name}: ${exception.targetException}")
            throw exception.targetException
        }
    }
    check(count == 19) { "Expected 19 buffering-stall tests, got $count" }
    println("MEGA_WAVE_R27_4_BUFFERING_STALL_JVM=$count/$count PASS")
}
