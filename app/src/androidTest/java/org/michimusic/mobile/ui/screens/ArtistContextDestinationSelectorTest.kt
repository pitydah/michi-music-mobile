package org.michimusic.mobile.ui.screens

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.artist.ArtistContextDestination
import org.michimusic.mobile.artist.ArtistContextOccurrence

@RunWith(AndroidJUnit4::class)
class ArtistContextDestinationSelectorTest {
    @get:Rule val compose = createComposeRule()
    @Test fun twoOwnersRequireAnExplicitTapAndExposeNamesAndCounts() {
        val phone=ArtistContextDestination("phone",setOf(ArtistContextOccurrence("a","t1"),ArtistContextOccurrence("a","t2")))
        val nas=ArtistContextDestination("nas",setOf(ArtistContextOccurrence("b","t3")))
        var choice: ArtistContextDestination? = null
        compose.setContent { ArtistContextDestinationSelector(listOf(phone,nas),mapOf("phone" to "Teléfono","nas" to "Servidor"),{choice=it}) }
        compose.onNodeWithText("Teléfono").assertExists()
        compose.onNodeWithText("Servidor").assertExists()
        compose.onNodeWithText("1 álbum · 2 pistas").assertExists()
        compose.runOnIdle { assertNull(choice) }
        compose.onNodeWithTag("artist_context_destination_nas").performClick()
        compose.runOnIdle { assertEquals(nas,choice) }
    }
}
