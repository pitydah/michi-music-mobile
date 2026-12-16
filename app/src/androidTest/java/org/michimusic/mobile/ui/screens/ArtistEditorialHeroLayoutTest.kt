package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A02/V04/V05: no empty photographic panel and no clipped title at large font scale. */
@RunWith(AndroidJUnit4::class)
class ArtistEditorialHeroLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun noPhotoUsesCompactLocalHeader() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                Box(Modifier.width(350.dp)) {
                    ArtistDetailHero("Artist", null, 2, 5)
                }
            }
        }
        val header = compose.onNodeWithTag("artist_detail_hero").getUnclippedBoundsInRoot()
        assertTrue(header.height >= 88.dp)
        assertTrue(header.height < 184.dp)
        compose.onNodeWithTag("artist_detail_hero_monogram").assertExists()
        compose.onNodeWithTag("artist_detail_hero_artwork").assertDoesNotExist()
        compose.onNodeWithText("2 álbumes  ·  5 canciones").assertExists()
    }

    @Test fun largeFontLongNameStacksWithoutCoverPlaceholder() {
        val name = "A very long example artist name with several words"
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box(Modifier.width(280.dp)) {
                    ArtistDetailHero(name, null, 1, 1)
                }
            }
        }
        val title = compose.onNodeWithText(name).getUnclippedBoundsInRoot()
        val monogram = compose.onNodeWithTag("artist_detail_hero_monogram").getUnclippedBoundsInRoot()
        assertTrue(title.top >= monogram.bottom)
        compose.onNodeWithText("1 álbum  ·  1 canción").assertExists()
        compose.onNodeWithTag("artist_detail_hero_artwork").assertDoesNotExist()
    }
}
