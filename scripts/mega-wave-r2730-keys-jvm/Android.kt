package android.os
object Build { object VERSION { var SDK_INT=32 } }
object SystemClock { var now=1000L; fun uptimeMillis()=now; fun elapsedRealtime()=now }
