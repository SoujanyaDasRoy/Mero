using Microsoft.Data.Sqlite;

namespace Mero.Core.Data;

public sealed record Song(string Id, string Title, string Artist, string Album, int DurationSec, string? ThumbnailUrl);

public sealed record PlaylistRow(string Id, string Name, string? Description, long CreatedAt, string? CoverPath, string? GroupCode, long GroupSeq);

public sealed record PlaylistEntry(string PlaylistId, int Position, Song Song);

public sealed record SmartPlaylistRow(string Id, string Name, string Rule, int MinPlayCount, string ArtistFilter, long CreatedAt);

public sealed record PlayEvent(
    string TrackId, string ArtistKey, long StartedAtMs, long ListenedMs, long DurationMs,
    string Origin, bool Restarted, bool Finalized, string? Device = null);

public sealed record OutboxStep(string OpId, string PlaylistId, string Kind, string? Value);

public sealed record SyncRow(string Slot, string Kind, string Key, string Hash);

/// <summary>Everything the person has made: likes, playlists, plays, settings. Plain SQL over <see cref="Db"/>.</summary>
public sealed class Library(Db db)
{
    public Db Db { get; } = db;

    private const string SongCols = "id, title, artist, album, duration_sec, thumbnail_url";

    private static Song ReadSong(SqliteDataReader r, int o = 0) =>
        new(r.GetString(o), r.GetString(o + 1), r.GetString(o + 2), r.GetString(o + 3), r.GetInt32(o + 4),
            r.IsDBNull(o + 5) ? null : r.GetString(o + 5));

    // --- songs and likes ---

    /// <summary>Adds songs, or refreshes their text; likes and downloads already on them stay.</summary>
    public void SaveSongs(IEnumerable<Song> songs) => Db.Tx(() =>
    {
        foreach (var s in songs) Upsert(s);
    });

    private void Upsert(Song s) => Db.Exec(
        """
        INSERT INTO songs (id, title, artist, album, duration_sec, thumbnail_url) VALUES ($0, $1, $2, $3, $4, $5)
        ON CONFLICT(id) DO UPDATE SET title = $1, artist = $2, album = $3, duration_sec = $4, thumbnail_url = $5
        """, s.Id, s.Title, s.Artist, s.Album, s.DurationSec, s.ThumbnailUrl);

    /// <summary>Stores the song only if this library has never seen it (a song that arrived through sync).</summary>
    public void EnsureSong(Song s) => Db.Exec(
        "INSERT OR IGNORE INTO songs (id, title, artist, album, duration_sec, thumbnail_url) VALUES ($0, $1, $2, $3, $4, $5)",
        s.Id, s.Title, s.Artist, s.Album, s.DurationSec, s.ThumbnailUrl);

    /// <summary>Fills in a song that was only a placeholder; a song already known is left as it is.</summary>
    public void FillPlaceholder(Song s) => Db.Exec(
        "INSERT INTO songs (id, title, artist, album, duration_sec, thumbnail_url) VALUES ($0, $1, $2, $3, $4, $5) ON CONFLICT(id) DO UPDATE SET title = excluded.title, artist = excluded.artist, album = excluded.album, duration_sec = excluded.duration_sec, thumbnail_url = excluded.thumbnail_url WHERE songs.title = $6",
        s.Id, s.Title, s.Artist, s.Album, s.DurationSec, s.ThumbnailUrl, UnavailableSong);

    public Song? GetSong(string id) =>
        Db.Query($"SELECT {SongCols} FROM songs WHERE id = $0", r => ReadSong(r), id).FirstOrDefault();

