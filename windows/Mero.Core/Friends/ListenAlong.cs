namespace Mero.Core.Friends;

/// <summary>What a friend is playing, as the share site reports it (docs/superpowers/plans/2026-12-12-friends-and-listen-along.md).</summary>
public sealed record Presence(string Video, string Title, string Artist, string? Thumb, long DurationMs, long PositionMs, bool Playing, long At);

/// <summary>This device's player right now.</summary>
public sealed record MyPlayback(string? SongId, long PositionMs, bool Playing);

public enum ListenAction { None, Play, Seek, Pause, Resume, HostGone }

public sealed record ListenStep(ListenAction Action, string? Video = null, long PositionMs = 0, bool Playing = false);

/// <summary>
/// Listen Along: given the host's last report and this player, the one thing to do now. The host's spot runs on from
/// its report while it plays (on the site's clock, so this computer's clock does not matter); within three seconds is
/// in step. A host that has not reported for a while is gone (app closed, offline).
/// </summary>
public static class ListenAlong
{
    public const long ToleranceMs = 3_000;
    /// <summary>The host reports every 10 s while someone listens along; this much silence means it went away.</summary>
    public const long StaleAfterMs = 75_000;

    public static ListenStep Next(Presence? host, long siteNow, MyPlayback me)
    {
        if (host == null) return new(ListenAction.None);
        if (host.Playing && siteNow - host.At > StaleAfterMs) return new(ListenAction.HostGone, host.Video);
        var spot = host.Playing ? host.PositionMs + Math.Max(0, siteNow - host.At) : host.PositionMs;
        if (host.DurationMs > 0) spot = Math.Min(spot, Math.Max(0, host.DurationMs - 1_000));
        if (me.SongId != host.Video) return new(ListenAction.Play, host.Video, spot, host.Playing);
        if (!host.Playing && me.Playing) return new(ListenAction.Pause, host.Video, host.PositionMs, false);
        if (host.Playing && !me.Playing) return new(ListenAction.Resume, host.Video, spot, true);
        if (Math.Abs(me.PositionMs - spot) > ToleranceMs) return new(ListenAction.Seek, host.Video, spot, host.Playing);
        return new(ListenAction.None, host.Video, spot, host.Playing);
    }
}

/// <summary>What was last told to the site.</summary>
public sealed record Sent(string Video, long PositionMs, bool Playing, long AtMs);

/// <summary>When to tell the site what this device plays: on a change, and a heartbeat while playing (every 10 s when friends listen along).</summary>
public static class PresenceReporter
{
    public const long HeartbeatMs = 60_000, ListenedHeartbeatMs = 10_000, SeekJumpMs = 4_000;

    public static bool ShouldSend(Sent? last, string video, long positionMs, bool playing, long nowMs, int listeners)
    {
        if (last == null || last.Video != video || last.Playing != playing) return true;
        if (!playing) return false;
        var elapsed = nowMs - last.AtMs;
        var expected = last.PositionMs + elapsed;
        if (Math.Abs(positionMs - expected) > SeekJumpMs) return true;
        return elapsed >= (listeners > 0 ? ListenedHeartbeatMs : HeartbeatMs);
    }
}
