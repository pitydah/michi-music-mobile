package android.net.wifi
open class WifiManager {
    open fun createWifiLock(mode: Int, tag: String): WifiLock = WifiLock()
    open class WifiLock {
        open var isHeld: Boolean = false
        open fun setReferenceCounted(value: Boolean) {}
        open fun acquire() { isHeld=true }
        open fun release() { isHeld=false }
    }
    companion object { const val WIFI_MODE_FULL_LOW_LATENCY=4 }
}
