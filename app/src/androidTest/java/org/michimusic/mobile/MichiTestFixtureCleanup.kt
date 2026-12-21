package org.michimusic.mobile

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import org.michimusic.data.repository.MichiTestFixtureSession
import org.michimusic.data.repository.MichiTestFixtureSession.FixtureUriAction

/**
 * Crash-safe MediaStore fixture ledger cleanup helper (MW-T13 AUD05 / R1.3 A03).
 * - Uses `MichiTestFixtureSession.classifyFixtureUriQuery` so null/failed queries
 *   and null `RELATIVE_PATH` values NEVER cause premature ledger removal.
 * - Re-queries MediaStore after `delete(...)` and removes a URI from the ledger
 *   ONLY when a non-null cursor confirms the row is gone.
 * - Checks `SharedPreferences.Editor.commit()` return values on register & cleanup.
 */
internal object MichiTestFixtureCleanup {
    private const val PREFS_NAME = "michi_test_fixture_ledger"
    private const val INTENTS_SUFFIX = "_intents"
    private val LEDGER_LOCK = Any()

    private fun intentsKey(ledgerKey: String) = "${ledgerKey}${INTENTS_SUFFIX}"

    private fun writeIntent(context: Context, ledgerKey: String, entry: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = intentsKey(ledgerKey)
        repeat(2) {
            val current = HashSet(prefs.getStringSet(key, emptySet()).orEmpty())
            current.add(entry)
            if (prefs.edit().putStringSet(key, HashSet(current)).commit()) {
                if (entry in prefs.getStringSet(key, emptySet()).orEmpty()) return true
            }
        }
        return false
    }

    private fun clearIntent(context: Context, ledgerKey: String, entry: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = intentsKey(ledgerKey)
        val current = HashSet(prefs.getStringSet(key, emptySet()).orEmpty())
        if (!current.remove(entry)) return true
        repeat(2) {
            val editor = prefs.edit()
            if (current.isEmpty()) editor.remove(key) else editor.putStringSet(key, HashSet(current))
            if (editor.commit()) {
                val readback = prefs.getStringSet(key, emptySet()).orEmpty()
                if (entry !in readback) return true
            }
        }
        return false
    }

    data class CleanupResult(
        val confirmedRemoved: Int = 0,
        val reusedProtected: Int = 0,
        val retained: Int = 0,
        val ledgerCommitted: Boolean = true,
    )

