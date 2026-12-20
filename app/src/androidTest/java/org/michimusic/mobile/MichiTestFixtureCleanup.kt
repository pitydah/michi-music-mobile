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

    data class CleanupResult(
        val confirmedRemoved: Int = 0,
        val reusedProtected: Int = 0,
        val retained: Int = 0,
        val ledgerCommitted: Boolean = true,
    )

    fun readLedger(context: Context, ledgerKey: String): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(ledgerKey, emptySet()).orEmpty().toSet()
    }

    fun register(context: Context, ledgerKey: String, uri: Uri): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val target = uri.toString()
        repeat(2) {
            val current = HashSet(prefs.getStringSet(ledgerKey, emptySet()).orEmpty())
            current.add(target)
            val committed = prefs.edit().putStringSet(ledgerKey, HashSet(current)).commit()
            if (committed) {
                val readback = prefs.getStringSet(ledgerKey, emptySet()).orEmpty()
                if (target in readback) return true
            }
        }
        return false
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
    ): CleanupResult {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pending = HashSet(prefs.getStringSet(ledgerKey, emptySet()).orEmpty())
        currentUri?.let { pending.add(it.toString()) }
        if (pending.isEmpty()) return CleanupResult()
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
        return CleanupResult(
            confirmedRemoved = confirmedRemoved,
            reusedProtected = reusedProtected,
            retained = retain.size,
            ledgerCommitted = committed,
        )
    }
}
