package android.os
/** JVM shape only; production uses Android elapsedRealtime since boot. */
object SystemClock { @JvmStatic fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000L }
