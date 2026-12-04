package org.junit
annotation class Test
object Assert {
 fun assertArrayEquals(a: ByteArray, b: ByteArray) { check(a.contentEquals(b)) }
 fun assertEquals(a: Int, b: Int) { check(a == b) }
 fun assertEquals(a: Long, b: Long) { check(a == b) }
 fun <T:Throwable> assertThrows(c: Class<T>, block: () -> Unit) { try { block() } catch(t:Throwable) { if(c.isInstance(t)) return; throw t }; error("Missing exception") }
}
