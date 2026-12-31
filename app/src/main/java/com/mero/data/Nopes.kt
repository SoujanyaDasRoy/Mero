package com.mero.data

import org.json.JSONObject

/**
 * Songs marked "not interested" (spec v2): never suggested again, and each lowers its artist a little. Kept as one
 * settings value, {videoId: {"at": ms, "a": artistKey}}, and synced as `nope` items (docs/sync-format.md).
 */
object Nopes {
    const val KEY = "nope"

    /** Video id to (when, artist key). */
    fun all(settings: SettingsStore): Map<String, Pair<Long, String>> {
        val o = runCatching { JSONObject(settings.string(KEY, "{}")) }.getOrNull() ?: return emptyMap()
        return o.keys().asSequence().associateWith { id -> o.getJSONObject(id).let { it.optLong("at") to it.optString("a") } }
    }

    fun mark(settings: SettingsStore, id: String, artist: String, at: Long) {
        val o = runCatching { JSONObject(settings.string(KEY, "{}")) }.getOrDefault(JSONObject())
        o.put(id, JSONObject().put("at", at).put("a", artist))
        settings.putString(KEY, o.toString())
    }

    fun clear(settings: SettingsStore, id: String) {
        val o = runCatching { JSONObject(settings.string(KEY, "{}")) }.getOrDefault(JSONObject())
        o.remove(id)
        settings.putString(KEY, o.toString())
    }
}

/**
 * Songs the listener said "Not now" to: hidden from suggestions for 30 days, without a word against the artist. Kept as
 * {videoId: when it ends}, and synced as `later` items, a kind of their own: an older Mero would take a "nope" with an end
 * for good (docs/sync-format.md).
 */
object NotNow {
    private const val KEY = "not_now"
    const val DAYS = 30L

    fun all(settings: SettingsStore, nowMs: Long = System.currentTimeMillis()): Map<String, Long> {
        val o = runCatching { JSONObject(settings.string(KEY, "{}")) }.getOrNull() ?: return emptyMap()
        return o.keys().asSequence().associateWith { o.optLong(it) }.filterValues { it > nowMs }
    }

    /** Hidden until [until]; 0 brings it back. */
    fun set(settings: SettingsStore, id: String, until: Long) {
        val left = all(settings).filterKeys { it != id } + if (until > 0) mapOf(id to until) else emptyMap()
        settings.putString(KEY, JSONObject(left).toString())
    }
}

/** Playlists marked "Don't use for my taste": sleep, children, a party. Kept on this phone only. */
object QuietPlaylists {
    private const val KEY = "quiet_playlists"

    fun all(settings: SettingsStore): Set<String> = settings.string(KEY, "").split('\n').filterTo(HashSet()) { it.isNotEmpty() }

    fun set(settings: SettingsStore, id: String, quiet: Boolean) =
        settings.putString(KEY, (all(settings) - id + if (quiet) setOf(id) else emptySet()).joinToString("\n"))
}
