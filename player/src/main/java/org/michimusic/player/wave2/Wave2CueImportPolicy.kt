package org.michimusic.player.wave2

/**
 * Explicit single-file CUE preflight for the Now Playing entry point.
 * The DISPLAY_NAME must have been read from the *already authorized physical
 * audio row*, not extracted from the user-selected CUE's untrusted FILE token.
 * This policy does not open paths, enumerate storage, or approve a URI grant.
 */
object Wave2CueImportPolicy {
    const val MAX_CUE_BYTES: Int = 256_000

    data class Preview(
        val cueFile: String,
        val trackCount: Int,
        val firstTitle: String?,
        val albumTitle: String?,
    )

    fun preview(cueText: String, physicalDisplayName: String, physicalDurationMs: Long): Preview? {
        if (cueText.isBlank() || cueText.toByteArray(Charsets.UTF_8).size > MAX_CUE_BYTES ||
            physicalDisplayName.isBlank() || physicalDisplayName.length > 512 ||
            physicalDisplayName.contains('/') || physicalDisplayName.contains('\\') ||
            physicalDurationMs !in 1L..86_400_000L
        ) return null
        return runCatching {
            val parsed = Wave2CueSheetParser.parse(cueText)
            // No implicit basename resolution, scanning or path traversal in the
            // UI path: multi-file programs need separately owned rows and grants.
            val fileNames = parsed.tracks.map { it.sourceFile }.distinct()
            require(fileNames.size == 1 && fileNames.single() == physicalDisplayName)
            val program = Wave2CueProgram.plan(
                parsed, mapOf(fileNames.single() to Wave2CueProgram.OwnedFile(
                    libraryTrackId = "cue-preview-physical", sourceId = "local-preview", durationMs = physicalDurationMs,
                )),
            )
            require(program.isNotEmpty())
            Preview(fileNames.single(), program.size, program.first().title, parsed.albumTitle)
        }.getOrNull()
    }

    /** Documents must already be resolved to owned library rows by the caller.
     * Re-check each exact grant and row at commit; this preview cannot mutate the queue. */
    data class AuthorizedDocument(val displayName: String, val trackId: String,
        val sourceId: String, val contentUri: String, val durationMs: Long)
    data class ExternalPreview(val documents: Map<String, AuthorizedDocument>,
        val segments: List<Wave2CueProgram.Segment>)

    fun previewExternal(cueText: String, selected: List<AuthorizedDocument>,
        isCurrentlyOwned: (AuthorizedDocument) -> Boolean): ExternalPreview? {
        if (cueText.length > MAX_CUE_BYTES || cueText.toByteArray(Charsets.UTF_8).size > MAX_CUE_BYTES ||
            selected.size !in 1..64) return null
        return runCatching {
            val parsed = Wave2CueSheetParser.parse(cueText)
            val names = parsed.tracks.map { it.sourceFile }.toSet()
            require(names.size == selected.size && selected.map { it.displayName }.toSet() == names)
            require(selected.map { it.trackId }.distinct().size == selected.size)
            require(selected.map { it.contentUri }.distinct().size == selected.size)
            require(selected.map { it.sourceId }.distinct().size == 1)
            require(selected.all { doc ->
                val uri = java.net.URI(doc.contentUri)
                doc.displayName.isNotBlank() && doc.displayName.none { it == '/' || it == '\\' || it.isISOControl() } &&
                    doc.displayName != "." && doc.displayName != ".." && doc.trackId.isNotBlank() &&
                    uri.scheme == "content" && !uri.rawAuthority.isNullOrBlank() &&
                    (uri.rawPath?.length ?: 0) > 1 && uri.rawFragment == null && uri.rawUserInfo == null &&
                    doc.durationMs in 1L..86_400_000L && isCurrentlyOwned(doc)
            })
            val docs = selected.associateBy { it.displayName }
            val segments = Wave2CueProgram.plan(parsed, docs.mapValues { (_, doc) ->
                Wave2CueProgram.OwnedFile(doc.trackId, doc.sourceId, doc.durationMs)
            })
            ExternalPreview(docs.toMap(), segments.toList())
        }.getOrNull()
    }

    /** Strict SAF document identity, never a basename or decoded filesystem path. */
    data class DocumentIdentity(val authority: String, val documentId: String) {
        fun valid() = authority.isNotBlank() && documentId.isNotBlank() &&
            authority.length <= 255 && documentId.length <= 4096 &&
            authority.none(Char::isISOControl) && documentId.none(Char::isISOControl)
    }
    data class ExternalPick(val uri: String, val identity: DocumentIdentity, val displayName: String)
    data class IndexedDocument(val doc: AuthorizedDocument, val identity: DocumentIdentity)
    data class VerifiedExternal(val cue: ExternalPick, val preview: ExternalPreview)

    /** Picker returns exactly one CUE and all of its physical audio documents.
     * Order is immaterial; aliases (same provider+documentId) and duplicate names
     * are rejected before reading CUE or touching the queue. */
    fun partitionPicks(picks: List<ExternalPick>): Pair<ExternalPick, List<ExternalPick>>? {
        if (picks.size !in 2..65 || picks.any { !it.identity.valid() ||
                it.uri.length !in 1..8192 || !it.uri.startsWith("content://") ||
                it.displayName.length !in 1..512 || it.displayName in setOf(".", "..") ||
                it.displayName.any { c -> c == '/' || c == '\\' || c.isISOControl() } } ||
            picks.map { it.identity }.distinct().size != picks.size ||
            picks.map { it.uri }.distinct().size != picks.size) return null
        val cue = picks.filter { it.displayName.endsWith(".cue", ignoreCase = true) }.singleOrNull() ?: return null
        val audio = picks.filter { it != cue }
        if (audio.map { it.displayName }.distinct().size != audio.size) return null
        return cue to audio
    }

    /** A selected document can have a picker URI different from the indexed tree
     * URI. Only provider+document identity equality, an exact owner and a fresh
     * read of the indexed path may bridge those two forms. No CUE FILE lookup. */
    fun resolvePickedExternal(cueText: String, picks: List<ExternalPick>, expectedSourceId: String,
        indexed: List<IndexedDocument>, isCurrentlyOwned: (AuthorizedDocument) -> Boolean): VerifiedExternal? {
        if (expectedSourceId.isBlank() || indexed.size !in 1..128) return null
        val (cue, audio) = partitionPicks(picks) ?: return null
        val docs = audio.map { pick ->
            val row = indexed.filter { it.identity == pick.identity && it.doc.sourceId == expectedSourceId }
                .singleOrNull()?.doc ?: return null
            if (row.displayName != pick.displayName || row.trackId.startsWith("cue-v1-")) return null
            row
        }
        return previewExternal(cueText, docs, isCurrentlyOwned)?.let { VerifiedExternal(cue, it) }
    }

    /** A picker result belongs to the exact track that initiated it. */
    fun sameOwner(
        expectedTrackId: String, expectedSourceId: String, expectedPath: String, expectedDurationMs: Long,
        currentTrackId: String?, currentSourceId: String?, currentPath: String?, currentDurationMs: Long?,
    ): Boolean = expectedTrackId.isNotBlank() && expectedPath.isNotBlank() &&
        expectedDurationMs > 0L && expectedTrackId == currentTrackId &&
        expectedSourceId == currentSourceId && expectedPath == currentPath &&
        expectedDurationMs == currentDurationMs
}
