package com.mero.data.sync

import android.content.Context
import com.mero.data.PlaylistCovers
import com.mero.data.SettingsStore
import com.mero.data.db.MeroDao
import com.mero.data.db.PlayEventEntity
import com.mero.data.db.PlaylistEntity
import com.mero.data.db.PlaylistSongEntity
import com.mero.data.db.SmartPlaylistEntity
import com.mero.data.db.SongEntity
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * One thing in the synced library: a [kind], the [key] that names it, and its [value] as JSON text (null for
 * "deleted"). The format is in docs/sync-format.md.
 */
data class SyncItem(val kind: String, val key: String, val value: String?) {
    val hash: String by lazy { hashOf(kind, key, value) }

    fun json(at: Long): String = JSONObject()
        .put("k", kind).put("key", key).put("v", value?.let(::parseValue) ?: JSONObject.NULL).put("at", at)
        .toString()

    companion object {
        fun hashOf(kind: String, key: String, value: String?): String =
            MessageDigest.getInstance("SHA-256").digest("$kind\n$key\n${value ?: "null"}".toByteArray())
                .joinToString("") { "%02x".format(it) }

        fun parse(json: String): SyncItem? = runCatching {
            val o = JSONObject(json)
            val v = o.opt("v")
            SyncItem(o.getString("k"), o.getString("key"), if (v == null || v == JSONObject.NULL) null else v.toString())
        }.getOrNull()

        private fun parseValue(text: String): Any = if (text.startsWith("[")) JSONArray(text) else JSONObject(text)
    }
}

/** The person-level preferences that follow them between devices (spec: Goals 2). */
val SYNCED_PREFS = listOf(SettingsStore.ACCENT, SettingsStore.THEME_MODE, SettingsStore.DISPLAY_NAME, SettingsStore.LYRICS_SCALE)

/** How far back this device's own plays are synced: the same window the phone keeps. */
const val PLAYS_WINDOW_DAYS = 180

private const val DAY_MS = 86_400_000L

/**
 * Reads the library as sync items, and writes items that came from other devices back into it.
 *
 * Phone files and podcast episodes never become items (they have no YouTube id). A group playlist's songs
 * stay with its group; the library only carries that the playlist exists and its group code.
 */
