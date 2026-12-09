package org.michimusic.player.wave2

import java.io.ByteArrayInputStream
fun main() {
    var count = 0
    fun test(name: String, body: () -> Unit) { body(); count++; println("PASS $name") }
    fun lines(text: String) = OpraLocalCatalogInput.lines(ByteArrayInputStream(text.toByteArray())).toList()
    fun record(id: String, product: String = "v::p", author: String = "Author") =
        OpraEqProfileRecord(id, product, author, "Target", null, -5.0, emptyList())
    test("CRLF, UTF-8, last line") { check(lines("a\r\nó\nz") == listOf("a\r", "ó", "z")) }
    test("invalid UTF-8") { check(runCatching { OpraLocalCatalogInput.lines(ByteArrayInputStream(byteArrayOf(0xc3.toByte()))).toList() }.isFailure) }
    test("oversize line rejected") { check(runCatching { lines("a".repeat(OpraLocalCatalogInput.MAX_LINE_BYTES + 1)) }.isFailure) }
    test("line limit rejected") { check(runCatching { lines("\n".repeat(OpraLocalCatalogInput.MAX_LINES + 1)) }.isFailure) }
    test("cancellation propagates") { val stop = java.util.concurrent.CancellationException(); check(runCatching { OpraLocalCatalogInput.lines(ByteArrayInputStream(byteArrayOf(1))) { throw stop }.toList() }.exceptionOrNull() === stop) }
    test("zero read fails without spinning") { val input = object : java.io.InputStream() { override fun read()=0; override fun read(b:ByteArray)=0 }; check(runCatching { OpraLocalCatalogInput.lines(input).toList() }.isFailure) }
    val parsed = OpraCatalogParseResult(emptyMap(), mapOf("v::p" to "Headphone 650", "v::z" to "Alpha"),
        listOf(record("a"), record("b", "v::z", "Second"), record("duplicate"), record("duplicate"), record("orphan", "missing"), record("incompatible")), 3)
    val catalog = OpraLocalCatalog.build(parsed) { r, _ -> r.id != "incompatible" }
    test("duplicate and orphan and incompatible excluded") { check(catalog.entries.map { it.record.id } == listOf("b", "a")); check(catalog.excluded == 6); check(catalog.unavailableEntries.single().profile.id == "incompatible") }
    test("multi-term search case insensitive") { check(catalog.search("650 AUTHOR").single().record.id == "a") }
    test("blank shows entire sorted catalogue") { check(catalog.search("  ") == catalog.entries) }
    test("unknown no match") { check(catalog.search("nothing").isEmpty()) }
    val linked = OpraCatalogParseResult(mapOf("manufacturer-opaque" to "Sennheiser"),
        mapOf("product-opaque" to "HD 650", "orphan" to "Bad"),
        listOf(record("eq-opaque", "product-opaque"), record("bad", "orphan")), 0,
        mapOf("product-opaque" to "manufacturer-opaque", "orphan" to "missing-vendor"))
    val joined = OpraLocalCatalog.build(linked) { _, name -> name.startsWith("Sennheiser") }
    test("official explicit vendor link and search") { check(joined.search("sennheiser 650").single().displayName == "Sennheiser HD 650") }
    test("unresolved vendor rejected") { check(joined.entries.size == 1 && joined.excluded == 1) }
    test("profile identity search") { check(joined.search("eq-opaque").size == 1) }
    test("accent-insensitive search") { check(joined.search("Sénnheiser 650").size == 1) }
    test("search cancellation") { val stop = java.util.concurrent.CancellationException(); check(runCatching { joined.search("650") { throw stop } }.exceptionOrNull() === stop) }
    test("unavailable metadata searchable, never offered for import") {
        val input = linked.copy(unavailableProfiles = listOf(OpraUnavailableProfile("unsupported", "product-opaque", "Autor", "Low pass")))
        val result = OpraLocalCatalog.build(input) { _, _ -> true }
        check(result.searchUnavailable("autor low pass").single().profile.id == "unsupported")
        check(result.search("unsupported").isEmpty())
    }
    test("cross-list duplicate and orphan rejected") {
        val input = linked.copy(unavailableProfiles = listOf(OpraUnavailableProfile("eq-opaque", "product-opaque", "A", ""),
            OpraUnavailableProfile("ghost", "missing", "A", "")))
        val result = OpraLocalCatalog.build(input) { _, _ -> true }
        check(result.entries.isEmpty() && result.unavailableEntries.isEmpty())
    }
    println("OPRA_LOCAL_CATALOG=$count/$count PASS")
}
