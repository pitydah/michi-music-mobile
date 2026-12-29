package org.michimusic.mobile.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PureWhite
import java.io.File
import java.text.BreakIterator
import kotlin.math.abs

private val AvatarPalettes = listOf(
    Color(0xFF4A2545) to Color(0xFF28192C),
    Color(0xFF1F3B5C) to Color(0xFF162436),
    Color(0xFF33264F) to Color(0xFF1D182F),
    Color(0xFF20423E) to Color(0xFF142725),
    Color(0xFF4D2E28) to Color(0xFF291A18),
    Color(0xFF28344B) to Color(0xFF18202D),
)

internal fun artistGraphemeInitials(name: String): String {
    val clean = name.trim().trimStart('’', '\'', '"', '«', '(', '[')
    if (clean.isEmpty()) return "?"
    val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
    fun firstGrapheme(word: String): String {
        val it = BreakIterator.getCharacterInstance()
        it.setText(word)
        val end = it.next()
        return if (end != BreakIterator.DONE && end > 0) word.substring(0, end) else word.take(1)
    }
    return if (words.size >= 2) {
        firstGrapheme(words[0]) + firstGrapheme(words[1])
    } else {
        firstGrapheme(words[0])
    }
}

/**
 * R5.1.5 E4 §3.1.1 & UI15.a–f: Independent circular artist avatar button.
 * - Minimum 48×48 dp touch target even when visually smaller.
 * - Always a sibling of row text/checkbox so tapping the circle ONLY opens that artist's detail
 *   with zero side effects (no selection toggle, no network call, no merge, no playback change).
 * - Preserves literal casing for initials (e.g. "a" for "a-ha", "A" for "A-ha").
 */
@Composable
internal fun ArtistEnrichmentAvatarButton(
    displayName: String,
    accessibilityLabel: String,
    onOpenArtist: () -> Unit,
    modifier: Modifier = Modifier,
    visualSize: Dp = 48.dp,
    localImagePath: String? = null,
    testTag: String? = null,
    enabled: Boolean = true,
    interactive: Boolean = true,
) {
    val (topColor, bottomColor) = remember(displayName) {
        AvatarPalettes[abs(displayName.hashCode()) % AvatarPalettes.size]
    }
    val initials = remember(displayName) { artistGraphemeInitials(displayName) }
    val bitmap = remember(localImagePath) {
        if (localImagePath.isNullOrBlank()) null
        else runCatching {
            val f = File(localImagePath)
            if (f.isFile && f.length() > 0L) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap()
            else null
        }.getOrNull()
    }
    val touchSize = maxOf(visualSize, 48.dp)
    Box(
        modifier = modifier
            .size(touchSize)
            .clip(CircleShape)
            .let { base ->
                if (!interactive) base
                else base
                    .clickable(enabled = enabled, role = Role.Button, onClick = onOpenArtist)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = accessibilityLabel
                    }
            }
            .let { if (testTag != null) it.testTag(testTag) else it },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(topColor, bottomColor)))
                .border(1.dp, AeroHairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = initials,
                    color = PureWhite,
                    fontFamily = InterFontFamily,
                    fontSize = (visualSize.value * 0.34f).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}
