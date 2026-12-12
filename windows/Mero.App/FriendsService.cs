using Mero.Core.Data;
using Mero.Core.Friends;
using Mero.Core.Playback;
using Microsoft.UI.Dispatching;

namespace Mero.App;

/// <summary>
/// Friends while the app runs: tells the site what plays here (on a change, a heartbeat while playing), looks at friends
/// every 20 s (so requests and listen asks show up), and while listening along polls the host every 4 s and moves this
/// player to match. Any choice made here by hand (another song, a skip) ends listening along.
/// </summary>
public sealed class FriendsService
{
    private readonly FriendsApi _api;
    private readonly DispatcherQueue _ui;
    private readonly DispatcherQueueTimer _overviewTimer, _followTimer, _presenceTimer;
    private Sent? _sent;
    private int _listeners;
    private string? _expectedSongId; // the song the follower put on; anything else means the person chose
    private bool _busy;

    public FriendsOverview? Last { get; private set; }
    /// <summary>The friend being listened along with, and whether they have accepted.</summary>
    public Following? Following => Last?.Following;
    public event Action? Changed;

    public FriendsService(FriendsApi api, DispatcherQueue ui)
    {
        _api = api;
        _ui = ui;
        _overviewTimer = Every(TimeSpan.FromSeconds(20), () => _ = Refresh());
        _followTimer = Every(TimeSpan.FromSeconds(4), () => _ = Follow());
        _presenceTimer = Every(TimeSpan.FromSeconds(5), Report);
        Services.Player.StateChanged += () => _ui.TryEnqueue(() => { CheckHandChosen(); Report(); });
        _ = Refresh();
    }

    private DispatcherQueueTimer Every(TimeSpan every, Action tick)
    {
        var t = _ui.CreateTimer();
        t.Interval = every;
        t.Tick += (_, _) => tick();
        t.Start();
        return t;
    }

    private static string? Token => Services.IdStore.Account()?.Token;

    public async Task Refresh()
    {
        if (Token is not { } token) return;
        try
        {
            Last = await _api.Overview(token);
            Changed?.Invoke();
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or Mero.Core.Sync.LoggedOut or Mero.Core.Sync.SiteBusy) { }
    }

    /// <summary>Runs an action against the site and refreshes; returns the error to show, or null.</summary>
    public async Task<string?> Do(Func<FriendsApi, string, Task> action)
    {
        if (Token is not { } token) return "Turn on Mero ID in Settings to add friends.";
        try
        {
            await action(_api, token);
            await Refresh();
            return null;
        }
        catch (UnknownFriend) { return "No one on Mero has that username or friend link."; }
        catch (FriendPrivate) { return "They keep what they play private, so there's nothing to listen along to."; }
        catch (FriendSelf) { return "That's your own friend link."; }
        catch (Mero.Core.Sync.SiteBusy) { return "Mero's share site is busy. Try again in a bit."; }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException) { return "Couldn't reach Mero. Check your connection."; }
    }

    /// <summary>What plays here, told to friends (unless sharing is off or it is a file on this PC).</summary>
    private void Report()
    {
        if (Token is not { } token || Last is { Me.Share: false }) return;
        var p = Services.Player;
        if (p.Current is not { } song || LocalSongs.IsLocal(song.Id)) return;
        var playing = p.Status == PlayerStatus.Playing;
        var pos = (long)p.Position.TotalMilliseconds;
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (!PresenceReporter.ShouldSend(_sent, song.Id, pos, playing, now, _listeners)) return;
        _sent = new Sent(song.Id, pos, playing, now);
        _ = Task.Run(async () =>
        {
            try { _listeners = await _api.PutPresence(token, song.Id, song.Title, song.Artist, song.ThumbnailUrl, (long)p.Duration.TotalMilliseconds, pos, playing); }
            catch (Exception e) when (e is HttpRequestException or TaskCanceledException or Mero.Core.Sync.LoggedOut or Mero.Core.Sync.SiteBusy) { _sent = null; }
        });
    }

    private void CheckHandChosen()
    {
        if (Following is not { Accepted: true } f || _expectedSongId == null) return;
        if (Services.Player.Current?.Id is { } id && id != _expectedSongId && Services.Player.Status is PlayerStatus.Playing or PlayerStatus.Loading)
            _ = Stop(f.Host.Id); // the person picked something else: they are no longer listening along
    }

    public async Task Stop(long otherId)
    {
        _expectedSongId = null;
        await Do((api, t) => api.EndListen(t, otherId));
    }

    private async Task Follow()
    {
        if (_busy || Token is not { } token || Following is not { } f) return;
        _busy = true;
        try
        {
            var poll = await _api.Poll(token, f.Host.Id);
            if (poll == null) { _expectedSongId = null; await Refresh(); return; }
            var (accepted, now, host) = poll.Value;
            if (!accepted) return;
            var p = Services.Player;
            // Already on the friend's song: from here a different one is the person's own choice.
            if (host != null && p.Current?.Id == host.Video) _expectedSongId = host.Video;
            var step = ListenAlong.Next(host, now, new MyPlayback(p.Current?.Id, (long)p.Position.TotalMilliseconds, p.Status == PlayerStatus.Playing));
            switch (step.Action)
            {
                case ListenAction.Play:
                    _expectedSongId = step.Video;
                    var song = new Song(host!.Video, host.Title, host.Artist, "", (int)(host.DurationMs / 1000), host.Thumb);
                    await p.PlayAsync([song], 0, "LISTEN_ALONG");
                    if (step.PositionMs > 2_000) p.Seek(TimeSpan.FromMilliseconds(step.PositionMs + 1_000)); // the load took about a second
                    if (!step.Playing) p.Pause();
                    break;
                case ListenAction.Seek: p.Seek(TimeSpan.FromMilliseconds(step.PositionMs)); break;
                case ListenAction.Pause: p.Pause(); break;
                case ListenAction.Resume: p.Resume(); break;
                case ListenAction.HostGone: p.Pause(); break;
            }
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or Mero.Core.Sync.LoggedOut or Mero.Core.Sync.SiteBusy) { }
        finally { _busy = false; }
    }
}
