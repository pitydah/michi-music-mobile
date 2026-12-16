package org.michimusic.mobile.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SecondaryPurple
import org.michimusic.mobile.ui.theme.SecondaryPurpleDeep
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TertiaryCyanContainer

enum class CoverStyle {
    NEON_NEBULA,
    VOID_PULSE,
    CRYSTAL_ECHOES,
    NOCTURNAL_BEATS,
    PRISM,
    NEON_DRIFT,
    FRACTURED_LIGHT,
    MIDNIGHT_SYNTHWAVE,
    CYBERNETIC_DRIFT,
    ASTRAL_HORIZON
}

fun coverStyleFor(key: String?): CoverStyle {
    val styles = CoverStyle.entries
    val hash = (key?.hashCode() ?: 0) and Int.MAX_VALUE
    return styles[hash % styles.size]
}

/**
 * Memory the decoded-cover cache may hold, in KiB, for this device.
 *
 * The cache used to be a flat 16 MiB, which is most of the heap on a 96 MB low-RAM
 * phone and needlessly tight on a flagship. One sixteenth of the memory class is a
 * defensible share for thumbnails; a low-RAM device gets a twenty-fourth.
 */
internal fun embeddedCoverCacheBudgetKb(memoryClassMb: Int, isLowRamDevice: Boolean): Int {
    val divisor = if (isLowRamDevice) 24 else 16
    val kb = (memoryClassMb.coerceAtLeast(32) * 1024) / divisor
    return kb.coerceIn(4 * 1024, 16 * 1024)
}

/** A bounded cache of decoded cover thumbnails; runs MediaMetadataRetriever only off main. */
internal object EmbeddedCoverCache {
    private const val DEFAULT_CACHE_KB = 8 * 1024

    @Volatile
    private var budgetKb: Int = DEFAULT_CACHE_KB

    @Volatile
    private var thumbnails = newCache(DEFAULT_CACHE_KB)

    private fun newCache(sizeKb: Int) = object : LruCache<String, Bitmap>(sizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    /** Sizes the cache to the device's memory class; called once from the Application. */
    fun configure(memoryClassMb: Int, isLowRamDevice: Boolean) {
        val kb = embeddedCoverCacheBudgetKb(memoryClassMb, isLowRamDevice)
        synchronized(this) {
            if (kb == budgetKb) return
            budgetKb = kb
            thumbnails = newCache(kb)
        }
    }

    /** Gives decoded covers back when the system reports memory pressure. */
    fun onTrimMemory(level: Int) {
        synchronized(this) {
            when {
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> thumbnails.evictAll()
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> thumbnails.evictAll()
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> thumbnails.trimToSize(budgetKb / 2)
                level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> thumbnails.evictAll()
            }
        }
    }

    private const val MISS_TTL_MS = 45_000L
    private val missing = LinkedHashMap<String, Long>()

    fun load(context: Context, mediaUri: String): Bitmap? {
        synchronized(this) {
            thumbnails.get(mediaUri)?.let { return it }
            val retryAt = missing[mediaUri]
            if (retryAt != null && android.os.SystemClock.elapsedRealtime() < retryAt) return null
            if (retryAt != null) missing.remove(mediaUri)
        }
        val result = runCatching {
            val uri = Uri.parse(mediaUri)
            if (uri.scheme != "content" && uri.scheme != "file") return@runCatching null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val bytes = retriever.embeddedPicture ?: return@runCatching null
                if (bytes.size > 25 * 1024 * 1024) return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                val factor = if (maxDim <= 0) 1 else ((maxDim + 511) / 512).coerceAtLeast(1)
                val opts = BitmapFactory.Options().apply { inSampleSize = factor }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            } finally {
                retriever.release()
            }
        }.getOrNull()
        synchronized(this) {
            if (result != null) thumbnails.put(mediaUri, result)
            else {
                if (missing.size >= 512) missing.remove(missing.keys.first())
                missing[mediaUri] = android.os.SystemClock.elapsedRealtime() + MISS_TTL_MS
            }
        }
        return result
    }
}

