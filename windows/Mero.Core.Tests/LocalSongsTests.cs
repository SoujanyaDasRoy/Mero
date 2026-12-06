using Mero.Core.Data;
using Mero.Core.Playback;
using Mero.Core.Sync;
using Xunit;

namespace Mero.Core.Tests;

public sealed class LocalSongsTests : IDisposable
{
    private readonly Db _db = Db.InMemory();
    private readonly Library _lib;
    private readonly string _dir = Directory.CreateTempSubdirectory("mero-local").FullName;
    public LocalSongsTests() { _lib = new Library(_db); }
    public void Dispose() { _db.Dispose(); try { Directory.Delete(_dir, true); } catch (IOException) { } }

    [Fact] public void TheSameFileIsTheSameSongAfterAReAddAndPathCaseDoesNotMatter()
    {
        var a = LocalSongs.IdFor(@"C:\Music\Song.mp3");
        Assert.Equal(a, LocalSongs.IdFor(@"c:\music\song.MP3"));
        Assert.NotEqual(a, LocalSongs.IdFor(@"C:\Music\Other.mp3"));
        Assert.True(LocalSongs.IsLocal(a));
        Assert.False(LocalSongs.IsLocal("dQw4w9WgXcQ"));
    }

    [Fact] public void AddingTwiceKeepsOneSongWithItsPathAndRemovingForgetsItEverywhere()
    {
        var file = Path.Combine(_dir, "a.mp3");
        var s = _lib.AddLocal(file, "First", "Me", "Album", 100);
        _lib.AddLocal(file, "Renamed", "Me", "Album", 100);
        Assert.Equal(["Renamed"], _lib.LocalNow().Select(x => x.Title));
        Assert.Equal(Path.GetFullPath(file), _lib.SourcePath(s.Id));
        var pl = _lib.CreatePlaylist("P");
        _lib.AddToPlaylist(pl, s);
        _lib.RemoveLocal(s.Id);
        Assert.Empty(_lib.LocalNow());
        Assert.Empty(_lib.PlaylistSongs(pl));
    }

    [Fact] public void OnlyAudioFilesAreFoundUnderAFolderIncludingSubfolders()
    {
        Directory.CreateDirectory(Path.Combine(_dir, "sub"));
        foreach (var f in new[] { "b.MP3", "a.flac", "notes.txt", "cover.jpg", Path.Combine("sub", "c.m4a") }) File.WriteAllText(Path.Combine(_dir, f), "x");
        Assert.Equal(["a.flac", "b.MP3", "c.m4a"], LocalSongs.AudioFilesIn(_dir).Select(Path.GetFileName));
    }

    [Fact] public void LocalSongsNeverLeaveThisComputerThroughSyncOrTaste()
    {
        var local = _lib.AddLocal(Path.Combine(_dir, "a.mp3"), "Mine", "Me", "", 100);
        var online = new Song("dQw4w9WgXcQ", "Online", "Them", "", 100, null);
        _lib.ToggleLiked(local);
        _lib.ToggleLiked(online);
        var pl = _lib.CreatePlaylist("P");
        _lib.AddToPlaylist(pl, local);
        _lib.AddToPlaylist(pl, online);
        var keys = new LibraryState(_lib, new NoCovers(), () => "me").Snapshot().Where(i => i.Kind is "like" or "pl.song").Select(i => i.Key).ToList();
        Assert.DoesNotContain(keys, k => k.Contains("local-"));
        Assert.Equal(2, keys.Count);

        var rec = new PlayRecorder(_lib, () => 1000);
        rec.OnPlaying(local, 0);
        rec.OnEnded(50_000);
        Assert.Empty(_lib.LastPlayEvents(5));
    }
}
