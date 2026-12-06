using System.Text.Json.Nodes;
using Mero.Core.Crypto;
using Mero.Core.Data;

namespace Mero.Core.Sync;

/// <summary>Playlist cover pictures on disk: what sync can read for upload and write on arrival.</summary>
public interface ICoverStore
{
    /// <summary>The cover at <paramref name="path"/> as a small JPEG (under ~190 KB), or null.</summary>
    byte[]? ForUpload(string? path);
    string? Save(string playlistId, byte[] jpeg);
    void Delete(string playlistId);
}

/// <summary>
/// Reads the library as sync items, and writes items that came from other devices back into it.
/// Same kinds, keys and values as the phone (docs/sync-format.md §3).
/// </summary>
public sealed class LibraryState(Library library, ICoverStore covers, Func<string> deviceId)
{
    public static readonly string[] SyncedPrefs = ["accent", "theme_mode", "display_name", "lyrics_scale"];
    public const int PlaysWindowDays = 180;
    private const long DayMs = 86_400_000;

    public List<SyncItem> Snapshot(long? nowMs = null)
    {
        var now = nowMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var items = new List<SyncItem>();
        foreach (var (s, at) in library.LikedNow().Where(l => !LocalSongs.IsLocal(l.Song.Id)))
        {
            var o = SongJson(s);
            o["at"] = at;
            items.Add(new("like", s.Id, Json.Text(o)));
        }
        foreach (var s in library.DownloadedNow().Where(s => !LocalSongs.IsLocal(s.Id))) items.Add(new("dl", s.Id, Json.Text(SongJson(s))));
        var playlists = library.Playlists();
        foreach (var p in playlists)
        {
            items.Add(new("pl.meta", p.Id, Json.Text(new JsonObject
            {
                ["name"] = p.Name, ["desc"] = p.Description, ["created"] = p.CreatedAt, ["group"] = p.GroupCode,
            })));
            if (covers.ForUpload(p.CoverPath) is { } jpeg)
                items.Add(new("pl.cover", p.Id, Json.Text(new JsonObject { ["jpeg"] = SyncCrypto.B64(jpeg) })));
        }
        var grouped = playlists.Where(p => p.GroupCode != null).Select(p => p.Id).ToHashSet();
        foreach (var e in library.PlaylistEntriesNow().Where(e => !grouped.Contains(e.PlaylistId) && !LocalSongs.IsLocal(e.Song.Id)))
        {
            var o = SongJson(e.Song);
            o["pos"] = e.Position;
            items.Add(new("pl.song", e.PlaylistId + "\n" + e.Song.Id, Json.Text(o)));
        }
        foreach (var s in library.SmartPlaylists())
        {
            items.Add(new("smart", s.Id, Json.Text(new JsonObject
            {
                ["name"] = s.Name, ["rule"] = s.Rule, ["min"] = s.MinPlayCount, ["artist"] = s.ArtistFilter, ["created"] = s.CreatedAt,
            })));
        }
        var me = deviceId();
        var days = library.OwnPlayEventsSince(now - PlaysWindowDays * DayMs).GroupBy(e => e.StartedAtMs / DayMs);
        foreach (var day in days)
        {
            var rows = new JsonArray();
            foreach (var e in day.OrderBy(e => e.StartedAtMs))
                rows.Add(new JsonArray(e.TrackId, e.ArtistKey, e.StartedAtMs, e.ListenedMs, e.DurationMs, e.Origin, e.Restarted));
            items.Add(new("plays", me + "\n" + day.Key, Json.Text(rows)));
        }
        foreach (var k in SyncedPrefs)
            if (library.GetPrefJson(k) is { } json) items.Add(new("pref", k, Json.Text(JsonNode.Parse(json))));
        return items;
    }

    /// <summary>True if this device keeps the item in its own snapshot; false for things only other devices own.</summary>
    public bool IsOwn(SyncItem item) => item.Kind != "plays" || item.Key.StartsWith(deviceId() + "\n", StringComparison.Ordinal);

