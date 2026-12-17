using Mero.Core.Data;
using Mero.Core.Music;
using Mero.Core.Playback;
using Xunit;

namespace Mero.Core.Tests;

/// <summary>Real songs through the real audio device. Runs only when MERO_AUDIO=1 (it plays for a few seconds).</summary>
public sealed class LiveEngineTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "mero-audio-" + Guid.NewGuid().ToString("N"));
    public void Dispose() { try { Directory.Delete(_dir, true); } catch (IOException) { } }

    private static async Task Until(Func<bool> condition, int seconds = 20)
    {
        var end = DateTime.UtcNow.AddSeconds(seconds);
        while (!condition() && DateTime.UtcNow < end) await Task.Delay(100);
        Assert.True(condition(), "timed out waiting");
    }

    [Fact] public async Task ASongPlaysSeeksSkipsAndComesBackThroughTheRealAudioStack()
    {
        if (Environment.GetEnvironmentVariable("MERO_AUDIO") != "1") return;
        using var db = Db.InMemory();
        var lib = new Library(db);
        var yt = InnerTubeClient.Create();
        var songs = (await yt.Search("coldplay yellow", SearchResultType.Song)).Take(3).Select(s => s.Song!).ToList();
        using var engine = new PlayerEngine(new AudioCache(_dir, StreamResolver.Create(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Mero", "tools"))), new PlayRecorder(lib));

        await engine.PlayAsync(songs, 0);
        Assert.Equal(PlayerStatus.Playing, engine.Status);
        await Task.Delay(3000);
        Assert.True(engine.Position > TimeSpan.FromSeconds(1), $"status={engine.Status} error={engine.Error} pos={engine.Position} dur={engine.Duration}");
        await Until(() => engine.Position > TimeSpan.FromSeconds(2));
        Assert.True(engine.Duration > TimeSpan.FromSeconds(100));

        engine.SetEqualizer(EqPresets.Presets["Bass Boost"].Select(g => (float)g).ToList(), -3f); // live, no glitch
        engine.Seek(TimeSpan.FromSeconds(60));
        await Until(() => engine.Position > TimeSpan.FromSeconds(61));

        engine.Pause();
        Assert.Equal(PlayerStatus.Paused, engine.Status);
        var held = engine.Position;
        await Task.Delay(700);
        Assert.True(engine.Position - held < TimeSpan.FromMilliseconds(200)); // paused means paused
        engine.Resume();

        await engine.NextAsync();
        Assert.Equal(songs[1].Id, engine.Current!.Id);
        await Until(() => engine.Status == PlayerStatus.Playing && engine.Position > TimeSpan.FromSeconds(1));
        await engine.PreviousAsync();             // within 3 s of the start: goes back a song
        Assert.Equal(songs[0].Id, engine.Current!.Id);
        await engine.NextAsync();
        await Until(() => engine.Status == PlayerStatus.Playing && engine.Position > TimeSpan.FromSeconds(3.5));
        await engine.PreviousAsync();             // past 3 s: restarts this song
        Assert.Equal(songs[1].Id, engine.Current!.Id);
        await Until(() => engine.Position < TimeSpan.FromSeconds(1));
        Assert.Null(engine.Error);
    }
}
