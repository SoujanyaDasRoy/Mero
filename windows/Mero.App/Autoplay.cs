using Mero.Core.Music;
using Mero.Core.Playback;

namespace Mero.App;

/// <summary>Infinite playback: when the last song of the queue starts, queue more like it, so the music does not just stop.</summary>
public sealed class Autoplay
{
    private string? _extendedFor;

    public Autoplay(Microsoft.UI.Dispatching.DispatcherQueue ui)
    {
        Services.Player.StateChanged += () => ui.TryEnqueue(Check);
    }

    private async void Check()
    {
        var p = Services.Player;
        var cur = p.Current;
        // Listening along, the friend's player chooses what comes next.
        if (Services.Friends?.Following is { Accepted: true }) return;
        if (cur == null || Mero.Core.Data.LocalSongs.IsLocal(cur.Id) || p.Status != PlayerStatus.Playing || p.Queue.PeekNext() != null || p.Queue.Repeat != RepeatMode.Off) return;
        if (_extendedFor == cur.Id) return;
        _extendedFor = cur.Id;
        try
        {
            var more = await Services.Radio.RadioFor(cur.Id, Recommender.TasteFrom(Services.Library, tauDays: 7.0));
            if (p.Current?.Id == cur.Id && more.Count > 0) p.Queue.Add(more.Take(20));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException)
        {
            _extendedFor = null; // try again on the next state change
        }
    }
}
