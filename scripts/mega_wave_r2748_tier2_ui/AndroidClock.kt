package android.os
object SystemClock { @Volatile var now = 10_000L; fun elapsedRealtime() = now }
class Looper { companion object { private val main = Looper(); fun myLooper() = main; fun getMainLooper() = main } }
