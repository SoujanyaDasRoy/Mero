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
