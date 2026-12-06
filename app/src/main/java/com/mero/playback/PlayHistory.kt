package com.mero.playback

/** How many already-played songs stay reachable with Previous. */
const val MAX_HISTORY = 50

data class QueueStart<T>(val items: List<T>, val startIndex: Int)

/**
 * The queue for starting [context] at [start] while keeping what was [played] before it, so Previous goes
 * back through the songs actually heard, whether they came from a playlist, the library, search or radio.
 *
 * Songs before [start] in [context] were never played and are left out: Previous from the tapped song goes to
 * whatever played before it, not to a list neighbour nobody heard. The song playing now counts as played,
 * unless it is the one being tapped again.
 */
fun <T> queueWithHistory(played: List<T>, context: List<T>, start: Int, key: (T) -> Any? = { it }): QueueStart<T> {
    val from = start.coerceIn(context.indices)
    val tapped = key(context[from])
    val past = played.dropLastWhile { key(it) == tapped }.takeLast(MAX_HISTORY)
    return QueueStart(past + context.drop(from), past.size)
}
