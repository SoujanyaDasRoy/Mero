using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public class QuickSearchTests
{
    private static readonly (string T, string? S)[] Items =
    [
        ("Play", "Resume the song"), ("Liked songs", "Playlist · 12 songs"), ("Road trip", "Playlist"),
        ("Late night drive", "Playlist"), ("Settings", null), ("Shuffle on", null), ("Tum Hi Ho", "Arijit Singh"),
    ];

    private static List<string> Find(string q) => QuickSearch.Rank(q, Items, i => i.T, i => i.S).Select(i => i.T).ToList();

    [Fact] public void PrefixOfTheTitleComesFirst() => Assert.Equal("Settings", Find("set")[0]);

    [Fact] public void EveryWordMustAppearAtAWordStart() => Assert.Equal(["Late night drive"], Find("night dri"));

    [Fact] public void SubtitlesCountButLessThanTitles() => Assert.Equal(["Tum Hi Ho"], Find("arijit"));

    [Fact] public void LettersInOrderFindAbbreviations() => Assert.Contains("Liked songs", Find("lkd"));

    [Fact] public void NoMatchIsEmptyAndEmptyQueryKeepsOrder()
    {
        Assert.Empty(Find("zzzz"));
        Assert.Equal(Items.Select(i => i.T).Take(5), Find("").Take(5));
    }

    [Fact] public void CaseAndSpacesDoNotMatter() => Assert.Equal("Road trip", Find("  ROAD  ")[0]);
}
