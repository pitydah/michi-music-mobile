package org.michimusic.player.wave2
fun main() {
 val cls=Wave2AiffPcmTest::class.java
 val instance=cls.getDeclaredConstructor().newInstance()
 val methods=cls.declaredMethods.filter { it.isAnnotationPresent(org.junit.Test::class.java) }
 methods.forEach { m->m.invoke(instance);println("PASS ${m.name}") }
 println("PLAYER_TESTS=${methods.size}/${methods.size} PASS")
}
