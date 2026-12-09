package android.os
class Handler(private val looper:Looper) {
    fun post(block: Runnable): Boolean { looper.executor.execute(block); return true }
}
class Looper {
    internal val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "route-shape-worker").apply { isDaemon = true }
    }
    companion object { fun getMainLooper()=Looper() }
}
class HandlerThread(name:String) {
    val looper = Looper()
    fun start() = Unit
}
object Build { object VERSION { @JvmField var SDK_INT: Int = 31 } }
