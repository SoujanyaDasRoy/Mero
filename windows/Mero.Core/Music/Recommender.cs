using Mero.Core.Data;
using Mero.Core.Playback;

namespace Mero.Core.Music;

/// <summary>What the database knows about one song's place in this listener's life.</summary>
public sealed record SongStats(Song Song, bool Liked, int Plays, long? LastPlayedAt, int Skips);

/// <summary>A song to build recommendations from, and how strongly this listener feels about it.</summary>
public sealed record Seed(Song Song, double Weight);

public sealed class Taste
{
    public static readonly Taste None = new();
    public HashSet<string> LikedIds { get; init; } = [];
    /// <summary>Primary artist (lowercase) to how strongly they are liked and played.</summary>
    public Dictionary<string, int> ArtistAffinity { get; init; } = [];
    public HashSet<string> RecentIds { get; init; } = [];
    public Dictionary<string, int> Skips { get; init; } = [];
    public Dictionary<string, int> ArtistSkips { get; init; } = [];
    public List<Seed> Seeds { get; init; } = [];
    public Dictionary<string, int> Plays { get; init; } = [];
    public Dictionary<string, long> LastPlayedAt { get; init; } = [];
}

/// <summary>Port of the phone's Recommender.kt (the 1.14 ranker): same maths, same constants, same tests.</summary>
public static class Recommender
{
    private const double DayMs = 86_400_000.0, HourMs = 3_600_000.0, RankK = 8.0;

    /// <summary>A move-on this early counts as a skip, once it has actually played a second (the phone's rule).</summary>
    private const long SkipWindowMs = 30_000, SkipMinMs = 1_000;
    private const int RecentWindow = 25;

    /// <summary>Skips as a rate, not a count; the +3 is a prior so one data point proves little.</summary>
    public static double SkipRate(int skips, int plays) => Math.Clamp(skips / (plays + 3.0), 0.0, 1.0);

    public static double RankCredit(int index) => (RankK + 1.0) / (RankK + 1.0 + index);

    public static string Artist(Song s) => s.ArtistKey();

    public static List<Seed> TasteSeeds(IEnumerable<SongStats> stats, long nowMs, int limit = 6, int perArtist = 2, double tauDays = 45.0, double floor = 0.25)
    {
        var perArtistCount = new Dictionary<string, int>();
        return stats
            .Where(s => s.Liked || SkipRate(s.Skips, s.Plays) < 0.5)
            .Select(s =>
            {
                var ageDays = s.LastPlayedAt is { } at ? Math.Max(0.0, (nowMs - at) / DayMs) : 90.0;
                var fresh = Math.Max(floor, Math.Exp(-ageDays / tauDays));
                var completed = Math.Max(0, s.Plays - s.Skips);
                var love = (s.Liked ? 3.0 : 0.0) + 1.5 * Math.Log(1.0 + completed);
                var trust = 1.0 - Math.Min(0.9, 1.5 * SkipRate(s.Skips, s.Plays));
                return new Seed(s.Song, love * fresh * trust);
            })
            .Where(s => s.Weight > 0)
            .OrderByDescending(s => s.Weight)
            .Where(s =>
            {
                var a = Artist(s.Song);
                perArtistCount[a] = perArtistCount.GetValueOrDefault(a) + 1;
                return perArtistCount[a] <= perArtist;
            })
            .Take(limit)
            .ToList();
    }

    public static List<Song> BlendRadios(IReadOnlyList<(double Weight, List<Song> Songs)> radios, Taste taste, ISet<string>? exclude = null,
        int limit = 40, long? nowMs = null, double recentTauHours = 12.0, IReadOnlyDictionary<string, long>? served = null, long? day = null)
    {
        var today = day ?? Freshness.Today();
        var now = nowMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var total = Math.Max(radios.Sum(r => r.Weight), 1e-9);
        var songs = new Dictionary<string, Song>();
        var order = new List<string>();
        var mass = new Dictionary<string, double>();
        foreach (var (weight, list) in radios)
            for (var i = 0; i < list.Count; i++)
            {
                var song = list[i];
                if (songs.TryAdd(song.Id, song)) order.Add(song.Id);
                mass[song.Id] = mass.GetValueOrDefault(song.Id) + weight * RankCredit(i);
            }
        var scored = new List<(Song Song, double Score)>();
        foreach (var id in order)
        {
            if (exclude?.Contains(id) == true) continue;
            var song = songs[id];
            var liked = taste.LikedIds.Contains(id);
            var skips = taste.Skips.GetValueOrDefault(id);
            var rate = SkipRate(skips, taste.Plays.GetValueOrDefault(id));
            if (!liked && skips >= 2 && rate >= 0.4) continue;

            var artist = Artist(song);
            var score = mass[id] / total;
            if (liked) score += 0.3;
            score += 0.15 * Math.Min(1.0, taste.ArtistAffinity.GetValueOrDefault(artist) / 3.0);

            if (taste.LastPlayedAt.TryGetValue(id, out var last))
                score -= 0.8 * Math.Exp(-(Math.Max(0L, now - last) / HourMs) / recentTauHours);
            else if (taste.RecentIds.Contains(id)) score -= 0.8;

            score -= 1.2 * rate;
            // Shown by a mix this week: held back so mixes change from day to day (Freshness.cs).
            if (served != null && served.TryGetValue(id, out var shown)) score -= Freshness.ServedPenalty(today - shown);

            if (!liked)
            {
                var aSkips = taste.ArtistSkips.GetValueOrDefault(artist);
                var aLove = taste.ArtistAffinity.GetValueOrDefault(artist);
                var aRate = aSkips / (aSkips + aLove + 3.0);
                if (aSkips >= 3 && aRate > 0.3) score -= 0.4;
            }
            scored.Add((song, score));
        }
        // Stable sort, like Kotlin's sortedByDescending, so equal scores keep YouTube's order.
        var ranked = scored.Select((x, i) => (x.Song, x.Score, i)).OrderByDescending(x => x.Score).ThenBy(x => x.i).Select(x => x.Song).ToList();
        return SpreadArtists(ranked).Take(limit).ToList();
    }

