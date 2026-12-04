package android.os
open class Bundle {
    private val data = mutableMapOf<String,Any>()
    fun putString(key: String, value: String) { data[key] = value }
    fun putInt(key: String, value: Int) { data[key] = value }
    fun putBoolean(key: String, value: Boolean) { data[key] = value }
    fun getInt(key: String, defaultValue: Int = 0): Int = data[key] as? Int ?: defaultValue
    fun getBoolean(key: String, defaultValue: Boolean = false): Boolean = data[key] as? Boolean ?: defaultValue
    fun getString(key: String): String? = data[key] as? String
}
