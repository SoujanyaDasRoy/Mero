package com.mero.data

/**
 * The text that goes under a shared card. Laid out for WhatsApp, where most shares land: the name in
 * bold (`*…*`), what it is on the next line, a blank line, then the link on a line of its own so the
 * whole thing reads cleanly instead of one run-on line.
 */
object Captions {
    fun song(title: String, artist: String, link: String): String =
        block(title, artist.trim(), "Listen on Mero", link)

    fun playlist(name: String, songs: Int, link: String): String =
        block(name, if (songs == 1) "Playlist · 1 song" else "Playlist · $songs songs", "Open in Mero", link)

    fun group(name: String, link: String): String =
        block(name, "Group playlist · add songs together", "Join on Mero", link)

    private fun block(name: String, sub: String, action: String, link: String): String = buildString {
        val bold = name.replace("*", "").trim()
        append(if (bold.isEmpty()) "Mero" else "*$bold*")
        if (sub.isNotEmpty()) append('\n').append(sub)
        append("\n\n").append(action).append('\n').append(link)
    }
}
