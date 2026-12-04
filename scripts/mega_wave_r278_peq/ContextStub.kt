package android.content

class Context {
    companion object { const val MODE_PRIVATE = 0 }
    private val stores = mutableMapOf<String, SharedPreferences>()
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = stores.getOrPut(name) { SharedPreferences() }
}
class SharedPreferences {
    private val data = mutableMapOf<String, Any?>()
    fun getString(key: String, default: String?): String? = data[key] as? String ?: default
    fun getBoolean(key: String, default: Boolean): Boolean = data[key] as? Boolean ?: default
    fun getFloat(key: String, default: Float): Float = data[key] as? Float ?: default
    @Suppress("UNCHECKED_CAST")
    fun getStringSet(key: String, default: Set<String>): Set<String> = (data[key] as? Set<String>) ?: default
    fun edit() = Editor()
    inner class Editor {
        private val changes = mutableMapOf<String, Any?>()
        fun putString(k: String, v: String?) = apply { changes[k] = v }
        fun putBoolean(k: String, v: Boolean) = apply { changes[k] = v }
        fun putFloat(k: String, v: Float) = apply { changes[k] = v }
        fun putStringSet(k: String, v: Set<String>) = apply { changes[k] = v.toSet() }
        fun remove(k: String) = apply { changes[k] = null }
        fun apply() { changes.forEach { (k,v) -> if (v == null) data.remove(k) else data[k] = v } }
    }
}
