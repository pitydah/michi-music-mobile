package org.michimusic.mobile.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * K15: visual art, NOT AI-composed historical content.
 * No full-card images are packaged. The design is deterministic per canonical ID.
 * Only local library genres are candidates. UI7 Editorial/Mosaic assets stay intact.
 */
internal const val ATLAS_CARD_VISUAL_VERSION = 3
internal const val ATLAS_CARD_WIDTH = 768
internal const val ATLAS_CARD_HEIGHT = 432 // Landscape for the actual Atlas hero.
internal const val ATLAS_CARD_CACHE_MAX_BYTES = 24L * 1024L * 1024L
internal const val ATLAS_CARD_CACHE_MAX_ITEMS = 128
private const val ATLAS_CARD_MAX_FILE_BYTES = 512L * 1024L
private const val ATLAS_CARD_FILE_PREFIX = "atlas_v3_"
internal enum class AtlasCardVariant(val width: Int, val height: Int) {
    COMPACT(576, 432), STANDARD(768, 432), WIDE(1024, 432)
}
internal fun atlasCardVariant(aspect: Float): AtlasCardVariant = when {
    !aspect.isFinite() || aspect <= 0f -> AtlasCardVariant.STANDARD
    aspect < 1.55f -> AtlasCardVariant.COMPACT
    aspect < 2.15f -> AtlasCardVariant.STANDARD
    else -> AtlasCardVariant.WIDE
}
private val atlasCardNamePattern = Regex("atlas_v(?:1_[0-9a-f]{16}|[23]_[0-9a-f]{64})_[0-9a-f]{64}\\.webp")
private fun atlasCardOwned(name: String): Boolean = atlasCardNamePattern.matches(name) ||
    (name.startsWith("atlas_tmp_") && name.endsWith(".webp"))

/** Uses the already-grouped canonical genres; never scans files or normalizes tags. */
internal fun atlasPresentGenreIds(genres: List<LibraryGenre>): Set<String> =
    AtlasScopedGenreIndex.build(genres).presentIds

internal fun atlasCardDigest(value: String): String =
    atlasCardDigest(value, MessageDigest.getInstance("SHA-256"))

// One local digest engine per membership scan; digest() resets its state.
private fun atlasCardDigest(value: String, digest: MessageDigest): String {
    val bytes = digest.digest(value.toByteArray(Charsets.UTF_8))
    val hex = "0123456789abcdef"
    return buildString(bytes.size * 2) {
        bytes.forEach { byte ->
            val n = byte.toInt() and 0xff
            append(hex[n ushr 4]); append(hex[n and 15])
        }
    }
}

/** The screen supplies scopeKey|generation. Keep the generation for UI cancellation,
 * not disk identity. An unowned/default scope never writes persistent cache.
 */
internal fun atlasCardStableScope(scopeIdentity: String): String? {
    val split = scopeIdentity.lastIndexOf('|')
    if (split <= 0) return null
    val generation = scopeIdentity.substring(split + 1).toLongOrNull() ?: return null
    if (generation < 0) return null
    return scopeIdentity.substring(0, split).takeIf {
        it.isNotBlank() && atlasRegistryWellFormedUtf16(it) && it.none { ch -> ch.isISOControl() }
    }
}

/** Cache filename never contains a title, user identity, file path or metadata. */
internal fun atlasCardFileName(stableScope: String, canonicalGenreId: String,
    variant: AtlasCardVariant = AtlasCardVariant.STANDARD): String =
    ATLAS_CARD_FILE_PREFIX + atlasCardDigest(stableScope) + "_" +
        atlasCardDigest("$ATLAS_CARD_VISUAL_VERSION|${variant.name}|$canonicalGenreId") + ".webp"

/** Session-owned membership index, never a bitmap cache. Only the worker
 * computes hashes; close is nonblocking on Compose disposal. Large libraries
 * skip membership pruning rather than allocate unbounded names or delete valid art.
 */
internal class AtlasCardCacheSession {
    private data class Entry(val scope: String, val ids: Set<String>, val names: Set<String>)
    private val current = AtomicReference<Entry?>(null)
    private val closed = AtomicBoolean(false)

