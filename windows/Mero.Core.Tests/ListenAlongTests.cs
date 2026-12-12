using Mero.Core.Friends;
using Xunit;

namespace Mero.Core.Tests;

public class ListenAlongTests
{
    private static Presence P(string video = "dQw4w9WgXcQ", long pos = 10_000, bool playing = true, long at = 1_000_000, long dur = 200_000) =>
        new(video, "Title", "Artist", null, dur, pos, playing, at);

    private static MyPlayback Me(string? id = "dQw4w9WgXcQ", long pos = 10_000, bool playing = true) => new(id, pos, playing);

    [Fact] public void ADifferentSongIsPlayedAtTheHostsSpotIncludingTimeSinceTheyReported() =>
        Assert.Equal(new ListenStep(ListenAction.Play, "dQw4w9WgXcQ", 14_000, true), ListenAlong.Next(P(), 1_004_000, Me("other")));

    [Fact] public void NothingPlayingHereStartsTheHostsSong() =>
        Assert.Equal(ListenAction.Play, ListenAlong.Next(P(), 1_000_000, Me(null, 0, false)).Action);

    [Fact] public void InStepWithinThreeSecondsDoesNothing() =>
        Assert.Equal(ListenAction.None, ListenAlong.Next(P(), 1_002_000, Me(pos: 12_500)).Action);

    [Fact] public void DriftOverThreeSecondsSeeks() =>
        Assert.Equal(new ListenStep(ListenAction.Seek, "dQw4w9WgXcQ", 15_000, true), ListenAlong.Next(P(), 1_005_000, Me(pos: 9_000)));

    [Fact] public void HostPausedPausesHereAndDoesNotRunTheClock() =>
        Assert.Equal(new ListenStep(ListenAction.Pause, "dQw4w9WgXcQ", 10_000, false), ListenAlong.Next(P(playing: false), 1_060_000, Me(pos: 10_200)));

    [Fact] public void HostResumedResumesHere() =>
        Assert.Equal(ListenAction.Resume, ListenAlong.Next(P(), 1_000_500, Me(pos: 10_000, playing: false)).Action);

    [Fact] public void TheExpectedSpotNeverRunsPastTheEndOfTheSong() =>
        Assert.Equal(199_000, ListenAlong.Next(P(pos: 190_000, dur: 200_000), 1_020_000, Me("x")).PositionMs);

    [Fact] public void AHostThatStoppedReportingIsTreatedAsGone() =>
        Assert.Equal(ListenAction.HostGone, ListenAlong.Next(P(at: 0), ListenAlong.StaleAfterMs + 1, Me()).Action);

    [Fact] public void NoPresenceMeansWait() =>
        Assert.Equal(ListenAction.None, ListenAlong.Next(null, 5, Me()).Action);

    [Fact] public void PresenceIsSentOnChangeAndOnAHeartbeat()
    {
        var sent = new Sent("a", 5_000, true, 0);
        Assert.True(PresenceReporter.ShouldSend(null, "a", 0, true, 0, 0));                  // first time
        Assert.True(PresenceReporter.ShouldSend(sent, "b", 0, true, 1_000, 0));              // new song
        Assert.True(PresenceReporter.ShouldSend(sent, "a", 6_000, false, 1_000, 0));         // paused
        Assert.True(PresenceReporter.ShouldSend(sent, "a", 60_000, true, 2_000, 0));         // seeked far
        Assert.False(PresenceReporter.ShouldSend(sent, "a", 15_000, true, 10_000, 0));       // just playing on
        Assert.True(PresenceReporter.ShouldSend(sent, "a", 65_000, true, 60_000, 0));        // a minute: heartbeat
        Assert.True(PresenceReporter.ShouldSend(sent, "a", 15_000, true, 10_000, 1));        // someone listens: every 10 s
        Assert.False(PresenceReporter.ShouldSend(new Sent("a", 5_000, false, 0), "a", 5_000, false, 120_000, 0)); // paused stays quiet
    }
}
