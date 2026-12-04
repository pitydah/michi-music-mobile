package org.junit
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Test
object Assert {
    @JvmStatic fun assertTrue(value: Boolean) { check(value) { "Expected true" } }
    @JvmStatic fun assertFalse(value: Boolean) { check(!value) { "Expected false" } }
    @JvmStatic fun assertEquals(expected: Any?, actual: Any?) {
        if (expected != actual) throw AssertionError("Expected <$expected>, got <$actual>")
    }
    @JvmStatic fun assertEquals(expected: Float, actual: Float, delta: Float) {
        if (kotlin.math.abs(expected - actual) > delta) throw AssertionError("Expected $expected, got $actual, delta $delta")
    }
    @JvmStatic fun assertArrayEquals(expected: ByteArray, actual: ByteArray) {
        if (!expected.contentEquals(actual)) throw AssertionError("Byte arrays differ")
    }
}
