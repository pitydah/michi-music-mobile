package org.michimusic.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Deterministic concurrency & failure tests for R23-AUD-03:
 * proves `MusicRootPreferences` uses a single universal leaf lock (`stateLock`) with zero
 * AB-BA lock inversion, atomic root/stamp reads, monotonic A->B->A epochs, and fail-closed writes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class MusicRootPreferencesConcurrencyTest {

    private class ControlledSharedPreferences(
        private val delegate: SharedPreferences,
        private val failCommit: AtomicBoolean = AtomicBoolean(false),
        private val onGetString: (() -> Unit)? = null,
        private val onBeforeCommit: (() -> Unit)? = null,
    ) : SharedPreferences by delegate {
        override fun getString(key: String?, defValue: String?): String? {
            onGetString?.invoke()
            return delegate.getString(key, defValue)
        }

        override fun edit(): SharedPreferences.Editor {
            val base = delegate.edit()
            return object : SharedPreferences.Editor {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { base.putString(key, value) }
                override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { base.putStringSet(key, values) }
                override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { base.putInt(key, value) }
                override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { base.putLong(key, value) }
                override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { base.putFloat(key, value) }
                override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { base.putBoolean(key, value) }
                override fun remove(key: String?): SharedPreferences.Editor = apply { base.remove(key) }
                override fun clear(): SharedPreferences.Editor = apply { base.clear() }
                override fun apply() {
                    if (!failCommit.get()) base.apply()
                }
                override fun commit(): Boolean {
                    onBeforeCommit?.invoke()
                    if (failCommit.get()) return false
                    return base.commit()
                }
            }
        }
    }

    @Test
    fun `cold cache concurrent read and write never deadlock`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backing = ctx.getSharedPreferences("r24_cold_${System.nanoTime()}", Context.MODE_PRIVATE)
        val enteredRead = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val readOnce = AtomicBoolean(false)
        val wrapper = ControlledSharedPreferences(
            delegate = backing,
            onGetString = {
                if (readOnce.compareAndSet(false, true)) {
                    enteredRead.countDown()
                    releaseRead.await(5, TimeUnit.SECONDS)
                }
            },
        )
        val prefsReader = MusicRootPreferences(wrapper)
        val prefsWriter = MusicRootPreferences(wrapper)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val readFuture: Future<Pair<MusicRoot, MusicRootStamp>> = pool.submit<Pair<MusicRoot, MusicRootStamp>> {
                prefsReader.currentRootAndStamp()
            }
            assertTrue("Reader should enter cold SharedPreferences read", enteredRead.await(5, TimeUnit.SECONDS))
            val writeFuture: Future<Boolean> = pool.submit<Boolean> {
                prefsWriter.setCustomRoot(Uri.parse("content://example/tree/A"), "A", "safroot_a")
            }
            releaseRead.countDown()
            val readSnapshot = readFuture.get(5, TimeUnit.SECONDS)
            assertTrue(readSnapshot.first.isDefault)
            assertTrue(writeFuture.get(5, TimeUnit.SECONDS))
            val after = prefsReader.currentRootAndStamp()
            assertEquals("safroot_a", after.first.sourceId)
            assertEquals("safroot_a", after.second.sourceId)
            assertEquals(1L, after.second.epoch)
        } finally {
            releaseRead.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `concurrent readers and writers across instances preserve atomic root-stamp consistency`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backing = ctx.getSharedPreferences("r24_stress_${System.nanoTime()}", Context.MODE_PRIVATE)
        val wrapper = ControlledSharedPreferences(backing)
        val instances = List(4) { MusicRootPreferences(wrapper) }
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val writeCounter = AtomicInteger(0)
        val maxEpochSeen = AtomicLong(0L)
        try {
            val tasks = ArrayList<Future<*>>()
            repeat(4) { writerIdx ->
                tasks += pool.submit {
                    try {
                        start.await(5, TimeUnit.SECONDS)
                        val p = instances[writerIdx]
                        repeat(40) { step ->
                            val label = if ((step + writerIdx) % 2 == 0) "A" else "B"
                            val src = "safroot_${label.lowercase()}"
                            val ok = if (step % 5 == 0) {
                                p.restoreDefault()
                            } else {
                                p.setCustomRoot(Uri.parse("content://example/tree/$label"), label, src)
                            }
                            if (!ok) error("Unexpected commit failure")
                            writeCounter.incrementAndGet()
                        }
                    } catch (t: Throwable) {
                        errors += t
                    }
                }
            }
            repeat(4) { readerIdx ->
                tasks += pool.submit {
                    try {
                        start.await(5, TimeUnit.SECONDS)
                        val p = instances[readerIdx]
                        var prevEpoch = 0L
                        repeat(200) {
                            val (root, stamp) = p.currentRootAndStamp()
                            val expectedSource = if (root.isDefault) "device_music_root" else root.sourceId.orEmpty()
                            assertEquals("Root/stamp mismatch: $root vs $stamp", expectedSource, stamp.sourceId)
                            assertTrue("Epoch regressed: ${stamp.epoch} < $prevEpoch", stamp.epoch >= prevEpoch)
                            prevEpoch = stamp.epoch
                            maxEpochSeen.accumulateAndGet(stamp.epoch, ::maxOf)
                        }
                    } catch (t: Throwable) {
                        errors += t
                    }
                }
            }
            start.countDown()
            tasks.forEach { it.get(15, TimeUnit.SECONDS) }
            assertTrue("Concurrent errors: $errors", errors.isEmpty())
            assertEquals(160, writeCounter.get())
            assertEquals(160L, instances.first().currentRootStamp().epoch)
            assertTrue(maxEpochSeen.get() <= 160L)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `failed commit never publishes new root or advances stamp and A-B-A stays monotonic`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backing = ctx.getSharedPreferences("r24_fail_${System.nanoTime()}", Context.MODE_PRIVATE)
        val failFlag = AtomicBoolean(false)
        val wrapper = ControlledSharedPreferences(backing, failCommit = failFlag)
        val prefs = MusicRootPreferences(wrapper)
        val a = Uri.parse("content://example/tree/A")
        val b = Uri.parse("content://example/tree/B")

        assertTrue(prefs.setCustomRoot(a, "A", "safroot_a"))
        val stampA1 = prefs.currentRootStamp()
        assertEquals("safroot_a", stampA1.sourceId)

        failFlag.set(true)
        assertFalse(prefs.setCustomRoot(b, "B", "safroot_b"))
        assertEquals("safroot_a", prefs.currentRoot().sourceId)
        assertEquals(stampA1, prefs.currentRootStamp())
        assertFalse(prefs.restoreDefault())
        assertEquals("safroot_a", prefs.currentRoot().sourceId)
        assertEquals(stampA1, prefs.currentRootStamp())

        failFlag.set(false)
        assertTrue(prefs.setCustomRoot(b, "B", "safroot_b"))
        val stampB = prefs.currentRootStamp()
        assertTrue(prefs.setCustomRoot(a, "A", "safroot_a"))
        val stampA2 = prefs.currentRootStamp()
        assertNotEquals(stampA1, stampA2)
        assertTrue(stampB.epoch > stampA1.epoch && stampA2.epoch > stampB.epoch)
    }

    @Test
    fun `cold cache failed commit that mutates backing in-memory never leaks uncommitted root`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backing = ctx.getSharedPreferences("r24_cold_fail_${System.nanoTime()}", Context.MODE_PRIVATE)
        val wrapper = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val base = backing.edit()
                return object : SharedPreferences.Editor {
                    override fun putString(key: String?, value: String?) = apply { base.putString(key, value) }
                    override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { base.putStringSet(key, values) }
                    override fun putInt(key: String?, value: Int) = apply { base.putInt(key, value) }
                    override fun putLong(key: String?, value: Long) = apply { base.putLong(key, value) }
                    override fun putFloat(key: String?, value: Float) = apply { base.putFloat(key, value) }
                    override fun putBoolean(key: String?, value: Boolean) = apply { base.putBoolean(key, value) }
                    override fun remove(key: String?) = apply { base.remove(key) }
                    override fun clear() = apply { base.clear() }
                    override fun apply() { base.apply() }
                    override fun commit(): Boolean {
                        // Simulate Android SharedPreferencesImpl mutating mMap before disk flush fails.
                        base.commit()
                        return false
                    }
                }
            }
        }
        val prefs = MusicRootPreferences(wrapper)
        // Cache is intentionally cold (no prior currentRoot/currentRootStamp call).
        assertFalse(prefs.setCustomRoot(Uri.parse("content://example/tree/Bad"), "Bad", "safroot_bad"))
        assertTrue(prefs.currentRoot().isDefault)
        assertEquals("device_music_root", prefs.currentRootStamp().sourceId)
        assertEquals(0L, prefs.currentRootStamp().epoch)
    }

    @Test
    fun `pendingSafCleanups persists across fresh MusicRootPreferences instances`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backing = ctx.getSharedPreferences("r24_pending_${System.nanoTime()}", Context.MODE_PRIVATE)
        val p1 = MusicRootPreferences(backing)
        assertTrue(p1.pendingSafCleanups().isEmpty())
        val expected = mapOf(
            "safroot_a" to SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
            "safroot_b" to SafSourceRemovalReason.STAGED_ROLLBACK,
            "saf_root" to SafSourceRemovalReason.LEGACY_SOURCE_MIGRATED,
        )
        assertTrue(p1.savePendingSafCleanups(expected))
        val p2 = MusicRootPreferences(backing)
        assertEquals(expected, p2.pendingSafCleanups())
        assertTrue(p2.savePendingSafCleanups(emptyMap()))
        assertTrue(p1.pendingSafCleanups().isEmpty())
    }

    @Test
    fun `R24_AUD_01 saveRootWithSafState persists root epoch cleanups and reconcile marker in one commit`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backing = ctx.getSharedPreferences("r25_atomic_${System.nanoTime()}", Context.MODE_PRIVATE)
        val commitCount = AtomicInteger(0)
        val failCommit = AtomicBoolean(false)
        val wrapper = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val base = backing.edit()
                return object : SharedPreferences.Editor {
                    override fun putString(key: String?, value: String?) = apply { base.putString(key, value) }
                    override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { base.putStringSet(key, values) }
                    override fun putInt(key: String?, value: Int) = apply { base.putInt(key, value) }
                    override fun putLong(key: String?, value: Long) = apply { base.putLong(key, value) }
                    override fun putFloat(key: String?, value: Float) = apply { base.putFloat(key, value) }
                    override fun putBoolean(key: String?, value: Boolean) = apply { base.putBoolean(key, value) }
                    override fun remove(key: String?) = apply { base.remove(key) }
                    override fun clear() = apply { base.clear() }
                    override fun apply() { base.apply() }
                    override fun commit(): Boolean {
                        commitCount.incrementAndGet()
                        if (failCommit.get()) {
                            // Simulate Android SharedPreferencesImpl mutating in-memory map before flush fails.
                            base.commit()
                            return false
                        }
                        return base.commit()
                    }
                }
            }
        }
        val prefs1 = MusicRootPreferences(wrapper)
        val rootB = MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = "content://example/tree/B",
            displayName = "B",
            sourceId = "safroot_b",
        )
        assertTrue(
            prefs1.saveRootWithSafState(
                root = rootB,
                enqueuePendingCleanup = "safroot_a" to SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                pendingReconcileSourceId = "safroot_b",
            ),
        )
        assertEquals("Root + epoch + pending cleanup + pending reconcile MUST be ONE commit", 1, commitCount.get())

        val prefs2 = MusicRootPreferences(backing)
        assertEquals("safroot_b", prefs2.currentRoot().sourceId)
        assertEquals(1L, prefs2.currentRootStamp().epoch)
        assertEquals(
            mapOf("safroot_a" to SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED),
            prefs2.pendingSafCleanups(),
        )
        assertEquals("safroot_b", prefs2.pendingSafReconcileSource())

        // Clearing reconcile marker persists across fresh instance
        assertTrue(prefs2.savePendingSafReconcileSource(null))
        assertEquals(null, MusicRootPreferences(backing).pendingSafReconcileSource())

        // Cold-cache failed saveRootWithSafState never leaks uncommitted root, cleanup, or reconcile marker
        val coldBacking = ctx.getSharedPreferences("r25_cold_atomic_${System.nanoTime()}", Context.MODE_PRIVATE)
        val failColdCommit = AtomicBoolean(true)
        val coldFailWrapper = object : SharedPreferences by coldBacking {
            override fun edit(): SharedPreferences.Editor {
                val base = coldBacking.edit()
                return object : SharedPreferences.Editor {
                    override fun putString(key: String?, value: String?) = apply { base.putString(key, value) }
                    override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { base.putStringSet(key, values) }
                    override fun putInt(key: String?, value: Int) = apply { base.putInt(key, value) }
                    override fun putLong(key: String?, value: Long) = apply { base.putLong(key, value) }
                    override fun putFloat(key: String?, value: Float) = apply { base.putFloat(key, value) }
                    override fun putBoolean(key: String?, value: Boolean) = apply { base.putBoolean(key, value) }
                    override fun remove(key: String?) = apply { base.remove(key) }
                    override fun clear() = apply { base.clear() }
                    override fun apply() { base.apply() }
                    override fun commit(): Boolean {
                        if (failColdCommit.get()) {
                            // First mutate in-memory map like Android SharedPreferencesImpl, then return false
                            base.commit()
                            return false
                        }
                        return base.commit()
                    }
                }
            }
        }
        val coldPrefs = MusicRootPreferences(coldFailWrapper)
        assertFalse(
            coldPrefs.saveRootWithSafState(
                root = rootB,
                enqueuePendingCleanup = "safroot_a" to SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                pendingReconcileSourceId = "safroot_b",
                pendingReconcileVerifiedEmpty = true,
            ),
        )
        assertTrue(coldPrefs.currentRoot().isDefault)
        assertEquals(0L, coldPrefs.currentRootStamp().epoch)
        assertTrue(coldPrefs.pendingSafCleanups().isEmpty())
        assertEquals(null, coldPrefs.pendingSafReconcileState())

        // Subsequent unrelated commit (recordScan) MUST NOT flush the failed root/cleanup/reconcile marker
        // because restoreSnapshotToPrefsLocked rolled back SharedPreferencesImpl.mMap.
        failColdCommit.set(false)
        assertTrue(coldPrefs.recordScan(trackCount = 0, sourceId = "device_music_root"))
        val reloadedAfterScan = MusicRootPreferences(coldBacking)
        assertTrue(reloadedAfterScan.currentRoot().isDefault)
        assertEquals(0L, reloadedAfterScan.currentRootStamp().epoch)
        assertTrue(reloadedAfterScan.pendingSafCleanups().isEmpty())
        assertEquals(null, reloadedAfterScan.pendingSafReconcileState())
    }
}
