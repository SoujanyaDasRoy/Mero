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

/** "With Riya and Arun", or null alone. */
fun withNames(people: List<Person>): String? = when (people.size) {
    0 -> null
    1 -> "With ${people[0].name}"
    2 -> "With ${people[0].name} and ${people[1].name}"
    else -> "With ${people[0].name} and ${people.size - 1} more"
}

/**
 * Where a song still to come is from. [by]: who added it, or null for the host's own list. [host]: whose music it is, or
 * null when it is this person's, whose id is [me]; [people]: everyone else listening.
 */
fun songFrom(by: Long?, me: Long, host: Person?, people: List<Person>, liked: Boolean): String = when (by) {
    null -> "From ${host?.let { it.name + "'s" } ?: "your"} ${if (liked) "liked songs" else "queue"}"
    me -> "Added by you"
    else -> "Added by ${people.find { it.id == by }?.name ?: "a friend"}"
}

/** Music shared right now: everyone else in it (the host first), what to say, and whether this phone is the one following. */
data class Together(val people: List<Person>, val line: String, val following: Boolean) {
    val person get() = people[0]
}

fun FriendsOverview.together(shared: Shared? = null): Together? {
    val host = following?.takeIf { it.accepted }?.host
    val people = if (host != null) listOf(host) + shared?.others.orEmpty() else listeners
    return withNames(people)?.let { Together(people, it, following = host != null) }
}
