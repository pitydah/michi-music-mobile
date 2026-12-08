package org.michimusic.mobile.ui.components

/** Stable, Bundle-compatible keys. The ordinal is local to a duplicate identity, never global. */
internal fun ui9StableKeys(namespace: String, identities: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return identities.map { identity ->
        val occurrence = seen.getOrDefault(identity, 0)
        seen[identity] = occurrence + 1
        "${namespace.length}:$namespace${identity.length}:$identity:$occurrence"
    }
}

internal data class UI9ScrollAnchor(val key: String, val index: Int, val offset: Int)
internal data class UI9ScrollPosition(val index: Int, val offset: Int)

/** Indexed lazy intervals; no materialization of all row contents and no disk or catalog queries. */
internal class UI9ScrollKeys {
    private data class Interval(val start: Int, val count: Int, val key: ((Int) -> Any)?)
    private val intervals = ArrayList<Interval>()
    var size: Int = 0
        private set

    fun add(count: Int, key: ((Int) -> Any)?) {
        require(count >= 0 && count <= Int.MAX_VALUE - size)
        if (count == 0) return
        intervals += Interval(size, count, key)
        size += count
    }

    fun keyAt(index: Int): String? {
        val interval = intervals.firstOrNull { index >= it.start && index - it.start < it.count }
            ?: return null
        return interval.key?.invoke(index - interval.start) as? String
    }

    /** Only used for a saved anchor; a live list is anchored by the native Compose key. */
    fun restore(anchor: UI9ScrollAnchor?): UI9ScrollPosition? {
        if (size == 0) return null
        if (anchor == null) return UI9ScrollPosition(0, 0)
        var exact = -1
        for (interval in intervals) {
            val key = interval.key ?: continue
            for (local in 0 until interval.count) {
                if (key(local) == anchor.key) {
                    // A duplicate key has no unique restoration authority.
                    if (exact >= 0) return fallback(anchor)
                    exact = interval.start + local
                }
            }
        }
        return if (exact >= 0) UI9ScrollPosition(exact, anchor.offset.coerceAtLeast(0)) else fallback(anchor)
    }

    private fun fallback(anchor: UI9ScrollAnchor) = UI9ScrollPosition(anchor.index.coerceIn(0, size - 1), 0)

    /** Do not save a pre-remeasure layout from a different snapshot. */
    fun capture(key: Any?, index: Int, offset: Int): UI9ScrollAnchor? {
        val expected = keyAt(index) ?: return null
        return if (key == expected && offset >= 0) UI9ScrollAnchor(expected, index, offset) else null
    }

    companion object {
        fun from(keys: List<String>) = UI9ScrollKeys().apply { add(keys.size) { keys[it] } }
    }
}

/** Per-screen state, bounded to one anchor; owner is checked even across process recreation. */
internal class UI9ScrollMemory(val owner: String, var anchor: UI9ScrollAnchor? = null) {
    var readCurrent: (() -> UI9ScrollAnchor?)? = null
    fun save(): List<Any> {
        val value = readCurrent?.invoke() ?: anchor
        return if (value == null) listOf(owner) else listOf(owner, value.key, value.index, value.offset)
    }
    companion object {
        fun restore(owner: String, saved: List<Any>): UI9ScrollMemory {
            if (saved.size != 4 || saved[0] != owner) return UI9ScrollMemory(owner)
            val key = saved[1] as? String ?: return UI9ScrollMemory(owner)
            val index = saved[2] as? Int ?: return UI9ScrollMemory(owner)
            val offset = saved[3] as? Int ?: return UI9ScrollMemory(owner)
            return UI9ScrollMemory(owner, UI9ScrollAnchor(key, index, offset).takeIf { index >= 0 && offset >= 0 })
        }
    }
}
