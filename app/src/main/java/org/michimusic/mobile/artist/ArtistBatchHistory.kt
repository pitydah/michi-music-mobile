package org.michimusic.mobile.artist

import java.security.MessageDigest
import java.nio.ByteBuffer

/** Historical, observational records only. Deliberately cannot produce a BatchState,
 * destination receipt, candidate identity, permission or consent. No raw tracks, paths,
 * names, provider responses or IDs are stored on disk. A matching fingerprint merely
 * locates the last observation for the same membership shape, not current coverage. */
internal data class ArtistHistoryRow(val status: ArtistBatchRowStatus, val coverage: ArtistBatchCoverage?, val candidateCount: Int?)
internal data class ArtistBatchHistory(val key: String, val recordedAt: Long, val phase: ArtistBatchPhase,
    val rows: List<ArtistHistoryRow>) {
    val observed get() = rows.count { it.status != ArtistBatchRowStatus.NOT_EXECUTED }
    val complete get() = rows.count { it.status == ArtistBatchRowStatus.COMPLETE }
    val review get() = rows.count { it.status == ArtistBatchRowStatus.REVIEW }
    val candidateContexts get() = rows.count { (it.candidateCount ?: 0) > 0 }
}

internal object ArtistBatchHistoryPolicy {
    const val MAX_RECORDS = 16
    const val MAX_BYTES = 64 * 1024
    private val hashPattern = Regex("[0-9a-f]{64}")
    private val terminal = setOf(ArtistBatchPhase.FINISHED, ArtistBatchPhase.CANCELLED, ArtistBatchPhase.FAILED)
    private val statuses = setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.REVIEW,
        ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.SKIPPED, ArtistBatchRowStatus.NOT_EXECUTED)

    /** Length-framed hash. Root epoch and scope are included; transient revision/selection
     * counters intentionally are not, so history remains findable after restart. Never
     * use this key to validate a current operation. Include all contributing destinations. */
    fun key(plan: ArtistBatchPlan): String {
        require(plan.valid() && plan.tasks.isNotEmpty())
        val digest = MessageDigest.getInstance("SHA-256")
        fun field(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array()); digest.update(bytes)
        }
        field("artist-history-v1"); field(plan.stamp.root); field(plan.stamp.epoch.toString()); field(plan.stamp.scope)
        field(plan.tasks.size.toString())
        for (task in plan.tasks) {
            field(task.key.credit); field(task.key.libraryId.orEmpty()); field(task.reviewReason?.name.orEmpty())
            val destinations = task.receipt?.plan?.destinations.orEmpty().sortedBy { it.libraryId }
            field(destinations.size.toString())
            for (dest in destinations) {
                field(dest.libraryId); field(dest.occurrences.size.toString())
                dest.occurrences.sortedWith(compareBy({ it.albumId }, { it.trackId })).forEach {
                    field(it.albumId); field(it.trackId)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun capture(plan: ArtistBatchPlan, audit: ArtistBatchState, research: ArtistBatchState, now: Long): ArtistBatchHistory? {
        if (!plan.valid() || plan.tasks.isEmpty() || now <= 0 || audit.phase !in terminal ||
            audit.rows.map { it.key } != plan.tasks.map { it.key } || audit.rows.any { it.status !in statuses || it.candidates != null }) return null
        if (research.phase !in terminal + ArtistBatchPhase.IDLE ||
            (research.phase == ArtistBatchPhase.IDLE && research.rows.isNotEmpty()) ||
            research.rows.map { it.key }.distinct().size != research.rows.size) return null
        val indexed = audit.rows.associateBy { it.key }
        if (research.rows.any { row ->
                indexed[row.key]?.let { it.status == ArtistBatchRowStatus.REVIEW && it.reason == "IDENTITY_NOT_CONFIRMED" } != true ||
                    row.status !in setOf(ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) ||
                    !artistResearchRowValid(row, terminal = true)
            }) return null
        val candidates = research.rows.associateBy { it.key }
        val record = ArtistBatchHistory(key(plan), now, audit.phase, audit.rows.map {
            ArtistHistoryRow(it.status, it.coverage, candidates[it.key]?.candidates?.candidates?.size)
        })
        return record.takeIf(::valid)
    }

    private fun valid(record: ArtistBatchHistory): Boolean = hashPattern.matches(record.key) && record.recordedAt > 0 &&
        record.phase in terminal && record.rows.size in 1..ArtistBatchPlanner.MAX_CONTEXTS && record.rows.all { row ->
            row.status in statuses && (row.status != ArtistBatchRowStatus.COMPLETE || row.coverage?.complete == true) &&
                (row.coverage == null || row.coverage.identity) &&
                (row.status !in setOf(ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) || row.coverage == null) &&
                (row.candidateCount == null || (row.status == ArtistBatchRowStatus.REVIEW && row.candidateCount in 0..5))
        }

    fun put(previous: List<ArtistBatchHistory>, record: ArtistBatchHistory): List<ArtistBatchHistory> {
        require(valid(record))
        // Insertion order, not wall-clock order (clock changes must not evict latest writes).
        return (listOf(record) + previous.filter { it.key != record.key && valid(it) }).distinctBy { it.key }.take(MAX_RECORDS)
    }

    private fun checksum(payload: String): String = MessageDigest.getInstance("SHA-256")
        .digest(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

    /** Versioned compact ASCII, checksum detects accidental corruption (not authentication). */
    fun encode(records: List<ArtistBatchHistory>): String {
        require(records.size <= MAX_RECORDS && records.map { it.key }.distinct().size == records.size && records.all(::valid))
        val payload = (listOf("ARTIST_HISTORY_1") + records.map { record ->
            val rows = record.rows.joinToString("") { row ->
                val c = row.coverage
                val mask = if (c == null) 16 else (if (c.identity) 1 else 0) + (if (c.biography) 2 else 0) +
                    (if (c.thumb) 4 else 0) + (if (c.hero) 8 else 0)
                "${row.status.ordinal}${mask.toString(17)}${row.candidateCount ?: 6}"
            }
            "${record.key}|${record.recordedAt}|${record.phase.name}|$rows"
        }).joinToString("\n")
        return "$payload\nSHA256|${checksum(payload)}".also { require(it.length <= MAX_BYTES) }
    }

    fun decode(encoded: String): List<ArtistBatchHistory>? = try {
        require(encoded.length <= MAX_BYTES && encoded.all { it.code < 128 })
        val split = encoded.lastIndexOf('\n'); require(split > 0)
        val payload = encoded.substring(0, split)
        require(encoded.substring(split + 1) == "SHA256|${checksum(payload)}")
        val lines = payload.split('\n'); require(lines.first() == "ARTIST_HISTORY_1" && lines.size <= MAX_RECORDS + 1)
        val records = lines.drop(1).map { line ->
            val f = line.split('|'); require(f.size == 4 && f[3].length in 3..(3 * ArtistBatchPlanner.MAX_CONTEXTS) && f[3].length % 3 == 0)
            val rows = f[3].chunked(3).map { s ->
                val status = ArtistBatchRowStatus.entries.getOrNull(s[0].digitToInt()) ?: error("status")
                val mask = s[1].digitToInt(17); val count = s[2].digitToInt(); require(count in 0..6)
                val c = if (mask == 16) null else ArtistBatchCoverage(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0, mask and 8 != 0)
                ArtistHistoryRow(status, c, count.takeUnless { it == 6 })
            }
            ArtistBatchHistory(f[0], f[1].toLong(), ArtistBatchPhase.valueOf(f[2]), rows).also { require(valid(it)) }
        }
        require(records.map { it.key }.distinct().size == records.size); records
    } catch (_: IllegalArgumentException) { null } catch (_: IllegalStateException) { null }
}
