package android.content
open class Context {
    open val applicationContext: Context get() = this
    open fun getSystemService(key: String): Any? = null
    companion object { const val CONNECTIVITY_SERVICE="connectivity"; const val WIFI_SERVICE="wifi" }
}
