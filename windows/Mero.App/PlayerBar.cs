using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Data;
using Microsoft.UI.Xaml.Input;

namespace Mero.App;

/// <summary>The phone's mini-player, full width: cover, title, like, transport, seek, queue, volume, expand.</summary>
public sealed class PlayerBar : UserControl
{
    private readonly Border _cover = Ui.Cover(null, 56, 12);
    private readonly TextBlock _title = Ui.Text("Nothing playing", 15, FontWeights.SemiBold);
    private readonly TextBlock _artist = Ui.Text("Pick a song to start", 13, null, "OnSurfVar");
    private readonly Button _like, _play, _shuffle, _repeat, _mute;
    private readonly Slider _seek = new() { Minimum = 0, Maximum = 1, MinWidth = 200, HorizontalAlignment = HorizontalAlignment.Stretch, VerticalAlignment = VerticalAlignment.Center };
    private readonly Slider _volume = new() { Minimum = 0, Maximum = 100, Value = 100, Width = 96, VerticalAlignment = VerticalAlignment.Center };
    private readonly TextBlock _pos = Ui.Text("0:00", 12, null, "OnSurfVar");
    private readonly TextBlock _dur = Ui.Text("0:00", 12, null, "OnSurfVar");
    private readonly TextBlock _error = Ui.Text("", 12, null, "Error");
    private readonly Button _retry = new() { Content = "Retry", Visibility = Visibility.Collapsed, Padding = new Thickness(10, 0, 10, 0), Height = 24, FontSize = 12 };
    private readonly DispatcherTimerWrap _tick;
    private readonly Border _along = new() { Visibility = Visibility.Collapsed, Height = 32, CornerRadius = new CornerRadius(16), Padding = new Thickness(14, 0, 14, 0), VerticalAlignment = VerticalAlignment.Center };
    private bool _dragging, _hooked;
    private string? _shownSong;
    private string _shownArtist = "Pick a song to start";

    public event Action? Expand;
    public event Action? ToggleQueue;

