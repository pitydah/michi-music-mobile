package org.michimusic.player.wave2

/**
 * Resolve CUE FILE labels against a bounded snapshot of physical, already selected
 * local library rows. No directory traversal, URI discovery or Android permission
 * is inferred from a FILE token. MediaSession must revalidate each physical row.
 *
 * A multifile CUE is admitted only when every basename maps to exactly one
 * distinct physical file in the current queue, all from the same library owner.
 * Repeated occurrences of the SAME row in the queue are harmless; aliases,
 * duplicate display names, a changed file identity or a partial mapping fail closed.
 */
object Wave2CueOwnedQueuePolicy {
    const val MAX_QUEUE_ROWS = 128

    data class Candidate(
        val displayName: String,
        val trackId: String,
        val sourceId: String,
        val sourceUri: String,
        val durationMs: Long,
        val local: Boolean,
    )

    data class Selection(
        val files: Map<String, Candidate>,
        val trackCount: Int,
        val firstTitle: String?,
        val albumTitle: String?,
    )

    fun preview(cueText: String, queued: List<Candidate>, anchor: Candidate): Selection? {
        if (cueText.isBlank() || cueText.toByteArray(Charsets.UTF_8).size > Wave2CueImportPolicy.MAX_CUE_BYTES ||
            queued.isEmpty() || queued.size > MAX_QUEUE_ROWS || !valid(anchor)) return null
        return runCatching {
            val parsed = Wave2CueSheetParser.parse(cueText)
            val names = parsed.tracks.map { it.sourceFile }.distinct()
            require(names.size in 1..99)
            require(names.all { it.isNotEmpty() && '/' !in it && '\\' !in it })
            val candidates = queued.filter(::valid)
            require(candidates.any { it == anchor })
            val selected = linkedMapOf<String, Candidate>()
            for (name in names) {
                val matches = candidates.filter { it.displayName == name }.distinct()
                // Equal provider display names are not an identity or a grant.
                require(matches.size == 1)
                val owner = matches.single()
                require(owner.sourceId == anchor.sourceId)
                selected[name] = owner
            }
            // The selected current track must really belong to this CUE.
            require(selected.values.any { it == anchor })
            require(selected.values.map { it.sourceUri }.distinct().size == selected.size)
            require(selected.values.map { it.sourceId to it.trackId }.distinct().size == selected.size)
            val segments = Wave2CueProgram.plan(parsed, selected.mapValues { (_, file) ->
                Wave2CueProgram.OwnedFile(file.trackId, file.sourceId, file.durationMs)
            })
            Selection(selected, segments.size, segments.first().title, parsed.albumTitle)
        }.getOrNull()
    }

    private fun valid(candidate: Candidate): Boolean =
        candidate.local && candidate.trackId.isNotBlank() &&
            !candidate.trackId.startsWith("cue-v1-") &&
            candidate.sourceUri.isNotBlank() &&
            Wave2CueSessionReceipt.allowedLocalPath(candidate.sourceUri) &&
            candidate.durationMs in 1L..86_400_000L &&
            candidate.displayName.isNotBlank() && candidate.displayName.length <= 512 &&
            candidate.displayName.none { it == '/' || it == '\\' || it.isISOControl() }
}
