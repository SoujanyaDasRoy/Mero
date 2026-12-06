using Mero.Core.Music;
using Mero.Core.Playback;
using Microsoft.UI.Xaml;
using Windows.Media;
using Windows.Storage.Streams;

namespace Mero.App;

/// <summary>The Windows media overlay and the keyboard's media keys.</summary>
public sealed class Smtc
{
    private readonly SystemMediaTransportControls _c;
    private readonly Microsoft.UI.Dispatching.DispatcherQueue _ui;
    private string? _shown;

    public Smtc(Window window)
    {
        _ui = window.DispatcherQueue;
        _c = SystemMediaTransportControlsInterop.GetForWindow(WinRT.Interop.WindowNative.GetWindowHandle(window));
        _c.IsEnabled = true;
        _c.IsPlayEnabled = _c.IsPauseEnabled = _c.IsNextEnabled = _c.IsPreviousEnabled = true;
        _c.ButtonPressed += (sender, e) => _ui.TryEnqueue(() =>
        {
            var p = Services.Player;
            switch (e.Button)
            {
                case SystemMediaTransportControlsButton.Play: p.Resume(); break;
                case SystemMediaTransportControlsButton.Pause: p.Pause(); break;
                case SystemMediaTransportControlsButton.Next: _ = p.NextAsync(); break;
                case SystemMediaTransportControlsButton.Previous: _ = p.PreviousAsync(); break;
            }
        });
        Services.Player.StateChanged += () => _ui.TryEnqueue(Update);
    }

    private void Update()
    {
        var p = Services.Player;
        _c.PlaybackStatus = p.Status switch
        {
            PlayerStatus.Playing => MediaPlaybackStatus.Playing,
            PlayerStatus.Paused => MediaPlaybackStatus.Paused,
            PlayerStatus.Loading => MediaPlaybackStatus.Changing,
            _ => p.Current == null ? MediaPlaybackStatus.Closed : MediaPlaybackStatus.Stopped,
        };
        var s = p.Current;
        if (s?.Id == _shown) return;
        _shown = s?.Id;
        var u = _c.DisplayUpdater;
        if (s == null) { u.ClearAll(); u.Update(); return; }
        u.Type = MediaPlaybackType.Music;
        u.MusicProperties.Title = s.Title;
        u.MusicProperties.Artist = s.Artist;
        u.MusicProperties.AlbumTitle = s.Album;
        if (Artwork.At(s.ThumbnailUrl, 512) is { } art) u.Thumbnail = RandomAccessStreamReference.CreateFromUri(new Uri(art));
        u.Update();
    }
}
