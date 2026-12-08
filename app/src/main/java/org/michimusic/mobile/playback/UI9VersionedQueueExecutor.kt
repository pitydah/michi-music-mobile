package org.michimusic.mobile.playback

import org.michimusic.link.dto.*

internal enum class UI9VersionedEditStatus { REJECTED, OBSOLETE, CONFIRMED, UNVERIFIED, WRITE_UNCERTAIN, PARTIAL }
internal data class UI9VersionedEditResult(val status: UI9VersionedEditStatus, val revision: UI9QueueRevision? = null)

/** The entire clear operation is not atomic; every delete is individually CAS-protected.
 * Stop on missing evidence, unexpected revision, or ownership loss. Never retry a write. */
internal suspend fun ui9ExecuteVersionedEdit(
    expected: UI9QueueRevision, expectedCurrentItem: String?, edit: UI9VersionedQueueMutation,
    current: () -> Boolean, read: suspend () -> QueueDto?,
    remove: suspend (UI9QueueRevision, Int) -> Boolean,
    reorder: suspend (UI9QueueRevision, List<String>) -> Boolean,
    insert: suspend (UI9QueueRevision, List<String>, Boolean) -> UI9VersionedAddReceipt?,
): UI9VersionedEditResult {
    fun result(status: UI9VersionedEditStatus, revision: UI9QueueRevision? = null) = UI9VersionedEditResult(status, revision)
    if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
    val before = read()
    if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
    if (before == null || !expected.exact(before.ui9Revision)) return result(UI9VersionedEditStatus.REJECTED)
    fun confirmed(after: QueueDto?): UI9VersionedEditResult = result(UI9VersionedEditStatus.CONFIRMED, after?.ui9Revision)
    return when (edit) {
        is UI9VersionedQueueMutation.Remove -> {
            if (edit.index !in expected.itemIds.indices) return result(UI9VersionedEditStatus.REJECTED)
            if (!remove(expected, edit.index)) return result(UI9VersionedEditStatus.WRITE_UNCERTAIN)
            if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
            val after = read()
            if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
            if (expected.removalObserved(after?.ui9Revision, edit.index)) confirmed(after) else result(UI9VersionedEditStatus.UNVERIFIED)
        }
        is UI9VersionedQueueMutation.Move -> {
            val ids = expected.movedIds(edit.from, edit.to) ?: return result(UI9VersionedEditStatus.REJECTED)
            if (!reorder(expected, ids)) return result(UI9VersionedEditStatus.WRITE_UNCERTAIN)
            if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
            val after = read()
            if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
            if (expected.moveObserved(after?.ui9Revision, edit.from, edit.to)) confirmed(after) else result(UI9VersionedEditStatus.UNVERIFIED)
        }
        is UI9VersionedQueueMutation.Insert -> {
            if (edit.trackIds.isEmpty() || edit.trackIds.any { it.isBlank() }) return result(UI9VersionedEditStatus.REJECTED)
            val index = if (!edit.next) expected.itemIds.size else {
                if (before.ui9CurrentItemId != expectedCurrentItem) return result(UI9VersionedEditStatus.REJECTED)
                if (expected.itemIds.isEmpty() && expectedCurrentItem == null && before.currentIndex == -1) 0
                else expected.itemIds.indexOf(expectedCurrentItem).takeIf { it >= 0 && it == before.currentIndex }?.plus(1)
                    ?: return result(UI9VersionedEditStatus.REJECTED)
            }
            val receipt = insert(expected, edit.trackIds, edit.next) ?: return result(UI9VersionedEditStatus.WRITE_UNCERTAIN)
            if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
            val after = read()
            if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
            // Shuffle may change physical order. The server command is still valid;
            // without this exact postimage do not claim a verified next placement.
            if (expected.insertionObserved(after?.ui9Revision, receipt, edit.trackIds, index)) confirmed(after)
            else result(UI9VersionedEditStatus.UNVERIFIED)
        }
        UI9VersionedQueueMutation.Clear -> {
            var revision = expected
            var snapshot: QueueDto = before
            var sent = false
            // Work is bounded by the original item vector; no new item may be deleted.
            repeat(expected.itemIds.size) {
                if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
                val index = revision.itemIds.indices.lastOrNull { revision.itemIds[it] != snapshot.ui9CurrentItemId }
                    ?: revision.itemIds.lastIndex
                if (index !in revision.itemIds.indices || revision.itemIds[index] !in expected.itemIds)
                    return result(if (sent) UI9VersionedEditStatus.PARTIAL else UI9VersionedEditStatus.REJECTED)
                if (!remove(revision, index)) return result(if (sent) UI9VersionedEditStatus.PARTIAL else UI9VersionedEditStatus.WRITE_UNCERTAIN)
                sent = true
                if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
                val after = read()
                if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
                val next = after?.ui9Revision
                if (next == null || !revision.removalObserved(next, index) || next.version - revision.version != 1L)
                    return result(UI9VersionedEditStatus.PARTIAL)
                revision = next
                snapshot = requireNotNull(after)
            }
            if (revision.itemIds.isEmpty() && snapshot.currentIndex == -1 && snapshot.ui9CurrentItemId == null) confirmed(snapshot)
            else result(UI9VersionedEditStatus.PARTIAL)
        }
    }
}

/** Atomic clear is now supported by the real producer. No per-item fallback on a lost ACK. */
internal suspend fun ui9ExecuteAtomicClear(expected: UI9QueueRevision, current: () -> Boolean,
    read: suspend () -> QueueDto?, clear: suspend (UI9QueueRevision) -> UI9AtomicClearReceipt?): UI9VersionedEditResult {
    fun result(status: UI9VersionedEditStatus, revision: UI9QueueRevision? = null) = UI9VersionedEditResult(status, revision)
    if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
    val before = read()
    if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
    if (!expected.exact(before?.ui9Revision)) return result(UI9VersionedEditStatus.REJECTED)
    if (expected.itemIds.isEmpty() && before?.currentIndex == -1 && before.ui9CurrentItemId == null)
        return result(UI9VersionedEditStatus.CONFIRMED, expected)
    val receipt = clear(expected)
    if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
    if (receipt == null) return result(UI9VersionedEditStatus.WRITE_UNCERTAIN)
    val after = read()
    if (!current()) return result(UI9VersionedEditStatus.OBSOLETE)
    return if (receipt.observed(expected, after?.ui9Revision) && after?.currentIndex == -1 && after.ui9CurrentItemId == null)
        result(UI9VersionedEditStatus.CONFIRMED, after.ui9Revision) else result(UI9VersionedEditStatus.UNVERIFIED)
}
