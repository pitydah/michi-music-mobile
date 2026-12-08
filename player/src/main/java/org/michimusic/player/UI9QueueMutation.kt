package org.michimusic.player

internal sealed interface UI9QueueMutation {
    data class Move(val from: Int, val to: Int) : UI9QueueMutation
    data class Remove(val index: Int) : UI9QueueMutation
    data class Jump(val index: Int) : UI9QueueMutation
}

/** Pure, fail-closed plan. No fallback by canonical track ID; occurrences are distinct. */
internal fun <T> ui9MutationResult(before: List<T>, mutation: UI9QueueMutation): List<T>? {
    if (before.distinct().size != before.size) return null
    return when (mutation) {
        is UI9QueueMutation.Move -> {
            if (mutation.from !in before.indices || mutation.to !in before.indices) return null
            before.toMutableList().apply { add(mutation.to, removeAt(mutation.from)) }
        }
        is UI9QueueMutation.Remove -> {
            if (mutation.index !in before.indices) return null
            before.toMutableList().apply { removeAt(mutation.index) }
        }
        is UI9QueueMutation.Jump -> before.takeIf { mutation.index in before.indices }
    }
}

internal fun ui9InsertIndex(size: Int, active: Int, next: Boolean): Int? = when {
    size < 0 -> null
    size == 0 -> if (active == -1) 0 else null
    active !in 0 until size -> null
    next -> active + 1
    else -> size
}
