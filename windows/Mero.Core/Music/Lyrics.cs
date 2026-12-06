using System.Net.Http.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;
using Mero.Core.Data;

namespace Mero.Core.Music;

public sealed record LyricLine(long AtMs, string Text);

public sealed record Lyrics(IReadOnlyList<LyricLine> Lines, bool Synced, string Source = "")
{
    public bool IsEmpty => Lines.Count == 0;
    public static readonly Lyrics None = new([], false);
}

public sealed record LrcLibRecord(
    [property: JsonPropertyName("duration")] double? Duration,
    [property: JsonPropertyName("plainLyrics")] string? PlainLyrics,
    [property: JsonPropertyName("syncedLyrics")] string? SyncedLyrics);

/// <summary>
/// Lyrics from LRCLIB (anonymous, free): the exact lookup first, then search by each credited artist and by
/// title alone. Synced beats plain. Same approach as the phone's LyricsRepository.
/// ponytail: no YouTube Music fallback yet (it covers songs LRCLIB has never heard of, never with timings).
/// </summary>
public sealed partial class LyricsRepository(HttpClient http)
{
    private readonly Dictionary<string, Lyrics> _cache = [];

    public static LyricsRepository Create()
    {
        var http = new HttpClient { Timeout = TimeSpan.FromSeconds(10) };
        http.DefaultRequestHeaders.UserAgent.ParseAdd("Mero (https://github.com/SoujanyaDasRoy/Mero)"); // LRCLIB asks clients to identify themselves
        return new LyricsRepository(http);
    }

