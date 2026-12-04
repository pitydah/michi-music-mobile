package org.junit

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Test

object Assert {
    @JvmStatic fun assertTrue(value: Boolean) { check(value) { "Expected true" } }
    @JvmStatic fun assertFalse(value: Boolean) { check(!value) { "Expected false" } }
    @JvmStatic fun assertNull(value: Any?) { check(value == null) { "Expected null, got: $value" } }
    @JvmStatic fun assertNotNull(value: Any?) { check(value != null) { "Expected non-null" } }
    @JvmStatic fun assertEquals(expected: Any?, actual: Any?) {
        check(expected == actual) { "Expected: $expected, got: $actual" }
    }
}