    public PlayerBar()
    {
        var p = Services.Player;
        _like = Ui.IconButton(Ui.Heart, "Like", ToggleLike, 36, 16, "OnSurfVar");
        _play = Ui.IconButton(Ui.Play, "Play", p.TogglePause, 48, 20, "OnAccent", "Accent");
        _shuffle = Ui.IconButton(Ui.Shuffle, "Shuffle", () => { p.Queue.SetShuffle(!p.Queue.Shuffle); Refresh(); }, 36, 16, "OnSurfVar");
        _repeat = Ui.IconButton(Ui.Repeat, "Repeat", () => { p.Queue.Repeat = (RepeatMode)(((int)p.Queue.Repeat + 1) % 3); Refresh(); }, 36, 16, "OnSurfVar");
        var prev = Ui.IconButton(Ui.Prev, "Previous", () => _ = p.PreviousAsync(), 40, 18);
        var next = Ui.IconButton(Ui.Next, "Next", () => _ = p.NextAsync(), 40, 18);
        var queue = Ui.IconButton(Ui.Queue, "Queue", () => ToggleQueue?.Invoke(), 36, 16, "OnSurfVar");
        var expand = Ui.IconButton(Ui.Expand, "Now playing", () => Expand?.Invoke(), 36, 16, "OnSurfVar");
        _mute = Ui.IconButton(Ui.Volume, "Mute", () => { _volume.Value = _volume.Value > 0 ? 0 : 100; }, 36, 16, "OnSurfVar");
        _volume.ValueChanged += (_, e) => { p.Volume = (float)(e.NewValue / 100); ((FontIcon)_mute.Content).Glyph = e.NewValue == 0 ? Ui.Mute : Ui.Volume; };
        _retry.Click += (_, _) => _ = p.RetryAsync();

        // left
        var status = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
        status.Children.Add(_error);
        status.Children.Add(_retry);
        var titles = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2, Width = 200 };
        titles.Children.Add(_title);
        titles.Children.Add(_artist);
        titles.Children.Add(status);
        var left = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12, VerticalAlignment = VerticalAlignment.Center };
        left.Children.Add(_cover);
        left.Children.Add(titles);
        left.Children.Add(_like);

        // centre
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, HorizontalAlignment = HorizontalAlignment.Center };
        foreach (var b in new UIElement[] { _shuffle, prev, _play, next, _repeat }) buttons.Children.Add(b);
        var seekRow = new Grid { ColumnSpacing = 10, MaxWidth = 640 };
        seekRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        seekRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        seekRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _pos.VerticalAlignment = VerticalAlignment.Center; _dur.VerticalAlignment = VerticalAlignment.Center;
        _pos.Width = 44; _pos.TextAlignment = TextAlignment.Right;
        _dur.Width = 44;
        seekRow.Children.Add(_pos);
        Grid.SetColumn(_seek, 1); seekRow.Children.Add(_seek);
        Grid.SetColumn(_dur, 2); seekRow.Children.Add(_dur);
        var centre = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 0 };
        centre.Children.Add(buttons);
        centre.Children.Add(seekRow);

        // right
        var right = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
        _along.Background = Ui.B("SecContainer");
        _along.Child = Ui.Text("Listening along", 12, FontWeights.Bold);
        ((TextBlock)_along.Child).VerticalAlignment = VerticalAlignment.Center;
        right.Children.Add(_along);
        right.Children.Add(queue);
        right.Children.Add(_mute);
        right.Children.Add(_volume);
        right.Children.Add(expand);

        var grid = new Grid { ColumnSpacing = 16, Padding = new Thickness(16, 10, 16, 10), MinHeight = 92 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star), MinWidth = 260 });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(2, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.Children.Add(left);
        Grid.SetColumn(centre, 1); grid.Children.Add(centre);
        Grid.SetColumn(right, 2); grid.Children.Add(right);

        Content = new Border { Background = Ui.B("Surf2"), CornerRadius = new CornerRadius(20), Margin = new Thickness(12, 0, 12, 12), Child = grid };

        _seek.AddHandler(PointerPressedEvent, new PointerEventHandler((_, _) => _dragging = true), true);
        _seek.AddHandler(PointerReleasedEvent, new PointerEventHandler((_, _) =>
        {
            _dragging = false;
            p.Seek(TimeSpan.FromSeconds(_seek.Value));
        }), true);
        _seek.AddHandler(PointerCaptureLostEvent, new PointerEventHandler((_, _) => _dragging = false), true);
        _seek.ValueChanged += (_, e) => { if (_dragging) _pos.Text = Ui.Time(TimeSpan.FromSeconds(e.NewValue)); };
        _seek.ThumbToolTipValueConverter = new SecondsConverter();

        p.StateChanged += () => DispatcherQueue.TryEnqueue(Refresh);
        p.Queue.Changed += () => DispatcherQueue.TryEnqueue(Refresh);
        Services.LibraryChanged += Refresh;
        _tick = new DispatcherTimerWrap(DispatcherQueue, TimeSpan.FromMilliseconds(250), Tick);
        Refresh();
    }

    private void ToggleLike()
    {
        if (Services.Player.Current is { } s) { Services.Library.ToggleLiked(s); Services.NotifyLibraryChanged(); }
    }

    private void Tick()
    {
        if (!_hooked && Services.Friends != null) { _hooked = true; Services.Friends.Changed += () => DispatcherQueue.TryEnqueue(Refresh); }
        var p = Services.Player;
        var dur = p.Duration.TotalSeconds;
        if (dur > 0 && _seek.Maximum != dur) _seek.Maximum = dur;
        if (_dragging) return;
        _seek.Value = Math.Min(p.Position.TotalSeconds, _seek.Maximum);
        _pos.Text = Ui.Time(p.Position);
        _dur.Text = Ui.Time(p.Duration);
    }

    private void Refresh()
    {
        var p = Services.Player;
        var s = p.Current;
        if (s?.Id != _shownSong)
        {
            _shownSong = s?.Id;
            Ui.SetCover(_cover, s?.ThumbnailUrl, 112);
            _title.Text = s?.Title ?? "Nothing playing";
            _shownArtist = s?.Artist ?? "Pick a song to start";
        }
        var host = Services.Friends?.Following is { Accepted: true } f ? f.Host.Name : null;
        _artist.Text = host == null ? _shownArtist : _shownArtist + " · with " + host;
        _along.Visibility = host == null ? Visibility.Collapsed : Visibility.Visible;
        ((FontIcon)_play.Content).Glyph = p.Status == PlayerStatus.Playing ? Ui.Pause : Ui.Play;
        var liked = s != null && Services.Library.IsLiked(s.Id);
        ((FontIcon)_like.Content).Glyph = liked ? Ui.HeartFill : Ui.Heart;
        ((FontIcon)_like.Content).Foreground = Ui.B(liked ? "Accent" : "OnSurfVar");
        ((FontIcon)_shuffle.Content).Foreground = Ui.B(p.Queue.Shuffle ? "Accent" : "OnSurfVar");
        ((FontIcon)_repeat.Content).Glyph = p.Queue.Repeat == RepeatMode.One ? Ui.RepeatOne : Ui.Repeat;
        ((FontIcon)_repeat.Content).Foreground = Ui.B(p.Queue.Repeat == RepeatMode.Off ? "OnSurfVar" : "Accent");
        var failed = p.Status == PlayerStatus.Failed;
        _error.Text = failed ? "Couldn't play this one" : p.Status == PlayerStatus.Loading ? "Loading…" : "";
        _error.Foreground = Ui.B(failed ? "Error" : "OnSurfVar");
        _retry.Visibility = failed ? Visibility.Visible : Visibility.Collapsed;
        Tick();
    }

    private sealed class SecondsConverter : IValueConverter
    {
        public object Convert(object value, Type targetType, object parameter, string language) => Ui.Time(TimeSpan.FromSeconds((double)value));
        public object ConvertBack(object value, Type targetType, object parameter, string language) => throw new NotSupportedException();
    }
}

/// <summary>A dispatcher timer that does not need a parent element.</summary>
public sealed class DispatcherTimerWrap
{
    private readonly Microsoft.UI.Dispatching.DispatcherQueueTimer _timer; // held so it is not collected

    public DispatcherTimerWrap(Microsoft.UI.Dispatching.DispatcherQueue queue, TimeSpan every, Action tick)
    {
        _timer = queue.CreateTimer();
        _timer.Interval = every;
        _timer.Tick += (_, _) => tick();
        _timer.Start();
    }
}
