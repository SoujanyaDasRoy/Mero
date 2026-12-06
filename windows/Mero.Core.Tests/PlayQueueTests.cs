using Mero.Core.Data;
using Mero.Core.Playback;
using Xunit;

namespace Mero.Core.Tests;

public class PlayQueueTests
{
    private static Song S(string id) => new(id, id, "A", "", 100, null);
    private static List<Song> L(params string[] ids) => ids.Select(S).ToList();
    private static string Ids(PlayQueue q) => string.Join(",", q.Items.Select(s => s.Id));

    // --- history (port of PlayHistoryTest) ---

    [Fact] public void WhatWasPlayedStaysBeforeTheNewSongs()
    {
        var r = PlayQueue.QueueWithHistory(["a", "b"], ["x", "y", "z"], 0, s => s);
        Assert.Equal(["a", "b", "x", "y", "z"], r.Items);
        Assert.Equal(2, r.StartIndex);
    }

    [Fact] public void SongsBeforeTheTappedOneInAListWereNotPlayed()
    {
        var r = PlayQueue.QueueWithHistory(["a"], ["w", "x", "y"], 1, s => s);
        Assert.Equal(["a", "x", "y"], r.Items);
        Assert.Equal(1, r.StartIndex);
    }

    [Fact] public void NothingPlayedYetPlaysTheListFromTheTappedSong()
    {
        var r = PlayQueue.QueueWithHistory([], ["w", "x"], 1, s => s);
        Assert.Equal(["x"], r.Items);
        Assert.Equal(0, r.StartIndex);
    }

    [Fact] public void TappingTheSongThatIsPlayingDoesNotPutItInThePastTwice()
    {
        var r = PlayQueue.QueueWithHistory(["a", "x"], ["x", "y"], 0, s => s);
        Assert.Equal(["a", "x", "y"], r.Items);
        Assert.Equal(1, r.StartIndex);
    }

    [Fact] public void ThePastKeepsOnlyTheNewestSongs()
    {
        var played = Enumerable.Range(1, 80).Select(i => "p" + i).ToList();
        var r = PlayQueue.QueueWithHistory(played, ["x"], 0, s => s);
        Assert.Equal(PlayQueue.MaxHistory, r.StartIndex);
        Assert.Equal("p31", r.Items[0]);
        Assert.Equal("p80", r.Items[PlayQueue.MaxHistory - 1]);
    }

    [Fact] public void AStartOutsideTheListIsClamped()
    {
        var r = PlayQueue.QueueWithHistory(["a"], ["x", "y"], 9, s => s);
        Assert.Equal(["a", "y"], r.Items);
        Assert.Equal(1, r.StartIndex);
    }

    // --- the queue ---

    [Fact] public void PreviousGoesBackThroughEverythingPlayedFromAnywhere()
    {
        var q = new PlayQueue();
        q.Start(L("p1", "p2", "p3"), 0);            // from a playlist
        q.Advance(auto: false);
        q.Start(L("l1", "l2"), 1);                   // then tapped in the library: l1 is skipped, p1, p2 stay behind
        Assert.Equal("l2", q.Current!.Id);
        Assert.Equal(PlayQueue.Step.Moved, q.Previous(0));
        Assert.Equal("p2", q.Current!.Id);
        Assert.Equal(PlayQueue.Step.Moved, q.Previous(0));
        Assert.Equal("p1", q.Current!.Id);
        Assert.Equal(PlayQueue.Step.Restart, q.Previous(0)); // nothing before it
        Assert.Equal("p1", q.Current!.Id);
    }

