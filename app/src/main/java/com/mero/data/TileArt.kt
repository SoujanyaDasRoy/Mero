package com.mero.data

/**
 * The pictures on Search's Browse and Podcasts tiles: a few covers from each, and who is on them.
 * Looked up once a week per tile; which cover shows rotates by day, and tiles whose artists this
 * listener plays move to the front.
 */
data class TileInfo(val day: Long, val art: List<String>, val artists: List<String>) {
    fun artFor(today: Long): String? = art.getOrNull((today % art.size.coerceAtLeast(1)).toInt())
    fun isStale(today: Long): Boolean = today - day >= 7
}

object TileCache {
    /** One tile per line: key, day, covers, artists. */
    fun encode(tiles: Map<String, TileInfo>): String = tiles.entries.joinToString("\n") { (key, t) ->
        listOf(clean(key), t.day.toString(), t.art.joinToString("|") { clean(it) }, t.artists.joinToString("|") { clean(it) })
            .joinToString("\t")
    }

    fun parse(text: String): Map<String, TileInfo> = text.lineSequence().mapNotNull { line ->
        val f = line.split('\t')
        val day = f.getOrNull(1)?.toLongOrNull()
        if (f.size != 4 || day == null) {
            null
        } else {
            f[0] to TileInfo(day, f[2].split('|').filter { it.isNotEmpty() }, f[3].split('|').filter { it.isNotEmpty() })
        }
    }.toMap()

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('|', ' ')
}

/**
 * [keys] with the ones this listener is likeliest to want first (by [affinity], artist name to
 * weight), and the rest in a different order each day.
 */
fun orderTiles(keys: List<String>, tiles: Map<String, TileInfo>, affinity: Map<String, Int>, day: Long): List<String> {
    val score = keys.associateWith { key -> tiles[key]?.artists.orEmpty().sumOf { affinity[it] ?: 0 } }
    val liked = keys.filter { score.getValue(it) > 0 }.sortedByDescending { score.getValue(it) }
    val rest = keys.filter { score.getValue(it) == 0 }
    return liked + dailyPick(rest, day, slot = 60, n = rest.size) { 1.0 }
}
