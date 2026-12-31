package com.mero.data.friends

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What a friend is playing, as the share site reports it (docs/superpowers/plans/2026-12-12-friends-and-listen-along.md). */
data class Presence(
    val video: String,
    val title: String,
    val artist: String,
    val thumb: String?,
    val durationMs: Long,
    val positionMs: Long,
    val playing: Boolean,
    val at: Long,
)

/** This phone's player right now. */
data class MyPlayback(val songId: String?, val positionMs: Long, val playing: Boolean, val loading: Boolean = false)

enum class ListenAction { None, Play, Seek, Pause, Resume, HostGone }

data class ListenStep(val action: ListenAction, val video: String? = null, val positionMs: Long = 0, val playing: Boolean = false)

/**
 * Listen Along: given the host's last report and this player, the one thing to do now. The host's spot runs on from
 * its report while it plays (on the site's clock, so the phone's clock does not matter); within three seconds is in
 * step. A host that has not reported for a while is gone. Same rules as the Windows app (ListenAlong.cs).
 */
object ListenAlong {
    const val TOLERANCE_MS = 3_000L
    const val STALE_AFTER_MS = 75_000L

    fun next(host: Presence?, siteNow: Long, me: MyPlayback): ListenStep {
        if (host == null) return ListenStep(ListenAction.None)
        if (host.playing && siteNow - host.at > STALE_AFTER_MS) return ListenStep(ListenAction.HostGone, host.video)
        var spot = if (host.playing) host.positionMs + max(0, siteNow - host.at) else host.positionMs
        if (host.durationMs > 0) spot = min(spot, max(0, host.durationMs - 1_000))
        return when {
            me.songId != host.video -> ListenStep(ListenAction.Play, host.video, spot, host.playing)
            !host.playing && me.playing -> ListenStep(ListenAction.Pause, host.video, host.positionMs, false)
            host.playing && !me.playing -> ListenStep(ListenAction.Resume, host.video, spot, true)
            abs(me.positionMs - spot) > TOLERANCE_MS -> ListenStep(ListenAction.Seek, host.video, spot, host.playing)
            else -> ListenStep(ListenAction.None, host.video, spot, host.playing)
        }
    }
}

/** What was last told to the site. */
data class Sent(val video: String, val positionMs: Long, val playing: Boolean, val atMs: Long, val next: List<Queued> = emptyList())

/** When to tell the site what plays here: on a change, and a heartbeat while playing (every 10 s while friends listen along). */
object PresenceReporter {
    const val HEARTBEAT_MS = 60_000L
    const val LISTENED_HEARTBEAT_MS = 10_000L
    const val SEEK_JUMP_MS = 4_000L

    fun shouldSend(last: Sent?, video: String, positionMs: Long, playing: Boolean, nowMs: Long, listeners: Int, next: List<Queued> = emptyList()): Boolean {
        if (last == null || last.video != video || last.playing != playing) return true
        if (listeners > 0 && last.next != next) return true
        if (!playing) return false
        val elapsed = nowMs - last.atMs
        if (abs(positionMs - (last.positionMs + elapsed)) > SEEK_JUMP_MS) return true
        return elapsed >= if (listeners > 0) LISTENED_HEARTBEAT_MS else HEARTBEAT_MS
    }
}
