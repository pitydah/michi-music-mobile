package org.michimusic.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.security.MessageDigest
import java.util.WeakHashMap

/**
 * The local library has exactly one user-visible music root. The default root
 * is the primary storage's Music/ directory and includes every subdirectory.
 * A custom root is a persisted SAF tree and replaces the default completely;
 * imported single files outside that root never become library tracks.
 */
enum class MusicRootType { DEFAULT_MUSIC, CUSTOM_TREE }

data class MusicRoot(
    val type: MusicRootType = MusicRootType.DEFAULT_MUSIC,
    val treeUri: String? = null,
    val displayName: String = DEFAULT_DISPLAY_NAME,
    /** Stable hash of the provider + tree document id. Never an ephemeral row id. */
    val sourceId: String? = null,
) {
    val isDefault: Boolean get() = type == MusicRootType.DEFAULT_MUSIC

    val label: String
        get() = if (isDefault) DEFAULT_DISPLAY_NAME else displayName.ifBlank { CUSTOM_FALLBACK_NAME }

    companion object {
        const val DEFAULT_DISPLAY_NAME = "Music/"
        const val CUSTOM_FALLBACK_NAME = "Carpeta elegida"
        val Default = MusicRoot()
    }
}

/**
 * Legacy source used by the short-lived pre-LR-01 implementation. It is only
 * kept so an old index can be cleaned up; new roots always use [customRootSourceId].
 */
const val CUSTOM_ROOT_SOURCE_ID = "saf_root"

data class RootScanSummary(
    val atMillis: Long,
    val trackCount: Int,
    val error: String? = null,
    val sourceId: String? = null,
)

/** Root write generation, distinct from sourceId. A->B->A is never the same epoch. */
data class MusicRootStamp(val sourceId: String, val epoch: Long)

/** Durable active-root reconciliation obligation (R24-AUD-01 / R24-AUD-02). */
data class PendingSafReconcile(
    val sourceId: String,
    val verifiedEmpty: Boolean = false,
)