    public bool ToggleLiked(Song song, long? now = null)
    {
        EnsureSong(song);
        var liked = Db.Scalar<long?>("SELECT liked_at FROM songs WHERE id = $0", song.Id) != null;
        SetLiked(song.Id, !liked, now ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        return !liked;
    }

    public void SetDownloaded(string id, bool on) =>
        Db.Exec("UPDATE songs SET downloaded_at = $1 WHERE id = $0", id, on ? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() : null);

    public bool IsLiked(string id) => Db.Scalar<long?>("SELECT liked_at FROM songs WHERE id = $0", id) != null;

    public void SetLiked(string id, bool liked, long? at) =>
        Db.Exec("UPDATE songs SET liked_at = $1 WHERE id = $0", id, liked ? at ?? 0 : null);

    public List<Song> Liked() => Db.Query($"SELECT {SongCols} FROM songs WHERE liked_at IS NOT NULL ORDER BY liked_at DESC", r => ReadSong(r));

    public List<(Song Song, long LikedAt)> LikedNow() =>
        Db.Query($"SELECT {SongCols}, liked_at FROM songs WHERE liked_at IS NOT NULL", r => (ReadSong(r), r.GetInt64(6)));

    public List<Song> AllSongs() => Db.Query($"SELECT {SongCols} FROM songs ORDER BY title COLLATE NOCASE", r => ReadSong(r));

    public List<Song> DownloadedNow() =>
        Db.Query($"SELECT {SongCols} FROM songs WHERE downloaded_at IS NOT NULL", r => ReadSong(r));

    // --- On this PC ---

    /// <summary>Adds (or refreshes) a file on this computer as a song; returns it.</summary>
    public Song AddLocal(string path, string title, string artist, string album, int durationSec)
    {
        var song = new Song(LocalSongs.IdFor(path), title, artist, album, durationSec, null);
        Db.Tx(() =>
        {
            Upsert(song);
            Db.Exec("UPDATE songs SET source_path = $1 WHERE id = $0", song.Id, Path.GetFullPath(path));
        });
        return song;
    }

    public string? SourcePath(string id) => Db.Scalar<string>("SELECT source_path FROM songs WHERE id = $0", id);

    public List<Song> LocalNow() =>
        Db.Query($"SELECT {SongCols} FROM songs WHERE source_path IS NOT NULL ORDER BY title COLLATE NOCASE", r => ReadSong(r));

    /// <summary>Forgets a local file (the file itself is never touched).</summary>
    public void RemoveLocal(string id) => Db.Tx(() =>
    {
        Db.Exec("DELETE FROM playlist_songs WHERE song_id = $0", id);
        Db.Exec("DELETE FROM songs WHERE id = $0 AND source_path IS NOT NULL", id);
    });

    // --- playlists ---

    public string CreatePlaylist(string name, long? now = null)
    {
        // Random as well as timed: two devices making a playlist in the same millisecond must not clash.
        var t = now ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var id = "pl-" + Base36(t) + "-" + Guid.NewGuid().ToString("N")[..6];
        Db.Exec("INSERT INTO playlists (id, name, created_at) VALUES ($0, $1, $2)", id, name.Trim(), t);
        return id;
    }

    private static string Base36(long n)
    {
        const string digits = "0123456789abcdefghijklmnopqrstuvwxyz";
        if (n == 0) return "0";
        var s = "";
        for (; n > 0; n /= 36) s = digits[(int)(n % 36)] + s;
        return s;
    }

    public void RenamePlaylist(string id, string name)
    {
        name = name.Trim();
        Db.Exec("UPDATE playlists SET name = $1 WHERE id = $0", id, name);
        QueueIfGroup(id, "rename", name.Length > 80 ? name[..80] : name);
    }

    public void DeletePlaylist(string id) => Db.Tx(() =>
    {
        Db.Exec("DELETE FROM playlist_songs WHERE playlist_id = $0", id);
        Db.Exec("DELETE FROM playlists WHERE id = $0", id);
    });

    public void SetPlaylistDescription(string id, string? text) =>
        Db.Exec("UPDATE playlists SET description = $1 WHERE id = $0", id, string.IsNullOrWhiteSpace(text) ? null : text.Trim());

    public void SetPlaylistCover(string id, string? path) => Db.Exec("UPDATE playlists SET cover_path = $1 WHERE id = $0", id, path);

    public PlaylistRow? GetPlaylist(string id) => Db.Query("SELECT id, name, description, created_at, cover_path, group_code, group_seq FROM playlists WHERE id = $0", ReadPlaylist, id).FirstOrDefault();

    public List<PlaylistRow> Playlists() => Db.Query("SELECT id, name, description, created_at, cover_path, group_code, group_seq FROM playlists ORDER BY created_at", ReadPlaylist);

    private static PlaylistRow ReadPlaylist(SqliteDataReader r) =>
        new(r.GetString(0), r.GetString(1), r.IsDBNull(2) ? null : r.GetString(2), r.GetInt64(3),
            r.IsDBNull(4) ? null : r.GetString(4), r.IsDBNull(5) ? null : r.GetString(5), r.GetInt64(6));

    /// <summary>Appends to the end. False, and nothing changed, when the song is already in the playlist.</summary>
    public bool AddToPlaylist(string playlistId, Song song)
    {
        if (Db.Scalar<long>("SELECT COUNT(*) FROM playlist_songs WHERE playlist_id = $0 AND song_id = $1", playlistId, song.Id) > 0) return false;
        EnsureSong(song);
        var next = Db.Scalar<long?>("SELECT MAX(position) + 1 FROM playlist_songs WHERE playlist_id = $0", playlistId) ?? 0;
        Db.Exec("INSERT INTO playlist_songs (playlist_id, song_id, position) VALUES ($0, $1, $2)", playlistId, song.Id, next);
        QueueIfGroup(playlistId, "add", song.Id);
        return true;
    }

    /// <summary>A person removing a song: in a group playlist this also goes to the group.</summary>
    public void RemoveFromPlaylist(string playlistId, string songId)
    {
        DeletePlaylistSong(playlistId, songId);
        QueueIfGroup(playlistId, "remove", songId);
    }

    /// <summary>Removes without telling any group: for changes that came from sync.</summary>
    public void DeletePlaylistSong(string playlistId, string songId) =>
        Db.Exec("DELETE FROM playlist_songs WHERE playlist_id = $0 AND song_id = $1", playlistId, songId);

    public List<Song> PlaylistSongs(string playlistId) =>
        Db.Query("SELECT s.id, s.title, s.artist, s.album, s.duration_sec, s.thumbnail_url FROM playlist_songs ps JOIN songs s ON s.id = ps.song_id WHERE ps.playlist_id = $0 ORDER BY ps.position",
            r => ReadSong(r), playlistId);

    public List<PlaylistEntry> PlaylistEntriesNow() =>
        Db.Query("SELECT ps.playlist_id, ps.position, s.id, s.title, s.artist, s.album, s.duration_sec, s.thumbnail_url FROM playlist_songs ps JOIN songs s ON s.id = ps.song_id",
            r => new PlaylistEntry(r.GetString(0), r.GetInt32(1), ReadSong(r, 2)));

    public void PutPlaylistSong(string playlistId, string songId, int position) =>
        Db.Exec("INSERT OR REPLACE INTO playlist_songs (playlist_id, song_id, position) VALUES ($0, $1, $2)", playlistId, songId, position);

    public void PutPlaylist(PlaylistRow p) => Db.Exec(
        "INSERT OR REPLACE INTO playlists (id, name, description, created_at, cover_path, group_code, group_seq) VALUES ($0, $1, $2, $3, $4, $5, $6)",
        p.Id, p.Name, p.Description, p.CreatedAt, p.CoverPath, p.GroupCode, p.GroupSeq);

    // --- group playlists ---

    private void QueueIfGroup(string playlistId, string kind, string? value)
    {
        if (Db.Scalar<string>("SELECT group_code FROM playlists WHERE id = $0", playlistId) == null) return;
        Db.Exec("INSERT INTO group_outbox (op_id, playlist_id, kind, value, created_at) VALUES ($0, $1, $2, $3, $4)",
            Guid.NewGuid().ToString(), playlistId, kind, value, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
    }

    public List<PlaylistRow> GroupPlaylists() =>
        Db.Query("SELECT id, name, description, created_at, cover_path, group_code, group_seq FROM playlists WHERE group_code IS NOT NULL ORDER BY created_at", ReadPlaylist);

    public PlaylistRow? PlaylistByGroup(string code) =>
        Db.Query("SELECT id, name, description, created_at, cover_path, group_code, group_seq FROM playlists WHERE group_code = $0", ReadPlaylist, code).FirstOrDefault();

    public List<string> PlaylistSongIds(string playlistId) =>
        Db.Query("SELECT song_id FROM playlist_songs WHERE playlist_id = $0 ORDER BY position", r => r.GetString(0), playlistId);

    public List<OutboxStep> Outbox(string playlistId) =>
        Db.Query("SELECT op_id, playlist_id, kind, value FROM group_outbox WHERE playlist_id = $0 ORDER BY seq",
            r => new OutboxStep(r.GetString(0), r.GetString(1), r.GetString(2), r.IsDBNull(3) ? null : r.GetString(3)), playlistId);

    public void QueueStep(string playlistId, string kind, string? value) => QueueIfGroup(playlistId, kind, value);

    public void DeleteOutbox(IEnumerable<string> opIds) => Db.Tx(() =>
    {
        foreach (var id in opIds) Db.Exec("DELETE FROM group_outbox WHERE op_id = $0", id);
    });

    public void DeleteOutboxOf(string playlistId) => Db.Exec("DELETE FROM group_outbox WHERE playlist_id = $0", playlistId);

    public void SetGroup(string playlistId, string? code, long seq) =>
        Db.Exec("UPDATE playlists SET group_code = $1, group_seq = $2 WHERE id = $0", playlistId, code, seq);

    /// <summary>Does the song need details fetched: unknown here, or only a placeholder.</summary>
    public bool SongNeedsDetails(string id) => GetSong(id) is not { } s || s.Title == UnavailableSong;

    public const string UnavailableSong = "Unavailable song";

    /// <summary>Writes a merged group playlist in one go: its songs in order, newest name, group code and position in the log.</summary>
    public void ApplyGroupState(string playlistId, IReadOnlyList<string> songIds, string? name, string code, long seq) => Db.Tx(() =>
    {
        foreach (var id in songIds)
            Db.Exec("INSERT OR IGNORE INTO songs (id, title, artist, album, duration_sec) VALUES ($0, $1, '', '', 0)", id, UnavailableSong);
        Db.Exec("DELETE FROM playlist_songs WHERE playlist_id = $0", playlistId);
        for (var i = 0; i < songIds.Count; i++)
            Db.Exec("INSERT INTO playlist_songs (playlist_id, song_id, position) VALUES ($0, $1, $2)", playlistId, songIds[i], i);
        if (name != null) Db.Exec("UPDATE playlists SET name = $1 WHERE id = $0", playlistId, name);
        Db.Exec("UPDATE playlists SET group_code = $1, group_seq = $2 WHERE id = $0", playlistId, code, seq);
    });

    // --- smart playlists ---

    public List<SmartPlaylistRow> SmartPlaylists() =>
        Db.Query("SELECT id, name, rule, min_play_count, artist_filter, created_at FROM smart_playlists",
            r => new SmartPlaylistRow(r.GetString(0), r.GetString(1), r.GetString(2), r.GetInt32(3), r.GetString(4), r.GetInt64(5)));

    public void PutSmartPlaylist(SmartPlaylistRow s) => Db.Exec(
        "INSERT OR REPLACE INTO smart_playlists (id, name, rule, min_play_count, artist_filter, created_at) VALUES ($0, $1, $2, $3, $4, $5)",
        s.Id, s.Name, s.Rule, s.MinPlayCount, s.ArtistFilter, s.CreatedAt);

    public void DeleteSmartPlaylist(string id) => Db.Exec("DELETE FROM smart_playlists WHERE id = $0", id);

    // --- plays ---

    /// <summary>One row per song with its finished plays from every device: times started, and when last.</summary>
    private List<(Song Song, int Plays, long Last, bool Liked, bool Downloaded)> Stats() => Db.Query(
        $"""
        SELECT s.id, s.title, s.artist, s.album, s.duration_sec, s.thumbnail_url, COALESCE(p.c, 0), COALESCE(p.last, 0), s.liked_at IS NOT NULL, s.downloaded_at IS NOT NULL
        FROM songs s LEFT JOIN (SELECT track_id, COUNT(*) c, MAX(started_at_ms) last FROM play_events WHERE finalized = 1 GROUP BY track_id) p ON p.track_id = s.id
        """, r => (ReadSong(r), r.GetInt32(6), r.GetInt64(7), r.GetInt32(8) != 0, r.GetInt32(9) != 0));

    public List<Song> MostPlayed(int limit = 50) =>
        Stats().Where(x => x.Plays > 0).OrderByDescending(x => x.Plays).ThenByDescending(x => x.Last).Take(limit).Select(x => x.Song).ToList();

    public List<Song> RecentlyPlayed(int limit = 50) =>
        Stats().Where(x => x.Plays > 0).OrderByDescending(x => x.Last).Take(limit).Select(x => x.Song).ToList();

    /// <summary>The songs a smart playlist currently holds (the phone's rules: most, recent, liked, downloads, custom).</summary>
    public List<Song> SmartSongs(SmartPlaylistRow rule)
    {
        var all = Stats();
        var hits = rule.Rule switch
        {
            "most" => all.Where(x => x.Plays > 0).OrderByDescending(x => x.Plays).ThenByDescending(x => x.Last),
            "recent" => all.Where(x => x.Plays > 0).OrderByDescending(x => x.Last),
            "liked" => all.Where(x => x.Liked).OrderByDescending(x => x.Last),
            "downloads" => all.Where(x => x.Downloaded).OrderByDescending(x => x.Last),
            _ => all.Where(x => (rule.MinPlayCount == 0 || x.Plays >= rule.MinPlayCount)
                    && (rule.ArtistFilter.Length == 0 || x.Song.Artist.Contains(rule.ArtistFilter, StringComparison.OrdinalIgnoreCase)))
                .OrderByDescending(x => x.Last),
        };
        return hits.Select(x => x.Song).ToList();
    }

    public void InsertPlayEvent(PlayEvent e) => InsertPlayEvents([e]);

    public void InsertPlayEvents(IEnumerable<PlayEvent> events) => Db.Tx(() =>
    {
        foreach (var e in events)
        {
            Db.Exec(
                "INSERT INTO play_events (track_id, artist_key, started_at_ms, listened_ms, duration_ms, origin, restarted, finalized, device) VALUES ($0, $1, $2, $3, $4, $5, $6, $7, $8)",
                e.TrackId, e.ArtistKey, e.StartedAtMs, e.ListenedMs, e.DurationMs, e.Origin, e.Restarted ? 1 : 0, e.Finalized ? 1 : 0, e.Device);
        }
    });

    private static PlayEvent ReadPlay(SqliteDataReader r) =>
        new(r.GetString(0), r.GetString(1), r.GetInt64(2), r.GetInt64(3), r.GetInt64(4), r.GetString(5), r.GetInt32(6) != 0, r.GetInt32(7) != 0,
            r.IsDBNull(8) ? null : r.GetString(8));

    private const string PlayCols = "track_id, artist_key, started_at_ms, listened_ms, duration_ms, origin, restarted, finalized, device";

    public List<PlayEvent> OwnPlayEventsSince(long fromMs) =>
        Db.Query($"SELECT {PlayCols} FROM play_events WHERE device IS NULL AND finalized = 1 AND started_at_ms >= $0", ReadPlay, fromMs);

    /// <summary>Every finished play from every device, the material for taste.</summary>
    public List<PlayEvent> AllPlayEventsSince(long fromMs) =>
        Db.Query($"SELECT {PlayCols} FROM play_events WHERE finalized = 1 AND started_at_ms >= $0", ReadPlay, fromMs);

    public Song? SongById(string id) => GetSong(id);

    public List<PlayEvent> LastPlayEvents(int n) =>
        Db.Query($"SELECT {PlayCols} FROM play_events ORDER BY started_at_ms DESC LIMIT $0", ReadPlay, n);

    public void DeleteDevicePlays(string device, long fromMs, long toMs) =>
        Db.Exec("DELETE FROM play_events WHERE device = $0 AND started_at_ms >= $1 AND started_at_ms < $2", device, fromMs, toMs);

    // --- sync baseline ---

    public List<SyncRow> SyncState() =>
        Db.Query("SELECT slot, kind, key, hash FROM sync_state", r => new SyncRow(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3)));

    public void PutSyncState(IEnumerable<SyncRow> rows) => Db.Tx(() =>
    {
        foreach (var r in rows) Db.Exec("INSERT OR REPLACE INTO sync_state (slot, kind, key, hash) VALUES ($0, $1, $2, $3)", r.Slot, r.Kind, r.Key, r.Hash);
    });

    public void ClearSyncState() => Db.Exec("DELETE FROM sync_state");

    // --- settings: a value is the typed JSON the sync format uses, {"t":"s","v":"peach"} ---

    public string? GetPrefJson(string key) => Db.Scalar<string>("SELECT json FROM settings WHERE key = $0", key);

    public void PutPrefJson(string key, string? json)
    {
        if (json == null) Db.Exec("DELETE FROM settings WHERE key = $0", key);
        else Db.Exec("INSERT OR REPLACE INTO settings (key, json) VALUES ($0, $1)", key, json);
    }

    public void SetString(string key, string value) =>
        PutPrefJson(key, Json.Text(new System.Text.Json.Nodes.JsonObject { ["t"] = "s", ["v"] = value }));

    public string GetString(string key, string fallback)
    {
        var json = GetPrefJson(key);
        return json == null ? fallback : System.Text.Json.Nodes.JsonNode.Parse(json)?["v"]?.GetValue<string>() ?? fallback;
    }
}