    [Fact] public void PreviousAfterThreeSecondsRestartsTheSong()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b"), 0);
        q.Advance(false);
        Assert.Equal(PlayQueue.Step.Restart, q.Previous(3_001));
        Assert.Equal("b", q.Current!.Id);
    }

    [Fact] public void NextWalksOnAndEndsAtTheEndUnlessRepeatingAll()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b"), 0);
        Assert.Equal(PlayQueue.Step.Moved, q.Advance(false));
        Assert.Equal(PlayQueue.Step.End, q.Advance(false));
        Assert.Equal("b", q.Current!.Id);
        q.Repeat = RepeatMode.All;
        Assert.Equal(PlayQueue.Step.Moved, q.Advance(false));
        Assert.Equal("a", q.Current!.Id);
    }

    [Fact] public void RepeatOneReplaysWhenASongEndsButNextStillMovesOn()
    {
        var q = new PlayQueue { Repeat = RepeatMode.One };
        q.Start(L("a", "b"), 0);
        Assert.Equal(PlayQueue.Step.Restart, q.Advance(auto: true));
        Assert.Equal("a", q.Current!.Id);
        Assert.Equal(PlayQueue.Step.Moved, q.Advance(auto: false));
        Assert.Equal("b", q.Current!.Id);
    }

    [Fact] public void ShuffleKeepsTheCurrentSongFirstAndVisitsEverySongOnce()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b", "c", "d", "e", "f"), 2);   // c plays; d e f upcoming
        q.SetShuffle(true);
        Assert.Equal("c", q.Current!.Id);
        var seen = new List<string> { q.Current!.Id };
        while (q.Advance(false) == PlayQueue.Step.Moved) seen.Add(q.Current!.Id);
        Assert.Equal(q.Items.Count, seen.Count);
        Assert.Equal(seen.Count, seen.Distinct().Count());
    }

    [Fact] public void TurningShuffleOffRestoresTheOrderAroundTheCurrentSong()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b", "c", "d"), 0);
        q.SetShuffle(true);
        q.Advance(false);
        var now = q.Current!.Id;
        q.SetShuffle(false);
        Assert.Equal(now, q.Current!.Id);
        Assert.Equal("a,b,c,d", Ids(q));
        Assert.Equal(Array.IndexOf(new[] { "a", "b", "c", "d" }, now), q.Index);
    }

    [Fact] public void StartingWithShuffleOnKeepsNoHistory()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b"), 0);
        q.Advance(false);
        q.SetShuffle(true);
        q.Start(L("x", "y", "z"), 0);
        Assert.Equal(3, q.Items.Count); // no "a", "b": a shuffled order would deal them out again as upcoming
    }

    [Fact] public void PlayNextInsertsRightAfterTheCurrentSongInBothOrders()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b", "c"), 0);
        q.PlayNext(S("n"));
        Assert.Equal("a,n,b,c", Ids(q));
        q.Advance(false);
        Assert.Equal("n", q.Current!.Id);
    }

    [Fact] public void AddAppendsWithoutDisturbingWhatPlays()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b"), 1);
        q.Add([S("x"), S("y")]);
        Assert.Equal("b", q.Current!.Id);
        Assert.Equal("b,x,y", Ids(q));
    }

    [Fact] public void RemovingTheCurrentSongMovesToTheNextAndTheLastEmptiesTheQueue()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b", "c"), 0);
        q.Advance(false);
        Assert.True(q.RemoveAt(1));
        Assert.Equal("c", q.Current!.Id);
        Assert.False(q.RemoveAt(0));            // not the current one
        Assert.Equal("c", q.Current!.Id);
        Assert.True(q.RemoveAt(0));
        Assert.Null(q.Current);
    }

    [Fact] public void MovingASongKeepsTheCurrentSongCurrent()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b", "c", "d"), 0);
        q.Advance(false);
        q.Move(3, 0);                            // d to the front
        Assert.Equal("d,a,b,c", Ids(q));
        Assert.Equal("b", q.Current!.Id);
        Assert.Equal(2, q.Index);
    }

    [Fact] public void JumpToPlaysThatSong()
    {
        var q = new PlayQueue();
        q.Start(L("a", "b", "c"), 0);
        q.JumpTo(2);
        Assert.Equal("c", q.Current!.Id);
    }
}
