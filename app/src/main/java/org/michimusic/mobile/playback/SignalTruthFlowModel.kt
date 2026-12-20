package org.michimusic.mobile.playback

import org.michimusic.core.models.SignalEvidenceType

/** Semantic rail tone; evidence, transformation and activity remain separate masks. */
internal enum class SignalFlowTone { NEUTRAL, PRESERVATION, DSP, LOSSY, ALERT }

/**
 * Pure masks and geometry math for Signal Truth Neon Flow.
 *
 * Evidence eligibility is a projection of the shared graph/reader; the UI never
 * animates a segment merely because playback is active or a color is configured.
 */
internal object SignalTruthFlowModel {
    /**
     * An edge can carry Neon Flow only when playback activity is accredited AND
     * both endpoints are graph nodes, the source is known/declared and the
     * destination has current OBSERVED evidence with an effective result.
     * Unknown, configured, disconnected or pass-through destinations stay static.
     */
    fun eligibleEdges(graph: SignalGraphUi, playbackActive: Boolean): Set<Pair<String, String>> {
        if (!playbackActive) return emptySet()
        val nodes = graph.nodes.associateBy { it.stableId }
        return graph.edges.mapNotNull { edge ->
            val from = nodes[edge.fromId] ?: return@mapNotNull null
            val to = nodes[edge.toId] ?: return@mapNotNull null
            val fromCanFeed = from.flowAccredited ||
                (from.stableId == "main:source" && from.evidenceType == SignalEvidenceType.DECLARED)
            val toReceivesFlow = to.evidenceType == SignalEvidenceType.OBSERVED && to.flowAccredited
            if (fromCanFeed && toReceivesFlow) edge.fromId to edge.toId else null
        }.toSet()
    }

    /**
     * Accumulated distance from each branch root to the start of every edge.
     * Branches split from the same node inherit the same accumulated distance,
     * so a common phase crosses the fork without resetting. Invalid edges and
     * cycles keep offset 0 and are left static by [eligibleEdges] when unknown.
     */
    fun cumulativeStartDistances(
        edges: List<SignalEdgeUi>,
        edgeLengthPx: Map<Pair<String, String>, Float>,
        rootNodes: List<String> = emptyList(),
    ): Map<Pair<String, String>, Float> {
        val distances = rootNodes.associateWith { 0f }.toMutableMap()
        if (edges.isEmpty()) return emptyMap()
        val valid = edges.filter { (it.fromId to it.toId) in edgeLengthPx }
        val outgoing = valid.groupBy { it.fromId }
        val incoming = valid.groupBy { it.toId }
        // Seed roots from explicit roots plus nodes with no incoming edge.
        val seeds = buildList {
            addAll(rootNodes)
            addAll(valid.map { it.fromId }.filter { it !in incoming })
        }.distinct()
        val startOffsets = mutableMapOf<Pair<String, String>, Float>()
        val queue = ArrayDeque<String>()
        seeds.forEach { node ->
            if (distances.putIfAbsent(node, 0f) == null) queue.addLast(node) else queue.addLast(node)
        }
        val visited = mutableSetOf<String>()
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!visited.add(node)) continue
            val base = distances[node] ?: 0f
            outgoing[node].orEmpty().forEach { edge ->
                val key = edge.fromId to edge.toId
                if (key in startOffsets) return@forEach
                val length = edgeLengthPx[key]?.takeIf { it.isFinite() && it > 0f } ?: return@forEach
                startOffsets[key] = base
                val next = base + length
                val previous = distances[edge.toId]
                if (previous == null || next > previous) distances[edge.toId] = next
                if (edge.toId !in visited) queue.addLast(edge.toId)
            }
        }
        // Any valid edge left by a malformed cycle starts at zero but keeps its
        // own path length; callers may still draw it, never invent a fake branch.
        valid.forEach { edge ->
            val key = edge.fromId to edge.toId
            if (key !in startOffsets) startOffsets[key] = 0f
        }
        return startOffsets
    }

    /**
     * Soft periodic LED profile in accumulated distance. Position advances
     * origin -> destination as phase grows; contiguous edges use the same
     * global distance so the intensity is continuous at their shared node.
     */
    fun pulseIntensity(
        startDistancePx: Float,
        localDistancePx: Float,
        phasePx: Float,
        patternPx: Float,
        lobeRatio: Float = 0.30f,
    ): Float {
        if (!startDistancePx.isFinite() || !localDistancePx.isFinite() || !phasePx.isFinite() ||
            !patternPx.isFinite() || patternPx <= 0f || !lobeRatio.isFinite() || lobeRatio <= 0f
        ) return 0f
        val distance = startDistancePx + localDistancePx
        val raw = ((distance - phasePx) % patternPx + patternPx) % patternPx
        val delta = kotlin.math.min(raw, patternPx - raw)
        val lobe = patternPx * lobeRatio.coerceAtMost(0.5f)
        val tail = (1f - delta / lobe).coerceIn(0f, 1f)
        return tail * tail
    }

    fun tone(stage: SignalStageUi): SignalFlowTone = when {
        stage.alertAnomaly -> SignalFlowTone.ALERT
        stage.evidenceType == SignalEvidenceType.UNKNOWN ||
            stage.evidenceType == SignalEvidenceType.CONFIGURED -> SignalFlowTone.NEUTRAL
        stage.evidenceType == SignalEvidenceType.DECLARED -> {
            val lossy = listOf("MP3", "AAC", "Opus", "Vorbis", "WMA", "ADPCM")
                .any { stage.summary.contains(it, ignoreCase = true) }
            if (lossy) SignalFlowTone.LOSSY else SignalFlowTone.PRESERVATION
        }
        stage.effectiveTransformation -> SignalFlowTone.DSP
        else -> SignalFlowTone.PRESERVATION
    }

    fun edgeTone(from: SignalStageUi, to: SignalStageUi): SignalFlowTone = when {
        to.alertAnomaly -> SignalFlowTone.ALERT
        to.effectiveTransformation -> SignalFlowTone.DSP
        from.stableId == "main:source" && tone(from) == SignalFlowTone.LOSSY -> SignalFlowTone.LOSSY
        else -> tone(to)
    }
}
