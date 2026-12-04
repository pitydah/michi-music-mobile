package org.michimusic.player
fun main(){
  val test=SignalTruthRouteObserverLifecycleTest()
  val methods=test.javaClass.declaredMethods.filter { it.getAnnotation(org.junit.Test::class.java)!=null }.sortedBy {it.name}
  require(methods.size == 17) { "Expected 17 route regression tests, found ${methods.size}" }
  var passed=0
  methods.forEach { m ->
    android.os.Build.VERSION.SDK_INT = m.getAnnotation(org.robolectric.annotation.Config::class.java)?.sdk?.singleOrNull() ?: 31
    try {m.invoke(test);println("PASS ${m.name}");passed++}
    catch(t:java.lang.reflect.InvocationTargetException){throw RuntimeException("FAIL ${m.name}",t.targetException)}
  }
  println("R50_ROUTE_SHAPE_HARNESS=${passed}/${methods.size}")
}
