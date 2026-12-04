package org.junit
@Target(AnnotationTarget.FUNCTION) annotation class Test
object Assert {
 @JvmStatic fun assertTrue(message:String,v:Boolean) {if (!v) throw AssertionError(message)}
 @JvmStatic fun assertTrue(v:Boolean) { check(v) {"expected true"} }
 @JvmStatic fun assertFalse(v:Boolean) { check(!v) {"expected false"} }
 @JvmStatic fun assertNull(v:Any?) { check(v==null) {"expected null: $v"} }
 @JvmStatic fun assertSame(expected:Any?,actual:Any?) { check(expected===actual){"expected reference $expected actual $actual"} }
 @JvmStatic fun assertEquals(expected:Any?,actual:Any?) { check(expected==actual) {"expected $expected actual $actual"} }
}
