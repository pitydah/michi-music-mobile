package android.os

/** Host-only clock shim; Android production uses elapsedRealtimeNanos including suspend. */
object SystemClock { @JvmStatic fun elapsedRealtimeNanos(): Long = System.nanoTime() }
