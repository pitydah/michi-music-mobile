package org.michimusic.mobile.artist

import java.nio.ByteBuffer
import java.security.MessageDigest

/** Observational only: no receipts, identities, paths, or reusable consent. A track ID
 * and album ID describe the indexed membership, not the current bytes or external profile. */
internal data class ArtistCatalogueObservation(val scopeKey: String, val recordedAt: Long,
    val membership: Map<String, String?>)
internal data class ArtistCatalogueChanges(val added: Int, val changed: Int, val unchanged: Int,
    val unverifiable: Int, val removed: Int)

internal object ArtistCatalogueObservationPolicy {
    // One latest catalogue, at most 8192 hashed context keys + membership digests.
    const val MAX_BYTES = 1100 * 1024
    private val hash = Regex("[0-9a-f]{64}")
    private fun digest(domain: String, fields: Sequence<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        val length = ByteBuffer.allocate(4)
        for (field in sequenceOf(domain) + fields) {
            val bytes = field.toByteArray(Charsets.UTF_8)
            length.clear(); length.putInt(bytes.size)
            md.update(length.array()); md.update(bytes)
        }
        return md.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }
    private fun valid(o: ArtistCatalogueObservation) = hash.matches(o.scopeKey) && o.recordedAt > 0 &&
        o.membership.size <= ArtistBatchPlanner.MAX_CATALOGUE_CONTEXTS &&
        o.membership.all { (key, shape) -> hash.matches(key) && (shape == null || hash.matches(shape)) }

    /** Compare across page boundaries. Require the complete, valid catalogue, not a single
     * page of a multi-owner credit. Include every sibling owner's occurrence set in the shape. */
    fun capture(planning: ArtistBatchPlanning, now: Long): ArtistCatalogueObservation? {
        if (now <= 0) return null
        val pages = when (planning) {
            is ArtistBatchPlanning.Ready -> listOf(planning.plan)
            is ArtistBatchPlanning.Paged -> planning.pages.takeIf { it.size in 2..256 &&
                it.sumOf { p -> p.tasks.size } == planning.contexts && it.all { p -> p.tasks.isNotEmpty() } } ?: return null
            else -> return null
        }
        val stamp = pages.first().stamp
        if (pages.any { !it.valid() || it.stamp != stamp }) return null
        val tasks = pages.flatMap { it.tasks }
        if (tasks.size > ArtistBatchPlanner.MAX_CATALOGUE_CONTEXTS || tasks.map { it.key }.distinct().size != tasks.size) return null
        val scopeKey = digest("artist-catalogue-scope-v1", sequenceOf(stamp.root, stamp.epoch.toString(), stamp.scope))
        val output = linkedMapOf<String, String?>()
        for ((credit, siblings) in tasks.groupBy { it.key.credit }) {
            val first = siblings.first().receipt
            val shape = if (first == null) {
                if (siblings.size != 1) return null
                null // blocked credit has no exact membership evidence
            } else {
                val destinations = first.plan.destinations.sortedBy { it.libraryId }
                if (siblings.size != destinations.size || destinations.map { it.libraryId }.distinct().size != destinations.size ||
                    siblings.any { it.receipt?.plan != first.plan } ||
                    siblings.map { it.receipt?.destination }.toSet() != destinations.toSet()) return null
                digest("artist-catalogue-members-v1", sequence {
                    yield(destinations.size.toString())
                    for (destination in destinations) {
                        yield(destination.libraryId); yield(destination.occurrences.size.toString())
                        for (row in destination.occurrences.sortedWith(compareBy({ it.albumId }, { it.trackId }))) {
                            yield(row.albumId); yield(row.trackId)
                        }
                    }
                })
            }
            for (task in siblings) {
                val key = digest("artist-catalogue-context-v1", sequenceOf(credit, task.key.libraryId.orEmpty()))
                if (output.containsKey(key)) return null
                output[key] = shape
            }
        }
        return ArtistCatalogueObservation(scopeKey, now, output.toMap()).takeIf(::valid)
    }

    fun compare(previous: ArtistCatalogueObservation, current: ArtistCatalogueObservation): ArtistCatalogueChanges? {
        if (!valid(previous) || !valid(current) || previous.scopeKey != current.scopeKey) return null
        var added = 0; var changed = 0; var unchanged = 0; var unknown = 0
        for ((key, shape) in current.membership) {
            val old = previous.membership[key]
            when {
                shape == null -> unknown++
                !previous.membership.containsKey(key) -> added++
                old == null -> unknown++
                old == shape -> unchanged++
                else -> changed++
            }
        }
        return ArtistCatalogueChanges(added, changed, unchanged, unknown,
            previous.membership.keys.count { it !in current.membership })
    }