class MusicRootPreferences internal constructor(
    private val preferences: SharedPreferences,
) {
    private class Snapshot(
        val root: MusicRoot,
        val stamp: MusicRootStamp,
        val pendingCleanups: Map<String, SafSourceRemovalReason>,
        val pendingReconcile: PendingSafReconcile?,
    )

    private class CachedRootEntry(
        @Volatile var state: Snapshot? = null,
    )

    // In-memory entry handle resolved once; warm reads are completely lock-free (no fsync blocking).
    private val cacheEntry: CachedRootEntry = synchronized(entryMapLock) {
        cachedEntries.getOrPut(preferences) { CachedRootEntry() }
    }

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
    )

    private fun readRootFromPrefs(): MusicRoot {
        val uri = preferences.getString(KEY_TREE_URI, null)
        if (uri.isNullOrBlank()) return MusicRoot.Default
        return MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = uri,
            displayName = preferences.getString(KEY_TREE_NAME, null)
                ?.takeIf { it.isNotBlank() }
                ?: MusicRoot.CUSTOM_FALLBACK_NAME,
            sourceId = preferences.getString(KEY_TREE_SOURCE, null)
                ?.takeIf { it.isNotBlank() }
                ?: CUSTOM_ROOT_SOURCE_ID,
        )
    }

    private fun readPendingSafCleanupsFromPrefsLocked(): Map<String, SafSourceRemovalReason> {
        val raw = preferences.getString(KEY_PENDING_SAF_CLEANUPS, null) ?: return emptyMap()
        if (raw.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, SafSourceRemovalReason>()
        for (line in raw.lineSequence()) {
            val sep = line.indexOf('\t')
            if (sep <= 0 || sep >= line.length - 1) continue
            val src = line.substring(0, sep).trim()
            val reasonName = line.substring(sep + 1).trim()
            val reason = runCatching { SafSourceRemovalReason.valueOf(reasonName) }.getOrNull()
            if (src.isNotEmpty() && reason != null) {
                result[src] = reason
            }
        }
        return result
    }

    private fun readPendingReconcileFromPrefsLocked(): PendingSafReconcile? {
        val src = preferences.getString(KEY_PENDING_SAF_RECONCILE_SOURCE, null)?.takeIf { it.isNotBlank() }
            ?: return null
        val verifiedEmpty = preferences.getBoolean(KEY_PENDING_SAF_RECONCILE_VERIFIED_EMPTY, false)
        return PendingSafReconcile(src, verifiedEmpty)
    }

    private fun readStateFromPrefsLocked(): Snapshot {
        val root = readRootFromPrefs()
        val stamp = MusicRootStamp(
            if (root.isDefault) "device_music_root" else root.sourceId.orEmpty(),
            preferences.getLong(KEY_ROOT_EPOCH, 0L),
        )
        val cleanups = readPendingSafCleanupsFromPrefsLocked()
        val pendingRec = readPendingReconcileFromPrefsLocked()
        return Snapshot(root, stamp, cleanups, pendingRec).also { cacheEntry.state = it }
    }

    private fun writeSnapshotToEditor(editor: SharedPreferences.Editor, snapshot: Snapshot) {
        if (snapshot.root.isDefault) {
            editor.remove(KEY_TREE_URI)
                .remove(KEY_TREE_NAME)
                .remove(KEY_TREE_SOURCE)
        } else {
            editor.putString(KEY_TREE_URI, snapshot.root.treeUri)
                .putString(KEY_TREE_NAME, snapshot.root.displayName)
                .putString(KEY_TREE_SOURCE, snapshot.root.sourceId)
        }
        editor.putLong(KEY_ROOT_EPOCH, snapshot.stamp.epoch)
            .remove(LEGACY_INCLUDED_FOLDERS)
        if (snapshot.pendingCleanups.isEmpty()) {
            editor.remove(KEY_PENDING_SAF_CLEANUPS)
        } else {
            editor.putString(KEY_PENDING_SAF_CLEANUPS, serializePendingCleanups(snapshot.pendingCleanups))
        }
        val rec = snapshot.pendingReconcile
        if (rec == null) {
            editor.remove(KEY_PENDING_SAF_RECONCILE_SOURCE)
                .remove(KEY_PENDING_SAF_RECONCILE_VERIFIED_EMPTY)
        } else {
            editor.putString(KEY_PENDING_SAF_RECONCILE_SOURCE, rec.sourceId)
                .putBoolean(KEY_PENDING_SAF_RECONCILE_VERIFIED_EMPTY, rec.verifiedEmpty)
        }
    }

    /** Best-effort rollback of Android `SharedPreferencesImpl.mMap` after a failed `commit()`. */
    private fun restoreSnapshotToPrefsLocked(prior: Snapshot) {
        runCatching {
            val editor = preferences.edit()
            writeSnapshotToEditor(editor, prior)
            editor.commit()
        }
    }

    /**
     * R23-AUD-03 / R24-AUD-01:
     * - Warm reads return the `@Volatile` snapshot lock-free (never stall UI thread on disk fsync).
     * - Cold reads and ALL writes (root, epoch, pending cleanups, pending reconcile, scan summary)
     *   serialize under one universal leaf lock (`stateLock`).
     * - Writes warm the cache BEFORE calling `commit()` and restore `mMap` to the prior snapshot
     *   if `commit()` returns `false`, so a subsequent commit can never flush uncommitted state.
     */
    private fun currentSnapshot(): Snapshot {
        cacheEntry.state?.let { return it }
        return synchronized(stateLock) {
            cacheEntry.state ?: readStateFromPrefsLocked()
        }
    }

    fun currentRoot(): MusicRoot = currentSnapshot().root

    /** Atomically capture the source and monotonic generation between root commits. */
    fun currentRootStamp(): MusicRootStamp = currentSnapshot().stamp

    /** Atomically capture BOTH the confirmed root and its monotonic generation. */
    fun currentRootAndStamp(): Pair<MusicRoot, MusicRootStamp> {
        val snap = currentSnapshot()
        return snap.root to snap.stamp
    }

    /** An overflow stops mutation rather than recycling an authorization token. */
    private fun nextEpochLocked(prior: Snapshot): Long {
        val old = prior.stamp.epoch
        check(old < Long.MAX_VALUE) { "Root epoch exhausted" }
        return old + 1L
    }

    /** Atomic because a root switch changes which catalog is authoritative. */
    fun setCustomRoot(
        uri: Uri,
        displayName: String,
        sourceId: String = customRootSourceId(uri),
    ): Boolean = saveRootWithSafState(
        root = MusicRoot(
            type = MusicRootType.CUSTOM_TREE,
            treeUri = uri.toString(),
            displayName = normalizeTreeDisplayName(displayName),
            sourceId = sourceId,
        ),
    )

    /** Restores Music/ and removes any previous custom-tree selection. */
    fun restoreDefault(): Boolean = saveRootWithSafState(root = MusicRoot.Default)

    fun clear(): Boolean = restoreDefault()

    /** Persists an already-confirmed root, used for rollback and migration. */
    fun saveRoot(root: MusicRoot): Boolean = saveRootWithSafState(root = root)

    /**
     * R24-AUD-01: Atomically persists the new root, its monotonic generation, the updated
     * pending SAF cleanup queue, and the pending active-root reconciliation marker in ONE
     * `SharedPreferences.Editor.commit()` under the single leaf lock (`stateLock`).
     * A crash or disk-flush failure leaves all four fields consistent with the prior state.
     */
    fun saveRootWithSafState(
        root: MusicRoot,
        enqueuePendingCleanup: Pair<String, SafSourceRemovalReason>? = null,
        clearPendingCleanupSourceId: String? = null,
        pendingReconcileSourceId: String? = null,
        pendingReconcileVerifiedEmpty: Boolean = false,
    ): Boolean = synchronized(stateLock) {
        val prior = cacheEntry.state ?: readStateFromPrefsLocked()
        val persistedRoot = if (root.isDefault) {
            MusicRoot.Default
        } else {
            val treeUri = root.treeUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                ?: return false
            val normalizedName = normalizeTreeDisplayName(root.displayName)
            val sourceId = root.sourceId?.takeIf { it.isNotBlank() } ?: customRootSourceId(treeUri)
            MusicRoot(
                type = MusicRootType.CUSTOM_TREE,
                treeUri = treeUri.toString(),
                displayName = normalizedName,
                sourceId = sourceId,
            )
        }
        val epoch = nextEpochLocked(prior)
        val nextCleanups = LinkedHashMap(prior.pendingCleanups)
        clearPendingCleanupSourceId?.let { nextCleanups.remove(it) }
        persistedRoot.sourceId?.let { nextCleanups.remove(it) }
        if (enqueuePendingCleanup != null &&
            enqueuePendingCleanup.first.isNotBlank() &&
            enqueuePendingCleanup.first != persistedRoot.sourceId
        ) {
            nextCleanups[enqueuePendingCleanup.first] = enqueuePendingCleanup.second
        }
        val cleanReconcile = pendingReconcileSourceId
            ?.takeIf { it.isNotBlank() && !persistedRoot.isDefault && it == persistedRoot.sourceId }
            ?.let { PendingSafReconcile(it, pendingReconcileVerifiedEmpty) }
        val stampSource = if (persistedRoot.isDefault) "device_music_root" else persistedRoot.sourceId.orEmpty()
        val next = Snapshot(
            root = persistedRoot,
            stamp = MusicRootStamp(stampSource, epoch),
            pendingCleanups = java.util.Collections.unmodifiableMap(LinkedHashMap(nextCleanups)),
            pendingReconcile = cleanReconcile,
        )
        val editor = preferences.edit()
        writeSnapshotToEditor(editor, next)
        val ok = editor.commit()
        if (ok) {
            cacheEntry.state = next
        } else {
            restoreSnapshotToPrefsLocked(prior)
        }
        ok
    }

    fun lastScan(): RootScanSummary? = synchronized(stateLock) {
        val at = preferences.getLong(KEY_LAST_SCAN_AT, 0L)
        if (at <= 0L) return null
        RootScanSummary(
            atMillis = at,
            trackCount = preferences.getInt(KEY_LAST_SCAN_COUNT, 0),
            error = preferences.getString(KEY_LAST_SCAN_ERROR, null)?.takeIf { it.isNotBlank() },
            sourceId = preferences.getString(KEY_LAST_SCAN_SOURCE, null)?.takeIf { it.isNotBlank() },
        )
    }

    fun recordScan(
        trackCount: Int,
        error: String? = null,
        atMillis: Long = System.currentTimeMillis(),
        sourceId: String? = null,
    ): Boolean = synchronized(stateLock) {
        preferences.edit()
            .putLong(KEY_LAST_SCAN_AT, atMillis)
            .putInt(KEY_LAST_SCAN_COUNT, trackCount.coerceAtLeast(0))
            .putString(KEY_LAST_SCAN_ERROR, error)
            .putString(KEY_LAST_SCAN_SOURCE, sourceId)
            .commit()
    }

    private fun serializePendingCleanups(entries: Map<String, SafSourceRemovalReason>): String =
        entries.entries.joinToString("\n") { (src, reason) -> "$src\t${reason.name}" }

    /**
     * Durable pending SAF source cleanups (R2.4 / R24-AUD-01) guarded by `stateLock` and served
     * from the coherent cached snapshot so failed commits never expose uncommitted entries.
     */
    fun pendingSafCleanups(): Map<String, SafSourceRemovalReason> = currentSnapshot().pendingCleanups

    fun savePendingSafCleanups(entries: Map<String, SafSourceRemovalReason>): Boolean = synchronized(stateLock) {
        val prior = cacheEntry.state ?: readStateFromPrefsLocked()
        val copy = java.util.Collections.unmodifiableMap(LinkedHashMap(entries))
        val next = Snapshot(prior.root, prior.stamp, copy, prior.pendingReconcile)
        val editor = preferences.edit()
        writeSnapshotToEditor(editor, next)
        val ok = editor.commit()
        if (ok) {
            cacheEntry.state = next
        } else {
            restoreSnapshotToPrefsLocked(prior)
        }
        ok
    }

    /** Active SAF source whose Room reconciliation has not yet been confirmed complete (R24-AUD-01). */
    fun pendingSafReconcileState(): PendingSafReconcile? = currentSnapshot().pendingReconcile

    fun pendingSafReconcileSource(): String? = pendingSafReconcileState()?.sourceId

    fun savePendingSafReconcileState(state: PendingSafReconcile?): Boolean = synchronized(stateLock) {
        val prior = cacheEntry.state ?: readStateFromPrefsLocked()
        val clean = state?.takeIf { it.sourceId.isNotBlank() }
        val next = Snapshot(prior.root, prior.stamp, prior.pendingCleanups, clean)
        val editor = preferences.edit()
        writeSnapshotToEditor(editor, next)
        val ok = editor.commit()
        if (ok) {
            cacheEntry.state = next
        } else {
            restoreSnapshotToPrefsLocked(prior)
        }
        ok
    }

    fun savePendingSafReconcileSource(sourceId: String?): Boolean =
        savePendingSafReconcileState(sourceId?.takeIf { it.isNotBlank() }?.let { PendingSafReconcile(it, false) })

    private companion object {
        val entryMapLock = Any()
        val stateLock = Any()
        val cachedEntries = WeakHashMap<SharedPreferences, CachedRootEntry>()
        const val PREFERENCES_NAME = "michi_library"
        const val KEY_ROOT_EPOCH = "root_generation_artist_artwork_v1"
        const val KEY_TREE_URI = "root_tree_uri_v2"
        const val KEY_TREE_NAME = "root_tree_name_v2"
        const val KEY_TREE_SOURCE = "root_tree_source_v3"
        const val KEY_LAST_SCAN_AT = "root_last_scan_at_v1"
        const val KEY_LAST_SCAN_COUNT = "root_last_scan_count_v1"
        const val KEY_LAST_SCAN_ERROR = "root_last_scan_error_v1"
        const val KEY_LAST_SCAN_SOURCE = "root_last_scan_source_v1"
        const val KEY_PENDING_SAF_CLEANUPS = "root_pending_saf_cleanups_v1"
        const val KEY_PENDING_SAF_RECONCILE_SOURCE = "root_pending_saf_reconcile_source_v1"
        const val KEY_PENDING_SAF_RECONCILE_VERIFIED_EMPTY = "root_pending_saf_reconcile_empty_v1"
        const val LEGACY_INCLUDED_FOLDERS = "included_folders_v1"
    }
}

