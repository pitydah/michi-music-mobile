package org.michimusic.player

/** A field operation cannot overwrite the other parameters of the current filter. */
enum class UI9PeqField { FREQUENCY, GAIN, Q }

internal fun ui9EditPeqField(band: PeqBand, field: UI9PeqField, value: Float): PeqBand? {
    if (!value.isFinite()) return null
    return when (field) {
        UI9PeqField.FREQUENCY -> band.copy(frequencyHz = value.coerceIn(20f, 20_000f))
        UI9PeqField.GAIN -> band.copy(gainDb = value.coerceIn(-12f, 12f))
        UI9PeqField.Q -> band.copy(q = value.coerceIn(0.3f, 8f))
    }
}

/**
 * One band editor, bound to a profile revision. Live updates are not disk writes.
 * Completion/cancellation/disposal retain the last accepted values. A replaced
 * profile rejects both late edits and late persistence; it is never restored by this lease.
 */
class UI9PeqEditLease internal constructor(
    private val editField: (UI9PeqField, Float) -> Boolean,
    private val persist: () -> Boolean,
) {
    private var closed = false
    private var dirty = false

    @Synchronized
    fun edit(field: UI9PeqField, value: Float): Boolean {
        if (closed || !editField(field, value)) return false
        dirty = true
        return true
    }

    @Synchronized
    fun finish(): Boolean {
        if (closed || !dirty) return false
        val written = persist()
        dirty = false
        return written
    }

    @Synchronized
    fun close() {
        if (closed) return
        try { finish() } finally { closed = true }
    }
}