    fun encode(record: ArtistCatalogueObservation): String {
        require(valid(record))
        val payload = buildString {
            append("ARTIST_CATALOGUE_1|").append(record.scopeKey).append('|').append(record.recordedAt)
            for ((key, shape) in record.membership.toSortedMap()) append('\n').append(key).append('|').append(shape ?: "-")
        }
        return (payload + "\nSHA256|" + digest("artist-catalogue-checksum-v1", sequenceOf(payload)))
            .also { require(it.length <= MAX_BYTES) }
    }
    fun decode(encoded: String): ArtistCatalogueObservation? = try {
        require(encoded.length <= MAX_BYTES && encoded.all { it.code < 128 })
        val split = encoded.lastIndexOf('\n'); require(split > 0)
        val payload = encoded.substring(0, split)
        require(encoded.substring(split + 1) == "SHA256|" + digest("artist-catalogue-checksum-v1", sequenceOf(payload)))
        val lines = payload.split('\n'); require(lines.size <= ArtistBatchPlanner.MAX_CATALOGUE_CONTEXTS + 1)
        val header = lines.first().split('|'); require(header.size == 3 && header[0] == "ARTIST_CATALOGUE_1")
        val rows = linkedMapOf<String, String?>()
        for (line in lines.drop(1)) {
            val parts = line.split('|'); require(parts.size == 2 && !rows.containsKey(parts[0]))
            rows[parts[0]] = parts[1].takeUnless { it == "-" }
        }
        ArtistCatalogueObservation(header[1], header[2].toLong(), rows).takeIf(::valid)
    } catch (_: IllegalArgumentException) { null } catch (_: IllegalStateException) { null }
}

/** A fresh completed audit can compare coverage against the previous exact-shape page.
 * Unknown/error rows are never counted as gains or losses. Not an admission input. */
internal data class ArtistAuditChanges(val improved: Int, val regressed: Int, val mixed: Int,
    val unchanged: Int, val incomparable: Int)
internal fun compareArtistAuditHistory(plan: ArtistBatchPlan, history: ArtistBatchHistory,
    audit: ArtistBatchState): ArtistAuditChanges? {
    if (!plan.valid() || plan.tasks.isEmpty() || history.key != ArtistBatchHistoryPolicy.key(plan) ||
        history.phase != ArtistBatchPhase.FINISHED || audit.phase != ArtistBatchPhase.FINISHED ||
        history.rows.size != plan.tasks.size || audit.rows.map { it.key } != plan.tasks.map { it.key }) return null
    var improved = 0; var regressed = 0; var mixed = 0; var unchanged = 0; var unknown = 0
    val observable = setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.SKIPPED)
    for (i in plan.tasks.indices) {
        val old = history.rows[i]; val row = audit.rows[i]
        val before = old.coverage; val after = row.coverage
        if (plan.tasks[i].receipt == null || before?.identity != true || after?.identity != true ||
            old.status !in observable || row.status !in observable || row.candidates != null ||
            (old.status == ArtistBatchRowStatus.COMPLETE && !before.complete) ||
            (row.status == ArtistBatchRowStatus.COMPLETE && !after.complete)) { unknown++; continue }
        val pairs = listOf(before.biography to after.biography, before.thumb to after.thumb, before.hero to after.hero)
        val gain = pairs.any { !it.first && it.second }; val loss = pairs.any { it.first && !it.second }
        when { gain && loss -> mixed++; gain -> improved++; loss -> regressed++; else -> unchanged++ }
    }
    return ArtistAuditChanges(improved, regressed, mixed, unchanged, unknown)
}

/** Missing fields in the current completed audit, not a count of network calls or grants.
 * A complete profile may be stale; even complete contexts must be revalidated by the worker. */
internal data class ArtistAuditPending(val missingBiography: Int, val missingThumb: Int,
    val missingHero: Int, val missingAny: Int, val complete: Int, val unknown: Int)
internal fun artistAuditPending(plan: ArtistBatchPlan, audit: ArtistBatchState): ArtistAuditPending? {
    if (!plan.valid() || audit.phase != ArtistBatchPhase.FINISHED ||
        audit.rows.map { it.key } != plan.tasks.map { it.key }) return null
    val coverage = plan.tasks.zip(audit.rows).mapNotNull { (task, row) ->
        row.coverage?.takeIf { task.receipt != null && it.identity && row.candidates == null &&
            row.status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.SKIPPED) &&
            (row.status != ArtistBatchRowStatus.COMPLETE || it.complete) }
    }
    return ArtistAuditPending(coverage.count { !it.biography }, coverage.count { !it.thumb }, coverage.count { !it.hero },
        coverage.count { !it.complete }, coverage.count { it.complete }, audit.rows.size - coverage.size)
}
