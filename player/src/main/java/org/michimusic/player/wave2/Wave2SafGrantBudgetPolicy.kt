package org.michimusic.player.wave2

/**
 * Conservative, Android-free SAF grant inventory policy for the library/restore UI.
 *
 * This policy DOES NOT authorize access. ContentResolver's current permission and
 * an actual open operation remain the authority. A tree grant must not be assumed
 * to authorize an arbitrary Document URI based on a string prefix. Explicit
 * ACTION_OPEN_DOCUMENT document grants are legitimate and must be retained.
 *
 * Reconcile grants by exact URI identity and flags obtained from the OS; never
 * manufacture permissions from a CUE FILE token, a filename, or MediaStore ID.
 */
object Wave2SafGrantBudgetPolicy {
    const val DEFAULT_CAPACITY = 512
    const val HISTORIC_CAPACITY = 128
    const val WARNING_PERCENT = 80

    enum class Kind { TREE, DOCUMENT, OTHER }

    data class Grant(
        val uri: String,
        val kind: Kind,
        val read: Boolean,
        val write: Boolean,
    )

    data class Audit(
        val capacity: Int,
        val grantsUsed: Int,
        val availableSlots: Int,
        val approachingLimit: Boolean,
        val overLimit: Boolean,
        val duplicateUris: Int,
        val readOnlyGrants: Int,
        val documentGrants: Int,
        val treeGrants: Int,
    )

    /** Call on the thread allowed to read the OS grant snapshot. No disk I/O here. */
    fun audit(grants: Collection<Grant>, capacity: Int): Audit {
        require(capacity > 0) { "SAF grant capacity must be positive" }
        // Count ALL entries for capacity (including entries we cannot classify).
        // Duplicate identifiers are reported instead of being silently collapsed.
        val count = grants.size
        val duplicates = count - grants.map { it.uri }.distinct().size
        val warningThreshold = (capacity.toLong() * WARNING_PERCENT + 99L) / 100L
        return Audit(
            capacity = capacity,
            grantsUsed = count,
            availableSlots = (capacity - count).coerceAtLeast(0),
            approachingLimit = count.toLong() >= warningThreshold,
            overLimit = count > capacity,
            duplicateUris = duplicates,
            readOnlyGrants = grants.count { it.read && !it.write },
            documentGrants = grants.count { it.kind == Kind.DOCUMENT },
            treeGrants = grants.count { it.kind == Kind.TREE },
        )
    }

    fun capacityForApi(apiLevel: Int): Int {
        require(apiLevel > 0)
        return if (apiLevel >= 30) DEFAULT_CAPACITY else HISTORIC_CAPACITY
    }

    /**
     * Exact persisted-grant evidence only. False means UNKNOWN, not DENIED:
     * a temporary grant, a tree-derived grant or MediaStore permission may work.
     * Never automatically delete library rows or block playback on false.
     */
    fun hasExactPersistedRead(grants: Collection<Grant>, documentUri: String): Boolean =
        documentUri.isNotBlank() && grants.any { it.read && it.uri == documentUri }

    /** Explicit-document grants are first-class; do not prune them by type. */
    fun removalCandidates(grants: Collection<Grant>): List<Grant> = emptyList()
}