class LibraryState(
    private val context: Context,
    private val dao: MeroDao,
    private val settings: SettingsStore,
    private val deviceId: () -> String,
) {

    suspend fun snapshot(nowMs: Long = System.currentTimeMillis()): List<SyncItem> = buildList {
        dao.likedNow().forEach { add(SyncItem("like", it.id, songJson(it).put("at", it.likedAt ?: 0).toString())) }
        dao.downloadedNow().forEach { add(SyncItem("dl", it.id, songJson(it).toString())) }
        val playlists = dao.playlistsNow()
        playlists.forEach { p ->
            add(
                SyncItem(
                    "pl.meta", p.id,
                    JSONObject().put("name", p.name).put("desc", p.description ?: JSONObject.NULL)
                        .put("created", p.createdAt).put("group", p.groupCode ?: JSONObject.NULL).toString(),
                ),
            )
            PlaylistCovers.forUpload(p.coverUri)?.let { jpeg ->
                add(SyncItem("pl.cover", p.id, JSONObject().put("jpeg", SyncCrypto.b64url(jpeg)).toString()))
            }
        }
        val grouped = playlists.filter { it.groupCode != null }.map { it.id }.toSet()
        dao.playlistEntriesNow().filter { it.playlistId !in grouped }.forEach { e ->
            add(SyncItem("pl.song", "${e.playlistId}\n${e.song.id}", songJson(e.song).put("pos", e.position).toString()))
        }
        dao.smartPlaylistsNow().forEach { s ->
            add(
                SyncItem(
                    "smart", s.id,
                    JSONObject().put("name", s.name).put("rule", s.rule).put("min", s.minPlayCount)
                        .put("artist", s.artistFilter).put("created", s.createdAt).toString(),
                ),
            )
        }
        val me = deviceId()
        dao.ownPlayEventsSince(nowMs - PLAYS_WINDOW_DAYS * DAY_MS).groupBy { it.startedAtMs / DAY_MS }.forEach { (day, events) ->
            val rows = JSONArray()
            events.sortedBy { it.startedAtMs }.forEach {
                rows.put(
                    JSONArray().put(it.trackId).put(it.artistKey).put(it.startedAtMs).put(it.listenedMs)
                        .put(it.durationMs).put(it.origin).put(it.restarted),
                )
            }
            add(SyncItem("plays", "$me\n$day", rows.toString()))
        }
        com.mero.data.Nopes.all(settings).forEach { (id, n) ->
            add(SyncItem("nope", id, JSONObject().put("at", n.first).put("a", n.second).toString()))
        }
        com.mero.data.NotNow.all(settings, nowMs).forEach { (id, until) -> add(SyncItem("later", id, JSONObject().put("until", until).toString())) }
        SYNCED_PREFS.forEach { k ->
            settings.raw(k)?.let { add(SyncItem("pref", k, prefJson(it).toString())) }
        }
    }

    /** True if this device keeps [item] in its own snapshot; false for things only other devices own. */
    fun isOwn(item: SyncItem): Boolean = item.kind != "plays" || item.key.startsWith(deviceId() + "\n")

    /** Writes an item from another device into this phone's library. */
    suspend fun apply(item: SyncItem) {
        val v = item.value?.let { if (it.startsWith("[")) null else JSONObject(it) }
        when (item.kind) {
            "like" -> if (v == null) {
                dao.setLiked(item.key, false, null)
            } else {
                ensureSong(item.key, v)
                dao.setLiked(item.key, true, v.optLong("at").takeIf { it > 0 } ?: System.currentTimeMillis())
            }
            "pl.meta" -> if (v == null) {
                dao.playlistNow(item.key)?.let { PlaylistCovers.delete(context, it.id) }
                dao.deletePlaylist(item.key)
            } else {
                val old = dao.playlistNow(item.key)
                val group = v.optString("group").takeIf { !v.isNull("group") && it.isNotEmpty() }
                dao.insertPlaylist(
                    PlaylistEntity(
                        id = item.key,
                        name = v.getString("name"),
                        createdAt = v.optLong("created", System.currentTimeMillis()),
                        coverUri = old?.coverUri,
                        description = if (v.isNull("desc")) null else v.optString("desc"),
                        groupCode = group,
                        // A group new to this device starts from the beginning of the group's log.
                        groupSeq = if (old?.groupCode == group) old?.groupSeq ?: 0 else 0,
                    ),
                )
            }
            "pl.song" -> {
                val (playlistId, songId) = item.key.split("\n", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                if (v == null) {
                    dao.deletePlaylistSong(playlistId, songId)
                } else {
                    ensureSong(songId, v)
                    dao.insertPlaylistSong(PlaylistSongEntity(playlistId, songId, v.optInt("pos")))
                }
            }
            "pl.cover" -> if (v == null) {
                PlaylistCovers.delete(context, item.key)
                dao.setPlaylistCover(item.key, null)
            } else {
                PlaylistCovers.saveBytes(context, item.key, SyncCrypto.unb64url(v.getString("jpeg")))
                    ?.let { dao.setPlaylistCover(item.key, it) }
            }
            "smart" -> if (v == null) {
                dao.deleteSmartPlaylist(item.key)
            } else {
                dao.insertSmartPlaylist(
                    SmartPlaylistEntity(
                        item.key, v.getString("name"), v.getString("rule"), v.optInt("min"), v.optString("artist"),
                        v.optLong("created", System.currentTimeMillis()),
                    ),
                )
            }
            "plays" -> {
                val (device, day) = item.key.split("\n", limit = 2).let { it[0] to (it.getOrNull(1)?.toLongOrNull() ?: return) }
                if (device == deviceId()) return
                dao.deleteDevicePlays(device, day * DAY_MS, (day + 1) * DAY_MS)
                val rows = item.value?.let(::JSONArray) ?: return
                dao.insertPlayEvents(
                    (0 until rows.length()).map { i ->
                        val r = rows.getJSONArray(i)
                        PlayEventEntity(
                            trackId = r.getString(0), artistKey = r.getString(1), startedAtMs = r.getLong(2),
                            listenedMs = r.getLong(3), durationMs = r.getLong(4), origin = r.getString(5),
                            restarted = r.getBoolean(6), finalized = true, device = device,
                        )
                    },
                )
            }
            // ponytail: downloads chosen on another device are listed, not fetched, on the phone (fetching needs
            // the download screen's folder and progress handling); the PC fetches the phone's.
            "dl" -> Unit
            "pref" -> settings.putRaw(item.key, v?.let(::prefValue))
            "later" -> com.mero.data.NotNow.set(settings, item.key, v?.optLong("until") ?: 0)
            "nope" -> if (v == null) com.mero.data.Nopes.clear(settings, item.key)
            else com.mero.data.Nopes.mark(settings, item.key, v.optString("a"), v.optLong("at").takeIf { it > 0 } ?: System.currentTimeMillis())
        }
    }

    private suspend fun ensureSong(id: String, v: JSONObject) {
        if (dao.song(id) != null) return
        dao.upsertSong(
            SongEntity(
                id = id, title = v.optString("t"), artist = v.optString("a"), album = v.optString("al"),
                durationSec = v.optInt("d"), thumbnailUrl = v.optString("th").takeIf { !v.isNull("th") && it.isNotEmpty() },
            ),
        )
    }

    private fun songJson(s: SongEntity) = JSONObject()
        .put("t", s.title).put("a", s.artist).put("al", s.album).put("d", s.durationSec)
        .put("th", s.thumbnailUrl ?: JSONObject.NULL)

    private fun prefJson(value: Any): JSONObject = JSONObject().put(
        "t",
        when (value) {
            is Boolean -> "b"
            is Int -> "i"
            is Long -> "l"
            is Float -> "f"
            else -> "s"
        },
    ).put("v", if (value is Float) value.toDouble() else value)

    private fun prefValue(o: JSONObject): Any? = when (o.optString("t")) {
        "b" -> o.optBoolean("v")
        "i" -> o.optInt("v")
        "l" -> o.optLong("v")
        "f" -> o.optDouble("v").toFloat()
        "s" -> o.optString("v")
        else -> null
    }
}
