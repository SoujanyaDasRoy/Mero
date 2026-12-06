using Mero.Core.Data;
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
    public static PlayerEngine Player { get; private set; } = null!;
    public static MeroIdStore IdStore { get; private set; } = null!;
    public static IMeroIdApi IdApi { get; private set; } = null!;
    public static MeroId Id { get; private set; } = null!;
    public static SyncScheduler Syncer { get; private set; } = null!;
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

    public static void Start()
    {
        Directory.CreateDirectory(DataDir);
        Db = Db.Open(Path.Combine(DataDir, "library.db"));
        Library = new Library(Db);
        Yt = InnerTubeClient.Create();
        Lyrics = LyricsRepository.Create();
        Player = new PlayerEngine(new AudioCache(Path.Combine(DataDir, "cache"), new StreamResolver()), new PlayRecorder(Library));
        var roaming = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Mero");
        IdStore = new MeroIdStore(Path.Combine(roaming, "mero-id.json"), new DpapiBox());
        // MERO_SITE points a development build at a local copy of the site (wrangler pages dev).
        IdApi = Environment.GetEnvironmentVariable("MERO_SITE") is { Length: > 0 } site
            ? new HttpMeroIdApi(new HttpClient { BaseAddress = new Uri(site), Timeout = TimeSpan.FromSeconds(30) })
            : HttpMeroIdApi.Create();
        var state = new LibraryState(Library, new FileCovers(Path.Combine(DataDir, "covers")), () => IdStore.DeviceId);
        var sync = new LibrarySync(Library, IdApi, state, IdStore);
        Id = new MeroId(IdApi, IdStore, Library, sync, () => DeviceName);
        Syncer = new SyncScheduler(sync);
        var eq = Library.GetString("eq_preset", "Flat");
        if (EqPresets.Presets.TryGetValue(eq, out var gains)) Player.SetEqualizer(gains.Select(g => (float)g).ToList(), 0f);
    }
}
