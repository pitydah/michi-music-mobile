package org.junit

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Test

object Assert {
    @JvmStatic fun assertTrue(value: Boolean) { check(value) { "Expected true" } }
    @JvmStatic fun assertFalse(value: Boolean) { check(!value) { "Expected false" } }
    @JvmStatic fun assertEquals(expected: Any?, actual: Any?) {
        check(expected == actual) { "Expected: $expected, got: $actual" }
    }
}
