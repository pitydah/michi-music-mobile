package org.michimusic.player

internal fun ui9ValidCatalogToken(value: String?): Boolean =
    value != null && value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

/** Old key is used only to compare the private snapshot with fresh catalog rows.
 * Restored MediaItems receive a newly calculated, process-local token as usual.
 * No stable fingerprint is transmitted, no extra catalog read or file scan.
 */
internal class UI9SavedCatalogEvidence private constructor(
    private val verifier: UI9CatalogRevision,
    private val revisions: List<String>,
    private val indexRevisions: List<Long>,
) {
    val count: Int get() = revisions.size

    fun matches(index: Int, size: Long, digest: String, indexRevision: Long? = null): Boolean {
        val expected = revisions.getOrNull(index) ?: return false
        return expected == verifier.token(size, digest) &&
            ui9SavedIndexRevisionMatches(indexRevisions[index], indexRevision)
    }

    companion object {
        fun restore(key: String?, revisions: List<String>, expectedCount: Int, indexRevisions: List<Long>): UI9SavedCatalogEvidence? {
            if (expectedCount <= 0 || revisions.size != expectedCount || revisions.any { !ui9ValidCatalogToken(it) }) return null
            if (indexRevisions.size != expectedCount || indexRevisions.any { !ui9ValidIndexRevision(it) }) return null
            val verifier = UI9CatalogRevision.fromPrivateStateKey(key) ?: return null
            return UI9SavedCatalogEvidence(verifier, revisions.toList(), indexRevisions.toList())
        }
    }
}
