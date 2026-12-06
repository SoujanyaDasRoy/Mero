using Mero.Core.Data;
using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public class RecommenderTests
{
    private const long Now = 1_000_000_000_000L, Hour = 3_600_000L, Day = 24 * Hour;

    private static Song S(string id, string? artist = null) => new(id, "T" + id, artist ?? "A" + id, "", 200, null);

    private static SongStats Stats(string id, string? artist = null, bool liked = false, int plays = 0, int daysAgo = 1, int skips = 0) =>
        new(S(id, artist), liked, plays, Now - daysAgo * Day, skips);

    // --- tasteSeeds (RecommenderTest.kt) ---

    [Fact] public void ALikedAndReplayedSongIsTheStrongestSeed() =>
        Assert.Equal("b", Recommender.TasteSeeds([Stats("a", plays: 3), Stats("b", liked: true, plays: 6)], Now)[0].Song.Id);

    [Fact] public void ASongHeardLongAgoCountsForLessThanOneHeardLately() =>
        Assert.Equal(["new", "old"], Recommender.TasteSeeds([Stats("old", plays: 5, daysAgo: 200), Stats("new", plays: 5, daysAgo: 2)], Now).Select(s => s.Song.Id));

    [Fact] public void NoArtistFillsTheProfile() =>
        Assert.Equal(2, Recommender.TasteSeeds(Enumerable.Range(1, 5).Select(i => Stats("s" + i, "Same", liked: true, plays: i)).ToList(), Now).Count);

    [Fact] public void SkippedSongsStopBeingSeeds() =>
        Assert.Empty(Recommender.TasteSeeds([Stats("a", plays: 1, skips: 2)], Now));

    // --- blendRadios ---

    [Fact] public void OneRadioAndNoTasteKeepsYouTubesOrder() =>
        Assert.Equal(["1", "2", "3"], Recommender.BlendRadios([(3.0, [S("1"), S("2"), S("3")])], Taste.None).Select(s => s.Id));

    [Fact] public void ASongBothRadiosAgreeOnBeatsOneOnlyASingleRadioLikes()
    {
        var current = new List<Song> { S("x"), S("shared") }.Concat(Enumerable.Range(1, 8).Select(i => S("c" + i))).ToList();
        var loved = new List<Song> { S("shared"), S("y") };
        Assert.Equal("shared", Recommender.BlendRadios([(3.0, current), (1.0, loved)], Taste.None)[0].Id);
    }

    [Fact] public void TheSongPlayingDecidesMoreThanAFavourite()
    {
        var current = new List<Song> { S("near1"), S("near2"), S("near3") };
        var loved = new List<Song> { S("far1"), S("far2"), S("far3") };
        var ids = Recommender.BlendRadios([(3.0, current), (1.0, loved)], Taste.None).Select(s => s.Id).ToList();
        Assert.True(ids.IndexOf("near1") < ids.IndexOf("far1"));
    }

    [Fact] public void ArtistNameAloneDoesNotOutrankSimilarity()
    {
        var radio = new List<Song> { S("1", "Other"), S("2", "Other2"), S("3", "Fav") };
        var taste = new Taste { ArtistAffinity = new() { ["fav"] = 9 } };
        Assert.Equal("1", Recommender.BlendRadios([(3.0, radio)], taste)[0].Id);
    }

    [Fact] public void HeardLatelyGoesBackAndSkippedTwiceIsDropped()
    {
        var radio = new List<Song> { S("1"), S("2"), S("3") };
        var taste = new Taste { RecentIds = ["1"], Skips = new() { ["2"] = 2 } };
        Assert.Equal(["3", "1"], Recommender.BlendRadios([(3.0, radio)], taste).Select(s => s.Id));
    }

    // --- skip rate (RecommenderSkipRateTest.kt) ---

    [Fact] public void NoPlaysAndNoSkipsIsARateOfZero() => Assert.Equal(0.0, Recommender.SkipRate(0, 0), 9);

    [Fact] public void ThePriorKeepsOneDataPointFromProvingMuch()
    {
        Assert.Equal(0.25, Recommender.SkipRate(1, 1), 9);
        Assert.Equal(0.4, Recommender.SkipRate(2, 2), 9);
    }

    [Fact] public void ManyPlaysDiluteAFewSkips()
    {
        Assert.Equal(2.0 / 23.0, Recommender.SkipRate(2, 20), 9);
        Assert.True(Recommender.SkipRate(2, 20) < Recommender.SkipRate(2, 2));
    }

    [Fact] public void TheRateNeverLeaves0To1() => Assert.Equal(1.0, Recommender.SkipRate(9, 0), 9);

    [Fact] public void AHeavilyPlayedFavouriteWithAFewSkipsStaysASeed() =>
        Assert.Equal(["fav"], Recommender.TasteSeeds([Stats("fav", plays: 50, skips: 4)], Now).Select(s => s.Song.Id));

    [Fact] public void ASongStartedTwiceAndSkippedTwiceIsNotASeed() =>
        Assert.Empty(Recommender.TasteSeeds([Stats("nope", plays: 2, skips: 2)], Now));

    [Fact] public void SkipsCountAgainstASeedByRateSoTheSameSkipsHurtAThinHistoryMore()
    {
        var seeds = Recommender.TasteSeeds([Stats("thin", plays: 6, skips: 2), Stats("deep", plays: 60, skips: 2)], Now);
        Assert.Equal("deep", seeds[0].Song.Id);
        Assert.True(seeds.First(s => s.Song.Id == "deep").Weight > seeds.First(s => s.Song.Id == "thin").Weight);
    }

    [Fact] public void ALikeKeepsASongInEvenWhenItIsOftenSkipped() =>
        Assert.Equal(["loved"], Recommender.TasteSeeds([Stats("loved", plays: 4, skips: 3, liked: true)], Now).Select(s => s.Song.Id));

    [Fact] public void AShorterMemoryRanksThisWeeksSongAboveAnOldFavourite()
    {
        var songs = new List<SongStats> { Stats("old", plays: 40, daysAgo: 60), Stats("new", plays: 6, daysAgo: 1) };
        Assert.Equal("old", Recommender.TasteSeeds(songs, Now, tauDays: 1000.0)[0].Song.Id);
        Assert.Equal("new", Recommender.TasteSeeds(songs, Now, tauDays: 7.0)[0].Song.Id);
    }

    private static readonly List<Song> Radio = [S("a"), S("b"), S("c")];
    private static List<string> Blend(Taste t, double tau = 12.0) =>
        Recommender.BlendRadios([(3.0, Radio)], t, nowMs: Now, recentTauHours: tau).Select(s => s.Id).ToList();

    [Fact] public void ASongSkipped2Of2PlaysIsDropped() =>
        Assert.DoesNotContain("a", Blend(new Taste { Skips = new() { ["a"] = 2 }, Plays = new() { ["a"] = 2 } }));

    [Fact] public void ASongSkipped2Of20PlaysIsKept() =>
        Assert.Contains("a", Blend(new Taste { Skips = new() { ["a"] = 2 }, Plays = new() { ["a"] = 20 } }));

    [Fact] public void ALikedSongIsNeverDroppedForSkips() =>
        Assert.Contains("a", Blend(new Taste { LikedIds = ["a"], Skips = new() { ["a"] = 2 }, Plays = new() { ["a"] = 2 } }));

    [Fact] public void TheRecencyPenaltyFadesOverHours()
    {
        Assert.Equal("b", Blend(new Taste { LastPlayedAt = new() { ["a"] = Now - Hour } })[0]);
        Assert.Equal("a", Blend(new Taste { LastPlayedAt = new() { ["a"] = Now - 48 * Hour } })[0]);
    }

    [Fact] public void WithNoTimestampTheRecentSetFallsBackToTheFlatPenalty() =>
        Assert.Equal("a", Blend(new Taste { RecentIds = ["a"] }).Last());

    [Fact] public void TheShorterTheMemorySettingTheSoonerASongComesBack()
    {
        var taste = new Taste { LastPlayedAt = new() { ["a"] = Now - 6 * Hour } };
        Assert.True(Blend(taste, 24.0).IndexOf("a") > Blend(taste, 2.0).IndexOf("a"));
    }

    [Fact] public void RankCreditIs1AtTheTop() => Assert.Equal(1.0, Recommender.RankCredit(0), 9);

    [Fact] public void RankCreditFallsWithPosition()
    {
        Assert.True(Recommender.RankCredit(1) < Recommender.RankCredit(0));
        Assert.True(Recommender.RankCredit(10) < Recommender.RankCredit(5));
        Assert.True(Recommender.RankCredit(100) > 0.0);
    }

    [Fact] public void WhereASongSitsDoesNotDependOnHowLongTheListIs()
    {
        var shortList = new List<Song> { S("x"), S("y"), S("z") };
        var longList = new List<Song> { S("x"), S("y") }.Concat(Enumerable.Range(1, 48).Select(i => S("f" + i))).ToList();
        var a = Recommender.BlendRadios([(1.0, shortList)], Taste.None).Select(s => s.Id).Take(2);
        var b = Recommender.BlendRadios([(1.0, longList)], Taste.None).Select(s => s.Id).Take(2);
        Assert.Equal(a, b);
    }

    // --- taste from the play log (the PC has events, not per-song counters) ---

    [Fact] public void StatsComeFromThePlayLogAndAShortEarlyLeaveIsASkip()
    {
        using var db = Db.InMemory();
        var lib = new Library(db);
        lib.EnsureSong(S("a")); lib.EnsureSong(S("b"));
        PlayEvent E(string id, long at, long listened) => new(id, "aa", at, listened, 200_000, "USER_CHOSE", false, true, "dev");
        lib.InsertPlayEvents([E("a", Now - Hour, 190_000), E("a", Now - 2 * Hour, 5_000), E("b", Now - 3 * Hour, 400)]);
        lib.ToggleLiked(S("b"));
        var stats = Recommender.StatsFrom(lib, Now).ToDictionary(s => s.Song.Id);
        Assert.Equal(2, stats["a"].Plays);
        Assert.Equal(1, stats["a"].Skips);                    // 5 s of a 200 s song
        Assert.Equal(Now - Hour, stats["a"].LastPlayedAt);
        Assert.Equal(0, stats["b"].Skips);                    // under a second: it was still loading
        Assert.True(stats["b"].Liked);
    }
}
