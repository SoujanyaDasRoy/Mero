using Mero.Core.Data;
using Xunit;

namespace Mero.Core.Tests;

public sealed class SmartPlaylistTests : IDisposable
{
    private readonly Db _db = Db.InMemory();
    private readonly Library _lib;
    private static Song S(string id, string artist = "Artist") => new(id, "Title " + id, artist, "Album", 100, null);
    public SmartPlaylistTests() { _lib = new Library(_db); }
    public void Dispose() => _db.Dispose();

    private void Play(string id, long at, string device = null!) =>
        _lib.InsertPlayEvent(new PlayEvent(id, "artist", at, 50_000, 100_000, "USER_CHOSE", false, true, device));

    private static SmartPlaylistRow Rule(string rule, int min = 0, string artist = "") => new("s", "n", rule, min, artist, 0);

    [Fact] public void MostPlayedOrdersByTimesStartedAndSkipsNeverPlayed()
    {
        _lib.SaveSongs([S("a"), S("b"), S("c")]);
        Play("a", 1); Play("b", 2); Play("b", 3); Play("b", 4);
        Assert.Equal(["b", "a"], _lib.MostPlayed().Select(s => s.Id));
    }

    [Fact] public void PlaysFromOtherDevicesCountToo()
    {
        _lib.SaveSongs([S("a"), S("b")]);
        Play("a", 1); Play("b", 2, "phone"); Play("b", 3, "phone");
        Assert.Equal(["b", "a"], _lib.MostPlayed().Select(s => s.Id));
    }

    [Fact] public void RecentlyPlayedIsNewestFirstAndOncePerSong()
    {
        _lib.SaveSongs([S("a"), S("b")]);
        Play("a", 10); Play("b", 20); Play("a", 30);
        Assert.Equal(["a", "b"], _lib.RecentlyPlayed().Select(s => s.Id));
    }

    [Fact] public void UnfinishedPlaysDoNotCount()
    {
        _lib.SaveSongs([S("a")]);
        _lib.InsertPlayEvent(new PlayEvent("a", "artist", 1, 5, 100_000, "USER_CHOSE", false, false));
        Assert.Empty(_lib.MostPlayed());
    }

    [Fact] public void CustomRuleFiltersByMinimumPlaysAndArtistContains()
    {
        _lib.SaveSongs([S("a", "The Weeknd"), S("b", "Weekend Band"), S("c", "Other")]);
        Play("a", 1); Play("a", 2); Play("b", 3); Play("c", 4); Play("c", 5);
        Assert.Equal(["a"], _lib.SmartSongs(Rule("custom", 2, "weeknd")).Select(s => s.Id));
        Assert.Equal(["c", "a"], _lib.SmartSongs(Rule("custom", 2)).Select(s => s.Id)); // c is newer than a
        Assert.Equal(3, _lib.SmartSongs(Rule("custom")).Count); // no limits: every song
    }

    [Fact] public void LikedAndDownloadsRulesFollowTheSongFlags()
    {
        _lib.SaveSongs([S("a"), S("b")]);
        _lib.ToggleLiked(S("a"), 100);
        _lib.SetDownloaded("b", true);
        Assert.Equal(["a"], _lib.SmartSongs(Rule("liked")).Select(s => s.Id));
        Assert.Equal(["b"], _lib.SmartSongs(Rule("downloads")).Select(s => s.Id));
    }
}
