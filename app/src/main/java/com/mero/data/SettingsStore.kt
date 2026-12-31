package com.mero.data

import android.content.Context
import android.content.SharedPreferences

/**
 * The preferences that should outlive the process.
 *
 * These lived in `remember` inside the composition, which meant every cold
 * start silently threw them away: a user who set light mode and a peach accent
 * reopened Mero to violet-on-dark, with no indication they had ever chosen
 * anything. Appearance is the most visible kind of setting to lose.
 *
 * SharedPreferences rather than DataStore: this is a handful of scalars read
 * once at startup and written on a tap, and the app already keeps its Spotify
 * credentials and recent searches here. A second persistence mechanism for
 * eight booleans would be ceremony.
 */
class SettingsStore(context: Context, name: String = "settings") {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun boolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    fun string(key: String, default: String): String = prefs.getString(key, default) ?: default

    /** A stored value of whatever type, or null. For library sync, which copies preferences as they are. */
    fun raw(key: String): Any? = prefs.all[key]

    fun putRaw(key: String, value: Any?) {
        prefs.edit().apply {
            when (value) {
                null -> remove(key)
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is Long -> putLong(key, value)
                is Float -> putFloat(key, value)
                else -> putString(key, value.toString())
            }
        }.apply()
    }

    /** Whether anything was ever stored, as opposed to falling back to a default. */
    fun has(key: String): Boolean = prefs.contains(key)

    fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    /** Equalizer band gains, stored as one comma-separated row. */
    fun ints(key: String, default: List<Int>): List<Int> {
        val raw = prefs.getString(key, null) ?: return default
        val parsed = raw.split(",").mapNotNull { it.trim().toIntOrNull() }
        return if (parsed.size == default.size) parsed else default
    }

    fun putInts(key: String, value: List<Int>) {
        prefs.edit().putString(key, value.joinToString(",")).apply()
    }

    fun int(key: String, default: Int): Int = prefs.getInt(key, default)

    fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    fun long(key: String, default: Long): Long = prefs.getLong(key, default)

    fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    fun float(key: String, default: Float): Float = prefs.getFloat(key, default)

    fun putFloat(key: String, value: Float) {
        prefs.edit().putFloat(key, value).apply()
    }

    /**
     * Reads every toggle in one pass, falling back to each default.
     *
     * Defaults are supplied by the caller rather than duplicated here so that
     * "what Mero does out of the box" stays in one place.
     */
    fun toggles(defaults: Map<String, Boolean>): Map<String, Boolean> =
        defaults.mapValues { (key, default) -> boolean("toggle_$key", default) }

    fun putToggle(key: String, value: Boolean) = putBoolean("toggle_$key", value)

    /** Whether to rank with the new engine rather than the 1.13 one. */
    fun recommenderV2(): Boolean = boolean("toggle_$RECOMMENDER_V2", true)

    companion object {
        /** Toggle key (stored as toggle_recommender_v2): the new recommendation engine, on by default. */
        /** Which friend news and updates notify; toggles, all on at first. */
        const val NOTE_STARTS = "note_starts"
        const val NOTE_ASKS = "note_asks"
        const val NOTE_JOINS = "note_joins"
        const val NOTE_ADDS = "note_adds"
        const val NOTE_UPDATES = "note_updates"

        const val RECOMMENDER_V2 = "recommender_v2"

        const val ACCENT = "accent"
        const val THEME_MODE = "theme_mode"

        /**
         * What to call the person using the app, for the home greeting.
         * Never leaves the device — Mero has no account to send it to.
         */
        const val DISPLAY_NAME = "display_name"

        /** Set once the first-run name prompt has been shown, asked or skipped. */
        const val ASKED_NAME = "asked_name"

        /** Set once a fresh install has been offered a restore, taken or skipped. */
        const val ASKED_RESTORE = "asked_restore"

        /**
         * Where automatic backups go, as a persisted address; empty means off. A folder on the phone
         * (a tree address) or one file, such as mero-backup.zip in Google Drive (see BACKUP_KIND).
         */
        const val BACKUP_FOLDER = "backup_folder"

        /** "folder" or "file": what BACKUP_FOLDER points at. */
        const val BACKUP_KIND = "backup_kind"
        const val BACKUP_LAST = "backup_last_ms"
        const val ASKED_BATTERY = "asked_battery"
        const val LYRICS_SCALE = "lyrics_scale"
        const val REMINDERS = "reminders"
        const val LAST_REMINDER = "last_reminder_ms"
        const val LAST_OPENED = "last_opened_ms"
        const val REMINDER_COUNT = "reminder_count"
        const val REMINDED_IDS = "reminded_ids"
        const val ASKED_NOTIFICATIONS = "asked_notifications"
        const val PLAYER_VARIANT = "player_variant"
        const val EQ_ENABLED = "eq_enabled"
        const val EQ_PRESET = "eq_preset"
        const val EQ_BANDS = "eq_bands"

        /**
         * The APK this app last downloaded, so a restart knows whether it was
         * installed, is still waiting, or has gone from disk.
         */
        const val UPDATE_FILE_VERSION = "update_file_version"
        const val UPDATE_FILE_SIZE = "update_file_size"
        const val UPDATE_DOWNLOAD_ID = "update_download_id"

        /** The version we have already told someone about, so we say it once. */
        const val UPDATE_NOTIFIED_VERSION = "update_notified_version"

        /** Empty when the profile follows whatever is plugged in. */
        const val ROUTE_OVERRIDE = "eq_route_override"

        /** Equalizer settings are stored per output route, not globally. */
        fun bandsKey(route: String) = "eq_bands_$route"
        fun presetKey(route: String) = "eq_preset_$route"
        fun preampKey(route: String) = "eq_preamp_$route"
        const val PREAMP = "preamp"
        const val BOOSTER = "booster"
        const val REVERB = "reverb"
        const val SPATIAL_MODE = "spatial_mode"
        /**
         * Where playback had got to, so a headset button pressed hours later
         * carries on rather than starting the queue again.
         */
        const val PLAYBACK_SPEED = "speed"
        const val RESUME_INDEX = "resume_index"
        const val RESUME_POSITION_MS = "resume_position_ms"
        /** The track that was playing; the saved queue holds only what comes after it. */
        const val RESUME_SONG_ID = "resume_song_id"
        /** Who had put that song on (Origin), so a suggestion is not taken for a pick after a restart. */
        const val RESUME_ORIGIN = "resume_origin"
        const val STREAM_CODEC = "stream_codec"
        const val DOWNLOAD_CODEC = "download_codec"
    }
}
