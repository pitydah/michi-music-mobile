package org.michimusic.player.wave2

import org.json.JSONObject
import java.io.InputStream
import java.io.ByteArrayOutputStream

/** Parser fail-closed para dist/database_v1.jsonl de opra-project/OPRA (CC BY-SA 4.0). */
object OpraCatalogImporter {
    private const val MAX_BANDS = 32
    private const val MAX_LINE_CHARS = 65_536

    /** Import a selected profile/subset, not an unrestricted catalogue or network fetch. */
    fun parseSelectedProfile(input: InputStream): Pair<OpraEqProfileRecord, String>? {
        val bytes = ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            if (n == 0 || bytes.size() + n > 128 * 1024) return null
            bytes.write(chunk, 0, n)
        }
        val content = runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull() ?: return null
        val result = parseJsonl(content.lineSequence())
        val record = result.eqProfiles.singleOrNull() ?: return null
        if (result.rejectedEntries != 0) return null
        return record to (result.products[record.productId] ?: record.productId)
    }

    /** Local user-selected distribution; failure returns no partial catalogue to the UI. */
    fun parseLocalCatalog(input: InputStream, checkCancelled: () -> Unit = {}): OpraCatalogParseResult =
        parseJsonl(OpraLocalCatalogInput.lines(input, checkCancelled), requireExplicitLinks = true)

    fun parseJsonl(lines: Sequence<String>, requireExplicitLinks: Boolean = false): OpraCatalogParseResult {
        val vendors = LinkedHashMap<String, String>()
        val products = LinkedHashMap<String, String>()
        val productVendorIds = LinkedHashMap<String, String>()
        val eqProfiles = LinkedHashMap<String, OpraEqProfileRecord>()
        val unavailable = LinkedHashMap<String, OpraUnavailableProfile>()
        val seenKeys = HashSet<Pair<String, String>>()
        var rejected = 0

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.length > MAX_LINE_CHARS) { rejected++; continue }
            val obj = runCatching { JSONObject(line) }.getOrNull()
            if (obj == null) { rejected++; continue }
            val type = obj.opt("type") as? String
            val id = (obj.opt("id") as? String)?.trim()
            if (type !in setOf("vendor", "product", "eq") || id.isNullOrEmpty() ||
                id.length > 512 || id.any { it.isISOControl() }) { rejected++; continue }
            // A duplicated identity is ambiguous even if the second record is malformed.
            if (!seenKeys.add(type!! to id)) {
                val removed = when (type) {
                    "vendor" -> vendors.remove(id) != null
                    "product" -> { productVendorIds.remove(id); products.remove(id) != null }
                    else -> { val removed = eqProfiles.remove(id) != null; val other = unavailable.remove(id) != null; removed || other }
                }
                rejected += if (removed) 2 else 1
                continue
            }
            val data = obj.optJSONObject("data")
            if (data == null) { rejected++; continue }
            fun name() = (data.opt("name") as? String)?.trim()?.takeIf {
                it.isNotEmpty() && it.length <= 512 && it.none { c -> c.isISOControl() }
            }
            when (type) {
                "vendor" -> name()?.let { vendors[id] = it } ?: rejected++
                "product" -> {
                    val product = name()
                    val vendor = validLink(data.opt("vendor_id"))
                    if (product == null || ((requireExplicitLinks || data.has("vendor_id")) && vendor == null)) rejected++
                    else { products[id] = product; if (vendor != null) productVendorIds[id] = vendor }
                }
                "eq" -> {
                    val record = parseEq(id, data, requireExplicitLinks)
                    if (record != null) eqProfiles[id] = record
                    else if (requireExplicitLinks) {
                        val product = validLink(data.opt("product_id"))
                        val author = validLink(data.opt("author"))
                        val details = (data.opt("details") as? String).orEmpty().trim()
                        // Keep only safe, linked metadata; no coefficients from failed imports.
                        if (product != null && author != null && details.length <= 512 && details.none { it.isISOControl() })
                            unavailable[id] = OpraUnavailableProfile(id, product, author, details,
                                validLink(data.opt("link"))?.takeIf { it.startsWith("https://") })
                        else rejected++
                    } else rejected++
                }
            }
        }
        return OpraCatalogParseResult(vendors, products, eqProfiles.values.toList(), rejected, productVendorIds, unavailable.values.toList())
    }

    private fun validLink(value: Any?): String? = (value as? String)?.trim()?.takeIf {
        it.isNotEmpty() && it.length <= 512 && it.none { c -> c.isISOControl() }
    }

    private fun parseEq(id: String, data: JSONObject, requireExplicitLinks: Boolean): OpraEqProfileRecord? {
        if (data.optString("type", "") != "parametric_eq") return null
        val author = validLink(data.opt("author")) ?: return null
        val details = (data.opt("details") as? String).orEmpty().trim()
        if (details.length > 512 || details.any { it.isISOControl() }) return null
        val params = data.optJSONObject("parameters") ?: return null
        val gainDb = (params.opt("gain_db") as? Number)?.toDouble() ?: return null
        if (!gainDb.isFinite() || gainDb !in -30.0..12.0) return null
        val arr = params.optJSONArray("bands") ?: return null
        if (arr.length() == 0 || arr.length() > MAX_BANDS) return null
        val bands = mutableListOf<Wave2FilterBand>()
        for (i in 0 until arr.length()) {
            val b = arr.optJSONObject(i) ?: return null
            val kind = when (b.optString("type", "").lowercase()) {
                "peak_dip" -> Wave2FilterKind.PEAK
                "low_shelf" -> Wave2FilterKind.LOW_SHELF
                "high_shelf" -> Wave2FilterKind.HIGH_SHELF
                else -> return null
            }
            val f = (b.opt("frequency") as? Number)?.toDouble() ?: return null
            val g = if (b.has("gain_db")) (b.opt("gain_db") as? Number)?.toDouble() ?: return null else 0.0
            val q = (b.opt("q") as? Number)?.toDouble() ?: return null
            if (!f.isFinite() || f !in 10.0..24_000.0 || !g.isFinite() || g !in -24.0..24.0 || !q.isFinite() || q !in 0.1..50.0) {
                return null
            }
            bands += Wave2FilterBand("opra-${i + 1}", kind, f, g, q, enabled = true)
        }
        val prefix = id.substringBefore("::", "")
        val derivedProductId = if (prefix.contains(":")) "${prefix.substringBefore(":")}::${prefix.substringAfter(":")}" else prefix
        val explicit = validLink(data.opt("product_id"))
        if ((requireExplicitLinks || data.has("product_id")) && explicit == null) return null
        val productId = explicit ?: derivedProductId
        if (productId.isEmpty() || (!requireExplicitLinks && derivedProductId.isNotEmpty() && productId != derivedProductId)) return null
        return OpraEqProfileRecord(
            id = id, productId = productId, author = author,
            details = details,
            sourceLink = validLink(data.opt("link"))?.takeIf { it.startsWith("https://") },
            preampGainDb = gainDb, bands = bands,
        )
    }
}