    fun checkOpen() {
        if (closed.get()) throw CancellationException("Atlas visual session ended")
    }

    fun namesFor(scope: String, present: Set<String>, checkpoint: () -> Unit = {}): Set<String>? {
        checkpoint(); checkOpen()
        if (present.size > 1024) { current.set(null); return null }
        current.get()?.takeIf { it.scope == scope && it.ids == present }?.let { return it.names }
        val ids = present.toSet()
        val digest = MessageDigest.getInstance("SHA-256")
        val prefix = ATLAS_CARD_FILE_PREFIX + atlasCardDigest(scope, digest) + "_"
        val variants = AtlasCardVariant.values()
        val names = HashSet<String>(ids.size * variants.size)
        for (id in ids) {
            checkpoint(); checkOpen()
            if (!atlasCacheGenreIsAdmitted(id, ids)) continue
            for (variant in variants) {
                checkpoint(); checkOpen()
                names.add(prefix + atlasCardDigest("$ATLAS_CARD_VISUAL_VERSION|${variant.name}|$id", digest) + ".webp")
            }
        }
        checkpoint(); checkOpen()
        val entry = Entry(scope, ids, Collections.unmodifiableSet(names))
        current.set(entry)
        if (closed.get()) { current.set(null); checkOpen() }
        return entry.names
    }

    fun close() { closed.set(true); current.set(null) }
}

/** A child must not resolve through a symlink outside its private directory.
 * The directory itself may have Android's normal canonical-path aliases.
 */
internal fun atlasCardRegularChild(file: File): Boolean = file.isFile &&
    file.canonicalFile == File(file.parentFile!!.canonicalFile, file.name)

/** Cache operations are serialized process-wide. No retained bitmap in this object. */
internal object MichiAtlasGeneratedCardCache {
    private val cacheMutex = Mutex()
    private fun directory(context: Context): File = File(context.cacheDir, "michi-atlas-cards")