    /// <summary>No artist gets three in a row.</summary>
    public static List<Song> SpreadArtists(List<Song> songs)
    {
        var output = new List<Song>(songs.Count);
        var waiting = new LinkedList<Song>(songs);
        while (waiting.Count > 0)
        {
            var runOfTwo = output.Count >= 2 && Artist(output[^1]) == Artist(output[^2]);
            var pick = waiting.First!;
            if (runOfTwo)
            {
                var last = Artist(output[^1]);
                for (var n = waiting.First; n != null; n = n.Next)
                    if (Artist(n.Value) != last) { pick = n; break; }
            }
            waiting.Remove(pick);
            output.Add(pick.Value);
        }
        return output;
    }

    /// <summary>Per-song numbers from the play log (every device's), plus likes; 180 days back.</summary>
    public static List<SongStats> StatsFrom(Library library, long? nowMs = null)
    {
        var now = nowMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var events = library.AllPlayEventsSince(now - 180 * 86_400_000L).GroupBy(e => e.TrackId).ToDictionary(g => g.Key, g => g.ToList());
        var likedIds = library.Liked().ToDictionary(s => s.Id);
        var ids = events.Keys.Union(likedIds.Keys);
        var result = new List<SongStats>();
        foreach (var id in ids)
        {
            var song = likedIds.GetValueOrDefault(id) ?? library.GetSong(id);
            if (song == null) continue;
            var list = events.GetValueOrDefault(id) ?? [];
            var skips = list.Count(e => e.ListenedMs is >= SkipMinMs and < SkipWindowMs && e.DurationMs > SkipWindowMs + 5_000);
            result.Add(new SongStats(song, likedIds.ContainsKey(id), list.Count, list.Count == 0 ? null : list.Max(e => e.StartedAtMs), skips));
        }
        return result;
    }

    /// <summary>Everything the queue needs to know about this listener's taste.</summary>
    public static Taste TasteFrom(Library library, double tauDays = 45.0, long? nowMs = null, int seedLimit = 6)
    {
        var now = nowMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var stats = StatsFrom(library, now);
        var affinity = new Dictionary<string, int>();
        foreach (var s in stats.Where(s => s.Liked)) affinity[Artist(s.Song)] = affinity.GetValueOrDefault(Artist(s.Song)) + 2;
        // Each of the 50 most-played songs counts once for its artist: range, not one song on repeat.
        foreach (var s in stats.Where(s => s.Plays > 0).OrderByDescending(s => s.Plays).Take(50)) affinity[Artist(s.Song)] = affinity.GetValueOrDefault(Artist(s.Song)) + 1;
        var artistSkips = new Dictionary<string, int>();
        foreach (var s in stats.Where(s => s.Skips > 0)) artistSkips[Artist(s.Song)] = artistSkips.GetValueOrDefault(Artist(s.Song)) + s.Skips;
        return new Taste
        {
            LikedIds = stats.Where(s => s.Liked).Select(s => s.Song.Id).ToHashSet(),
            ArtistAffinity = affinity,
            RecentIds = library.LastPlayEvents(RecentWindow).Select(e => e.TrackId).ToHashSet(),
            Skips = stats.Where(s => s.Skips > 0).ToDictionary(s => s.Song.Id, s => s.Skips),
            ArtistSkips = artistSkips,
            Seeds = TasteSeeds(stats, now, limit: seedLimit, tauDays: tauDays),
            Plays = stats.Where(s => s.Plays > 0).ToDictionary(s => s.Song.Id, s => s.Plays),
            LastPlayedAt = stats.Where(s => s.LastPlayedAt != null).ToDictionary(s => s.Song.Id, s => s.LastPlayedAt!.Value),
        };
    }
}
