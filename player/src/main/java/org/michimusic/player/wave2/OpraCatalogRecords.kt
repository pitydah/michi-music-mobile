package org.michimusic.player.wave2

data class OpraEqProfileRecord(
    val id: String,
    val productId: String,
    val author: String,
    val details: String,
    val sourceLink: String?,
    val preampGainDb: Double,
    val bands: List<Wave2FilterBand>,
)

/** Metadata only: never a source of DSP coefficients or activation. */
data class OpraUnavailableProfile(val id: String, val productId: String, val author: String, val details: String, val sourceLink: String? = null)

data class OpraCatalogParseResult(
    val vendors: Map<String, String>,
    val products: Map<String, String>,
    val eqProfiles: List<OpraEqProfileRecord>,
    val rejectedEntries: Int,
    val productVendorIds: Map<String, String> = emptyMap(),
    val unavailableProfiles: List<OpraUnavailableProfile> = emptyList(),
)

/** Bounded, strict UTF-8 stream. No entire catalogue or unbounded line is buffered. */
object OpraLocalCatalogInput {
    const val MAX_BYTES = 64 * 1024 * 1024
    const val MAX_LINE_BYTES = 65_536
    const val MAX_LINES = 100_000
    fun lines(input: java.io.InputStream, checkCancelled: () -> Unit = {}): Sequence<String> = sequence {
        val chunk = ByteArray(8192)
        val line = java.io.ByteArrayOutputStream()
        var total = 0
        var rows = 0
        while (true) {
            checkCancelled()
            val n = input.read(chunk)
            if (n < 0) break
            require(n > 0 && total <= MAX_BYTES - n) { "OPRA: límite de lectura" }
            total += n
            for (i in 0 until n) {
                if (chunk[i] == 10.toByte()) {
                    require(++rows <= MAX_LINES) { "OPRA: demasiadas filas" }
                    yield(line.toByteArray().decodeToString(throwOnInvalidSequence = true))
                    line.reset()
                } else {
                    require(line.size() < MAX_LINE_BYTES) { "OPRA: fila demasiado extensa" }
                    line.write(chunk[i].toInt())
                }
            }
        }
        if (line.size() > 0) {
            require(++rows <= MAX_LINES) { "OPRA: demasiadas filas" }
            yield(line.toByteArray().decodeToString(throwOnInvalidSequence = true))
        }
    }
}

data class OpraLocalCatalogEntry(val record: OpraEqProfileRecord, val productName: String, val vendorName: String? = null) {
    val displayName: String get() = vendorName?.takeUnless { productName.startsWith(it, ignoreCase = true) }
        ?.let { "$it $productName" } ?: productName
}

/** Read-only metadata for uniquely linked profiles not representable by the player. */
data class OpraUnavailableEntry(val profile: OpraUnavailableProfile, val displayName: String)

/** Only entries with validated DSP compatibility can be imported. */
data class OpraLocalCatalog(val entries: List<OpraLocalCatalogEntry>, val excluded: Int,
    val unavailableEntries: List<OpraUnavailableEntry> = emptyList()) {
    private val unavailableIndex = unavailableEntries.map { entry -> normalize(listOf(entry.displayName,
        entry.profile.productId, entry.profile.id, entry.profile.author, entry.profile.details).joinToString(" ")) }
    fun searchUnavailable(query: String, checkCancelled: () -> Unit = {}): List<OpraUnavailableEntry> {
        checkCancelled()
        val terms = normalize(query.take(128)).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return unavailableEntries
        return unavailableEntries.filterIndexed { i, _ ->
            if (i % 128 == 0) checkCancelled()
            terms.all { it in unavailableIndex[i] }
        }
    }
    private val indexed = entries.map { entry -> normalize(listOf(entry.displayName, entry.record.productId,
        entry.record.id, entry.record.author, entry.record.details).joinToString(" ")) }
    fun search(query: String, checkCancelled: () -> Unit = {}): List<OpraLocalCatalogEntry> {
        checkCancelled()
        val terms = normalize(query.take(128)).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return entries
        val index = indexed
        return entries.filterIndexed { i, _ ->
            if (i % 128 == 0) checkCancelled()
            terms.all { it in index[i] }
        }
    }
    companion object {
        private val marks = Regex("\\p{M}+")
        private fun normalize(value: String): String = java.text.Normalizer.normalize(value,
            java.text.Normalizer.Form.NFKD).replace(marks, "").lowercase(java.util.Locale.ROOT)
        fun build(parsed: OpraCatalogParseResult,
                  compatible: (OpraEqProfileRecord, String) -> Boolean): OpraLocalCatalog {
            val counts = (parsed.eqProfiles.map { it.id } + parsed.unavailableProfiles.map { it.id }).groupingBy { it }.eachCount()
            fun linkedName(productId: String): Pair<String, String?>? {
                val product = parsed.products[productId] ?: return null
                val vendorId = parsed.productVendorIds[productId]
                val vendor = vendorId?.let { parsed.vendors[it] ?: return null }
                return product to vendor
            }
            fun displayName(product: String, vendor: String?) = vendor?.takeUnless {
                product.startsWith(it, ignoreCase = true)
            }?.let { "$it $product" } ?: product
            val unavailable = mutableListOf<OpraUnavailableEntry>()
            val entries = parsed.eqProfiles.mapNotNull { record ->
                if (counts[record.id] != 1) return@mapNotNull null
                val (product, vendor) = linkedName(record.productId) ?: return@mapNotNull null
                val entry = OpraLocalCatalogEntry(record, product, vendor)
                if (!compatible(record, entry.displayName)) {
                    unavailable += OpraUnavailableEntry(OpraUnavailableProfile(record.id, record.productId,
                        record.author, record.details, record.sourceLink), entry.displayName)
                    null
                } else entry
            }.sortedWith(compareBy({ it.displayName.lowercase(java.util.Locale.ROOT) },
                { it.record.author.lowercase(java.util.Locale.ROOT) }, { it.record.id }))
            for (record in parsed.unavailableProfiles) {
                if (counts[record.id] != 1) continue
                val (product, vendor) = linkedName(record.productId) ?: continue
                unavailable += OpraUnavailableEntry(record, displayName(product, vendor))
            }
            return OpraLocalCatalog(entries, parsed.rejectedEntries + parsed.eqProfiles.size + parsed.unavailableProfiles.size - entries.size - unavailable.size,
                unavailable.sortedWith(compareBy({ it.displayName.lowercase(java.util.Locale.ROOT) }, { it.profile.id })))
        }
    }
}
