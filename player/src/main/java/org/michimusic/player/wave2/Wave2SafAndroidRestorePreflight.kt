package org.michimusic.player.wave2

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.media3.common.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Android half of the startup-only SAF preflight, operating only on resolved
 * library MediaItems. Does not take/release grants, enumerate library files,
 * rewrite the queue, or control playback.
 *
 * All ContentResolver IPC and provider opens run on Dispatchers.IO. A positive
 * read probe is instantaneous evidence, not a promise against later revocation.
 */
internal class Wave2SafAndroidRestorePreflight(private val context: Context) {
    data class Result(
        val decision: Wave2SafRestorePreflightPolicy.Verdict,
        val grantBudget: Wave2SafGrantBudgetPolicy.Audit?,
    )

    suspend fun inspectResolved(items: List<MediaItem>): Result = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        // Diagnostic only. A denied persisted-grant listing cannot prove that
        // ACTION_OPEN_DOCUMENT, a tree descendant or MediaStore is inaccessible.
        val budget = try {
            val grants = resolver.persistedUriPermissions.map { p ->
                val kind = try {
                    when {
                        DocumentsContract.isTreeUri(p.uri) -> Wave2SafGrantBudgetPolicy.Kind.TREE
                        DocumentsContract.isDocumentUri(context, p.uri) -> Wave2SafGrantBudgetPolicy.Kind.DOCUMENT
                        else -> Wave2SafGrantBudgetPolicy.Kind.OTHER
                    }
                } catch (cancel: java.util.concurrent.CancellationException) {
                    throw cancel
                } catch (_: RuntimeException) {
                    Wave2SafGrantBudgetPolicy.Kind.OTHER
                }
                Wave2SafGrantBudgetPolicy.Grant(
                    uri = p.uri.toString(), kind = kind,
                    read = p.isReadPermission, write = p.isWritePermission,
                )
            }
            Wave2SafGrantBudgetPolicy.audit(
                grants, Wave2SafGrantBudgetPolicy.capacityForApi(Build.VERSION.SDK_INT),
            )
        } catch (cancel: java.util.concurrent.CancellationException) {
            throw cancel
        } catch (_: RuntimeException) {
            null
        }

        val probes = HashMap<String, Wave2SafRestorePreflightPolicy.Read>()
        val checks = ArrayList<Wave2SafRestorePreflightPolicy.Entry>(items.size)
        for (item in items) {
            currentCoroutineContext().ensureActive()
            val uri: Uri? = item.localConfiguration?.uri
            if (uri == null || uri.toString().isBlank()) {
                checks += Wave2SafRestorePreflightPolicy.Entry(
                    false, Wave2SafRestorePreflightPolicy.Source.OTHER,
                    Wave2SafRestorePreflightPolicy.Read.NOT_PROBED,
                )
                continue
            }
            val source = if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
                Wave2SafRestorePreflightPolicy.Source.OTHER
            } else try {
                if (DocumentsContract.isDocumentUri(context, uri) || DocumentsContract.isTreeUri(uri)) {
                    Wave2SafRestorePreflightPolicy.Source.SAF_DOCUMENT
                } else Wave2SafRestorePreflightPolicy.Source.OTHER
            } catch (cancel: java.util.concurrent.CancellationException) {
                throw cancel
            } catch (_: RuntimeException) {
                // An undecidable content document is not silently treated as
                // MediaStore: reject the low-priority startup restore.
                Wave2SafRestorePreflightPolicy.Source.CLASSIFICATION_UNKNOWN
            }
            val read = if (source == Wave2SafRestorePreflightPolicy.Source.SAF_DOCUMENT) {
                probes.getOrPut(uri.toString()) {
                    // Provider opening is authoritative for a current read.
                    // In particular, do not require an exact persisted URI match.
                    try {
                        if (resolver.openAssetFileDescriptor(uri, "r")?.use { true } == true) {
                            Wave2SafRestorePreflightPolicy.Read.VERIFIED
                        } else Wave2SafRestorePreflightPolicy.Read.FAILED
                    } catch (cancel: java.util.concurrent.CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        Wave2SafRestorePreflightPolicy.Read.FAILED
                    }
                }
            } else Wave2SafRestorePreflightPolicy.Read.NOT_PROBED
            checks += Wave2SafRestorePreflightPolicy.Entry(true, source, read)
        }
        Result(Wave2SafRestorePreflightPolicy.evaluate(items.size, checks), budget)
    }
}
