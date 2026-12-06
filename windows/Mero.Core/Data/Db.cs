using Microsoft.Data.Sqlite;

namespace Mero.Core.Data;

/// <summary>One SQLite connection behind a lock: this app's data is small and every call is quick.</summary>
public sealed class Db : IDisposable
{
    private readonly SqliteConnection _c;
    private readonly object _gate = new();

    private Db(string connectionString)
    {
        _c = new SqliteConnection(connectionString);
        _c.Open();
        Migrate();
    }

    public static Db Open(string path)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(path))!);
        return new Db($"Data Source={path};Pooling=False");
    }

    public static Db InMemory() => new("Data Source=:memory:");

    public void Dispose() => _c.Dispose();

    /// <summary>Statements run in order; each version only adds, so an update never loses what was there.</summary>
    private static readonly string[] Migrations =
    [
        """
        CREATE TABLE songs (
            id TEXT PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL,
            duration_sec INTEGER NOT NULL, thumbnail_url TEXT, liked_at INTEGER, downloaded_at INTEGER);
        CREATE TABLE playlists (
            id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT, created_at INTEGER NOT NULL,
            cover_path TEXT, group_code TEXT, group_seq INTEGER NOT NULL DEFAULT 0);
        CREATE TABLE playlist_songs (
            playlist_id TEXT NOT NULL, song_id TEXT NOT NULL, position INTEGER NOT NULL,
            PRIMARY KEY (playlist_id, song_id));
        CREATE TABLE smart_playlists (
            id TEXT PRIMARY KEY, name TEXT NOT NULL, rule TEXT NOT NULL, min_play_count INTEGER NOT NULL,
            artist_filter TEXT NOT NULL, created_at INTEGER NOT NULL);
        CREATE TABLE play_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT, track_id TEXT NOT NULL, artist_key TEXT NOT NULL,
            started_at_ms INTEGER NOT NULL, listened_ms INTEGER NOT NULL, duration_ms INTEGER NOT NULL,
            origin TEXT NOT NULL, restarted INTEGER NOT NULL, finalized INTEGER NOT NULL, device TEXT);
        CREATE INDEX play_events_started ON play_events (started_at_ms);
        CREATE TABLE sync_state (slot TEXT PRIMARY KEY, kind TEXT NOT NULL, key TEXT NOT NULL, hash TEXT NOT NULL);
        CREATE TABLE settings (key TEXT PRIMARY KEY, json TEXT NOT NULL);
        """,
        // 2: edits to group playlists wait here until the share site accepts them
        """
        CREATE TABLE group_outbox (
            seq INTEGER PRIMARY KEY AUTOINCREMENT, op_id TEXT NOT NULL UNIQUE, playlist_id TEXT NOT NULL,
            kind TEXT NOT NULL, value TEXT, created_at INTEGER NOT NULL);
        """,
        // 3: songs played from a file on this computer ("On this PC")
        "ALTER TABLE songs ADD COLUMN source_path TEXT;",
    ];

    private void Migrate()
    {
        var version = Scalar<long>("PRAGMA user_version");
        for (var v = (int)version; v < Migrations.Length; v++)
        {
            Tx(() => { Exec(Migrations[v]); Exec($"PRAGMA user_version = {v + 1}"); });
        }
    }

    public int Exec(string sql, params object?[] args)
    {
        lock (_gate)
        {
            using var cmd = Command(sql, args);
            return cmd.ExecuteNonQuery();
        }
    }

    public List<T> Query<T>(string sql, Func<SqliteDataReader, T> map, params object?[] args)
    {
        lock (_gate)
        {
            using var cmd = Command(sql, args);
            using var r = cmd.ExecuteReader();
            var rows = new List<T>();
            while (r.Read()) rows.Add(map(r));
            return rows;
        }
    }

    public T? Scalar<T>(string sql, params object?[] args)
    {
        lock (_gate)
        {
            using var cmd = Command(sql, args);
            var o = cmd.ExecuteScalar();
            return o is null or DBNull ? default : (T)Convert.ChangeType(o, Nullable.GetUnderlyingType(typeof(T)) ?? typeof(T));
        }
    }

    private bool _inTx;

    /// <summary>All or nothing. Nested calls join the outer transaction.</summary>
    public void Tx(Action body)
    {
        lock (_gate)
        {
            if (_inTx) { body(); return; }
            using var tx = _c.BeginTransaction();
            _inTx = true;
            try { body(); tx.Commit(); }
            finally { _inTx = false; }
        }
    }

    private SqliteCommand Command(string sql, object?[] args)
    {
        var cmd = _c.CreateCommand();
        cmd.CommandText = sql;
        for (var i = 0; i < args.Length; i++) cmd.Parameters.AddWithValue("$" + i, args[i] ?? DBNull.Value);
        return cmd;
    }
}
