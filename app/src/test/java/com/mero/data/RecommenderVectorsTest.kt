package com.mero.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The shared recommender vectors (docs/recommender-vectors): the same files the Windows tests read. */
class RecommenderVectorsTest {
    private val folder = File("../docs/recommender-vectors")

    private fun close(a: Double, b: Double) = kotlin.math.abs(a - b) < 1e-6
    private fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonObject.long(k: String) = getValue(k).jsonPrimitive.long
    private fun JsonObject.double(k: String) = getValue(k).jsonPrimitive.double
    private fun JsonObject.bool(k: String) = getValue(k).jsonPrimitive.boolean

    private fun check(name: String, i: JsonObject, out: JsonElement): String? = when (name) {
        "play-weight" -> {
            val got = playWeight(i.str("origin"), i.long("listened_ms"), i.long("duration_ms"), i.bool("restarted"), i.double("age_days"))
            if (close(got, out.jsonPrimitive.double)) null else "got $got"
        }
        "taste" -> {
            val plays = i.getValue("plays").jsonArray.map { it.jsonObject }.map { p ->
                PlayRow(p.str("track_id"), p.str("artist_key"), p.long("started_at_ms"), p.long("listened_ms"), p.long("duration_ms"), p.str("origin"), p.bool("restarted"))
            }
            val likes = i.getValue("likes").jsonArray.map { it.jsonObject }.map { it.str("id") to it.str("artist_key") }
            val (songs, artists) = weigh(plays, likes, i.long("now"))
            val o = out.jsonObject
            fun same(got: Map<String, Double>, want: JsonObject) =
                got.size == want.size && want.all { (k, v) -> got[k]?.let { close(it, v.jsonPrimitive.double) } == true }
            val known = (plays.map { it.trackId to it.artistKey } + likes).associate { (id, artist) ->
                id to com.mero.domain.Song(id = id, title = id, artist = artist, album = "", durationSec = 200, thumbnailUrl = null)
            }
            val seeds = seedsByWeight(songs, known, i.long("limit").toInt()).map { it.song.id }
            val want = o.getValue("seeds").jsonArray.map { it.jsonPrimitive.content }
            when {
                !same(songs, o.getValue("song_weight").jsonObject) -> "song weights $songs"
                !same(artists, o.getValue("artist_affinity").jsonObject) -> "artist affinity $artists"
                seeds != want -> "seeds $seeds"
                else -> null
            }
        }
        "versions" -> {
            val got = versionKey(com.mero.domain.Song(id = "x", title = i.str("title"), artist = i.str("artist")))
            if (got == out.jsonPrimitive.content) null else "got \"$got\""
        }
        else -> "no checker for $name"
    }

    @Test
    fun allFilesPass() {
        val files = folder.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }
        assertTrue("no vectors at ${folder.absolutePath}", files.isNotEmpty())
        val failures = mutableListOf<String>()
        for (file in files) {
            val v = Json.parseToJsonElement(file.readText()).jsonObject
            val name = v.str("name")
            v.getValue("cases").jsonArray.forEachIndexed { n, c ->
                val case = c.jsonObject
                check(name, case.getValue("in").jsonObject, case.getValue("out"))?.let {
                    failures += "$name #$n (${case["note"]?.jsonPrimitive?.content}): $it"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