    public async Task<Lyrics> LyricsFor(Song song, CancellationToken ct = default)
    {
        lock (_cache) if (_cache.TryGetValue(song.Id, out var hit)) return hit;
        Lyrics result;
        try { result = await Find(song, ct); }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException) { return Lyrics.None; } // offline now is not "no lyrics" forever
        if (!result.IsEmpty) lock (_cache) _cache[song.Id] = result;
        return result;
    }

    /// <summary>"Wrong lyrics?": look again with words the person typed.</summary>
    public async Task<Lyrics> Search(Song song, string query, CancellationToken ct = default)
    {
        var found = ToLyrics(PickBest(await LrclibSearch(new() { ["q"] = query }, ct), song.DurationSec, strictDuration: false)) ?? Lyrics.None;
        if (!found.IsEmpty) lock (_cache) _cache[song.Id] = found;
        return found;
    }

    private async Task<Lyrics> Find(Song song, CancellationToken ct)
    {
        var title = CleanTitle(song.Title);
        var artists = song.Artist.Split([',', '&'], StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries);
        Lyrics? plain = null;
        Lyrics? Keep(Lyrics? l)
        {
            if (l == null || l.IsEmpty) return null;
            if (l.Synced) return l;
            plain ??= l;
            return null;
        }

        if (Keep(await LrclibGet(title, artists.FirstOrDefault() ?? "", song.DurationSec, ct)) is { } exact) return exact;
        var queries = artists.Select(a => new Dictionary<string, string> { ["track_name"] = title, ["artist_name"] = a })
            .Append(new() { ["q"] = title });
        foreach (var q in queries)
            if (Keep(ToLyrics(PickBest(await LrclibSearch(q, ct), song.DurationSec, strictDuration: true))) is { } found) return found;
        return plain ?? Lyrics.None;
    }

    private async Task<Lyrics?> LrclibGet(string title, string artist, int durationSec, CancellationToken ct)
    {
        var p = new Dictionary<string, string> { ["track_name"] = title, ["artist_name"] = artist };
        if (durationSec > 0) p["duration"] = durationSec.ToString();
        using var res = await http.GetAsync("https://lrclib.net/api/get?" + Query(p), ct);
        return res.IsSuccessStatusCode ? ToLyrics(await res.Content.ReadFromJsonAsync<LrcLibRecord>(ct)) : null;
    }

    private async Task<List<LrcLibRecord>> LrclibSearch(Dictionary<string, string> p, CancellationToken ct)
    {
        using var res = await http.GetAsync("https://lrclib.net/api/search?" + Query(p), ct);
        return res.IsSuccessStatusCode ? await res.Content.ReadFromJsonAsync<List<LrcLibRecord>>(ct) ?? [] : [];
    }

    private static string Query(Dictionary<string, string> p) =>
        string.Join("&", p.Select(kv => kv.Key + "=" + Uri.EscapeDataString(kv.Value)));

    private static Lyrics? ToLyrics(LrcLibRecord? r)
    {
        if (r == null) return null;
        if (!string.IsNullOrWhiteSpace(r.SyncedLyrics) && ParseLrc(r.SyncedLyrics) is { Count: > 0 } lines)
            return new Lyrics(lines, true, "LRCLIB");
        if (!string.IsNullOrWhiteSpace(r.PlainLyrics)) return new Lyrics(PlainLines(r.PlainLyrics), false, "LRCLIB");
        return null;
    }

    [GeneratedRegex(@"\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]")] private static partial Regex Timestamp();
    [GeneratedRegex(@"\[offset:\s*([+-]?\d+)\s*\]", RegexOptions.IgnoreCase)] private static partial Regex Offset();
    [GeneratedRegex(@"\([^)]*\)|\[[^\]]*\]")] private static partial Regex Brackets();
    [GeneratedRegex(@"\s(feat|ft)\.?\s.*$", RegexOptions.IgnoreCase)] private static partial Regex Featuring();

    /// <summary>`[00:12.34] words` → (12340, "words"), to the millisecond; handles a line sung twice and the [offset:] tag.</summary>
    public static List<LyricLine> ParseLrc(string raw)
    {
        var offsetMs = Offset().Match(raw) is { Success: true } o ? long.Parse(o.Groups[1].Value) : 0L;
        var lines = new List<LyricLine>();
        foreach (var line in raw.Split('\n'))
        {
            var stamps = Timestamp().Matches(line);
            if (stamps.Count == 0) continue;
            var last = stamps[^1];
            var text = line[(last.Index + last.Length)..].Trim();
            if (text.Length == 0) continue;
            foreach (Match m in stamps)
            {
                var frac = m.Groups[3].Value;
                var fracMs = frac.Length switch { 0 => 0L, 1 => long.Parse(frac) * 100, 2 => long.Parse(frac) * 10, _ => long.Parse(frac) };
                var at = long.Parse(m.Groups[1].Value) * 60_000 + long.Parse(m.Groups[2].Value) * 1_000 + fracMs - offsetMs; // a positive offset means earlier
                lines.Add(new LyricLine(Math.Max(0, at), text));
            }
        }
        return [.. lines.OrderBy(l => l.AtMs)];
    }

    public static List<LyricLine> PlainLines(string text) =>
        [.. text.Split('\n').Select(l => l.Trim()).Where(l => l.Length > 0).Select(l => new LyricLine(0, l))];

    /// <summary>The title a lyrics site files a song under: asides in brackets go, and anything after " - " or " | ".</summary>
    public static string CleanTitle(string title)
    {
        var stripped = Brackets().Replace(title, "").Split([" - ", " | "], StringSplitOptions.None)[0];
        stripped = Featuring().Replace(stripped, "").Trim();
        return stripped.Length == 0 ? title.Trim() : stripped;
    }

    /// <summary>Synced over plain, then the closest duration; strict drops anything more than ten seconds off.</summary>
    public static LrcLibRecord? PickBest(IEnumerable<LrcLibRecord> records, int durationSec, bool strictDuration)
    {
        double Off(LrcLibRecord r) => durationSec <= 0 || r.Duration == null ? 0.0 : Math.Abs(r.Duration.Value - durationSec);
        return records
            .Where(r => !string.IsNullOrWhiteSpace(r.SyncedLyrics) || !string.IsNullOrWhiteSpace(r.PlainLyrics))
            .Where(r => !strictDuration || Off(r) <= 10.0)
            .OrderBy(r => string.IsNullOrWhiteSpace(r.SyncedLyrics)).ThenBy(Off)
            .FirstOrDefault();
    }
}
