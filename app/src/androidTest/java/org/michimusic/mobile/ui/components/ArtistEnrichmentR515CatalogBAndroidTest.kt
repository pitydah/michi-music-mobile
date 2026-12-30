package org.michimusic.mobile.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Process
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.ArtistBatchSlotArtworkRunner
import org.michimusic.mobile.artist.ArtistBatchSourceContext
import org.michimusic.mobile.artist.ArtistCandidateDiscographyEvidence
import org.michimusic.mobile.artist.ArtistCandidateRecordingEvidence
import org.michimusic.mobile.artist.ArtistCandidateReleaseEvidence
import org.michimusic.mobile.artist.ArtistEnrichmentBatchCoordinator
import org.michimusic.mobile.artist.ArtistEnrichmentField
import org.michimusic.mobile.artist.ArtistEnrichmentFieldStatus
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistEnrichmentPermissions
import org.michimusic.mobile.artist.ArtistEnrichmentRunMode
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.ArtistIdentityResolutionClass
import org.michimusic.mobile.artist.ArtistLookupCandidate
import org.michimusic.mobile.artist.ArtistMetadataOutcome
import org.michimusic.mobile.artist.RoomArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkProviderOutcome
import org.michimusic.mobile.artist.artwork.ArtworkProviderStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import org.michimusic.mobile.artist.artwork.verifyCachedArtwork
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Collections