fun normalizeTreeDisplayName(raw: String?): String {
    val clean = raw?.trim().orEmpty()
    return clean.ifBlank { MusicRoot.CUSTOM_FALLBACK_NAME }
}

/** MediaStore stores relative paths with a trailing slash and nested segments. */
fun isInsideMusicRoot(relativePath: String?): Boolean {
    val normalized = relativePath
        ?.replace('\\', '/')
        ?.trim()
        ?.trim('/')
        ?: return false
    if (normalized.isEmpty()) return false
    return normalized.equals("music", ignoreCase = true) ||
        normalized.startsWith("music/", ignoreCase = true)
}

fun mediaStoreMusicRootSelection(
    relativePathColumn: String = MediaStore.Audio.Media.RELATIVE_PATH,
): String = "$relativePathColumn LIKE ? OR $relativePathColumn = ?"

val MUSIC_ROOT_QUERY_ARGS = arrayOf("Music/%", "Music")

/** DocumentsContract is not consulted for the default MediaStore root. */
fun isSupportedAudioDocument(mimeType: String?, displayName: String?): Boolean {
    val mime = mimeType?.trim()?.lowercase().orEmpty()
    if (mime.startsWith("audio/")) return true
    if (mime == "application/ogg" || mime == "application/x-ogg") return true
    val extension = displayName
        ?.substringAfterLast('.', "")
        ?.trim()
        ?.lowercase()
        .orEmpty()
    return extension in AUDIO_EXTENSIONS
}

/**
 * A provider authority is part of the identity: the same document id can exist in
 * two different document providers. SHA-256 avoids the birthday/collision problem
 * of Kotlin's 32-bit hashCode while keeping the primary key compact.
 */
fun treeTrackId(treeUri: Uri, documentId: String): String {
    val authority = treeUri.authority?.lowercase().orEmpty()
    return "safroot_${sha256Hex("$authority\u0000$documentId").take(40)}"
}

/** Source scope for one selected tree; stable across reindexes of the same tree. */
fun customRootSourceId(treeUri: Uri): String {
    val authority = treeUri.authority?.lowercase().orEmpty()
    val treeDocumentId = runCatching {
        DocumentsContract.getTreeDocumentId(treeUri)
    }.getOrDefault(treeUri.toString())
    return "safroot_${sha256Hex("$authority\u0000$treeDocumentId").take(40)}"
}

private fun sha256Hex(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString(separator = "") { "%02x".format(it) }

private val AUDIO_EXTENSIONS = setOf(
    "aac", "aif", "aiff", "alac", "ape", "flac", "m4a", "mka", "mp3", "mp4",
    "oga", "ogg", "opus", "wav", "wave", "wma", "wv",
)
