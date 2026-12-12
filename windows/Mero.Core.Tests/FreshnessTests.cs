using Mero.Core.Data;
using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public class FreshnessTests
{
    private static Song S(string id, string artist = "", string? thumb = null) => new(id, "T" + id, artist.Length > 0 ? artist : "A" + id, "", 200, thumb);
    private static readonly List<Song> Pool = Enumerable.Range(1, 30).Select(i => S("s" + i, "artist" + i % 10)).ToList();

    [Fact] public void DailyPickIsStableWithinADay() =>
        Assert.Equal(Freshness.DailyPick(Pool, 20_000, 1, 5, _ => 1.0), Freshness.DailyPick(Pool, 20_000, 1, 5, _ => 1.0));

    [Fact] public void DailyPickChangesFromDayToDay()
    {
        var week = Enumerable.Range(0, 7).Select(d => string.Join(",", Freshness.DailyPick(Pool, 20_000 + d, 1, 5, _ => 1.0).Select(s => s.Id))).ToHashSet();
        Assert.True(week.Count >= 5);
    }

    [Fact] public void DailyPickNeverRepeatsAndSkipsZeroWeight()
    {
        var picked = Freshness.DailyPick(Pool.Take(4), 1, 0, 10, s => s.Id == "s1" ? 0.0 : 1.0);
        Assert.Equal(3, picked.Count);
        Assert.Equal(3, picked.Distinct().Count());
        Assert.DoesNotContain(picked, s => s.Id == "s1");
    }

    [Fact] public void HeavierItemsArePickedMostDaysButNotEveryDay()
    {
        var heavy = S("heavy");
        var list = Pool.Prepend(heavy).ToList();
        var hits = Enumerable.Range(0, 200).Count(d => Freshness.DailyPick(list, d, 0, 3, s => s == heavy ? 20.0 : 1.0).Contains(heavy));
        Assert.InRange(hits, 121, 199);
    }

    [Fact] public void ServedPenaltyFadesOverAWeek()
    {
        Assert.Equal(0.0, Freshness.ServedPenalty(null));
        Assert.True(Freshness.ServedPenalty(0) > Freshness.ServedPenalty(3));
        Assert.True(Freshness.ServedPenalty(3) > 0);
        Assert.Equal(0.0, Freshness.ServedPenalty(7));
    }

    [Fact] public void ServedMemoryRoundTripsAndForgetsAfterTwoWeeks()
    {
        var text = Freshness.AddServed(Freshness.AddServed("", ["a", "b"], 100), ["b", "c"], 110);
        Assert.Equal(new Dictionary<string, long> { ["a"] = 100, ["b"] = 110, ["c"] = 110 }, Freshness.ParseServed(text));
        Assert.Equal(["b", "c"], Freshness.ParseServed(Freshness.AddServed(text, [], 115)).Keys.Order());
        Assert.Empty(Freshness.ParseServed("garbage,,:x"));
    }

    [Fact] public void MixSeedsRotateButStayWithTheListenersArtistsAndPreferCovers()
    {
        var ranked = Enumerable.Range(1, 40).Select(i => S("r" + i, "artist" + i % 8, "https://x/" + i)).ToList();
        var a = Freshness.MixSeedsForDay(ranked, 20_000);
        Assert.Equal(4, a.Count);
        Assert.Equal(4, a.Select(m => m.Artist).Distinct().Count());
        var week = Enumerable.Range(0, 7).Select(d => string.Join(",", Freshness.MixSeedsForDay(ranked, 20_000 + d).Select(m => m.Seed.Id))).ToHashSet();
        Assert.True(week.Count >= 5);
        var bare = Enumerable.Range(1, 6).Select(i => S("b" + i, "solo")).Append(S("c1", "solo", "https://x/c1")).ToList();
        Assert.Equal("c1", Freshness.MixSeedsForDay(bare, 9, 1).Single().Seed.Id);
    }

    [Fact] public void DiscoverKeepsOnlyUnplayedAndCapsKnownArtists()
    {
        var candidates = Enumerable.Range(1, 12).Select(i => S("d" + i, i <= 8 ? "Artist1" : "New" + i)).ToList();
        var output = Freshness.DiscoverFilter(candidates, new HashSet<string> { "d9" }, new HashSet<string> { "artist1" }, 9);
        Assert.Equal(["d1", "d10", "d11", "d12"], output.Select(s => s.Id));
    }

    [Fact] public void RediscoverIsLovedSongsNotHeardForAMonth()
    {
        const long day = 86_400_000L;
        var now = 100 * day;
        var stats = new List<SongStats>
        {
            new(S("old-liked"), true, 1, now - 40 * day, 0),
            new(S("old-played"), false, 5, now - 31 * day, 0),
            new(S("recent"), true, 9, now - 2 * day, 0),
            new(S("barely"), false, 2, now - 60 * day, 0),
            new(S("skipped"), false, 6, now - 60 * day, 5),
        };
        Assert.Equal(["old-liked", "old-played"], Freshness.Rediscover(stats, now, 100).Select(s => s.Id).Order());
    }
}
