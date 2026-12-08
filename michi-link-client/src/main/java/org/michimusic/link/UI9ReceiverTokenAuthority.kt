package org.michimusic.link

/** Per-client lifecycle claims. Never let a retired HTTP response publish a token. */
internal class UI9ReceiverTokenAuthority {
    private var generation = 0L
    private var token: String? = null
    @Synchronized fun current(): String? = token
    @Synchronized fun replace(value: String?) { generation++; token = value?.takeIf { it.isNotBlank() } }
    @Synchronized fun beginCreate(): Long { generation++; token = null; return generation }
    @Synchronized fun publish(claim: Long, value: String): Boolean {
        if (claim != generation || value.isBlank()) return false
        token = value
        generation++ // consume the claim even if a duplicate response arrives
        return true
    }
    @Synchronized fun beginDelete(expected: String?): Long? {
        if (expected.isNullOrBlank() || expected != token) return null
        return ++generation
    }
    @Synchronized fun clear(claim: Long): Boolean {
        if (claim != generation) return false
        token = null
        generation++
        return true
    }
}
