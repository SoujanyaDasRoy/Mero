using System.Text.Json;
using System.Text.Json.Nodes;
using Mero.Core.Data;

namespace Mero.Core.Playback;

/// <summary>
/// What was playing when Mero closed: the queue, the song and how far into it. Songs travel whole, because a song
/// from search may never have been saved in the library. Stored as one setting; never a stream URL (spec §6).
/// </summary>
public sealed record ResumeState(IReadOnlyList<Song> Items, int Index, long PositionMs)
{
    public const string Key = "resume";
    public const int MaxItems = 200;

    /// <summary>The queue around the current song, trimmed to <see cref="MaxItems"/>; null when nothing is queued.</summary>
    public static ResumeState? Of(PlayQueue queue, long positionMs)
    {
        if (queue.Current == null) return null;
        var items = queue.Items;
        var from = Math.Max(0, Math.Min(queue.Index - MaxItems / 4, items.Count - MaxItems));
        var take = items.Skip(from).Take(MaxItems).ToList();
        return new ResumeState(take, queue.Index - from, Math.Max(0, positionMs));
    }

    public string ToJson() => new JsonObject
    {
        ["i"] = Index, ["p"] = PositionMs,
        ["s"] = new JsonArray(Items.Select(s => (JsonNode)new JsonArray(s.Id, s.Title, s.Artist, s.Album, s.DurationSec, s.ThumbnailUrl)).ToArray()),
    }.ToJsonString();

    /// <summary>Null for anything unreadable or empty: a damaged setting is simply no resume.</summary>
    public static ResumeState? FromJson(string? json)
    {
        if (string.IsNullOrEmpty(json)) return null;
        try
        {
            if (JsonNode.Parse(json) is not JsonObject o || o["s"] is not JsonArray rows) return null;
            var songs = rows.Select(r => r!.AsArray()).Select(r => new Song(
                r[0]!.GetValue<string>(), r[1]!.GetValue<string>(), r[2]!.GetValue<string>(), r[3]!.GetValue<string>(),
                r[4]!.GetValue<int>(), r[5]?.GetValue<string>())).ToList();
            var index = o["i"]!.GetValue<int>();
            return songs.Count == 0 || index < 0 || index >= songs.Count ? null : new ResumeState(songs, index, Math.Max(0, o["p"]!.GetValue<long>()));
        }
        catch (Exception e) when (e is JsonException or InvalidOperationException or FormatException or NullReferenceException or ArgumentOutOfRangeException) { return null; }
    }
}
