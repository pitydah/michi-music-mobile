package android.content
open class Context {
    companion object { const val USB_SERVICE = "usb" }
    open fun getSystemService(name: String): Any? = null
}
