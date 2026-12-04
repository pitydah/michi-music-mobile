package org.michimusic.player.wave2

/**
 * Offline policy for restore-only SAF checks. A grant inventory is diagnostic;
 * it is never proof of access. A successful, fresh provider open is required
 * for every SAF document before a saved queue may be installed.
 *
 * Other content:// URIs (including MediaStore) and file/HTTP URIs are left to
 * their existing resolvers. Absence of an exact persisted grant is NOT a denial.
 */
internal object Wave2SafRestorePreflightPolicy {
    enum class Source { SAF_DOCUMENT, OTHER, CLASSIFICATION_UNKNOWN }
    enum class Read { VERIFIED, NOT_PROBED, FAILED }

    data class Entry(val uriPresent: Boolean, val source: Source, val read: Read)

    data class Verdict(
        val mayRestore: Boolean,
        val total: Int,
        val safDocumentsChecked: Int,
        val rejected: Int,
        val uncertain: Int,
    )

    fun evaluate(expectedCount: Int, entries: List<Entry>): Verdict {
        if (expectedCount <= 0 || entries.size != expectedCount) {
            return Verdict(false, entries.size, 0, 1, 0)
        }
        var checked = 0
        var rejected = 0
        var uncertain = 0
        entries.forEach { entry ->
            if (!entry.uriPresent) {
                rejected++
            } else when (entry.source) {
                Source.SAF_DOCUMENT -> when (entry.read) {
                    Read.VERIFIED -> checked++
                    Read.FAILED -> rejected++
                    Read.NOT_PROBED -> uncertain++
                }
                Source.OTHER -> if (entry.read != Read.NOT_PROBED) uncertain++
                Source.CLASSIFICATION_UNKNOWN -> uncertain++
            }
        }
        return Verdict(rejected == 0 && uncertain == 0, entries.size, checked, rejected, uncertain)
    }
}
