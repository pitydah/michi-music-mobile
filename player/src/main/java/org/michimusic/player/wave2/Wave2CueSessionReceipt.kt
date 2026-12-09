package org.michimusic.player.wave2

/** Fail-closed contract between an authorized local CUE projection and MediaSession.
 * No URI resolution, filesystem reads, grant issuance or playback occurs here.
 * A caller-supplied receipt is NOT trusted until independently matched against
 * an existing local library row and its observed full-file duration.
 */
object Wave2CueSessionReceipt {
    data class Claim(
        val virtualId: String,
        val physicalTrackId: String,
        val sourceId: String,
        val cueFile: String,
        val cueTrackNumber: Int,
        val sourceUri: String,
        val startMs: Long,
        val endMs: Long,
        val queueEntryId: String,
    )
    data class ObservedOwner(
        val trackId: String,
        val sourceId: String,
        val sourceUri: String,
        val durationMs: Long,
        val local: Boolean,
    )

    fun authorized(claim: Claim, owner: ObservedOwner): Boolean {
        if (!owner.local || owner.trackId.isBlank() || owner.sourceUri.isBlank() ||
            owner.durationMs !in 1..86_400_000L) return false
        if (claim.physicalTrackId != owner.trackId || claim.sourceId != owner.sourceId ||
            claim.sourceUri != owner.sourceUri) return false
        if (claim.queueEntryId.isBlank() || claim.queueEntryId.length > 160 ||
            claim.queueEntryId.any(Char::isISOControl)) return false
        if (claim.cueTrackNumber !in 1..99 || claim.startMs < 0L ||
            claim.endMs <= claim.startMs || claim.endMs > owner.durationMs) return false
        // CUE FILE is only a syntactic key, NEVER a path used to open media.
        if (claim.cueFile.isBlank() || claim.cueFile.length > 512 ||
            claim.cueFile.startsWith('/') || claim.cueFile.contains('\\') ||
            claim.cueFile.contains(':') || claim.cueFile.split('/').any { it.isBlank() || it == "." || it == ".." })
            return false
        val expected = Wave2CueProgram.mediaIdFor(
            Wave2CueProgram.OwnedFile(owner.trackId, owner.sourceId, owner.durationMs),
            claim.cueFile, claim.cueTrackNumber, claim.startMs, claim.endMs,
        )
        return claim.virtualId == expected && Wave2CueProgram.isCueMediaId(claim.virtualId)
    }

    /** Physical file origins must be local, explicit and already authorized.
     * HTTP(S), opaque schemes, relative paths and blank URIs are never accepted.
     */
    fun allowedLocalPath(path: String): Boolean {
        if (path.isBlank() || path.length > 4096 || path.any { it.isISOControl() }) return false
        return (path.startsWith("content://") && path.substringAfter("content://").substringBefore('/').isNotEmpty()) ||
            (path.startsWith("file:///") && path.length > "file:///".length) ||
            (path.startsWith('/') && !path.startsWith("//"))
    }
}