    fun readLedger(context: Context, ledgerKey: String): Set<String> = synchronized(LEDGER_LOCK) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getStringSet(ledgerKey, emptySet()).orEmpty().toSet()
    }

    fun register(context: Context, ledgerKey: String, uri: Uri): Boolean = synchronized(LEDGER_LOCK) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val target = uri.toString()
        repeat(2) {
            val current = HashSet(prefs.getStringSet(ledgerKey, emptySet()).orEmpty())
            current.add(target)
            val committed = prefs.edit().putStringSet(ledgerKey, HashSet(current)).commit()
            if (committed) {
                val readback = prefs.getStringSet(ledgerKey, emptySet()).orEmpty()
                if (target in readback) return@synchronized true
            }
        }
        false
    }

    /**
     * Pre-intent durable staging journal + MediaStore insert + ledger persistence.
     * Writes (stagingFolder|displayName) via commit() BEFORE calling contentResolver.insert(...)
     * so even an OS process-kill strictly between insert() and register() is deterministically
     * recovered by [sweepOrphanedStagingIntents] without touching user music.
     */
    fun insertAndRegister(
        context: Context,
        ledgerKey: String,
        collectionUri: Uri,
        values: android.content.ContentValues,
        stagingFolder: String,
    ): Uri? = synchronized(LEDGER_LOCK) {
        val relPath = values.getAsString(MediaStore.Audio.Media.RELATIVE_PATH)
        if (!MichiTestFixtureSession.matchesStagingFolder(relPath, stagingFolder)) {
            return@synchronized null
        }
        val displayName = values.getAsString(MediaStore.Audio.Media.DISPLAY_NAME).orEmpty().trim()
        val intentEntry = if (displayName.isNotEmpty()) "$stagingFolder|$displayName" else null
        if (intentEntry != null && !writeIntent(context, ledgerKey, intentEntry)) {
            android.util.Log.w("MichiTestFixtureCleanup", "Pre-intent journal commit failed; aborting fixture insert")
            return@synchronized null
        }
        val inserted = try {
            context.contentResolver.insert(collectionUri, values)
        } catch (e: Exception) {
            if (intentEntry != null) clearIntent(context, ledgerKey, intentEntry)
            throw e
        } ?: run {
            if (intentEntry != null) clearIntent(context, ledgerKey, intentEntry)
            return@synchronized null
        }
        val registered = runCatching { register(context, ledgerKey, inserted) }.getOrDefault(false)
        if (registered) {
            if (intentEntry != null && !clearIntent(context, ledgerKey, intentEntry)) {
                android.util.Log.w("MichiTestFixtureCleanup", "Failed to clear staging pre-intent after durable registration")
            }
            return@synchronized inserted
        }
        // Fail-closed: delete ONLY when MediaStore confirms the row belongs to stagingFolder.
        var removedConfirmed = false
        repeat(2) {
            if (removedConfirmed) return@repeat
            val preAction = queryAction(context, inserted, stagingFolder)
            if (preAction == FixtureUriAction.DELETE_ALLOWED) {
                val deleted = runCatching { context.contentResolver.delete(inserted, null, null) }.getOrDefault(0)
                if (deleted > 0) {
                    val postAction = queryAction(context, inserted, stagingFolder)
                    removedConfirmed = postAction == FixtureUriAction.CONFIRMED_GONE
                }
            } else if (preAction == FixtureUriAction.CONFIRMED_GONE) {
                removedConfirmed = true
            }
        }
        if (removedConfirmed && intentEntry != null) {
            clearIntent(context, ledgerKey, intentEntry)
        } else if (!removedConfirmed) {
            android.util.Log.w("MichiTestFixtureCleanup", "Rollback deletion not confirmed for staging fixture; pre-intent retained")
        }
        null
    }

    /**
     * Sweeps orphaned rows left by an OS process-kill between insert() and register(),
     * matching strictly BOTH the reserved staging folder AND the recorded intent display name
     * (or optional displayNamePrefix). Never touches ordinary user music.
     */
    fun sweepOrphanedStagingIntents(
        context: Context,
        ledgerKey: String,
        stagingFolder: String,
        displayNamePrefix: String? = null,
    ): CleanupResult = synchronized(LEDGER_LOCK) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = intentsKey(ledgerKey)
        val intents = HashSet(prefs.getStringSet(key, emptySet()).orEmpty())
        if (intents.isEmpty()) return@synchronized CleanupResult()
        val targetNames = intents.mapNotNull { entry ->
            val sep = entry.indexOf('|')
            if (sep <= 0) return@mapNotNull null
            val folder = entry.substring(0, sep)
            val name = entry.substring(sep + 1)
            if (MichiTestFixtureSession.matchesStagingFolder(folder, stagingFolder) && name.isNotBlank() &&
                (displayNamePrefix == null || name.startsWith(displayNamePrefix))
            ) entry to name else null
        }
        if (targetNames.isEmpty()) return@synchronized CleanupResult(retained = intents.size)
        val retain = HashSet(intents)
        var removed = 0
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.DISPLAY_NAME,
        )
        for ((entry, name) in targetNames) {
            val queryOk = runCatching {
                val cursor = context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    "${MediaStore.Audio.Media.DISPLAY_NAME} = ?",
                    arrayOf(name),
                    null,
                ) ?: return@runCatching false
                var allGone = true
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val rel = c.getString(1)
                        val rowName = c.getString(2)
                        if (rowName == name && MichiTestFixtureSession.matchesStagingFolder(rel, stagingFolder)) {
                            val rowUri = android.content.ContentUris.withAppendedId(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id,
                            )
                            val del = runCatching { context.contentResolver.delete(rowUri, null, null) }.getOrDefault(0)
                            if (del > 0 && queryAction(context, rowUri, stagingFolder) == FixtureUriAction.CONFIRMED_GONE) {
                                removed++
                            } else {
                                allGone = false
                            }
                        }
                    }
                }
                allGone
            }.getOrDefault(false)
            if (queryOk) retain.remove(entry)
        }
        val committed = run {
            var verified = false
            repeat(2) {
                if (verified) return@run true
                val editor = prefs.edit()
                if (retain.isEmpty()) editor.remove(key) else editor.putStringSet(key, HashSet(retain))
                if (editor.commit()) {
                    verified = if (retain.isEmpty()) {
                        !prefs.contains(key)
                    } else {
                        prefs.getStringSet(key, null)?.toSet() == retain.toSet()
                    }
                }
            }
            verified
        }
        CleanupResult(confirmedRemoved = removed, retained = retain.size, ledgerCommitted = committed)
    }

    private fun queryAction(context: Context, uri: Uri, stagingFolder: String): FixtureUriAction {
        val result = runCatching {
            val cursor = context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Audio.Media.RELATIVE_PATH),
                null,
                null,
                null,
            ) ?: return@runCatching FixtureUriAction.UNCERTAIN_RETAIN
            cursor.use {
                val found = it.moveToFirst()
                val relPath = if (found) it.getString(0) else null
                MichiTestFixtureSession.classifyFixtureUriQuery(
                    cursorAvailable = true,
                    rowFound = found,
                    relativePath = relPath,
                    expectedFolder = stagingFolder,
                )
            }
        }
        return result.getOrDefault(FixtureUriAction.UNCERTAIN_RETAIN)
    }

    fun cleanup(
        context: Context,
        ledgerKey: String,
        stagingFolder: String,
        currentUri: Uri? = null,
    ): CleanupResult = synchronized(LEDGER_LOCK) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pending = HashSet(prefs.getStringSet(ledgerKey, emptySet()).orEmpty())
        currentUri?.let { pending.add(it.toString()) }
        if (pending.isEmpty()) return@synchronized CleanupResult()
        val retain = mutableSetOf<String>()
        var confirmedRemoved = 0
        var reusedProtected = 0
        for (raw in pending) {
            val uri = runCatching { Uri.parse(raw) }.getOrNull()
            if (uri == null) {
                retain.add(raw)
                continue
            }
            when (queryAction(context, uri, stagingFolder)) {
                FixtureUriAction.CONFIRMED_GONE -> confirmedRemoved++
                FixtureUriAction.REUSED_USER_URI -> reusedProtected++
                FixtureUriAction.UNCERTAIN_RETAIN -> retain.add(raw)
                FixtureUriAction.DELETE_ALLOWED -> {
                    val deleted = runCatching { context.contentResolver.delete(uri, null, null) }.getOrElse { -1 }
                    if (deleted <= 0) {
                        retain.add(raw)
                        continue
                    }
                    // Confirm removal with a fresh MediaStore query before retiring the ledger entry.
                    when (queryAction(context, uri, stagingFolder)) {
                        FixtureUriAction.CONFIRMED_GONE -> confirmedRemoved++
                        FixtureUriAction.REUSED_USER_URI -> reusedProtected++
                        FixtureUriAction.DELETE_ALLOWED,
                        FixtureUriAction.UNCERTAIN_RETAIN,
                        -> retain.add(raw)
                    }
                }
            }
        }
        val committed = run {
            var verified = false
            repeat(2) {
                if (verified) return@run true
                val editor = prefs.edit()
                if (retain.isEmpty()) editor.remove(ledgerKey) else editor.putStringSet(ledgerKey, HashSet(retain))
                if (editor.commit()) {
                    verified = if (retain.isEmpty()) {
                        !prefs.contains(ledgerKey)
                    } else {
                        prefs.getStringSet(ledgerKey, null)?.toSet() == retain.toSet()
                    }
                }
            }
            verified
        }
        CleanupResult(
            confirmedRemoved = confirmedRemoved,
            reusedProtected = reusedProtected,
            retained = retain.size,
            ledgerCommitted = committed,
        )
    }
}
