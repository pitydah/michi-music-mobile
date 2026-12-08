package org.michimusic.mobile.ui.screens

/** Derived from one immutable rendered vector. No disk/Room/SAF work or cache of old revisions. */
internal class UI9QueueDisplayIndex(val trackIds: List<String>,
    revision: org.michimusic.link.dto.UI9QueueRevision? = null) {
    val versionedItemIds = revision?.takeIf { it.valid() && it.trackIds == trackIds }?.itemIds
    // Local queues use occurrence IDs, so do not allocate a frequency table until needed.
    private val counts by lazy(LazyThreadSafetyMode.NONE) { trackIds.groupingBy { it }.eachCount() }
    val hasDuplicates: Boolean get() = versionedItemIds == null && counts.size != trackIds.size
    fun removalUnambiguous(index: Int): Boolean =
        index in trackIds.indices && (versionedItemIds != null || counts[trackIds[index]] == 1)
}