    /// <summary>Writes an item from another device into this library.</summary>
    public void Apply(SyncItem item)
    {
        var v = item.Value is { } text && !text.StartsWith('[') ? JsonNode.Parse(text)?.AsObject() : null;
        switch (item.Kind)
        {
            case "like":
                if (v == null) library.SetLiked(item.Key, false, null);
                else
                {
                    EnsureSong(item.Key, v);
                    var at = v["at"]?.GetValue<long>() ?? 0;
                    library.SetLiked(item.Key, true, at > 0 ? at : DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
                }
                break;
            case "pl.meta":
                if (v == null)
                {
                    covers.Delete(item.Key);
                    library.DeletePlaylist(item.Key);
                }
                else
                {
                    var old = library.GetPlaylist(item.Key);
                    var group = v["group"]?.GetValue<string>() is { Length: > 0 } g ? g : null;
                    library.PutPlaylist(new PlaylistRow(
                        item.Key, v["name"]!.GetValue<string>(), v["desc"]?.GetValue<string>(),
                        v["created"]?.GetValue<long>() ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), old?.CoverPath, group,
                        // A group new to this device starts from the beginning of the group's log.
                        old != null && old.GroupCode == group ? old.GroupSeq : 0));
                }
                break;
            case "pl.song":
                var parts = item.Key.Split('\n', 2);
                if (v == null) library.DeletePlaylistSong(parts[0], parts.ElementAtOrDefault(1) ?? "");
                else
                {
                    EnsureSong(parts[1], v);
                    library.PutPlaylistSong(parts[0], parts[1], v["pos"]?.GetValue<int>() ?? 0);
                }
                break;
            case "pl.cover":
                if (v == null)
                {
                    covers.Delete(item.Key);
                    library.SetPlaylistCover(item.Key, null);
                }
                else if (covers.Save(item.Key, SyncCrypto.UnB64(v["jpeg"]!.GetValue<string>())) is { } path)
                    library.SetPlaylistCover(item.Key, path);
                break;
            case "smart":
                if (v == null) library.DeleteSmartPlaylist(item.Key);
                else
                    library.PutSmartPlaylist(new SmartPlaylistRow(
                        item.Key, v["name"]!.GetValue<string>(), v["rule"]!.GetValue<string>(), v["min"]?.GetValue<int>() ?? 0,
                        v["artist"]?.GetValue<string>() ?? "", v["created"]?.GetValue<long>() ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
                break;
            case "plays":
                ApplyPlays(item);
                break;
            case "dl":
                break; // ponytail: a download chosen on another device is listed, fetched only by an explicit click (phase 7)
            case "pref":
                library.PutPrefJson(item.Key, item.Value);
                break;
        }
    }

    private void ApplyPlays(SyncItem item)
    {
        var parts = item.Key.Split('\n', 2);
        if (parts.Length < 2 || !long.TryParse(parts[1], out var day) || parts[0] == deviceId()) return;
        library.DeleteDevicePlays(parts[0], day * DayMs, (day + 1) * DayMs);
        if (item.Value is not { } text || JsonNode.Parse(text) is not JsonArray rows) return;
        library.InsertPlayEvents(rows.Select(r => r!.AsArray()).Select(r => new PlayEvent(
            r[0]!.GetValue<string>(), r[1]!.GetValue<string>(), r[2]!.GetValue<long>(), r[3]!.GetValue<long>(),
            r[4]!.GetValue<long>(), r[5]!.GetValue<string>(), r[6]!.GetValue<bool>(), true, parts[0])));
    }

    private void EnsureSong(string id, JsonObject v) => library.EnsureSong(new Song(
        id, v["t"]?.GetValue<string>() ?? "", v["a"]?.GetValue<string>() ?? "", v["al"]?.GetValue<string>() ?? "",
        v["d"]?.GetValue<int>() ?? 0, v["th"]?.GetValue<string>() is { Length: > 0 } th ? th : null));

    private static JsonObject SongJson(Song s) => new()
    {
        ["t"] = s.Title, ["a"] = s.Artist, ["al"] = s.Album, ["d"] = s.DurationSec, ["th"] = s.ThumbnailUrl,
    };
}