/** Supports cover URLs/URIs, numeric MediaStore album IDs and embedded artwork fallback. */
@Composable
fun AlbumArtView(
    coverStyle: CoverStyle = CoverStyle.NEON_NEBULA,
    imageModel: Any? = null,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    borderWidth: Dp = 0.dp,
    borderColor: Color = GlassBorderLow,
    fallbackMediaUri: String? = null,
    contentDescription: String? = "Carátula del álbum",
    // Optional read-only load receipt for Android UI evidence/tests.
    // Only the Now Playing transition opts in. Never start another image request.
    captureDecodedArtwork: Boolean = false,
    paletteBitmap: androidx.compose.runtime.MutableState<Bitmap?>? = null,
    onImageResult: ((Boolean) -> Unit)? = null,
    // MPX-01 opt-in receipt: reuses this same Coil/embedded request, never starts another.
    mpxReceiptGate: MpxArtworkReceiptGate? = null,
    mpxPrincipalResourceKey: MpxArtworkResourceKey? = null,
    mpxEmbeddedResourceKey: MpxArtworkResourceKey? = null,
    mpxReceiptReemitToken: Any? = null,
    onMpxArtworkReceipt: ((MpxArtworkReceipt) -> Unit)? = null,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val coverModel = mpxNormalizedArtworkModel(imageModel)
    // A principal failure survives fallback changes; a fallback change must not retry it.
    var coverFailed by remember(coverModel) { mutableStateOf(false) }
    val context = LocalContext.current.applicationContext
    val currentOnImageResult by rememberUpdatedState(onImageResult)
    val receiptGate = mpxReceiptGate
    val receiptCallback = onMpxArtworkReceipt
    val principalActive = coverModel != null && !coverFailed
    val effectiveBranch = if (principalActive) MpxArtworkBranch.PRINCIPAL else MpxArtworkBranch.EMBEDDED
    val effectiveModel: Any? = if (principalActive) coverModel else fallbackMediaUri
    val effectiveResourceKey = if (principalActive) mpxPrincipalResourceKey else mpxEmbeddedResourceKey
    // Request owner follows the effective resource/branch and its gate, never display
    // metadata or an unused fallback while the principal request is still authoritative.
    val branchOwner = remember(receiptGate, effectiveBranch, effectiveModel, effectiveResourceKey) {
        if (receiptCallback != null) receiptGate?.begin() ?: Any() else Any()
    }
    val mpxLastReceipt = remember(receiptGate, effectiveBranch, effectiveModel, effectiveResourceKey) {
        mutableStateOf<MpxArtworkReceipt?>(null)
    }
    fun emitReceipt(
        owner: Any,
        resourceKey: MpxArtworkResourceKey?,
        branch: MpxArtworkBranch,
        kind: MpxArtworkResultKind,
        bitmap: Bitmap?,
    ) {
        if (receiptCallback == null) return
        if (receiptGate != null && !receiptGate.isCurrent(owner)) return
        if (receiptGate == null && owner !== branchOwner) return
        receiptCallback(MpxArtworkReceipt(owner, branch, kind, bitmap, resourceKey))
    }
    val decodedArtwork = if (captureDecodedArtwork) remember(coverModel, fallbackMediaUri) {
        mutableStateOf<Bitmap?>(null)
    } else null
    // produceState restarts its producer but otherwise retains its remembered value.
    // Reset the state itself synchronously when the model/file changes.
    val embedded = key(coverModel, fallbackMediaUri, coverFailed, branchOwner) {
        val embeddedOwner = branchOwner
        val embeddedKey = effectiveResourceKey
        produceState<Bitmap?>(initialValue = null, key1 = fallbackMediaUri) {
            if ((coverModel == null || coverFailed) && !fallbackMediaUri.isNullOrBlank()) {
                val loaded = withContext(Dispatchers.IO) { EmbeddedCoverCache.load(context, fallbackMediaUri) }
                value = loaded
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let {
                    if (!it.isActive) return@produceState
                }
                val kind = if (loaded != null) MpxArtworkResultKind.SUCCESS else MpxArtworkResultKind.UNUSABLE
                val receipt = MpxArtworkReceipt(embeddedOwner, MpxArtworkBranch.EMBEDDED, kind, loaded, embeddedKey)
                if (receiptCallback != null && receiptGate?.isCurrent(embeddedOwner) != false) {
                    if (loaded != null) mpxLastReceipt.value = receipt
                    emitReceipt(embeddedOwner, embeddedKey, MpxArtworkBranch.EMBEDDED, kind, loaded)
                }
                if (loaded != null) currentOnImageResult?.invoke(true)
            }
        }.value
    }
    if (receiptCallback != null && !principalActive && fallbackMediaUri.isNullOrBlank()) {
        LaunchedEffect(branchOwner, coverModel, fallbackMediaUri) {
            emitReceipt(branchOwner, effectiveResourceKey, MpxArtworkBranch.EMBEDDED,
                MpxArtworkResultKind.ABSENT, null)
        }
    }
    // Re-publish a retained layer if A->B->A occurs before Crossfade disposes A.
    // An outgoing layer has no receiver; a retired effect can only touch its old receiver.
    if (paletteBitmap != null) {
        val actual = if (coverModel != null && !coverFailed) decodedArtwork?.value else embedded
        androidx.compose.runtime.LaunchedEffect(paletteBitmap, actual) {
            paletteBitmap.value = actual
        }
    }
    // Preference toggles (e.g. high contrast -> normal) re-deliver the already
    // displayed successful receipt without starting a new Coil/file request.
    androidx.compose.runtime.LaunchedEffect(mpxReceiptReemitToken) {
        val last = mpxLastReceipt.value ?: return@LaunchedEffect
        emitReceipt(last.owner, last.resourceKey, last.branch, last.resultKind, last.bitmap)
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(SurfaceObsidian)
            .border(borderWidth, borderColor, shape),
    ) {
        // A changed principal model must not keep the previous painter while the next
        // decode is in flight. Fallback changes keep the live principal request intact.
        key(coverModel, coverFailed, branchOwner) {
            val requestOwner = branchOwner
            val requestKey = effectiveResourceKey
            val requestBranch = effectiveBranch
            if (coverModel != null && !coverFailed) {
                AsyncImage(
                    model = coverModel,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    onSuccess = { success ->
                        val bitmap = (success.result.image as? coil3.BitmapImage)?.bitmap
                        decodedArtwork?.value = bitmap
                        val kind = if (bitmap != null) MpxArtworkResultKind.SUCCESS else MpxArtworkResultKind.UNUSABLE
                        val receipt = MpxArtworkReceipt(requestOwner, MpxArtworkBranch.PRINCIPAL, kind, bitmap, requestKey)
                        if (receiptCallback != null && receiptGate?.isCurrent(requestOwner) != false) {
                            if (bitmap != null) mpxLastReceipt.value = receipt
                            else mpxLastReceipt.value = null
                            emitReceipt(requestOwner, requestKey, MpxArtworkBranch.PRINCIPAL, kind, bitmap)
                        }
                        currentOnImageResult?.invoke(true)
                    },
                    onError = {
                        decodedArtwork?.value = null
                        mpxLastReceipt.value = null
                        emitReceipt(requestOwner, requestKey, MpxArtworkBranch.PRINCIPAL,
                            MpxArtworkResultKind.ERROR, null)
                        coverFailed = true
                        currentOnImageResult?.invoke(false)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (embedded != null) {
                Image(
                    bitmap = embedded!!.asImageBitmap(),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                MissingAlbumArtwork(contentDescription = contentDescription)
            }
        }
    }
}

/** A neutral placeholder, unmistakably not a real album cover. */
@Composable
private fun MissingAlbumArtwork(modifier: Modifier = Modifier, contentDescription: String? = "Carátula no disponible") {
    val fallbackDescription = if (contentDescription != null) "Carátula no disponible" else null
    Canvas(
        modifier = modifier.fillMaxSize()
            .semantics { if (fallbackDescription != null) this.contentDescription = fallbackDescription }
            .testTag("album_artwork_unavailable"),
    ) {
        drawRect(brush = Brush.verticalGradient(
            listOf(Color(0xFF262B34), Color(0xFF111419)),
        ))
        val radius = size.minDimension * 0.32f
        drawCircle(Color(0xFF101217), radius = radius)
        drawCircle(Color(0xFF636A76).copy(alpha = 0.25f), radius = radius * 0.79f,
            style = Stroke(width = 1.dp.toPx()))
        drawCircle(Color(0xFF636A76).copy(alpha = 0.24f), radius = radius * 0.54f,
            style = Stroke(width = 1.dp.toPx()))
        drawCircle(Color(0xFFB7BFCC).copy(alpha = 0.68f), radius = radius * 0.12f)
    }
}

@Composable
fun GenerativeCoverCanvas(
    coverStyle: CoverStyle,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        when (coverStyle) {
            CoverStyle.NEON_NEBULA -> {
                // Deep space background
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF280B22), SurfaceObsidian),
                        center = Offset(w * 0.5f, h * 0.5f),
                        radius = w * 0.8f,
                    ),
                )
                // Neon pink geometric star/crystal lattice
                val center = Offset(w * 0.5f, h * 0.5f)
                val r = w * 0.32f
                val starPath = Path()
                val points = 8
                for (i in 0 until points * 2) {
                    val angle = (i * Math.PI / points).toFloat()
                    val currR = if (i % 2 == 0) r else r * 0.45f
                    val x = center.x + currR * kotlin.math.cos(angle)
                    val y = center.y + currR * kotlin.math.sin(angle)
                    if (i == 0) starPath.moveTo(x, y) else starPath.lineTo(x, y)
                }
                starPath.close()

                // Outer pink glow
                drawPath(
                    path = starPath,
                    brush = Brush.linearGradient(
                        colors = listOf(PrimaryPinkContainer, SecondaryPurple),
                    ),
                    style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
                )
                // Inner crystal facets
                drawLine(
                    color = PureWhite.copy(alpha = 0.8f),
                    start = Offset(w * 0.5f, h * 0.18f),
                    end = Offset(w * 0.5f, h * 0.82f),
                    strokeWidth = 1.5.dp.toPx(),
                )
                drawLine(
                    color = PureWhite.copy(alpha = 0.8f),
                    start = Offset(w * 0.18f, h * 0.5f),
                    end = Offset(w * 0.82f, h * 0.5f),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }

            CoverStyle.VOID_PULSE -> {
                // Infinite obsidian void with soft cyan inner sphere
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF042028), SurfaceObsidian),
                        center = Offset(w * 0.5f, h * 0.5f),
                        radius = w * 0.75f,
                    ),
                )
                // Glowing cyan sphere
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            TertiaryCyan.copy(alpha = 0.9f),
                            TertiaryCyanContainer.copy(alpha = 0.5f),
                            Color.Transparent,
                        ),
                        center = Offset(w * 0.5f, h * 0.5f),
                        radius = w * 0.35f,
                    ),
                    radius = w * 0.35f,
                    center = Offset(w * 0.5f, h * 0.5f),
                )
                // Glass sphere highlight rim
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(PureWhite.copy(alpha = 0.7f), Color.Transparent),
                        start = Offset(w * 0.3f, h * 0.3f),
                        end = Offset(w * 0.7f, h * 0.7f),
                    ),
                    radius = w * 0.28f,
                    center = Offset(w * 0.5f, h * 0.5f),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }

            CoverStyle.CRYSTAL_ECHOES -> {
                // Dark atmospheric purple environment with spikes
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF220A38), SurfaceObsidian),
                    ),
                )
                val path = Path().apply {
                    moveTo(0f, h * 0.7f)
                    lineTo(w * 0.2f, h * 0.3f)
                    lineTo(w * 0.35f, h * 0.6f)
                    lineTo(w * 0.5f, h * 0.15f)
                    lineTo(w * 0.65f, h * 0.55f)
                    lineTo(w * 0.8f, h * 0.25f)
                    lineTo(w, h * 0.7f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(
                    path = path,
                    brush = Brush.verticalGradient(
                        colors = listOf(SecondaryPurple, Color(0xFF160624)),
                    ),
                )
                drawPath(
                    path = path,
                    color = PureWhite.copy(alpha = 0.9f),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }

            CoverStyle.NOCTURNAL_BEATS -> {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF1C1E26), Color(0xFF0F1015)),
                    ),
                )
                for (i in 1..4) {
                    drawLine(
                        color = PrimaryPinkContainer.copy(alpha = 0.6f),
                        start = Offset(w * 0.2f, h * (0.2f * i)),
                        end = Offset(w * 0.8f, h * (0.2f * i)),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
                drawCircle(
                    color = TertiaryCyan,
                    radius = w * 0.18f,
                    center = Offset(w * 0.5f, h * 0.5f),
                    style = Stroke(width = 3.dp.toPx()),
                )
            }

            CoverStyle.PRISM -> {
                drawRect(SurfaceObsidian)
                val prismPath = Path().apply {
                    moveTo(w * 0.5f, h * 0.25f)
                    lineTo(w * 0.8f, h * 0.75f)
                    lineTo(w * 0.2f, h * 0.75f)
                    close()
                }
                drawPath(
                    path = prismPath,
                    brush = Brush.linearGradient(
                        colors = listOf(PureWhite, Color(0xFFD0D0DD)),
                    ),
                )
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, TertiaryCyan, PrimaryPinkContainer, Color.Transparent),
                    ),
                    start = Offset(0f, h * 0.65f),
                    end = Offset(w, h * 0.65f),
                    strokeWidth = 2.5.dp.toPx(),
                )
            }

            CoverStyle.NEON_DRIFT -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFF0A0E1A), Color(0xFF280718)),
                    ),
                )
                drawCircle(
                    color = PrimaryPinkContainer.copy(alpha = 0.4f),
                    radius = w * 0.22f,
                    center = Offset(w * 0.3f, h * 0.4f),
                )
                drawCircle(
                    color = SecondaryPurple.copy(alpha = 0.35f),
                    radius = w * 0.28f,
                    center = Offset(w * 0.7f, h * 0.35f),
                )
                drawCircle(
                    color = TertiaryCyan.copy(alpha = 0.4f),
                    radius = w * 0.16f,
                    center = Offset(w * 0.55f, h * 0.7f),
                )
            }

            CoverStyle.FRACTURED_LIGHT -> {
                drawRect(Color(0xFF090A10))
                val p1 = Path().apply {
                    moveTo(w * 0.5f, h * 0.5f)
                    lineTo(w * 0.1f, 0f)
                    moveTo(w * 0.5f, h * 0.5f)
                    lineTo(w * 0.9f, h * 0.1f)
                    moveTo(w * 0.5f, h * 0.5f)
                    lineTo(w * 0.85f, h)
                    moveTo(w * 0.5f, h * 0.5f)
                    lineTo(w * 0.15f, h * 0.9f)
                    moveTo(w * 0.5f, h * 0.5f)
                    lineTo(0f, h * 0.5f)
                }
                drawCircle(
                    color = SecondaryPurpleDeep.copy(alpha = 0.7f),
                    radius = w * 0.35f,
                    center = Offset(w * 0.5f, h * 0.5f),
                )
                drawPath(
                    path = p1,
                    brush = Brush.radialGradient(
                        colors = listOf(PureWhite, SecondaryPurple, Color.Transparent),
                        center = Offset(w * 0.5f, h * 0.5f),
                    ),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }

            CoverStyle.MIDNIGHT_SYNTHWAVE -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFF080D21), Color(0xFF380824)),
                    ),
                )
                for (i in 0..5) {
                    val y = h * (0.6f + i * 0.08f)
                    drawLine(
                        color = TertiaryCyan.copy(alpha = 0.5f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                }
                val skyline = Path().apply {
                    moveTo(w * 0.1f, h * 0.6f)
                    lineTo(w * 0.1f, h * 0.35f)
                    lineTo(w * 0.25f, h * 0.35f)
                    lineTo(w * 0.25f, h * 0.45f)
                    lineTo(w * 0.4f, h * 0.25f)
                    lineTo(w * 0.55f, h * 0.25f)
                    lineTo(w * 0.55f, h * 0.4f)
                    lineTo(w * 0.7f, h * 0.3f)
                    lineTo(w * 0.85f, h * 0.3f)
                    lineTo(w * 0.85f, h * 0.6f)
                    close()
                }
                drawPath(
                    path = skyline,
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFF1C0524), Color(0xFF090A10)),
                    ),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(PrimaryPinkContainer, Color.Transparent),
                        center = Offset(w * 0.8f, h * 0.25f),
                        radius = w * 0.2f,
                    ),
                    radius = w * 0.18f,
                    center = Offset(w * 0.8f, h * 0.25f),
                )
            }

            CoverStyle.CYBERNETIC_DRIFT -> {
                drawRect(SurfaceObsidian)
                val curve1 = Path().apply {
                    moveTo(0f, h * 0.8f)
                    cubicTo(w * 0.3f, h * 0.2f, w * 0.7f, h * 0.9f, w, h * 0.3f)
                }
                val curve2 = Path().apply {
                    moveTo(0f, h * 0.3f)
                    cubicTo(w * 0.4f, h * 0.85f, w * 0.6f, h * 0.15f, w, h * 0.7f)
                }
                drawPath(
                    path = curve1,
                    brush = Brush.linearGradient(listOf(PrimaryPinkContainer, SecondaryPurple)),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                )
                drawPath(
                    path = curve2,
                    brush = Brush.linearGradient(listOf(TertiaryCyan, PrimaryPink)),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            CoverStyle.ASTRAL_HORIZON -> {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF0A2B35), SurfaceObsidian),
                        center = Offset(w * 0.5f, h * 0.5f),
                        radius = w * 0.75f,
                    ),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(TertiaryCyan.copy(alpha = 0.6f), Color.Transparent),
                    ),
                    radius = w * 0.35f,
                    center = Offset(w * 0.5f, h * 0.45f),
                )
            }
        }
    }
}
