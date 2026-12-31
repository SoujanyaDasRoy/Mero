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

    private fun same(got: Map<String, Double>, want: JsonObject) =
        got.size == want.size && want.all { (k, v) -> got[k]?.let { close(it, v.jsonPrimitive.double) } == true }
    private fun plays(i: JsonObject) = i.getValue("plays").jsonArray.map { it.jsonObject }.map { p ->
        PlayRow(p.str("track_id"), p.str("artist_key"), p.long("started_at_ms"), p.long("listened_ms"), p.long("duration_ms"), p.str("origin"), p.bool("restarted"))
    }
    private fun numbers(o: JsonObject) = o.mapValues { it.value.jsonPrimitive.double }

    private fun check(name: String, i: JsonObject, out: JsonElement): String? = when (name) {
        "play-weight" -> {
            val got = playWeight(i.str("origin"), i.long("listened_ms"), i.long("duration_ms"), i.bool("restarted"), i.double("age_days"), i["half_life_days"]?.jsonPrimitive?.double ?: 30.0)
            if (close(got, out.jsonPrimitive.double)) null else "got $got"
        }
        "taste" -> {
            val plays = plays(i)
            val likes = i.getValue("likes").jsonArray.map { it.jsonObject }.map { it.str("id") to it.str("artist_key") }
            val (songs, artists) = weigh(plays, likes, i.long("now"))
            val o = out.jsonObject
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
        "seeds" -> {
            val now = i.long("now")
            fun song(v: JsonObject) = com.mero.domain.Song(id = v.str("id"), title = "t", artist = v.str("artist"))
            val rows = i.getValue("songs").jsonArray.map { it.jsonObject }
            val known = rows.associate { r -> r.str("id") to song(r) }
            val weights = rows.associate { r -> r.str("id") to r.double("weight") }
            val last = rows.mapNotNull { r -> r["days_ago"]?.jsonPrimitive?.takeIf { !it.isString && it.content != "null" }?.let { r.str("id") to now - it.long * 86_400_000L } }.toMap()
            val session = i.getValue("session").jsonArray.map { song(it.jsonObject) }
            val taste = Taste(songWeight = weights, lastPlayedAt = last, knownSongs = known, session = session, seeds = seedsByWeight(weights, known, 6))
            val got = pickSeeds(taste, taste.session, now).map { it.first to it.second.id }
            val want = out.jsonArray.map { p -> p.jsonArray[0].jsonPrimitive.double to p.jsonArray[1].jsonPrimitive.content }
            if (got.size == want.size && got.zip(want).all { (a, b) -> close(a.first, b.first) && a.second == b.second }) null else "got $got"
        }
        "artists-missing" -> {
            val affinity = i.getValue("affinity").jsonObject.mapValues { it.value.jsonPrimitive.double }
            val present = i.getValue("radio_artists").jsonArray.map { it.jsonPrimitive.content }.toSet()
            val got = artistsMissing(affinity, present, i.long("n").toInt())
            val want = out.jsonArray.map { it.jsonPrimitive.content }
            if (got == want) null else "got $got"
        }
        "rerank" -> {
            val scored = i.getValue("scored").jsonArray.map { it.jsonObject }.map { com.mero.domain.Song(id = it.str("id"), title = "t", artist = it.str("artist")) to it.double("score") }
            val known = i.getValue("known").jsonArray.map { it.jsonPrimitive.content }.toSet()
            val got = rerank(scored, known, i.long("len").toInt()).map { it.id }
            val want = out.jsonArray.map { it.jsonPrimitive.content }
            if (got == want) null else "got $got"
        }
        "clusters" -> {
            val radios = i.getValue("radios").jsonArray.map { it.jsonObject }.map { v ->
                val seed = v.getValue("seed").jsonObject
                com.mero.domain.Song(id = seed.str("id"), title = "t", artist = seed.str("artist")) to
                    v.getValue("radio").jsonArray.map { com.mero.domain.Song(id = it.jsonPrimitive.content, title = "t", artist = "r") }
            }
            val got = clusters(radios).map { g -> g.map { it.id } }
            val want = out.jsonArray.map { g -> g.jsonArray.map { it.jsonPrimitive.content } }
            if (got == want) null else "got $got"
        }
        "nope" -> {
            val affinity = i.getValue("affinity").jsonObject.mapValues { it.value.jsonPrimitive.double }
            val nopes = i.getValue("nopes").jsonArray.map { it.jsonObject }.map { it.str("id") to it.str("artist") }
            val got = nopeAffinity(affinity, nopes)
            val want = out.jsonObject.mapValues { it.value.jsonPrimitive.double }
            if (got.size == want.size && want.all { (k, v) -> got[k]?.let { close(it, v) } == true }) null else "got $got"
        }
        "skip-decay" -> {
            val (songs, artists) = fadedSkips(plays(i), i.long("now"))
            if (same(songs, out.jsonObject.getValue("songs").jsonObject) && same(artists, out.jsonObject.getValue("artists").jsonObject)) null else "got $songs $artists"
        }
        "session" -> {
            val got = sessionOf(plays(i), i.long("now"))
            if (got == out.jsonArray.map { it.jsonPrimitive.content }) null else "got $got"
        }
        "together" -> {
            val got = together(i.str("of"), plays(i), i.getValue("playlists").jsonArray.map { l -> l.jsonArray.map { it.jsonPrimitive.content } }, i.long("now"))
            if (same(got, out.jsonObject)) null else "got $got"
        }
        "kept" -> {
            val kept = i.getValue("kept").jsonArray.map { it.jsonObject }.map { it.str("id") to it.str("artist_key") }
            val (songs, artists) = weighKept(numbers(i.getValue("song_weight").jsonObject), numbers(i.getValue("artist_affinity").jsonObject), kept)
            if (same(songs, out.jsonObject.getValue("song_weight").jsonObject) && same(artists, out.jsonObject.getValue("artist_affinity").jsonObject)) null else "got $songs $artists"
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