/**
 * R5.1.5 E4 F6.2 — Real Android two-PID Catalog B verification.
 *
 * Exact invocation:
 * 1) `am instrument -w -r -e michiR515CatalogBPhase 1 -e class ...ArtistEnrichmentR515CatalogBAndroidTest#fase1EjecutarYReintentarC32 <runner>`
 * 2) `adb shell am force-stop <pkg>`
 * 3) `am instrument -w -r -e michiR515CatalogBPhase 2 -e class ...ArtistEnrichmentR515CatalogBAndroidTest#fase2ReabrirSinRed <runner>`
 *
 * Exports `getExternalFilesDir(null)/r515_catalog_b/observaciones_b.json` validated directly by
 * `app/src/test/resources/artist_enrichment/comprobar_catalogo_b.py`.
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR515CatalogBAndroidTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "r515-catalog-b-avd.db"
    private fun outDir(): File = File(context.getExternalFilesDir(null), "r515_catalog_b").apply { mkdirs() }
    private fun audioDir(): File = File(context.filesDir, "r515_catalog_b_audio").apply { mkdirs() }
    private fun artDir(): File = File(context.filesDir, "artist-artwork").apply { mkdirs() }

    private fun openDb(): ArtistEnrichmentCacheDatabase =
        Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, dbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()

    private fun makeMbid(seed: Int): String = "%08x-0000-4000-8000-%012x".format(seed, seed)
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun bioDigest(text: String, url: String): String {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace("\r\n", "\n").replace('\r', '\n')
        return sha256("$norm|$url".toByteArray(Charsets.UTF_8))
    }

    private fun makePngBytes(label: String, slot: ArtworkSlot): ByteArray {
        val d = MessageDigest.getInstance("SHA-256").digest("$label/${slot.name}".toByteArray(Charsets.UTF_8))
        val w = if (slot == ArtworkSlot.ARTIST_HERO) 64 else 48
        val h = if (slot == ArtworkSlot.ARTIST_HERO) 36 else 48
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(d[0].toInt() and 0xFF, d[1].toInt() and 0xFF, d[2].toInt() and 0xFF))
        // Embed unique pixel so hashes are strictly distinct even for similar colors.
        bmp.setPixel(0, 0, Color.rgb(d[3].toInt() and 0xFF, d[4].toInt() and 0xFF, d[5].toInt() and 0xFF))
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun fieldLabel(st: ArtistEnrichmentFieldStatus): String = when (st) {
        ArtistEnrichmentFieldStatus.READY,
        ArtistEnrichmentFieldStatus.SKIPPED_CURRENT,
        ArtistEnrichmentFieldStatus.PROTECTED_MANUAL,
        -> "ready"
        ArtistEnrichmentFieldStatus.ABSENT -> "absent"
        ArtistEnrichmentFieldStatus.ERROR -> "error"
        else -> st.name.lowercase()
    }

    private data class DiskScan(
        val tracks: List<String>,
        val albums: List<String>,
        val credits: List<String>,
        val trackCredit: Map<String, String>,
        val trackAlbum: Map<String, String>,
        val files: Map<String, String>,
    ) {
        fun toJson(playlist: List<String>): JSONObject = JSONObject()
            .put("tracks", JSONArray(tracks))
            .put("albums", JSONArray(albums))
            .put("credits", JSONArray(credits))
            .put("playlist", JSONArray(playlist))
            .put("track_credit", JSONObject(trackCredit))
            .put("track_album", JSONObject(trackAlbum))
            .put("files", JSONObject(files))
    }

    private fun scanDiskInventory(root: File): DiskScan {
        val trackCredit = linkedMapOf<String, String>()
        val trackAlbum = linkedMapOf<String, String>()
        val files = linkedMapOf<String, String>()
        root.walkTopDown().filter { it.isFile && it.extension == "bin" }.sortedBy { it.path }.forEach { f ->
            val raw = f.readText(Charsets.UTF_8).trim()
            val kv = raw.split('|').drop(1).associate { part ->
                val idx = part.indexOf('=')
                part.substring(0, idx) to part.substring(idx + 1)
            }
            val tid = kv.getValue("track")
            trackCredit[tid] = kv.getValue("credit")
            trackAlbum[tid] = kv.getValue("album")
            files[tid] = sha256(f.readBytes())
        }
        return DiskScan(
            tracks = trackCredit.keys.sorted(),
            albums = trackAlbum.values.distinct().sorted(),
            credits = trackCredit.values.distinct().sorted(),
            trackCredit = trackCredit,
            trackAlbum = trackAlbum,
            files = files,
        )
    }

    @Test
    fun fase1EjecutarYReintentarC32() {
        runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Catalog B phase 1 requires -e michiR515CatalogBPhase 1",
            args.getString("michiR515CatalogBPhase") == "1",
        )
        context.deleteDatabase(dbName)
        audioDir().deleteRecursively()
        audioDir().mkdirs()
        outDir().deleteRecursively()
        outDir().mkdirs()

        val db = openDb()
        try {
            val nowMs = 1_760_200_000_000L
            val store = RoomArtistEnrichmentSelectionStore(db, clock = { nowMs })
            val artworkStore = RoomArtistArtworkStore(db, context, clock = { nowMs })

            val search = mutableMapOf<String, List<ArtistLookupCandidate>>()
            val evidence = mutableMapOf<String, ArtistCandidateDiscographyEvidence>()
            val profiles = mutableMapOf<String, ArtistExternalProfile>()
            val failSearch = mutableSetOf<String>()
            val profileJobs = Collections.synchronizedList(mutableListOf<String>())
            val retryResearch = Collections.synchronizedList(mutableListOf<String>())
            val retryTransfers = Collections.synchronizedList(mutableListOf<String>())
            var inRetryPhase = false

            val unitLabelByMbid = linkedMapOf<String, String>()
            val sourceKeys = linkedMapOf<String, String>()
            val sources = mutableListOf<ArtistBatchSourceContext>()
            val noHeroMbids = mutableSetOf<String>()
            val failHeroOnceMbids = mutableSetOf<String>()
            val failedHeroOnceDone = mutableSetOf<String>()

            fun writeAudio(credit: String, albumId: String, trackId: String): File {
                val dir = File(audioDir(), albumId).apply { mkdirs() }
                return File(dir, "$trackId.bin").apply {
                    writeText("MICHI-B-LAB|credit=$credit|album=$albumId|track=$trackId\n", Charsets.UTF_8)
                }
            }

            fun registerKeys(unitLabel: String, mbid: String, hasBio: Boolean, hasHero: Boolean) {
                unitLabelByMbid[mbid] = unitLabel
                if (hasBio) {
                    val bioText = "Bio $unitLabel"
                    val bioUrl = "https://en.wikipedia.org/wiki/$unitLabel"
                    sourceKeys["$unitLabel/bio"] = bioDigest(bioText, bioUrl)
                }
                sourceKeys["$unitLabel/portrait"] = sha256(makePngBytes(mbid, ArtworkSlot.ARTIST_THUMB))
                if (hasHero) {
                    sourceKeys["$unitLabel/hero"] = sha256(makePngBytes(mbid, ArtworkSlot.ARTIST_HERO))
                }
            }

            // Group A (2 credits, 3 albums, 4 tracks)
            val mbidA = makeMbid(1)
            search["a-ha"] = listOf(ArtistLookupCandidate(mbidA, "a-ha"))
            search["A-ha"] = listOf(ArtistLookupCandidate(mbidA, "a-ha"))
            evidence[mbidA] = ArtistCandidateDiscographyEvidence(
                mbidA,
                releaseGroups = listOf(
                    ArtistCandidateReleaseEvidence(makeMbid(101), "Album A1"),
                    ArtistCandidateReleaseEvidence(makeMbid(102), "Album A2"),
                    ArtistCandidateReleaseEvidence(makeMbid(103), "Album A3"),
                ),
                recordings = listOf(
                    ArtistCandidateRecordingEvidence(makeMbid(201), "Track A1"),
                    ArtistCandidateRecordingEvidence(makeMbid(202), "Track A2"),
                    ArtistCandidateRecordingEvidence(makeMbid(203), "Track A3"),
                    ArtistCandidateRecordingEvidence(makeMbid(204), "Track A4"),
                ),
            )
            profiles[mbidA] = ArtistExternalProfile(mbidA, "a-ha", biography = "Bio A", biographySourceUrl = "https://en.wikipedia.org/wiki/A", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q1")
            registerKeys("A", mbidA, hasBio = true, hasHero = true)
            val fA1 = writeAudio("a-ha", "D1", "A1")
            val fA2 = writeAudio("a-ha", "D1", "A2")
            val fA3 = writeAudio("a-ha", "D2", "A3")
            val fA4 = writeAudio("A-ha", "D3", "A4")
            sources += ArtistBatchSourceContext("lib-b", "a-ha", listOf("D1", "D2"), setOf("Album A1", "Album A2"), listOf("A1", "A2", "A3"), setOf("Track A1", "Track A2", "Track A3"), trackUris = listOf(fA1.absolutePath, fA2.absolutePath, fA3.absolutePath))
            sources += ArtistBatchSourceContext("lib-b", "A-ha", listOf("D3"), setOf("Album A3"), listOf("A4"), setOf("Track A4"), trackUris = listOf(fA4.absolutePath))

            // C01..C07: 3 tracks across 2 albums (2+1)
            for (i in 1..7) {
                val code = "C%02d".format(i)
                val mbid = makeMbid(10 + i)
                search[code] = listOf(ArtistLookupCandidate(mbid, code))
                evidence[mbid] = ArtistCandidateDiscographyEvidence(
                    mbid,
                    listOf(ArtistCandidateReleaseEvidence(makeMbid(1000 + i * 2), "$code Alb1"), ArtistCandidateReleaseEvidence(makeMbid(1001 + i * 2), "$code Alb2")),
                    listOf(ArtistCandidateRecordingEvidence(makeMbid(2000 + i * 3), "$code T1"), ArtistCandidateRecordingEvidence(makeMbid(2001 + i * 3), "$code T2"), ArtistCandidateRecordingEvidence(makeMbid(2002 + i * 3), "$code T3")),
                )
                profiles[mbid] = ArtistExternalProfile(mbid, code, biography = "Bio $code", biographySourceUrl = "https://en.wikipedia.org/wiki/$code", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q${10 + i}")
                registerKeys(code, mbid, hasBio = true, hasHero = true)
                val f1 = writeAudio(code, "${code}_a1", "${code}_t1")
                val f2 = writeAudio(code, "${code}_a1", "${code}_t2")
                val f3 = writeAudio(code, "${code}_a2", "${code}_t3")
                sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1", "${code}_a2"), setOf("$code Alb1", "$code Alb2"), listOf("${code}_t1", "${code}_t2", "${code}_t3"), setOf("$code T1", "$code T2", "$code T3"), trackUris = listOf(f1.absolutePath, f2.absolutePath, f3.absolutePath))
            }

            // C08..C17: 2 tracks across 2 albums (1+1)
            for (i in 8..17) {
                val code = "C%02d".format(i)
                val mbid = makeMbid(10 + i)
                search[code] = listOf(ArtistLookupCandidate(mbid, code))
                evidence[mbid] = ArtistCandidateDiscographyEvidence(
                    mbid,
                    listOf(ArtistCandidateReleaseEvidence(makeMbid(1000 + i * 2), "$code Alb1"), ArtistCandidateReleaseEvidence(makeMbid(1001 + i * 2), "$code Alb2")),
                    listOf(ArtistCandidateRecordingEvidence(makeMbid(2000 + i * 2), "$code T1"), ArtistCandidateRecordingEvidence(makeMbid(2001 + i * 2), "$code T2")),
                )
                profiles[mbid] = ArtistExternalProfile(mbid, code, biography = "Bio $code", biographySourceUrl = "https://en.wikipedia.org/wiki/$code", biographyOutcome = ArtistMetadataOutcome.SUCCESS, wikidataQid = "Q${10 + i}")
                registerKeys(code, mbid, hasBio = true, hasHero = true)
                val f1 = writeAudio(code, "${code}_a1", "${code}_t1")
                val f2 = writeAudio(code, "${code}_a2", "${code}_t2")
                sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1", "${code}_a2"), setOf("$code Alb1", "$code Alb2"), listOf("${code}_t1", "${code}_t2"), setOf("$code T1", "$code T2"), trackUris = listOf(f1.absolutePath, f2.absolutePath))
            }

            // C18..C32: 1 track / 1 album, embedded artist MBID
            var mbidC32 = ""
            for (i in 18..32) {
                val code = "C%02d".format(i)
                val mbid = makeMbid(10 + i)
                if (i == 32) mbidC32 = mbid
                search[code] = listOf(ArtistLookupCandidate(mbid, code))
                val bio = if (i == 30) null else "Bio $code"
                profiles[mbid] = ArtistExternalProfile(
                    mbid, code, biography = bio,
                    biographySourceUrl = if (bio != null) "https://en.wikipedia.org/wiki/$code" else null,
                    biographyOutcome = if (bio != null) ArtistMetadataOutcome.SUCCESS else ArtistMetadataOutcome.NO_TEXT,
                    wikidataQid = "Q${10 + i}",
                )
                registerKeys(code, mbid, hasBio = (i != 30), hasHero = (i != 31))
                if (i == 31) noHeroMbids += mbid
                if (i == 32) failHeroOnceMbids += mbid
                val f1 = writeAudio(code, "${code}_a1", "${code}_t1")
                sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"), embeddedArtistMbids = setOf(mbid), trackUris = listOf(f1.absolutePath))
            }

            // C33..C36 ambiguous, C37..C38 probable, C39..C40 no_match, C41..C42 error
            for (i in 33..36) {
                val code = "C%02d".format(i)
                val m1 = makeMbid(300 + i * 2); val m2 = makeMbid(301 + i * 2)
                search[code] = listOf(ArtistLookupCandidate(m1, code), ArtistLookupCandidate(m2, code))
                evidence[m1] = ArtistCandidateDiscographyEvidence(m1, listOf(ArtistCandidateReleaseEvidence(makeMbid(4000 + i), "$code Shared")), listOf(ArtistCandidateRecordingEvidence(makeMbid(5000 + i), "$code T1")))
                evidence[m2] = ArtistCandidateDiscographyEvidence(m2, listOf(ArtistCandidateReleaseEvidence(makeMbid(4100 + i), "$code Shared")), listOf(ArtistCandidateRecordingEvidence(makeMbid(5100 + i), "$code T1")))
                val f1 = writeAudio(code, "${code}_a1", "${code}_t1")
                sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Shared"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
            }
            for (i in 37..38) {
                val code = "C%02d".format(i)
                val m = makeMbid(400 + i)
                search[code] = listOf(ArtistLookupCandidate(m, code))
                evidence[m] = ArtistCandidateDiscographyEvidence(m, emptyList(), emptyList())
                val f1 = writeAudio(code, "${code}_a1", "${code}_t1")
                sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
            }
            for (i in 39..40) {
                val code = "C%02d".format(i)
                search[code] = emptyList()
                val f1 = writeAudio(code, "${code}_a1", "${code}_t1")
                sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
            }
            for (i in 41..42) {
                val code = "C%02d".format(i)
                failSearch += code
                val f1 = writeAudio(code, "${code}_a1", "${code}_t1")
                sources += ArtistBatchSourceContext("lib-b", code, listOf("${code}_a1"), setOf("$code Alb1"), listOf("${code}_t1"), setOf("$code T1"), trackUris = listOf(f1.absolutePath))
            }

            val beforeScan = scanDiskInventory(audioDir())
            assertEquals(70, beforeScan.tracks.size)
            assertEquals(62, beforeScan.albums.size)
            assertEquals(44, beforeScan.credits.size)
            val playlist = listOf("A1", "A2", "C01_t1", "A1")

            val gateway = object : ArtistEnrichmentGateway {
                override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                    if (inRetryPhase) retryResearch += localCredit
                    if (localCredit in failSearch) throw IOException("lab error $localCredit")
                    return search[localCredit].orEmpty()
                }
                override suspend fun fetchCandidateEvidence(
                    mbid: String, includeRecordings: Boolean, maxReleaseGroups: Int, maxRecordings: Int, preferredTrackTitles: Set<String>,
                ): ArtistCandidateDiscographyEvidence {
                    if (inRetryPhase) retryResearch += mbid
                    return evidence[mbid] ?: ArtistCandidateDiscographyEvidence(mbid)
                }
                override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                    if (inRetryPhase) retryResearch += mbid
                    unitLabelByMbid[mbid]?.let { profileJobs += it }
                    return profiles[mbid] ?: error("Missing profile for $mbid")
                }
                override suspend fun refreshProfile(mbid: String) = confirmedProfile(mbid)
            }
            val artRunner = ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
                validate()
                val label = unitLabelByMbid[anchor.confirmedMbid] ?: anchor.confirmedMbid
                val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
                val outcomes = mutableListOf<ArtworkProviderOutcome>()
                var hasTransientFailure = false
                var noHero = false
                for (slot in requested) {
                    if (slot == ArtworkSlot.ARTIST_HERO && anchor.confirmedMbid in noHeroMbids) {
                        noHero = true
                        outcomes += ArtworkProviderOutcome(ArtworkSource.COMMONS_P18, ArtworkProviderStatus.NO_MATCH, "NO_IMAGE")
                        continue
                    }
                    if (slot == ArtworkSlot.ARTIST_HERO &&
                        anchor.confirmedMbid in failHeroOnceMbids &&
                        failedHeroOnceDone.add(anchor.confirmedMbid)
                    ) {
                        hasTransientFailure = true
                        outcomes += ArtworkProviderOutcome(ArtworkSource.COMMONS_P18, ArtworkProviderStatus.FAILURE, "LAB_TRANSIENT")
                        continue
                    }
                    val slotName = if (slot == ArtworkSlot.ARTIST_HERO) "hero" else "portrait"
                    if (inRetryPhase) retryTransfers += "$label/$slotName"
                    val bytes = makePngBytes(anchor.confirmedMbid, slot)
                    val hash = sha256(bytes)
                    val file = File(artDir(), "r515b_${anchor.confirmedMbid}_${slot.name}.png").apply { writeBytes(bytes) }
                    val relPath = "artist-artwork/${file.name}"
                    val w = if (slot == ArtworkSlot.ARTIST_HERO) 64 else 48
                    val h = if (slot == ArtworkSlot.ARTIST_HERO) 36 else 48
                    val cand = ArtistArtworkCandidate(
                        ArtworkSource.COMMONS_P18, "c:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid,
                        anchor.verifiedQid, "https://commons.wikimedia.org/wiki/File:B_${label}_$slot.png",
                        "https://upload.wikimedia.org/B_${label}_$slot.png", w, h, "image/png", "CC BY-SA 4.0",
                        "https://creativecommons.org/licenses/by-sa/4.0/", "Lab", "Lab",
                        ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, relPath, hash,
                    )
                    saved[slot] = artworkStore.save(anchor, cand, slot, DownloadedArtwork(relPath, hash, w, h, "image/png"), ArtworkFocus(), false)
                }
                val status = when {
                    hasTransientFailure -> ArtworkLoadStatus.PARTIAL
                    noHero && saved.isEmpty() -> ArtworkLoadStatus.NO_IMAGE
                    noHero -> ArtworkLoadStatus.PARTIAL
                    else -> ArtworkLoadStatus.READY
                }
                ArtworkResolutionReport(status, outcomes, saved.mapValues { it.value.assetId }, saved)
            }

            val coordinator = ArtistEnrichmentBatchCoordinator(
                database = db,
                selectionStore = store,
                artworkStore = artworkStore,
                gatewayProvider = { gateway },
                artworkSlotRunnerProvider = { artRunner },
                verifySelection = { verifyCachedArtwork(context, it) },
                networkPermitted = { true },
                storageAvailable = { true },
                clock = { nowMs },
            )

            val discovered = coordinator.startSession("one:lib-b", ArtistEnrichmentRunMode.INTELLIGENT, ArtistEnrichmentPermissions(), sources)
            assertEquals(33, discovered.reliableProposals.size)
            val allIds = discovered.reliableProposals.map { it.unitId }.toSet()
            val firstPass = coordinator.approveProposals(discovered.sessionId!!, allIds)
            assertEquals(96, firstPass.progress.fieldsReady)
            assertEquals(2, firstPass.progress.fieldsAbsent)
            assertEquals(1, firstPass.progress.fieldsError)

            val firstFields = JSONObject()
            for (u in firstPass.confirmedUnits) {
                val label = unitLabelByMbid.getValue(u.proposedMbid!!)
                firstFields.put("$label/bio", fieldLabel(u.bioStatus))
                firstFields.put("$label/portrait", fieldLabel(u.portraitStatus))
                firstFields.put("$label/hero", fieldLabel(u.heroStatus))
            }
            val exceptions = JSONObject()
            for (u in firstPass.units) {
                when (u.classification) {
                    ArtistIdentityResolutionClass.AMBIGUA_CONFLICTO -> exceptions.put(u.displayName, "ambiguous")
                    ArtistIdentityResolutionClass.PROBABLE -> exceptions.put(u.displayName, "probable")
                    ArtistIdentityResolutionClass.SIN_FUENTE -> exceptions.put(u.displayName, "no_match")
                    ArtistIdentityResolutionClass.ERROR_TEMPORAL -> exceptions.put(u.displayName, "error")
                    else -> Unit
                }
            }

            // Selective retry ONLY C32/hero.
            inRetryPhase = true
            val c32Unit = firstPass.confirmedUnits.single { it.proposedMbid == mbidC32 }
            val afterRetrySnap = coordinator.retryField(discovered.sessionId!!, c32Unit.unitId, ArtistEnrichmentField.HERO)
            assertEquals(97, afterRetrySnap.progress.fieldsReady)
            assertEquals(2, afterRetrySnap.progress.fieldsAbsent)
            assertEquals(0, afterRetrySnap.progress.fieldsError)
            assertTrue("No re-research allowed on selective retry", retryResearch.isEmpty())
            assertEquals(listOf("C32/hero"), retryTransfers.toList())

            val afterFields = JSONObject()
            val assignment = JSONObject()
            for (u in afterRetrySnap.confirmedUnits) {
                val label = unitLabelByMbid.getValue(u.proposedMbid!!)
                afterFields.put("$label/bio", fieldLabel(u.bioStatus))
                afterFields.put("$label/portrait", fieldLabel(u.portraitStatus))
                afterFields.put("$label/hero", fieldLabel(u.heroStatus))
                for (c in u.credits) assignment.put(c, label)
            }
            val afterScan = scanDiskInventory(audioDir())
            val obs1 = JSONObject()
                .put("before", beforeScan.toJson(playlist))
                .put("after", afterScan.toJson(playlist))
                .put("assignment", assignment)
                .put("exceptions", exceptions)
                .put("approval_count", afterRetrySnap.progress.approvalCount)
                .put("page_clicks", afterRetrySnap.progress.pageClicks)
                .put("profile_jobs", JSONArray(profileJobs))
                .put("first", firstFields)
                .put("after_retry", afterFields)
                .put("retry_fields", JSONArray(listOf("C32/hero")))
                .put("retry_research", JSONArray(retryResearch))
                .put("retry_transfers", JSONArray(retryTransfers))
                .put("initial_process", "pid-${Process.myPid()}")
                .put("source_keys", JSONObject(sourceKeys))
                .put("unit_labels_by_mbid", JSONObject(unitLabelByMbid))
            File(outDir(), "phase1_b.json").writeText(obs1.toString(2))
        } finally {
            db.close()
        }
        }
    }

    @Test
    fun fase2ReabrirSinRed() {
        runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Catalog B phase 2 requires -e michiR515CatalogBPhase 2",
            args.getString("michiR515CatalogBPhase") == "2",
        )
        val phase1File = File(outDir(), "phase1_b.json")
        assertTrue("phase1_b.json must exist", phase1File.exists())
        val obs = JSONObject(phase1File.readText())
        val reopenedPid = "pid-${Process.myPid()}"
        assertNotEquals("Phase 2 MUST execute in a distinct PID", obs.getString("initial_process"), reopenedPid)

        val unitLabelsObj = obs.getJSONObject("unit_labels_by_mbid")
        val unitLabelByMbid = buildMap {
            for (k in unitLabelsObj.keys()) put(k, unitLabelsObj.getString(k))
        }

        val networkAttempts = java.util.concurrent.atomic.AtomicInteger(0)
        val offlineGateway = object : ArtistEnrichmentGateway {
            override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> {
                networkAttempts.incrementAndGet(); error("OFFLINE_BLOCKED")
            }
            override suspend fun confirmedProfile(mbid: String): ArtistExternalProfile {
                networkAttempts.incrementAndGet(); error("OFFLINE_BLOCKED")
            }
        }
        val db = openDb()
        try {
            val store = RoomArtistEnrichmentSelectionStore(db)
            val artworkStore = RoomArtistArtworkStore(db, context)
            val offlineCoordinator = ArtistEnrichmentBatchCoordinator(
                database = db,
                selectionStore = store,
                artworkStore = artworkStore,
                gatewayProvider = { offlineGateway },
                verifySelection = { verifyCachedArtwork(context, it) },
                networkPermitted = { false },
                storageAvailable = { true },
            )
            val restored = offlineCoordinator.restoreSession("one:lib-b")
            assertEquals(33, restored.confirmedUnits.size)
            assertEquals(0, networkAttempts.get())

            val fields = JSONObject()
            val unitTracks = JSONObject()
            val contentKeys = JSONObject()
            for (u in restored.confirmedUnits) {
                val mbid = u.proposedMbid!!
                val label = unitLabelByMbid.getValue(mbid)
                fields.put("$label/bio", fieldLabel(u.bioStatus))
                fields.put("$label/portrait", fieldLabel(u.portraitStatus))
                fields.put("$label/hero", fieldLabel(u.heroStatus))
                unitTracks.put(label, JSONArray(u.trackIds))

                val saved = store.load("lib-b", u.credits.first(), u.albumIds)
                if (saved != null && !saved.profile.biography.isNullOrBlank()) {
                    contentKeys.put("$label/bio", bioDigest(saved.profile.biography!!, saved.profile.biographySourceUrl.orEmpty()))
                }
                val anchor = artistIdentityAnchor("lib-b", u.credits.first(), u.albumIds, saved!!.profile, saved.associationGroupKey)!!
                val slots = artworkStore.load(anchor).associateBy { it.slot }
                slots[ArtworkSlot.ARTIST_THUMB]?.let { sel ->
                    val verified = verifyCachedArtwork(context, sel)
                    assertEquals("Portrait $label failed verifyCachedArtwork", ArtworkLoadStatus.READY, verified.status)
                    contentKeys.put("$label/portrait", sha256(File(verified.localImagePath!!).readBytes()))
                }
                slots[ArtworkSlot.ARTIST_HERO]?.let { sel ->
                    val verified = verifyCachedArtwork(context, sel)
                    assertEquals("Hero $label failed verifyCachedArtwork", ArtworkLoadStatus.READY, verified.status)
                    contentKeys.put("$label/hero", sha256(File(verified.localImagePath!!).readBytes()))
                }
            }
            assertEquals(0, networkAttempts.get())

            obs.remove("unit_labels_by_mbid")
            obs.put(
                "reopened",
                JSONObject()
                    .put("process", reopenedPid)
                    .put("network_attempts", networkAttempts.get())
                    .put("fields", fields)
                    .put("unit_tracks", unitTracks)
                    .put("content_keys", contentKeys),
            )
            File(outDir(), "observaciones_b.json").writeText(obs.toString(2))
        } finally {
            db.close()
        }
        // Clean up temporary Catalog B files & db after exporting observations.
        audioDir().deleteRecursively()
        context.deleteDatabase(dbName)
        }
    }
}
