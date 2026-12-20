package org.michimusic.mobile

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import org.michimusic.data.repository.MichiTestFixtureSession

/**
 * Crash-safe MediaStore fixture ledger cleanup helper (MW-T13 AUD05).
 * - Never deletes a URI unless MediaStore confirms its `RELATIVE_PATH` still sits
 *   inside the test's exact dedicated staging folder (protects reused user URIs).
 * - Retains any URI whose deletion fails while it still resides in staging so a
 *   subsequent run retries cleanup instead of silently leaking the fixture.
 */
internal object MichiTestFixtureCleanup {
    private const val PREFS_NAME = "michi_test_fixture_ledger"

    fun register(context: Context, ledgerKey: String, uri: Uri) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(ledgerKey, emptySet()).orEmpty().toMutableSet()
        current.add(uri.toString())
        prefs.edit().putStringSet(ledgerKey, current).commit()
    }

    fun cleanup(context: Context, ledgerKey: String, stagingFolder: String, currentUri: Uri? = null) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pending = prefs.getStringSet(ledgerKey, emptySet()).orEmpty().toMutableSet()
        currentUri?.let { pending.add(it.toString()) }
        if (pending.isEmpty()) return
        val retain = mutableSetOf<String>()
        val resolver = context.contentResolver
        for (raw in pending) {
            val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: continue
            val queryResult = runCatching {
                resolver.query(
                    uri,
                    arrayOf(MediaStore.Audio.Media.RELATIVE_PATH),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }
            if (queryResult.isFailure) {
                retain.add(raw)
                continue
            }
            val relativePath = queryResult.getOrNull()
            // Row already gone: nothing left to delete.
            if (relativePath == null) continue
            // Reused URI now outside the reserved staging folder: NEVER delete.
            if (!MichiTestFixtureSession.matchesStagingFolder(relativePath, stagingFolder)) continue
            val deleted = runCatching { resolver.delete(uri, null, null) }.getOrElse { -1 }
            if (deleted <= 0) {
                retain.add(raw)
            }
        }
        val editor = prefs.edit()
        if (retain.isEmpty()) editor.remove(ledgerKey) else editor.putStringSet(ledgerKey, retain)
        editor.commit()
    }
}
