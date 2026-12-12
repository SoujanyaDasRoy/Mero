using Mero.Core.Data;

namespace Mero.Core.Music;

/// <summary>A "Made for you" mix: one artist this listener loves, and the song it starts from.</summary>
public sealed record MixSeed(string Artist, Song Seed);

/// <summary>
/// What keeps Home and the mixes from showing the same thing every day: the phone's Freshness.kt
/// (docs/superpowers/plans/2026-12-12-fresh-recommendations.md). Pure functions of the listener's own history
/// and the date: the same all day, different tomorrow, nothing sent anywhere.
/// </summary>
public static class Freshness
{
    private const long DayMs = 86_400_000L;
    private const long ServedFadeDays = 7, ServedKeepDays = 14;
    private const int ServedMax = 600;

    /// <summary>Days since the epoch in local time: "today" for rotation.</summary>
    public static long Today(DateTimeOffset? now = null)
    {
        var t = now ?? DateTimeOffset.Now;
        return (long)Math.Floor((t.ToUnixTimeMilliseconds() + t.Offset.TotalMilliseconds) / DayMs);
    }

    /// <summary>
    /// <paramref name="n"/> items drawn by weight without repeats, from a generator seeded by (day, slot): the same all
    /// day, different tomorrow, heavier items most days but not every day (Efraimidis–Spirakis keys). Weight ≤ 0 is never drawn.
    /// </summary>
    public static List<T> DailyPick<T>(IEnumerable<T> items, long day, int slot, int n, Func<T, double> weight)
    {
        var random = new Random(unchecked((int)(day * 1_000_003L + slot * 7_919L)));
        return items
            .Select(it => (Item: it, W: weight(it)))
            .Where(x => x.W > 0)
            .Select(x => (x.Item, Key: Math.Log(Math.Max(random.NextDouble(), 1e-12)) / x.W))
            .OrderByDescending(x => x.Key)
            .Take(n)
            .Select(x => x.Item)
            .ToList();
    }

    /// <summary>How much a song a mix showed <paramref name="daysAgo"/> days back is held back today: 0.6 today, gone after a week.</summary>
    public static double ServedPenalty(long? daysAgo) =>
        daysAgo is not { } d || d < 0 || d >= ServedFadeDays ? 0.0 : 0.6 * (1.0 - d / (double)ServedFadeDays);

    /// <summary>Songs recently shown by a mix, kept as "id:day,id:day" in one setting.</summary>
    public static Dictionary<string, long> ParseServed(string text)
    {
        var map = new Dictionary<string, long>();
        foreach (var part in text.Split(','))
        {
            var i = part.LastIndexOf(':');
            if (i > 0 && long.TryParse(part[(i + 1)..], out var day)) map[part[..i]] = day;
        }
        return map;
    }

    /// <summary>Adds <paramref name="ids"/> as shown on <paramref name="day"/>; forgets anything over two weeks old.</summary>
    public static string AddServed(string text, IEnumerable<string> ids, long day)
    {
        var list = ParseServed(text).ToList();
        foreach (var id in ids)
        {
            list.RemoveAll(e => e.Key == id);
            list.Add(new(id, day));
        }
        return string.Join(",", list.Where(e => day - e.Value < ServedKeepDays).TakeLast(ServedMax).Select(e => e.Key + ":" + e.Value));
    }

    private static readonly string[] Splits = [",", "&", " x ", " feat. ", " ft. "];
    private static readonly HashSet<string> Generic = ["various artists", "various", "unknown", "unknown artist", "topic", "dj"];

    /// <summary>The artists someone listens to, most-played first; each credited name counts, the first more (the phone's topArtists).</summary>
    public static List<string> TopArtists(IReadOnlyList<Song> ranked, int limit = 3)
    {
        var scores = new Dictionary<string, double>();
        var display = new Dictionary<string, string>();
        for (var position = 0; position < ranked.Count; position++)
        {
            var weight = 1.0 / (1.0 + position / 10.0);
            var names = ranked[position].Artist.Split(Splits, StringSplitOptions.None).Select(n => n.Trim())
                .Where(n => n.Length > 1 && !Generic.Contains(n.ToLowerInvariant())).ToList();
            for (var billing = 0; billing < names.Count; billing++)
            {
                var key = names[billing].ToLowerInvariant();
                scores[key] = scores.GetValueOrDefault(key) + weight / (1.0 + billing * 0.5);
                display.TryAdd(key, names[billing]);
            }
        }
        return scores.OrderByDescending(e => e.Value).Take(limit).Select(e => display[e.Key]).ToList();
    }

    /// <summary>
    /// Today's "Made for you": four of the listener's top eight artists (more played, more often), each from one of
    /// that artist's top five songs, preferring songs with a cover. Rotates daily, always the listener's artists.
    /// </summary>
    public static List<MixSeed> MixSeedsForDay(IReadOnlyList<Song> ranked, long day, int count = 4)
    {
        var music = ranked.Where(s => !LocalSongs.IsLocal(s.Id)).DistinctBy(s => s.Id).ToList();
        var artists = TopArtists(music, 8);
        var result = new List<MixSeed>();
        var picked = DailyPick(artists, day, 0, count, a => 1.0 / (1.0 + artists.IndexOf(a) * 0.35));
        for (var i = 0; i < picked.Count; i++)
        {
            var name = picked[i];
            var all = music.Where(s => Recommender.Artist(s) == name.ToLowerInvariant()).ToList();
            var theirs = (all.Any(s => s.ThumbnailUrl != null) ? all.Where(s => s.ThumbnailUrl != null) : all).Take(5).ToList();
            if (DailyPick(theirs, day, 10 + i, 1, _ => 1.0).FirstOrDefault() is { } seed) result.Add(new MixSeed(name, seed));
        }
        return result;
    }

    /// <summary>New to this listener: never played, at most one known-artist song for every two new ones.</summary>
    public static List<Song> DiscoverFilter(IEnumerable<Song> candidates, ISet<string> playedIds, ISet<string> knownArtists, int limit = 20)
    {
        var fresh = candidates.Where(s => !playedIds.Contains(s.Id)).DistinctBy(s => s.Id).ToList();
        var newOnes = fresh.Where(s => !knownArtists.Contains(Recommender.Artist(s))).Take(limit).ToList();
        var familiar = fresh.Where(s => knownArtists.Contains(Recommender.Artist(s))).Take(Math.Max(0, Math.Min(newOnes.Count / 2, limit - newOnes.Count))).ToList();
        var kept = newOnes.Concat(familiar).Select(s => s.Id).ToHashSet();
        return fresh.Where(s => kept.Contains(s.Id)).ToList();
    }

    /// <summary>Songs this listener loved (liked, or played three times without mostly skipping) and has not heard for a month.</summary>
    public static List<Song> Rediscover(IEnumerable<SongStats> stats, long nowMs, long day, int limit = 15)
    {
        var monthAgo = nowMs - 30 * DayMs;
        var loved = stats.Where(s => !LocalSongs.IsLocal(s.Song.Id) && s.LastPlayedAt is { } last && last > 0 && last <= monthAgo &&
            (s.Liked || (s.Plays >= 3 && Recommender.SkipRate(s.Skips, s.Plays) < 0.4)));
        return DailyPick(loved, day, 50, limit, s => 1.0 + (s.Liked ? 2.0 : 0.0) + Math.Log(1.0 + s.Plays)).Select(s => s.Song).ToList();
    }
}
