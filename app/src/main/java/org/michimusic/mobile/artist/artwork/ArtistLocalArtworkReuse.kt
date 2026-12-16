package org.michimusic.mobile.artist.artwork

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/** Same-association reuse only. The scoped link supplies rights, not the global asset. */
internal data class ArtistLocalArtworkReuse(
    val source: ArtistArtworkSlotStamp,
    val target: ArtworkSlot,
    val candidate: ArtistArtworkCandidate,
    val downloaded: DownloadedArtwork,
    val focus: ArtworkFocus,
)

internal fun planArtistLocalArtworkReuse(
    anchor: ArtistIdentityAnchor, stamps: List<ArtistArtworkSlotStamp>, target: ArtworkSlot,
): ArtistLocalArtworkReuse? {
    if (stamps.map { it.slot } != ArtworkSlot.entries.toList() || stamps.any {
            it.anchor != anchor || !it.matchesIdentity()
        }) return null
    val vacant = stamps.single { it.slot == target }
    if (vacant.row != null) return null // no automatic overwrite, including damaged manual images
    val source = stamps.single { it.slot != target }
    val row = source.row ?: return null
    val asset = source.asset ?: return null
    val link = source.link ?: return null
    val photo = source.presentation ?: return null
    val stat = source.file ?: return null
    if (row.manuallyChosen || photo.status != ArtworkLoadStatus.READY ||
        anchor.verifiedQid.isNullOrBlank() || link.verifiedQid != anchor.verifiedQid ||
        stat.length !in 1L..(8L*1024*1024)) return null
    val hash = asset.sha256
    if (!hash.matches(Regex("[0-9a-f]{64}")) || row.assetId != "sha256:$hash") return null
    val extension = when (asset.mimeType) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> return null
    }
    if (asset.localRelativePath != "artist-artwork/$hash.$extension") return null
    if (!artistArtworkFitsSlot(target, asset.width, asset.height)) return null
    val kind = ArtworkSource.entries.firstOrNull { it.name == link.source } ?: return null
    val evidence = ArtworkEvidence.entries.firstOrNull { it.name == link.evidence } ?: return null
    if (evidence !in setOf(ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkEvidence.VERIFIED_ARTICLE_LINK)) return null
    val candidate = ArtistArtworkCandidate(kind, row.assetId, anchor.confirmedMbid, link.verifiedQid,
        link.sourcePageUrl, link.imageUrl, asset.width, asset.height, asset.mimeType,
        link.licenseId, link.licenseUrl, null, link.attribution, evidence, ArtworkRights.VERIFIED_ALLOWED)
    if (!allowedArtworkCandidate(candidate, anchor)) return null
    return ArtistLocalArtworkReuse(source, target, candidate,
        DownloadedArtwork(asset.localRelativePath, hash, asset.width, asset.height, asset.mimeType),
        if (target == ArtworkSlot.ARTIST_HERO) ArtworkFocus(.5f,.45f) else ArtworkFocus(.5f,.5f))
}

/** Called inside the existing batch transaction. Compare full records, not just revision. */
internal fun artistLocalReuseCommitMatches(
    source: ArtistArtworkSlotStamp, anchor: ArtistIdentityAnchor, target: ArtworkSlot,
    currentSource: org.michimusic.data.artist.ArtistArtworkSelectionRecord?,
    currentAsset: org.michimusic.data.artist.ArtistArtworkAssetRecord?,
    currentLink: org.michimusic.data.artist.ArtistArtworkLinkRecord?,
    currentTarget: org.michimusic.data.artist.ArtistArtworkSelectionRecord?,
    targetLink: org.michimusic.data.artist.ArtistArtworkLinkRecord?,
): Boolean = source.anchor == anchor && source.slot != target && source.matchesIdentity() &&
    source.row != null && !source.row.manuallyChosen && source.asset != null && source.link != null &&
    currentSource == source.row && currentAsset == source.asset && currentLink == source.link &&
    currentTarget == null && targetLink == null

/** A bounded memo of successful pixel decodes, never of file integrity. */
internal class ArtistArtworkDecodeMemo(private val capacity: Int = 256) {
    init { require(capacity in 1..1024) }
    private val ready = LinkedHashMap<String, Unit>(capacity, .75f, true)
    @Synchronized fun contains(hash: String): Boolean = ready[hash] != null
    @Synchronized fun remember(hash: String) {
        ready[hash] = Unit
        while (ready.size > capacity) ready.remove(ready.keys.first())
    }
}

/** Hash every actual verification; bounded even if another writer grows the file. */
internal suspend fun matchesArtistArtworkBytes(file: File, expected: String, length: Long): Boolean {
    if (!expected.matches(Regex("[0-9a-f]{64}")) || length !in 1L..(8L*1024*1024) ||
        Files.isSymbolicLink(file.toPath()) || !file.isFile || file.length() != length) return false
    val digest = MessageDigest.getInstance("SHA-256")
    return try {
        var total = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(32*1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (n == 0 || total > length) return false
                digest.update(buffer, 0, n)
            }
        }
        total == length && file.length() == length &&
            digest.digest().joinToString("") { "%02x".format(it) } == expected
    } catch (_: IOException) { false }
}
