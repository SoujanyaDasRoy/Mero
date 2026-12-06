using Mero.Core.Data;

namespace Mero.Core.Playback;

public static class SongExtensions
{
    /// <summary>The artist a song is filed under: the first credited, lowercased (the phone's primaryArtist).</summary>
    public static string ArtistKey(this Song song) =>
        song.Artist.Split([",", "&", " x ", " feat", " ft."], StringSplitOptions.None)[0].Trim().ToLowerInvariant();
}

/// <summary>
/// Turns what the player reports into one row per playback instance (the phone's PlayEventRecorder).
/// A pause and resume keep the same row; time heard is the sum of position changes while playing, so seeking
/// forward skips what was not heard; the total never exceeds the song's length. The row is written when the
/// song ends, is skipped or is replaced, as finalized, so the sync only ever sees finished plays.
/// </summary>
public sealed class PlayRecorder(Library library, Func<long>? clock = null)
{
    /// <summary>Seeking to within this of the start counts as starting over.</summary>
    public const long ReplayStartMs = 3_000;

    private sealed class Playback(Song song, string origin, long startedAt, bool restarted)
    {
        public Song Song = song;
        public string Origin = origin;
        public long StartedAt = startedAt;
        public bool Restarted = restarted;
        public long ListenedMs;
        public long DurationMs = song.DurationSec * 1000L;
        public long? Anchor; // where the playing stretch now in progress began; null while paused

        public void CloseStretch(long endPositionMs)
        {
            if (Anchor is { } a) ListenedMs += Math.Max(0, endPositionMs - a);
            Anchor = null;
            if (DurationMs > 0) ListenedMs = Math.Min(ListenedMs, DurationMs);
        }
    }

    private Playback? _current;
    private long Now() => clock?.Invoke() ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    public void OnPlaying(Song song, long positionMs, string origin = "USER_CHOSE", bool restarted = false)
    {
        if (_current is { } open && open.Song.Id == song.Id)
        {
            open.Anchor ??= positionMs;
            return;
        }
        // A different song starting while one is still open: the end was never reported, keep what was counted.
        if (_current is { } stale) Write(stale);
        _current = new Playback(song, origin, Now(), restarted) { Anchor = positionMs };
    }

    public void OnPaused(long positionMs) => _current?.CloseStretch(positionMs);

    /// <summary>A seek inside the song. Seeking back to the start after at least half was heard is a replay.</summary>
    public void OnSeek(long fromMs, long toMs)
    {
        if (_current is not { } p) return;
        var wasPlaying = p.Anchor != null;
        p.CloseStretch(fromMs);
        var replay = toMs < ReplayStartMs && p.DurationMs > 0 && p.ListenedMs >= p.DurationMs / 2;
        if (replay)
        {
            var (song, origin, duration) = (p.Song, p.Origin, p.DurationMs);
            Write(p);
            _current = null;
            if (wasPlaying)
            {
                OnPlaying(song, toMs, origin, restarted: true);
                _current!.DurationMs = duration;
            }
            return;
        }
        if (wasPlaying) p.Anchor = toMs;
    }

    /// <summary>The song ended, was skipped or was replaced, <paramref name="endPositionMs"/> into it.</summary>
    public void OnEnded(long endPositionMs, long durationMs = 0)
    {
        if (_current is not { } p) return;
        if (durationMs > 0) p.DurationMs = durationMs;
        p.CloseStretch(endPositionMs);
        Write(p);
        _current = null;
    }

    private void Write(Playback p)
    {
        if (p.ListenedMs <= 0 && p.Anchor == null) return; // never actually heard
        if (LocalSongs.IsLocal(p.Song.Id)) return; // a file on this PC is not taste, and never leaves it
        library.InsertPlayEvent(new PlayEvent(p.Song.Id, p.Song.ArtistKey(), p.StartedAt, p.ListenedMs, p.DurationMs, p.Origin, p.Restarted, true));
    }
}
