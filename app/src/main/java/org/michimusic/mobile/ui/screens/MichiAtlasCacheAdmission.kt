package org.michimusic.mobile.ui.screens

import java.io.File

/** Callers may supply membership snapshots, but membership alone is not a
 * valid identity. Recheck the same host sentinel and wire shape at the cache
 * boundary; never hash, render or persist an invalid requested genre. */
internal fun atlasCacheGenreIsAdmitted(id: String, present: Set<String>): Boolean =
    atlasCanonicalIdShape(id) && !genreIsUnclassified(id) && id in present

internal data class AtlasCacheEntry(val name: String, val bytes: Long, val modified: Long,
    val evictable: Boolean)

/** Pure plan, accounting even for protected and non-Atlas files; never evict those. */
internal fun atlasCacheEvictionPlan(entries: List<AtlasCacheEntry>, maxBytes: Long,
    maxItems: Int, reserveBytes: Long, reserveItems: Int,
    checkpoint: () -> Unit = {}): List<String>? {
    checkpoint()
    if (maxBytes < 0 || maxItems < 0 || reserveBytes !in 0..maxBytes ||
        reserveItems !in 0..maxItems) return null
    val names = HashSet<String>()
    var bytes = 0L
    for (entry in entries) {
        checkpoint()
        if (!names.add(entry.name) || entry.bytes < 0 || entry.bytes > Long.MAX_VALUE - bytes) return null
        bytes += entry.bytes
    }
    checkpoint()
    var items = entries.size
    if (bytes <= maxBytes - reserveBytes && items <= maxItems - reserveItems) return emptyList()
    val victims = ArrayList<String>()
    for (entry in entries.filter { it.evictable }.sortedWith(
        compareBy<AtlasCacheEntry> { it.modified }.thenBy { it.name })) {
        checkpoint()
        if (bytes <= maxBytes - reserveBytes && items <= maxItems - reserveItems) break
        victims.add(entry.name)
        bytes -= entry.bytes; items--
    }
    checkpoint()
    return victims.takeIf { bytes <= maxBytes - reserveBytes && items <= maxItems - reserveItems }
}

/** Permit Android's canonical parent aliases, but not an Atlas directory or
 * child resolving elsewhere. Single private writer assumption, not a TOCTOU
 * defense against another process with arbitrary access to app-private files.
 */
internal fun atlasPrivateDirectoryEntries(directory: File, checkpoint: () -> Unit = {}): List<File>? = try {
    checkpoint()
    val parent = directory.parentFile
    val canonical = directory.canonicalFile
    if (parent == null || !directory.isDirectory || canonical != File(parent.canonicalFile, directory.name)) null
    else directory.listFiles()?.toList()?.takeIf { entries ->
        entries.all { checkpoint(); it.isFile && it.canonicalFile == File(canonical, it.name) }
    }
} catch (_: SecurityException) { null } catch (_: java.io.IOException) { null }

internal fun atlasPrivateDirectoryIsSafe(directory: File, checkpoint: () -> Unit = {}): Boolean =
    atlasPrivateDirectoryEntries(directory, checkpoint) != null

/** Process-owner must hold its cache mutex. Non-files/unreadable dirs block admission.
 * Re-read actual disk after eviction: a failed delete never becomes phantom free space.
 * It is a nominal logical-size quota, not an OS block allocation guarantee.
 */
internal fun atlasAdmitCacheWrite(directory: File, maxBytes: Long, maxItems: Int,
    reserveBytes: Long, reserveItems: Int, protectedName: String?,
    checkpoint: () -> Unit = {}, owned: (String) -> Boolean): Boolean {
    fun snapshot(): List<AtlasCacheEntry>? {
        val children = atlasPrivateDirectoryEntries(directory, checkpoint) ?: return null
        return children.map {
            checkpoint()
            AtlasCacheEntry(it.name, it.length(), it.lastModified(), it.name != protectedName && owned(it.name))
        }
    }
    return try {
        val entries = snapshot() ?: return false
        val victims = atlasCacheEvictionPlan(entries, maxBytes, maxItems, reserveBytes, reserveItems, checkpoint)
            ?: return false
        // Under the documented single process writer mutex, the first
        // snapshot is enough when there is no eviction to verify.
        checkpoint()
        if (victims.isEmpty()) return true
        victims.forEach { checkpoint(); File(directory, it).delete() }
        checkpoint()
        val actual = snapshot() ?: return false
        atlasCacheEvictionPlan(actual.map { it.copy(evictable = false) },
            maxBytes, maxItems, reserveBytes, reserveItems, checkpoint) != null
    } catch (_: SecurityException) { false } catch (_: java.io.IOException) { false }
}
