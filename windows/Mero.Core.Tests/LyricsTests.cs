using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public class LyricsTests
{
    [Fact] public void LrcKeepsTheFractionToTheMillisecond()
    {
        var lines = LyricsRepository.ParseLrc("[00:12.34] first\n[01:05.5] second\n[02:00] third");
        Assert.Equal([12_340L, 65_500L, 120_000L], lines.Select(l => l.AtMs));
        Assert.Equal(["first", "second", "third"], lines.Select(l => l.Text));
    }

    [Fact] public void ALineSungTwiceAppearsTwiceInOrder()
    {
        var lines = LyricsRepository.ParseLrc("[00:30.00][01:30.00] chorus\n[00:10.00] verse");
        Assert.Equal([("verse", 10_000L), ("chorus", 30_000L), ("chorus", 90_000L)], lines.Select(l => (l.Text, l.AtMs)));
    }

    [Fact] public void OffsetShiftsEveryLineAndNeverGoesNegative()
    {
        var lines = LyricsRepository.ParseLrc("[offset:500]\n[00:00.20] a\n[00:02.00] b");
        Assert.Equal([0L, 1_500L], lines.Select(l => l.AtMs));
    }

    [Fact] public void BlankAndUntimedLinesAreSkipped() =>
        Assert.Single(LyricsRepository.ParseLrc("[ar:Someone]\n[00:01.00]\n[00:02.00] kept"));

    [Theory]
    [InlineData("Kesariya (From \"Brahmastra\")", "Kesariya")]
    [InlineData("Song [Official Video]", "Song")]
    [InlineData("Song - Remastered 2011", "Song")]
    [InlineData("Song | Lyrical", "Song")]
    [InlineData("Song feat. Someone", "Song")]
    [InlineData("(Only Brackets)", "(Only Brackets)")]
    public void CleanTitleStripsAsides(string input, string expected) => Assert.Equal(expected, LyricsRepository.CleanTitle(input));

    [Fact] public void BestPrefersSyncedThenTheClosestDuration()
    {
        var plainClose = new LrcLibRecord(200, "words", null);
        var syncedFar = new LrcLibRecord(210, null, "[00:01.00] x");
        var syncedNear = new LrcLibRecord(201, null, "[00:01.00] x");
        Assert.Same(syncedNear, LyricsRepository.PickBest([plainClose, syncedFar, syncedNear], 200, strictDuration: false));
    }

    [Fact] public void StrictDurationDropsCoversAndRemixes() =>
        Assert.Null(LyricsRepository.PickBest([new LrcLibRecord(260, null, "[00:01.00] x")], 200, strictDuration: true));

    [Fact] public void RecordsWithNoWordsAreIgnored() =>
        Assert.Null(LyricsRepository.PickBest([new LrcLibRecord(200, " ", null)], 200, strictDuration: false));
}
