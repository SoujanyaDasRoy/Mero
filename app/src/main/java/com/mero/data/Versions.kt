package com.mero.data

import com.mero.domain.Song

/*
 * One version per song (spec v2): "Kesariya", "Kesariya (Lyrics)" and "Kesariya (Slowed + Reverb)" are one song. Same rules
 * as the Windows app's versions.rs; docs/recommender-vectors/versions.json holds both to them.
 */

/** Word sequences that mark an upload as another version of the same song, not a different song. */
private val TAGS: List<List<String>> = listOf(
    listOf("lyrics"), listOf("lyric"), listOf("lyrical"), listOf("official"), listOf("audio"), listOf("video"), listOf("visualizer"), listOf("visualiser"),
    listOf("slowed"), listOf("reverb"), listOf("sped", "up"), listOf("remastered"), listOf("remaster"), listOf("live"), listOf("feat"), listOf("ft"),
)

private fun words(text: String): List<String> = text.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/** True when a bracketed or dashed part is only about the upload (lyrics, live, a feature credit...). */
private fun isTag(part: String): Boolean {
    val w = words(part)
    return TAGS.any { tag -> w.windowed(tag.size).any { it == tag } }
}

/** The song's artist key, a newline, and its title without version tags, lowercased. */
fun versionKey(song: Song): String = primaryArtist(song) + "\n" + normaliseTitle(song.title)

fun normaliseTitle(title: String): String {
    val lower = title.lowercase()
    val kept = StringBuilder()
    var rest = lower
    while (true) {
        val open = rest.indexOfAny(charArrayOf('(', '['))
        if (open < 0) break
        val closeChar = if (rest[open] == '(') ')' else ']'
        val close = rest.indexOf(closeChar, open)
        if (close < 0) break
        kept.append(rest, 0, open)
        if (!isTag(rest.substring(open + 1, close))) kept.append(rest, open, close + 1)
        rest = rest.substring(close + 1)
    }
    kept.append(rest)
    val parts = kept.toString().split(" - ")
    var out = parts.first() + parts.drop(1).filter { !isTag(it) }.joinToString("") { " - $it" }
    for (credit in listOf(" feat. ", " feat ", " ft. ", " ft ")) {
        val at = out.indexOf(credit)
        if (at >= 0) out = out.substring(0, at)
    }
    val collapsed = out.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    val clean = collapsed.trim { it == '-' || it == '|' || it == ':' || it.isWhitespace() }
    return clean.ifEmpty { lower.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") }
}
