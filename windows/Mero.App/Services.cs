using Mero.Core.Data;
using Mero.Core.Music;
using Mero.Core.Playback;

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

    /// <summary>Raised on the UI thread after a local change to likes or playlists, so open screens redraw.</summary>
    public static event Action? LibraryChanged;
    public static void NotifyLibraryChanged() => LibraryChanged?.Invoke();

    public static void Start()
    {
        Directory.CreateDirectory(DataDir);
        Db = Db.Open(Path.Combine(DataDir, "library.db"));
        Library = new Library(Db);
        Yt = InnerTubeClient.Create();
        Lyrics = LyricsRepository.Create();
        Player = new PlayerEngine(new AudioCache(Path.Combine(DataDir, "cache"), new StreamResolver()), new PlayRecorder(Library));
        var eq = Library.GetString("eq_preset", "Flat");
        if (EqPresets.Presets.TryGetValue(eq, out var gains)) Player.SetEqualizer(gains.Select(g => (float)g).ToList(), 0f);
    }
}
