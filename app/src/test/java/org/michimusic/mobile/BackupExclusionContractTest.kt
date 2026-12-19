package org.michimusic.mobile

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class BackupExclusionContractTest {
    private val required = setOf(
        "michi_identity_store.xml",
        "michi_link_secure.xml",
        "michi_link_registry_secure.xml",
        "michi_aircat_home_anchors_secure.xml",
        "michi_home_membership_secure.xml",
        "michi-artwork-provider-keys.xml",
        "michi_link_tokens.xml",
        "playback_state.xml",
    )

    private fun sharedPrefExclusions(resId: Int): Set<String> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = context.resources.getXml(resId)
        val paths = mutableSetOf<String>()
        var event = parser.eventType
        while (event != android.content.res.XmlResourceParser.END_DOCUMENT) {
            if (event == android.content.res.XmlResourceParser.START_TAG &&
                parser.name == "exclude" &&
                parser.getAttributeValue(null, "domain") == "sharedpref"
            ) {
                parser.getAttributeValue(null, "path")?.let(paths::add)
            }
            event = parser.next()
        }
        return paths
    }

    @Test fun bothBackupContractsExcludeEverySecureOrLegacyCredentialStore() {
        val legacy = sharedPrefExclusions(R.xml.backup_rules)
        val modern = sharedPrefExclusions(R.xml.data_extraction_rules)
        required.forEach { path ->
            assertTrue("backup_rules must exclude $path", path in legacy)
            assertTrue("data_extraction_rules must exclude $path", path in modern)
        }
    }
}
