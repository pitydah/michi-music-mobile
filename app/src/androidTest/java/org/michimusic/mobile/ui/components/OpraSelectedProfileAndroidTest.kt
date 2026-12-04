package org.michimusic.mobile.ui.components

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.player.prepareHeadphoneOpraImport
import org.michimusic.player.wave2.OpraCatalogImporter
import org.michimusic.player.wave2.Wave2FilterKind

@RunWith(AndroidJUnit4::class)
class OpraSelectedProfileAndroidTest {
    private val product = """{"type":"product","id":"vendor::model","data":{"name":"Model"}}"""
    private val vendor = """{"type":"vendor","id":"vendor","data":{"name":"Vendor"}}"""
    private val catalogProduct = """{"type":"product","id":"vendor::model","data":{"name":"Model","vendor_id":"vendor"}}"""
    private val eq = """{"type":"eq","id":"vendor:model::eq","data":{"product_id":"vendor::model","author":"Author","type":"parametric_eq","parameters":{"gain_db":-6.0,"bands":[{"type":"low_shelf","frequency":100,"gain_db":-4,"q":0.71},{"type":"high_shelf","frequency":8000,"gain_db":2,"q":0.71}]}}}"""
    @Test fun readsSelectedJsonlAndMapsTypedBands() {
        val selected=OpraCatalogImporter.parseSelectedProfile((product+"\n"+eq).byteInputStream())!!
        assertEquals("Model",selected.second)
        val mapped=prepareHeadphoneOpraImport(selected.first,selected.second)!!
        assertEquals(Wave2FilterKind.LOW_SHELF,mapped.bands[0].kind)
        assertEquals(Wave2FilterKind.HIGH_SHELF,mapped.bands[1].kind)
        assertEquals(-6f,mapped.requestedPreampDb,0f)
    }
    @Test fun refusesMultipleProfilesOrMalformedInput() {
        assertNull(OpraCatalogImporter.parseSelectedProfile((eq+"\n"+eq).byteInputStream()))
        assertNull(OpraCatalogImporter.parseSelectedProfile((eq+"\n"+"not-json").byteInputStream()))
        assertNull(OpraCatalogImporter.parseSelectedProfile(eq.replace("\"q\":0.71", "\"q\":\"0.71\"").byteInputStream()))
        assertNull(OpraCatalogImporter.parseSelectedProfile(ByteArray(128*1024+1).inputStream()))
    }
    @Test fun localCatalogBrowsesCompatibleRecordsWithoutGuessingProduct() {
        val eq2 = eq.replace("vendor:model::eq", "vendor:model::eq2").replace("Author", "Second")
        val orphan = eq.replace("vendor:model::eq", "vendor:other::eq").replace("vendor::model", "vendor::other")
        val parsed = OpraCatalogImporter.parseLocalCatalog(listOf(eq2, catalogProduct, vendor, orphan, eq).joinToString("\n").byteInputStream())
        val catalog = org.michimusic.player.wave2.OpraLocalCatalog.build(parsed) { record, name ->
            prepareHeadphoneOpraImport(record, name) != null
        }
        assertEquals(2, catalog.entries.size)
        assertEquals(1, catalog.excluded)
        assertEquals("Second", catalog.search("model second").single().record.author)
    }
    @Test fun localCatalogDisplaysUnsupportedFiltersWithoutImportingThem() {
        val unsupported = eq.replace("vendor:model::eq", "vendor:model::unsupported")
            .replace("low_shelf", "low_pass")
        val parsed = OpraCatalogImporter.parseLocalCatalog(listOf(vendor, catalogProduct, eq, unsupported).joinToString("\n").byteInputStream())
        val catalog = org.michimusic.player.wave2.OpraLocalCatalog.build(parsed) { record, name ->
            prepareHeadphoneOpraImport(record, name) != null
        }
        assertEquals(1, catalog.entries.size)
        assertEquals(1, catalog.unavailableEntries.size)
        assertEquals("vendor:model::unsupported", catalog.searchUnavailable("unsupported").single().profile.id)
        assertTrue(catalog.search("unsupported").isEmpty())
    }
    @Test fun localCatalogRevokesAmbiguousProductAndEqIdentity() {
        val badProduct = """{"type":"product","id":"vendor::model","data":null}"""
        val parsed = OpraCatalogImporter.parseLocalCatalog(listOf(catalogProduct, eq, badProduct, eq, vendor).joinToString("\n").byteInputStream())
        assertTrue(parsed.products.isEmpty())
        assertTrue(parsed.eqProfiles.isEmpty())
        assertEquals(4, parsed.rejectedEntries)
    }
}
