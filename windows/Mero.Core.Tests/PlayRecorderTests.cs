using Mero.Core.Data;
using Mero.Core.Playback;
using Xunit;

namespace Mero.Core.Tests;

public sealed class PlayRecorderTests : IDisposable
{
    private readonly Db _db = Db.InMemory();
    private readonly Library _lib;
    private long _now = 1_000_000;
    private readonly PlayRecorder _rec;
    private static readonly Song Song = new("x", "Title", "Some Artist, Other", "Album", 100, null); // 100 s long

    public PlayRecorderTests() { _lib = new Library(_db); _rec = new PlayRecorder(_lib, () => _now); }
    public void Dispose() => _db.Dispose();

    private List<PlayEvent> Rows() => _lib.LastPlayEvents(20);

    [Fact] public void ASongHeardToTheEndIsOneFinalizedRow()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnEnded(100_000);
        var row = Assert.Single(Rows());
        Assert.Equal(("x", "some artist", 100_000L, 100_000L, true), (row.TrackId, row.ArtistKey, row.ListenedMs, row.DurationMs, row.Finalized));
        Assert.Equal(1_000_000, row.StartedAtMs);
        Assert.Null(row.Device); // this device's own play
    }

    [Fact] public void PausingAndResumingIsNotASecondPlay()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnPaused(10_000);
        _rec.OnPlaying(Song, 10_000);
        _rec.OnEnded(30_000);
        Assert.Equal(30_000, Assert.Single(Rows()).ListenedMs);
    }

    [Fact] public void SeekingForwardSkipsWhatWasNotHeard()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnSeek(10_000, 80_000);
        _rec.OnEnded(90_000);
        Assert.Equal(20_000, Assert.Single(Rows()).ListenedMs);
    }

    [Fact] public void SeekingBackCountsWhatWasHeardAgain()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnSeek(20_000, 10_000);
        _rec.OnEnded(30_000);
        Assert.Equal(40_000, Assert.Single(Rows()).ListenedMs);
    }

    [Fact] public void ListenedIsNeverMoreThanTheSongLength()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnSeek(60_000, 10_000);
        _rec.OnSeek(100_000, 10_000);
        _rec.OnEnded(100_000);
        Assert.All(Rows(), r => Assert.True(r.ListenedMs <= 100_000));
    }

    [Fact] public void StartingOverAfterMostWasHeardIsAReplayAndANewRow()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnSeek(70_000, 0);
        _now += 70_000;
        _rec.OnEnded(20_000);
        var rows = Rows();
        Assert.Equal(2, rows.Count);
        Assert.Contains(rows, r => r.Restarted && r.ListenedMs == 20_000);
        Assert.Contains(rows, r => !r.Restarted && r.ListenedMs == 70_000);
    }

    [Fact] public void ASkipAfterAFewSecondsIsStillARow()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnEnded(4_000);
        Assert.Equal(4_000, Assert.Single(Rows()).ListenedMs);
    }

    [Fact] public void AnotherSongStartingKeepsWhatTheFirstCounted()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnPaused(15_000);
        _rec.OnPlaying(Song with { Id = "y" }, 0);
        _rec.OnEnded(5_000);
        Assert.Equal([5_000L, 15_000L], Rows().Select(r => r.ListenedMs).Order());
    }

    [Fact] public void NothingHeardWritesNothing()
    {
        _rec.OnPlaying(Song, 0);
        _rec.OnPaused(0);
        _rec.OnEnded(0);
        Assert.Empty(Rows());
    }
}