    suspend fun loadOrGenerate(
        context: Context,
        scopeIdentity: String,
        canonicalGenreId: String,
        presentGenreIds: Set<String>,
        session: AtlasCardCacheSession,
        variant: AtlasCardVariant = AtlasCardVariant.STANDARD,
    ): Bitmap? {
        if (!atlasCacheGenreIsAdmitted(canonicalGenreId, presentGenreIds) || scopeIdentity.isBlank()) return null
        // Keep the worker slot until ownership is handed off or recycled, not
        // merely until IO returns. Waiting callers suspend without allocating pixels.
        return cacheMutex.withLock {
            // The worker registers ownership before crossing a dispatcher. If the
            // caller is cancelled at withContext's prompt-return boundary, finally
            // still owns and recycles the unpublished bitmap. Never recycle a
            // bitmap already handed to Compose (the GPU may still reference it).
            val pending = AtomicReference<Bitmap?>(null)
            fun replace(next: Bitmap?) {
                val old = pending.getAndSet(next)
                if (old != null && old !== next && !old.isRecycled) old.recycle()
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    val worker = coroutineContext
                    fun checkpoint() { worker.ensureActive(); session.checkOpen() }
                    fun draw(): Bitmap {
                        checkpoint()
                        return atlasDrawVisual(canonicalGenreId, variant, ::checkpoint).also { replace(it) }
                    }
                    checkpoint()
                    val stableScope = atlasCardStableScope(scopeIdentity) ?: return@withContext draw()
                    val dir = directory(context)
                    val target = File(dir, atlasCardFileName(stableScope, canonicalGenreId, variant))
                    val usable = try { dir.isDirectory || dir.mkdirs() } catch (_: SecurityException) { false }
                    if (!usable || !atlasPrivateDirectoryIsSafe(dir, ::checkpoint)) return@withContext draw()
                    val existing = try { atlasDecodeCard(target, variant, checkpoint = ::checkpoint) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: IOException) { null } catch (_: RuntimeException) { null }
                    if (existing != null) {
                        replace(existing)
                        checkpoint()
                        try {
                            target.setLastModified(System.currentTimeMillis())
                            atlasPruneGeneratedCardCache(dir, stableScope, presentGenreIds, target.name, 0L,
                                session, ::checkpoint)
                        } catch (cancelled: CancellationException) { throw cancelled }
                          catch (_: IOException) { } catch (_: SecurityException) { }
                        checkpoint()
                        return@withContext existing
                    }
                    var bitmap = draw()
                    var temp: File? = null
                    var reuseAttempt = false
                    try {
                        // Do not follow, replace or delete an unknown/symlink child.
                        checkpoint()
                        if (target.exists() && (!atlasCardRegularChild(target) || !target.delete()))
                            return@withContext bitmap
                        if (!atlasPruneGeneratedCardCache(dir, stableScope, presentGenreIds, null,
                                ATLAS_CARD_MAX_FILE_BYTES, session, ::checkpoint)) return@withContext bitmap
                        checkpoint()
                        val tmp = File.createTempFile("atlas_tmp_", ".webp", dir)
                        temp = tmp
                        FileOutputStream(tmp).use { output ->
                            val bounded = AtlasBoundedOutput(output, ATLAS_CARD_MAX_FILE_BYTES, ::checkpoint)
                            if (!bitmap.compress(Bitmap.CompressFormat.WEBP, 82, bounded))
                                throw IOException("WebP encoding unavailable")
                            checkpoint()
                            output.fd.sync()
                        }
                        checkpoint()
                        // Full decode still required; try reusing the unpublished
                        // mutable bitmap. A failed inBitmap decode may have
                        // modified its pixels, so never return it as a fallback.
                        reuseAttempt = true
                        var verified = try { atlasDecodeCard(tmp, variant, bitmap, ::checkpoint) }
                            catch (_: IllegalArgumentException) { null }
                        if (verified == null) {
                            // Some platform decoders reject inBitmap. Release the
                            // potentially altered original before a normal full decode.
                            replace(null)
                            checkpoint()
                            verified = atlasDecodeCard(tmp, variant, checkpoint = ::checkpoint)
                        }
                        if (verified != null) {
                            replace(verified); bitmap = verified; reuseAttempt = false
                            checkpoint()
                            if (!target.exists() && tmp.renameTo(target)) {
                                target.setLastModified(System.currentTimeMillis())
                            }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                      catch (_: IOException) { }
                      catch (_: SecurityException) { }
                      catch (_: RuntimeException) { }
                    finally { try { temp?.delete() } catch (_: SecurityException) { } }
                    if (reuseAttempt) {
                        replace(null)
                        bitmap = draw()
                    }
                    checkpoint()
                    bitmap
                }
                coroutineContext.ensureActive()
                session.checkOpen()
                // No suspension between ownership transfer and return to producer.
                pending.set(null)
                return@withLock result
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (_: OutOfMemoryError) { return@withLock null }
              catch (_: IOException) { return@withLock null }
              catch (_: RuntimeException) { return@withLock null }
            finally { replace(null) }
        }
    }
}

/** Android encoders may stream multiple chunks; reject overflow before writing. */
internal class AtlasBoundedOutput(private val delegate: OutputStream, private val limit: Long,
    private val checkpoint: () -> Unit = {}) : OutputStream() {
    private var written = 0L
    private fun reserve(count: Int) {
        checkpoint()
        if (count < 0 || count.toLong() > limit - written) throw IOException("Atlas card quota")
        written += count
    }
    override fun write(b: Int) { reserve(1); delegate.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { reserve(len); delegate.write(b, off, len) }
    override fun flush() { checkpoint(); delegate.flush() }
}

/** Read exactly one bounded encoded snapshot. Never allocate using unchecked length,
 * and never reopen the file between the bounds probe and pixel decode. */
internal fun atlasReadCardSnapshot(input: InputStream, expectedBytes: Long,
    checkpoint: () -> Unit = {}): ByteArray? {
    if (expectedBytes !in 1L..ATLAS_CARD_MAX_FILE_BYTES) return null
    checkpoint()
    val bytes = ByteArray(expectedBytes.toInt())
    var offset = 0
    while (offset < bytes.size) {
        checkpoint()
        val count = input.read(bytes, offset, minOf(8192, bytes.size - offset))
        checkpoint()
        if (count <= 0) return null
        offset += count
    }
    checkpoint()
    val extra = input.read()
    checkpoint()
    return bytes.takeIf { extra == -1 }
}

private fun atlasDecodeCard(file: File, variant: AtlasCardVariant, reuse: Bitmap? = null,
    checkpoint: () -> Unit = {}): Bitmap? {
    checkpoint()
    if (!atlasCardRegularChild(file)) return null
    val size = file.length()
    if (size !in 1L..ATLAS_CARD_MAX_FILE_BYTES) return null
    val bytes = file.inputStream().use { atlasReadCardSnapshot(it, size, checkpoint) } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth != variant.width || bounds.outHeight != variant.height ||
        bounds.outMimeType != "image/webp") return null
    val options = BitmapFactory.Options().apply {
        inScaled = false
        inPreferredConfig = Bitmap.Config.ARGB_8888
        if (reuse != null) { inMutable = true; inBitmap = reuse }
    }
    checkpoint()
    // No cancellable callback after allocating pixels until caller registers ownership.
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    if (decoded.width != variant.width || decoded.height != variant.height) {
        if (decoded !== reuse) decoded.recycle()
        return null
    }
    return decoded
}

/** Returns false on an unobservable directory or failed admission. No background job. */
private fun atlasPruneGeneratedCardCache(directory: File, stableScope: String,
    presentGenreIds: Set<String>, protectedName: String?, reserve: Long,
    session: AtlasCardCacheSession, checkpoint: () -> Unit): Boolean {
    val scopePrefix = ATLAS_CARD_FILE_PREFIX + atlasCardDigest(stableScope) + "_"
    val entries = atlasPrivateDirectoryEntries(directory, checkpoint) ?: return false
    // No need to hash every member of a large library on a cold empty cache,
    // or when the only current-scope entry is the protected card.
    val hasMembershipVictim = entries.any {
        checkpoint()
        it.name != protectedName && it.name.startsWith(scopePrefix) && atlasCardOwned(it.name)
    }
    val allowedNames = if (hasMembershipVictim)
        session.namesFor(stableScope, presentGenreIds, checkpoint) else null
    for (file in entries) {
        checkpoint()
        if (atlasCardOwned(file.name) && file.name != protectedName &&
            (!file.name.startsWith(ATLAS_CARD_FILE_PREFIX) ||
            (allowedNames != null && file.name.startsWith(scopePrefix) && file.name !in allowedNames) ||
            file.length() !in 1..ATLAS_CARD_MAX_FILE_BYTES)) file.delete()
    }
    checkpoint()
    return atlasAdmitCacheWrite(directory, ATLAS_CARD_CACHE_MAX_BYTES,
        ATLAS_CARD_CACHE_MAX_ITEMS, reserve, if (reserve > 0) 1 else 0,
        protectedName, checkpoint, ::atlasCardOwned)
}

/** Visual families are artistic choices, not genre taxonomy or historical assertions. */
internal enum class AtlasVisualGrammar { ORBIT, GRID, WAVE, CUT, RHYTHM, INLAY, NEUTRAL }
internal data class AtlasVisualProfile(val grammar: AtlasVisualGrammar, val accent: Int)

internal fun atlasVisualProfile(id: String): AtlasVisualProfile = when (id) {
    "pop" -> AtlasVisualProfile(AtlasVisualGrammar.ORBIT, 0xffd99aac.toInt())
    "new wave", "ndw" -> AtlasVisualProfile(AtlasVisualGrammar.CUT, 0xffbb95d1.toInt())
    "synth-pop" -> AtlasVisualProfile(AtlasVisualGrammar.GRID, 0xff91b7d6.toInt())
    "krautrock" -> AtlasVisualProfile(AtlasVisualGrammar.ORBIT, 0xffb0bba0.toInt())
    "trip-hop" -> AtlasVisualProfile(AtlasVisualGrammar.WAVE, 0xff9088bd.toInt())
    "darkwave" -> AtlasVisualProfile(AtlasVisualGrammar.INLAY, 0xff92749d.toInt())
    "art rock", "progressive rock" -> AtlasVisualProfile(AtlasVisualGrammar.INLAY, 0xffb9a489.toInt())
    "son cubano", "salsa" -> AtlasVisualProfile(AtlasVisualGrammar.RHYTHM, 0xffd3aa78.toInt())
    "punk" -> AtlasVisualProfile(AtlasVisualGrammar.CUT, 0xffcf8384.toInt())
    "hip-hop" -> AtlasVisualProfile(AtlasVisualGrammar.RHYTHM, 0xffb8a2c6.toInt())
    "techno" -> AtlasVisualProfile(AtlasVisualGrammar.GRID, 0xff8cc9c1.toInt())
    "tango" -> AtlasVisualProfile(AtlasVisualGrammar.INLAY, 0xffbf777c.toInt())
    "reggae" -> AtlasVisualProfile(AtlasVisualGrammar.WAVE, 0xffa4b586.toInt())
    "cumbia" -> AtlasVisualProfile(AtlasVisualGrammar.RHYTHM, 0xffc7b06c.toInt())
    "bossa nova" -> AtlasVisualProfile(AtlasVisualGrammar.WAVE, 0xffa9bfc2.toInt())
    "afrobeat" -> AtlasVisualProfile(AtlasVisualGrammar.RHYTHM, 0xffd19c78.toInt())
    else -> AtlasVisualProfile(AtlasVisualGrammar.NEUTRAL, 0xff9a9eaf.toInt())
}

/** Bounded drawing instructions; no images, text, history or artist inference. */
private fun atlasDrawVisual(canonicalGenreId: String, variant: AtlasCardVariant,
    checkpoint: () -> Unit): Bitmap {
    val bitmap = Bitmap.createBitmap(variant.width, variant.height, Bitmap.Config.ARGB_8888)
    try {
        checkpoint()
        val canvas = Canvas(bitmap)
        val w = variant.width.toFloat()
        val h = variant.height.toFloat()
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("atlas-card-v$ATLAS_CARD_VISUAL_VERSION:$canonicalGenreId".toByteArray(Charsets.UTF_8))
        var seed = 0
        for (i in 0..3) seed = (seed shl 8) xor (bytes[i].toInt() and 0xff)
        val random = Random(seed)
        val profile = atlasVisualProfile(canonicalGenreId)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, w, h,
            intArrayOf(0xff101218.toInt(), 0xff252733.toInt(), 0xff101218.toInt()),
            null, Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        fun ink(alpha: Int, width: Float = 2f, fill: Boolean = false) {
            paint.style = if (fill) Paint.Style.FILL else Paint.Style.STROKE
            paint.strokeWidth = width
            paint.color = (profile.accent and 0x00ffffff) or (alpha shl 24)
        }
        // Keep the decorative composition inside the actual aspect ratio. Scale
        // horizontal geometry as a unit, not the glyphs or live typography.
        val fit = minOf(w / ATLAS_CARD_WIDTH, h / ATLAS_CARD_HEIGHT)
        canvas.save()
        canvas.translate(w * 0.64f, h * 0.5f)
        canvas.scale(fit, fit)
        canvas.translate(-w * 0.64f, -h * 0.5f)
        val cx = w * (0.59f + random.nextFloat() * 0.10f)
        val cy = h * (0.40f + random.nextFloat() * 0.15f)
        val path = Path()
        when (profile.grammar) {
            AtlasVisualGrammar.ORBIT -> repeat(11) { i ->
                checkpoint()
                ink(45 + i * 6, if (i % 3 == 0) 3f else 1.5f)
                val radius = 24f + i * 18f
                canvas.drawOval(cx-radius, cy-radius*0.72f, cx+radius, cy+radius*0.72f, paint)
            }
            AtlasVisualGrammar.GRID -> {
                ink(45, 1f)
                repeat(13) { i ->
                    checkpoint(); canvas.drawLine(w*0.38f+i*40f, 0f, w*0.38f+i*40f, h, paint)
                }
                repeat(9) { i ->
                    checkpoint(); canvas.drawLine(w*0.38f, i*54f, w, i*54f, paint)
                }
                repeat(8) { i ->
                    checkpoint()
                    ink(80+i*9, 2f)
                    val x = cx-135f+i*32f
                    val top = cy-40f-random.nextInt(95)
                    canvas.drawRect(x, top, x+23f, cy+90f, paint)
                }
            }
            AtlasVisualGrammar.WAVE -> repeat(12) { i ->
                checkpoint()
                ink(45+i*6, 2f)
                val y = cy-115f+i*22f
                path.rewind()
                path.moveTo(w*0.30f, y)
                path.cubicTo(w*0.52f, y-90f, w*0.70f, y+90f, w, y-18f)
                canvas.drawPath(path, paint)
            }
            AtlasVisualGrammar.CUT -> repeat(8) { i ->
                checkpoint()
                ink(45+i*10, fill = i%3==0)
                val x = cx-150f+i*36f
                val y = 28f+random.nextInt(80)
                path.rewind()
                path.moveTo(x, y); path.lineTo(x+55f, y+24f); path.lineTo(x-25f, h-35f)
                path.lineTo(x-60f, h-63f); path.close()
                canvas.drawPath(path, paint)
            }
            AtlasVisualGrammar.RHYTHM -> repeat(9) { i ->
                checkpoint()
                val x = cx-126f+i*30f
                val height = 50f+random.nextInt(140)
                ink(55+i*7, fill = i%2==0)
                canvas.drawRoundRect(x, cy-height/2, x+17f, cy+height/2, 8f, 8f, paint)
                ink(105, 2f)
                canvas.drawCircle(x+8.5f, cy+height/2+15f, 4f, paint)
            }
            AtlasVisualGrammar.INLAY -> repeat(7) { i ->
                checkpoint()
                ink(55+i*9, 2f)
                val radius = 40f+i*22f
                val phase = random.nextFloat()*0.22f
                path.rewind()
                repeat(4) { vertex ->
                    val angle = phase+vertex*PI/2
                    val x = cx+cos(angle).toFloat()*radius
                    val y = cy+sin(angle).toFloat()*radius
                    if (vertex==0) path.moveTo(x,y) else path.lineTo(x,y)
                }
                path.close()
                canvas.drawPath(path, paint)
            }
            AtlasVisualGrammar.NEUTRAL -> repeat(7) { i ->
                checkpoint()
                ink(35+i*7, 1.5f)
                val x = cx-110f+i*30f+random.nextInt(10)
                canvas.drawLine(x, h*0.24f, x+46f, h*0.76f, paint)
            }
        }
        // Sparse registration accents give each identity an additional signature,
        // without encoding unsupported musical/historical attributes.
        repeat(5) { i ->
            checkpoint()
            ink(32 + i * 9, 1f)
            val x = w * 0.12f + i * 12f
            canvas.drawLine(x, h * 0.16f, x, h * 0.16f + 4f + random.nextInt(13), paint)
        }
        canvas.restore()
        // Keep typography legible at any crop: darken the entire lower third, not the artwork title.
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, h*0.45f, 0f, h,
            intArrayOf(0x00101218, 0xe6101218.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h*0.45f, w, h, paint)
        paint.shader = null
        checkpoint()
        return bitmap
    } catch (failure: Throwable) {
        bitmap.recycle()
        throw failure
    }
}

@Composable
internal fun MichiAtlasGeneratedCard(
    canonicalGenreId: String,
    scopeIdentity: String,
    presentGenreIds: Set<String>,
    session: AtlasCardCacheSession,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    BoxWithConstraints(modifier.clip(RoundedCornerShape(20.dp)).background(SurfaceObsidian)
        .testTag("michi_atlas_generated_card")) {
        val variant = atlasCardVariant(maxWidth.value / maxHeight.value)
        val art by key(canonicalGenreId, scopeIdentity, presentGenreIds, session, variant) {
            produceState<Bitmap?>(null, canonicalGenreId, scopeIdentity, presentGenreIds, variant) {
                value = MichiAtlasGeneratedCardCache.loadOrGenerate(
                    context, scopeIdentity, canonicalGenreId, presentGenreIds, session, variant)
            }
        }
        art?.let { bitmap ->
            val image = remember(bitmap) { bitmap.asImageBitmap() }
            Image(image, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        // Live text is not part of the stored WebP.
        Column(modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("MICHI ATLAS", style = MichiTypography.microLabel, color = PureWhite)
        }
    }
}
