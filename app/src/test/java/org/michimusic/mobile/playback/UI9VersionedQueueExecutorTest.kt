package org.michimusic.mobile.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.link.dto.*

class UI9VersionedQueueExecutorTest {
    private val baseline = UI9QueueRevision("boot", "queue", 7, listOf("a1", "b1", "a2"), listOf("a", "b", "a"))
    private class Host(var revision: UI9QueueRevision, var active: String? = "b1") {
        var owner = true
        var calls = 0
        var reads = 0
        var beforeRead: (() -> Unit)? = null
        var beforeWrite: (() -> Unit)? = null
        var afterWrite: (() -> Unit)? = null
        var fail = false
        var receiptOverride: UI9VersionedAddReceipt? = null
        var lastPositionNext: Boolean? = null
        val deleted = mutableListOf<String>()
        fun read(): QueueDto {
            reads++
            beforeRead?.invoke()
            return QueueDto(tracks = revision.trackIds.map { QueueTrackDto(it) }, queueId = revision.queueId,
                currentIndex = revision.itemIds.indexOf(active), ui9Revision = revision, ui9CurrentItemId = active)
        }
        fun remove(r: UI9QueueRevision, index: Int): Boolean {
            calls++
            beforeWrite?.invoke()
            if (fail || !r.exact(revision)) return false
            val id = r.itemIds[index]
            deleted.add(id)
            revision = r.copy(version = r.version + 1, itemIds = r.itemIds.filterIndexed { i, _ -> i != index },
                trackIds = r.trackIds.filterIndexed { i, _ -> i != index })
            if (active == id) active = revision.itemIds.firstOrNull()
            afterWrite?.invoke()
            return true
        }
        fun reorder(r: UI9QueueRevision, ids: List<String>): Boolean {
            calls++
            beforeWrite?.invoke()
            if (fail || !r.exact(revision)) return false
            revision = r.copy(version = r.version + 1, itemIds = ids, trackIds = ids.map { r.trackIds[r.itemIds.indexOf(it)] })
            afterWrite?.invoke()
            return true
        }
        fun insert(r: UI9QueueRevision, ids: List<String>, next: Boolean): UI9VersionedAddReceipt? {
            calls++
            beforeWrite?.invoke()
            if (fail || !r.exact(revision)) return null
            lastPositionNext = next
            val index = if (next) r.itemIds.indexOf(active) + 1 else r.itemIds.size
            val added = ids.mapIndexed { i, _ -> if (i == 0) "new-${r.version}" else "new-${r.version}-$i" }
            revision = r.copy(version = r.version + 1, itemIds = r.itemIds.toMutableList().apply { addAll(index, added) },
                trackIds = r.trackIds.toMutableList().apply { addAll(index, ids) })
            afterWrite?.invoke()
            return receiptOverride ?: UI9VersionedAddReceipt(added, added.zip(ids) { item, id -> UI9AddedQueueItem(item, id) },
                r.queueId, r.version + 1, r.bootId)
        }
        suspend fun run(expected: UI9QueueRevision, edit: UI9VersionedQueueMutation, current: String? = "b1") =
            ui9ExecuteVersionedEdit(expected, current, edit, { owner }, { read() },
                { r, i -> remove(r, i) }, { r, ids -> reorder(r, ids) }, { r, id, n -> insert(r, id, n) })
    }
    @Test fun removeSecondOccurrenceNotFirst() = runBlocking {
        val h = Host(baseline)
        val r = h.run(baseline, UI9VersionedQueueMutation.Remove(2))
        assertEquals(UI9VersionedEditStatus.CONFIRMED, r.status)
        assertEquals(listOf("a1", "b1"), h.revision.itemIds)
        assertEquals(listOf("a2"), h.deleted)
    }
    @Test fun reorderTwoEqualTracksStillChangesOccurrenceOrder() = runBlocking {
        val h = Host(baseline)
        val r = h.run(baseline, UI9VersionedQueueMutation.Move(0, 2))
        assertEquals(UI9VersionedEditStatus.CONFIRMED, r.status)
        assertEquals(listOf("b1", "a2", "a1"), h.revision.itemIds)
    }
    @Test fun appendDuplicateNeedsNewItemReceipt() = runBlocking {
        val h = Host(baseline)
        val r = h.run(baseline, UI9VersionedQueueMutation.Insert("a", false))
        assertEquals(UI9VersionedEditStatus.CONFIRMED, r.status)
        assertEquals(listOf("a1", "b1", "a2", "new-7"), h.revision.itemIds)
        assertEquals(false, h.lastPositionNext)
    }
    @Test fun insertNextUsesCurrentOccurrenceAndPosition() = runBlocking {
        val h = Host(baseline)
        val r = h.run(baseline, UI9VersionedQueueMutation.Insert("a", true))
        assertEquals(UI9VersionedEditStatus.CONFIRMED, r.status)
        assertEquals(listOf("a1", "b1", "new-7", "a2"), h.revision.itemIds)
        assertEquals(true, h.lastPositionNext)
    }
    @Test fun changedCurrentOccurrenceRejectsNextEvenWithSameVersion() = runBlocking {
        val h = Host(baseline, "a2")
        assertEquals(UI9VersionedEditStatus.REJECTED, h.run(baseline, UI9VersionedQueueMutation.Insert("c", true)).status)
        assertEquals(0, h.calls)
    }
    @Test fun emptyQueueAllowsNext() = runBlocking {
        val empty = baseline.copy(itemIds = emptyList(), trackIds = emptyList())
        val h = Host(empty, null)
        assertEquals(UI9VersionedEditStatus.CONFIRMED, h.run(empty, UI9VersionedQueueMutation.Insert("c", true), null).status)
        assertEquals(listOf("c"), h.revision.trackIds)
    }
    @Test fun preflightRejectsAbaAndBootChangeBeforeAnyWrite() = runBlocking {
        for (different in listOf(baseline.copy(version = 9), baseline.copy(bootId = "new"), baseline.copy(itemIds = listOf("a2", "b1", "a1")))) {
            val h = Host(different)
            assertEquals(UI9VersionedEditStatus.REJECTED, h.run(baseline, UI9VersionedQueueMutation.Remove(2)).status)
            assertEquals(0, h.calls)
        }
    }
    @Test fun serverCasConflictDoesNotRetryByIndex() = runBlocking {
        val h = Host(baseline)
        h.beforeWrite = { h.revision = h.revision.copy(version = 8) }
        assertEquals(UI9VersionedEditStatus.WRITE_UNCERTAIN, h.run(baseline, UI9VersionedQueueMutation.Remove(2)).status)
        assertEquals(1, h.calls)
        assertTrue(h.deleted.isEmpty())
    }
    @Test fun wrongReceiptItemOrRevisionNeverConfirms() = runBlocking {
        val h = Host(baseline)
        h.receiptOverride = UI9VersionedAddReceipt(listOf("a1"), emptyList(), "queue", 8, "boot")
        assertEquals(UI9VersionedEditStatus.UNVERIFIED, h.run(baseline, UI9VersionedQueueMutation.Insert("a", false)).status)
        assertEquals(1, h.calls)
    }
    @Test fun readbackWithUnexpectedForeignItemNeverConfirms() = runBlocking {
        val h = Host(baseline)
        h.afterWrite = { h.revision = h.revision.copy(version = 9, itemIds = h.revision.itemIds + "foreign", trackIds = h.revision.trackIds + "x") }
        assertEquals(UI9VersionedEditStatus.UNVERIFIED, h.run(baseline, UI9VersionedQueueMutation.Remove(2)).status)
        assertEquals(1, h.calls)
    }
    @Test fun clearDeletesOnlyOriginalOccurrencesAndActiveLast() = runBlocking {
        val h = Host(baseline)
        val r = h.run(baseline, UI9VersionedQueueMutation.Clear)
        assertEquals(UI9VersionedEditStatus.CONFIRMED, r.status)
        assertEquals(listOf("a2", "a1", "b1"), h.deleted)
        assertTrue(h.revision.itemIds.isEmpty())
        assertNull(h.active)
    }
    @Test fun clearStopsIfNewTrackAppearsBetweenDeletes() = runBlocking {
        val h = Host(baseline)
        h.afterWrite = { h.revision = h.revision.copy(version = h.revision.version + 1, itemIds = h.revision.itemIds + "foreign", trackIds = h.revision.trackIds + "x") }
        assertEquals(UI9VersionedEditStatus.PARTIAL, h.run(baseline, UI9VersionedQueueMutation.Clear).status)
        assertEquals(1, h.calls)
        assertTrue("foreign" in h.revision.itemIds)
    }
    @Test fun clearStopsOnRevisionJumpEvenWhenVectorMatches() = runBlocking {
        val h = Host(baseline)
        h.afterWrite = { h.revision = h.revision.copy(version = h.revision.version + 2) }
        assertEquals(UI9VersionedEditStatus.PARTIAL, h.run(baseline, UI9VersionedQueueMutation.Clear).status)
        assertEquals(1, h.calls)
    }
    @Test fun clearStopsOnSecondWriteConflict() = runBlocking {
        val h = Host(baseline)
        h.beforeWrite = { if (h.calls == 2) h.fail = true }
        assertEquals(UI9VersionedEditStatus.PARTIAL, h.run(baseline, UI9VersionedQueueMutation.Clear).status)
        assertEquals(2, h.calls)
        assertEquals(listOf("a2"), h.deleted)
    }
    @Test fun staleOwnerAfterReadOrWriteStopsFurtherWork() = runBlocking {
        val h = Host(baseline)
        h.beforeRead = { h.owner = false }
        assertEquals(UI9VersionedEditStatus.OBSOLETE, h.run(baseline, UI9VersionedQueueMutation.Clear).status)
        assertEquals(0, h.calls)
        val other = Host(baseline)
        other.afterWrite = { other.owner = false }
        assertEquals(UI9VersionedEditStatus.OBSOLETE, other.run(baseline, UI9VersionedQueueMutation.Clear).status)
        assertEquals(1, other.calls)
    }
    @Test fun invalidMoveOrRemoveNeverDispatch() = runBlocking {
        val h = Host(baseline)
        for (edit in listOf(UI9VersionedQueueMutation.Move(1, 1), UI9VersionedQueueMutation.Move(-1, 0), UI9VersionedQueueMutation.Remove(3))) {
            assertEquals(UI9VersionedEditStatus.REJECTED, h.run(baseline, edit).status)
        }
        assertEquals(0, h.calls)
    }
    @Test fun batchAppendPreservesOriginalOccurrencesAndCurrentTrack() = runBlocking {
        val h = Host(baseline)
        val r = h.run(baseline, UI9VersionedQueueMutation.Insert(listOf("a", "a", "b"), false))
        assertEquals(UI9VersionedEditStatus.CONFIRMED, r.status)
        assertEquals(listOf("a1", "b1", "a2", "new-7", "new-7-1", "new-7-2"), h.revision.itemIds)
        assertEquals("b1", h.active)
        assertEquals(1, h.calls)
    }
    @Test fun batchReceiptCannotRepeatItemIdOrCollapseTracks() = runBlocking {
        val h = Host(baseline)
        h.receiptOverride = UI9VersionedAddReceipt(listOf("new-7", "new-7"), emptyList(), "queue", 8, "boot")
        assertEquals(UI9VersionedEditStatus.UNVERIFIED, h.run(baseline, UI9VersionedQueueMutation.Insert(listOf("a", "a"), false)).status)
        assertEquals(1, h.calls)
    }
    @Test fun atomicClearOneRequestAndNewQueueId() = runBlocking {
        var live = baseline
        var calls = 0
        val result = ui9ExecuteAtomicClear(baseline, { true }, {
            QueueDto(tracks = live.trackIds.map { QueueTrackDto(it) }, queueId = live.queueId, ui9Revision = live,
                currentIndex = if (live.itemIds.isEmpty()) -1 else 1, ui9CurrentItemId = live.itemIds.getOrNull(1))
        }, { r ->
            calls++
            live = r.copy(queueId = "new-queue", version = r.version + 1, itemIds = emptyList(), trackIds = emptyList())
            UI9AtomicClearReceipt("deleted", r.queueId, live.version, r.bootId)
        })
        assertEquals(UI9VersionedEditStatus.CONFIRMED, result.status)
        assertEquals(1, calls)
    }
    @Test fun atomicClearConflictNeverRetries() = runBlocking {
        var calls = 0
        val result = ui9ExecuteAtomicClear(baseline, { true }, { Host(baseline).read() }, { calls++; null })
        assertEquals(UI9VersionedEditStatus.WRITE_UNCERTAIN, result.status)
        assertEquals(1, calls)
    }
    @Test fun atomicClearRejectsRetiredPreimageAndForeignAddition() = runBlocking {
        var calls = 0
        val r = ui9ExecuteAtomicClear(baseline, { true }, { Host(baseline.copy(version = 8)).read() }, { calls++; null })
        assertEquals(UI9VersionedEditStatus.REJECTED, r.status)
        assertEquals(0, calls)
        var reads = 0
        val result = ui9ExecuteAtomicClear(baseline, { true }, {
            if (++reads == 1) Host(baseline).read() else Host(baseline.copy(queueId = "new", version = 9,
                itemIds = listOf("foreign"), trackIds = listOf("x")), "foreign").read()
        }, { calls++; UI9AtomicClearReceipt("deleted", "queue", 8, "boot") })
        assertEquals(UI9VersionedEditStatus.UNVERIFIED, result.status)
        assertEquals(1, calls)
    }

}
