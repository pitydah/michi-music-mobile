package org.michimusic.player

/** Bounded by the observed queue, not playback history. Invalid observations never
 * erase prior bindings; a conflicting occurrence cannot be legitimized by a second read. */
internal class UI9OccurrenceLedger<T> {
    private var bound = emptyMap<String, T>()
    private var quarantined = emptySet<String>()
    private var quarantineOverflow = false

    /** Retain rejected tokens until a coherent vector removes them. In pathological
     * sequences fail closed instead of retaining unbounded history. */
    fun reject(keys: Set<String>) {
        if (quarantineOverflow) return
        val next = quarantined + keys
        if (next.size > 4096) {
            quarantined = emptySet()
            quarantineOverflow = true
        } else quarantined = next
    }

    fun accepts(vector: List<Pair<String, T>>): Boolean {
        if (quarantineOverflow && vector.isNotEmpty()) return false
        if (vector.any { it.first.isBlank() } || vector.map { it.first }.toSet().size != vector.size) return false
        // Do not accept a quarantined token while it remains in the observed vector.
        return vector.all { (key, value) -> key !in quarantined && (!bound.containsKey(key) || bound[key] == value) }
    }

    fun observe(vector: List<Pair<String, T>>): Boolean {
        if (!accepts(vector)) return false
        bound = vector.toMap()
        quarantined = emptySet()
        quarantineOverflow = false
        return true
    }
}
