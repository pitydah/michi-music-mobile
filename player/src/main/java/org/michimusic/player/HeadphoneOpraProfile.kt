package org.michimusic.player

import java.util.Base64
import org.michimusic.player.wave2.OpraEqProfileRecord
import org.michimusic.player.wave2.Wave2OpraAttributionPolicy

/** Attribution is retained even when a local copy is edited or renamed. */
data class HeadphoneOpraCredit(
    val id: String, val productId: String, val productName: String,
    val author: String, val details: String, val sourceLink: String?, val modified: Boolean = false,
) {
    fun attribution() = Wave2OpraAttributionPolicy.buildForProfile(productName, author, details, sourceLink)
    internal fun valid() = listOf(id, productId, productName, author).all { it.isNotBlank() && validText(it) } &&
        validText(details) && (sourceLink == null || (validText(sourceLink) && sourceLink.startsWith("https://")))
    private fun validText(s: String) = s.toByteArray(Charsets.UTF_8).size <= 512 && s.none { it.isISOControl() }
    internal fun encode(): String {
        require(valid())
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return listOf(id, productId, productName, author, details, sourceLink.orEmpty(), if (modified) "1" else "0")
            .joinToString(".") { encoder.encodeToString(it.toByteArray(Charsets.UTF_8)) }
    }
    companion object {
        internal fun decode(encoded: String): HeadphoneOpraCredit? = runCatching {
            require(encoded.length <= 5000)
            val decoder = Base64.getUrlDecoder()
            val fields = encoded.split('.').map { decoder.decode(it).decodeToString(throwOnInvalidSequence = true) }
            require(fields.size == 7 && fields[6] in setOf("0", "1"))
            HeadphoneOpraCredit(fields[0], fields[1], fields[2], fields[3], fields[4],
                fields[5].ifEmpty { null }, fields[6] == "1").also { require(it.valid()) }
        }.getOrNull()
    }
}

data class HeadphoneOpraImport(val bands: List<PeqBand>, val requestedPreampDb: Float, val credit: HeadphoneOpraCredit)

/** Reject the entire preset if any filter cannot be represented; never silently truncate or clamp. */
fun prepareHeadphoneOpraImport(record: OpraEqProfileRecord, productName: String): HeadphoneOpraImport? {
    if (record.bands.size !in 1..MICHI_PEQ_MAX_BAND_COUNT ||
        !record.preampGainDb.isFinite() || record.preampGainDb !in -30.0..12.0) return null
    val credit = HeadphoneOpraCredit(record.id, record.productId, productName.trim(), record.author,
        record.details, record.sourceLink)
    if (!credit.valid()) return null
    val mapped = record.bands.map { b ->
        if (!b.enabled || !b.frequencyHz.isFinite() || b.frequencyHz !in 20.0..20_000.0 ||
            !b.gainDb.isFinite() || b.gainDb !in -12.0..12.0 || !b.q.isFinite() || b.q !in 0.3..8.0) return null
        PeqBand(b.frequencyHz.toFloat(), b.gainDb.toFloat(), b.q.toFloat(), b.kind)
    }
    // The legacy editor minimum is six; fill only with explicit 0 dB no-op filters.
    val padded = mapped + List((MICHI_PEQ_BAND_COUNT - mapped.size).coerceAtLeast(0)) { PeqBand(1000f, 0f, 1f) }
    return HeadphoneOpraImport(padded, record.preampGainDb.toFloat(), credit)
}
