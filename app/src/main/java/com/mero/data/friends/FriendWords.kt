package com.mero.data.friends

/** "Asha and 2 others are listening with you", or null when nobody is. */
fun listeningWithYou(listeners: List<Person>): String? = when (listeners.size) {
    0 -> null
    1 -> "${listeners[0].name} is listening with you"
    2 -> "${listeners[0].name} and ${listeners[1].name} are listening with you"
    else -> "${listeners[0].name} and ${listeners.size - 1} others are listening with you"
}

fun ago(ms: Long): String = when {
    ms < 60_000 -> "just now"
    ms < 3_600_000 -> "${ms / 60_000} min ago"
    ms < 86_400_000 -> "${ms / 3_600_000} h ago"
    ms < 2 * 86_400_000L -> "yesterday"
    else -> "${ms / 86_400_000} days ago"
}

/** Music shared right now: whom to show, what to say, and whether this phone is the one following. */
data class Together(val person: Person, val line: String, val following: Boolean)

fun FriendsOverview.together(): Together? {
    following?.takeIf { it.accepted }?.let { return Together(it.host, "Listening with ${it.host.name}", following = true) }
    return listeningWithYou(listeners)?.let { Together(listeners[0], it, following = false) }
}
