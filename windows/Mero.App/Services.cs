using Mero.Core.Data;
using Mero.Core.Groups;
using Mero.Core.Music;
using Mero.Core.Playback;
using Mero.Core.Sync;

namespace Mero.App;

/// <summary>The app's few long-lived objects, built once at start (the phone's AppContainer).</summary>
public static class Services
{
    public static string DataDir { get; } = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Mero");

    public static Db Db { get; private set; } = null!;
    public static Library Library { get; private set; } = null!;
    public static InnerTubeClient Yt { get; private set; } = null!;
    public static LyricsRepository Lyrics { get; private set; } = null!;
    public static FileCovers Covers { get; private set; } = null!;
    public static PlayerEngine Player { get; private set; } = null!;
    public static GroupSync Groups { get; private set; } = null!;
    public static RadioService Radio { get; private set; } = null!;
    public static AudioCache Cache { get; private set; } = null!;
    public static MeroIdStore IdStore { get; private set; } = null!;
    public static IMeroIdApi IdApi { get; private set; } = null!;
    public static MeroId Id { get; private set; } = null!;
    public static SyncScheduler Syncer { get; private set; } = null!;
    /// <summary>Friends and Listen Along; made by the window, which owns the dispatcher its timers run on.</summary>
    public static FriendsService Friends { get; set; } = null!;
    /// <summary>The share site: MERO_SITE (a local copy) or meroapp.pages.dev.</summary>
    public static Uri Site => Environment.GetEnvironmentVariable("MERO_SITE") is { Length: > 0 } s ? new Uri(s) : HttpMeroIdApi.Site;
    public static string DeviceName => Environment.MachineName + " (Windows)";

    /// <summary>Raised on the UI thread after a local change to likes or playlists, so open screens redraw.</summary>
    public static event Action? LibraryChanged;
    public static void NotifyLibraryChanged(bool quiet = false)
    {
        // quiet: the change came from a sync, so it must not schedule another one
        if (quiet) { _quiet = true; try { LibraryChanged?.Invoke(); } finally { _quiet = false; } }
        else LibraryChanged?.Invoke();
    }

    private static bool _quiet;
    public static bool IsQuiet => _quiet;

    /// <summary>Title, artist and cover for songs known only by id (a friend added them to a group playlist).</summary>
    private static async Task<IReadOnlyList<Song>> ResolveSongs(IReadOnlyList<string> ids)
    {
        using var gate = new SemaphoreSlim(4);
        var found = await Task.WhenAll(ids.Select(async id =>
        {
            await gate.WaitAsync();
            try { return (await Yt.Radio(id)).Songs.FirstOrDefault(s => s.Id == id); }
            catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException) { return null; }
            finally { gate.Release(); }
        }));
        return found.Where(s => s != null).Select(s => s!).ToList();
    }

    private static Timer? _resumeTimer;

    /// <summary>Remembers the queue and spot so the next start picks up here. Only while a song is open: an idle player keeps the last save.</summary>
    public static void SaveResume()
    {
        try
        {
            if (Player.Current == null || Player.Status == PlayerStatus.Failed) return;
            if (ResumeState.Of(Player.Queue, (long)Player.Position.TotalMilliseconds) is { } s) Library.SetString(ResumeState.Key, s.ToJson());
        }
        catch (Exception e) when (e is Microsoft.Data.Sqlite.SqliteException or ObjectDisposedException or InvalidOperationException) { } // a save missed is the next one's job
    }

    public static void Start()
    {
        Directory.CreateDirectory(DataDir);
        Db = Db.Open(Path.Combine(DataDir, "library.db"));
        Library = new Library(Db);
        Yt = InnerTubeClient.Create();
        Lyrics = LyricsRepository.Create();
        Radio = new RadioService(Yt);
        Cache = new AudioCache(Path.Combine(DataDir, "cache"), StreamResolver.Create(Path.Combine(DataDir, "tools")), pinnedDirectory: Path.Combine(DataDir, "downloads"), localPath: id => LocalSongs.IsLocal(id) ? Library.SourcePath(id) : null);
        Player = new PlayerEngine(Cache, new PlayRecorder(Library));
        var roaming = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Mero");
        IdStore = new MeroIdStore(Path.Combine(roaming, "mero-id.json"), new DpapiBox());
        // MERO_SITE points a development build at a local copy of the site (wrangler pages dev).
        IdApi = Environment.GetEnvironmentVariable("MERO_SITE") is { Length: > 0 } site
            ? new HttpMeroIdApi(new HttpClient { BaseAddress = new Uri(site), Timeout = TimeSpan.FromSeconds(30) })
            : HttpMeroIdApi.Create();
        Covers = new FileCovers(Path.Combine(DataDir, "covers"));
        var state = new LibraryState(Library, Covers, () => IdStore.DeviceId);
        var sync = new LibrarySync(Library, IdApi, state, IdStore);
        Id = new MeroId(IdApi, IdStore, Library, sync, () => DeviceName);
        var groupSite = Environment.GetEnvironmentVariable("MERO_SITE") is { Length: > 0 } g ? new Uri(g) : null;
        Groups = new GroupSync(Library, HttpGroupApi.Create(groupSite), ResolveSongs, Covers.Save);
        Syncer = new SyncScheduler(sync);
        var gains = Library.GetString("eq_gains", "").Split(',', StringSplitOptions.RemoveEmptyEntries);
        var saved = gains.Length == 10 ? gains.Select(g => float.TryParse(g, out var v) ? v : 0f).ToList() : EqPresets.Presets.GetValueOrDefault(Library.GetString("eq_preset", "Flat"))?.Select(g => (float)g).ToList();
        if (ResumeState.FromJson(Library.GetString(ResumeState.Key, "")) is { } resume) Player.Restore(resume); // paused where it was, until play is pressed
        // A song that failed for lack of a connection starts again by itself when the connection is back.
        System.Net.NetworkInformation.NetworkChange.NetworkAvailabilityChanged += (_, e) =>
        {
            if (e.IsAvailable && Player.Status == PlayerStatus.Failed) _ = Player.RetryAsync();
        };
        _resumeTimer = new Timer(_ => SaveResume(), null, TimeSpan.FromSeconds(5), TimeSpan.FromSeconds(5));
        if (saved != null && Library.GetString("eq_on", "on") == "on") Player.SetEqualizer(saved, float.TryParse(Library.GetString("eq_preamp", "0"), out var pre) ? pre : 0f);
    }
}
