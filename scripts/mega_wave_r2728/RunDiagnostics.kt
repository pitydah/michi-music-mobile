package org.michimusic.core.diagnostics
import org.junit.Test
fun main() {
    val clazz = SignalTruthDiagnosticsExporterTest::class.java
    var n=0
    for (m in clazz.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }) {
        try { m.invoke(clazz.getDeclaredConstructor().newInstance()); n++; println("PASS ${m.name}") }
        catch (e: Throwable) { throw (e.cause ?: e) }
    }
    println("R27.28 DIAGNOSTICS $n/$n PASS")
}
