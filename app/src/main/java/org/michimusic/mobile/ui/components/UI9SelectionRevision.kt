package org.michimusic.mobile.ui.components

/** Referential owner of a rendered collection. A stale callback can never resolve
 * itself against a newer revision even when the value of the row is identical. */
internal class UI9SelectionRevision<T : Any, K : Any>(rows: List<T>, identity: (T) -> K) {
    val rows: List<T> = rows.toList()
    private val indices = HashMap<K, Int>(rows.size)
    private val keys = this.rows.map(identity)
    private var retired = false
    init {
        keys.forEachIndexed { index, key ->
            if (indices.putIfAbsent(key, index) != null) indices[key] = -1
        }
    }
    val active: Boolean get() = !retired
    fun retire() { retired = true }
    fun index(key: K): Int? = if (!retired) indices[key]?.takeIf { it >= 0 } else null
    fun row(key: K): T? = index(key)?.let(rows::get)
    fun canDispatch(expected: UI9SelectionRevision<T, K>): Boolean = active && this === expected
}
