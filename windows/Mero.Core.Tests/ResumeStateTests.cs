using Mero.Core.Data;
using Mero.Core.Playback;
using Xunit;

namespace Mero.Core.Tests;

public class ResumeStateTests
{
    private static Song S(int i) => new("id" + i, "Title " + i, "Artist", "Album", 100 + i, i % 2 == 0 ? null : "https://x/" + i);

    [Fact] public void QueueAndPositionSurviveAJsonRoundTrip()
    {
        var q = new PlayQueue();
        q.Start([S(0), S(1), S(2)], 1);
        var back = ResumeState.FromJson(ResumeState.Of(q, 42_000)!.ToJson())!;
        Assert.Equal(["id1", "id2"], back.Items.Select(s => s.Id)); // what was before the tapped song was never played
        Assert.Equal(0, back.Index);
        Assert.Equal(42_000, back.PositionMs);
        Assert.Equal("https://x/1", back.Items[0].ThumbnailUrl);
        Assert.Null(ResumeState.Of(new PlayQueue(), 0));
    }

    [Fact] public void ALongQueueIsTrimmedAroundTheCurrentSong()
    {
        var q = new PlayQueue();
        q.Start(Enumerable.Range(0, 1000).Select(S).ToList(), 0);
        q.JumpTo(500);
        var r = ResumeState.Of(q, 0)!;
        Assert.Equal(ResumeState.MaxItems, r.Items.Count);
        Assert.Equal("id500", r.Items[r.Index].Id);
    }

    [Theory]
    [InlineData(null)] [InlineData("")] [InlineData("not json")] [InlineData("{}")] [InlineData("{\"s\":[],\"i\":0,\"p\":0}")]
    [InlineData("{\"s\":[[\"a\",\"t\",\"ar\",\"al\",1,null]],\"i\":5,\"p\":0}")]
    [InlineData("{\"s\":[[\"a\"]],\"i\":0,\"p\":0}")]
    public void UnreadableOrOutOfRangeIsNoResume(string? json) => Assert.Null(ResumeState.FromJson(json));

    [Fact] public void RestoreMakesTheSongCurrentWithoutPlayingAndPreviousStillWalksBack()
    {
        var q = new PlayQueue();
        q.Restore([S(0), S(1), S(2)], 1);
        Assert.Equal("id1", q.Current!.Id);
        Assert.Equal(PlayQueue.Step.Moved, q.Previous(0));
        Assert.Equal("id0", q.Current!.Id);
    }
}
