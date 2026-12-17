using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;

namespace Mero.App;

/// <summary>
/// The player along the bottom: the song on the left (click it to open Now Playing), the transport with a seek bar
/// and both times in the middle, and queue, volume and Now Playing on the right.
/// </summary>
public sealed class PlayerBar : UserControl
{
    private readonly Border _cover = Ui.Cover(null, 64, 12);
    private readonly Border _panel = new() { CornerRadius = new CornerRadius(28), Margin = new Thickness(16, 0, 28, 24), MaxWidth = 1500, HorizontalAlignment = HorizontalAlignment.Stretch, VerticalAlignment = VerticalAlignment.Bottom, BorderThickness = new Thickness(1) };
    private readonly Marquee _title = new("Nothing playing", 14, FontWeights.SemiBold, "OnBg");
    private readonly Marquee _artist = new("Nothing playing", 14, Microsoft.UI.Text.FontWeights.Normal, "OnSurfVar");
    private readonly Button _add, _like, _play, _shuffle, _repeat, _mute, _retry;
    private readonly SeekBar _seek = new() { HorizontalAlignment = HorizontalAlignment.Stretch, VerticalAlignment = VerticalAlignment.Center };
    private readonly SeekBar _volume = new() { Maximum = 100, Width = 104, VerticalAlignment = VerticalAlignment.Center };
    private readonly TextBlock _pos = Ui.Text("0:00", 13, null, "OnSurfVar"), _dur = Ui.Text("0:00", 13, null, "OnSurfVar");
    private readonly TextBlock _along = Ui.Text("Listening along", 13, FontWeights.SemiBold, "Accent");
    private readonly List<UIElement> _wide = [], _wider = [], _widest = [];
    private ColumnDefinition _scrubCol = null!;
    private UIElement _scrub = null!;
    private Button _open = null!;
    private bool _wasLiked;
    private string? _likeSong;
    private readonly DispatcherTimerWrap _tick;
    private bool _hooked;
    private string? _shownSong;
    private string _shownArtist = "Nothing playing";

    public event Action? Expand;
    public event Action? ToggleQueue;

    /// <summary>Narrow windows give up the extras in turn (volume slider, mute, add and queue, then the timeline), so the song and the transport keep their room.</summary>
    public void SetWidth(double width)
    {
        foreach (var e in _wide) e.Visibility = width < 1400 ? Visibility.Collapsed : Visibility.Visible;
        foreach (var e in _wider) e.Visibility = width < 1260 ? Visibility.Collapsed : Visibility.Visible;
        foreach (var e in _widest) e.Visibility = width < 1210 ? Visibility.Collapsed : Visibility.Visible;
        var timeline = width >= 1130;
        _scrub.Visibility = timeline ? Visibility.Visible : Visibility.Collapsed;
        _scrubCol.MinWidth = timeline ? 150 : 0;
        _scrubCol.Width = timeline ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
    }

    /// <summary>The bar's shadow falls on this element (the page behind it).</summary>
    public void CastShadowOn(UIElement receiver) => ((ThemeShadow)_panel.Shadow).Receivers.Add(receiver);

    public PlayerBar()
    {
        var p = Services.Player;
        _add = Ui.IconButton(Ui.AddCircle, "Add to playlist", () => AddMenu(), 38, 22, "OnSurfVar");
        _like = Ui.IconButton(Ui.Heart, "Like (Ctrl+L)", ToggleLike, 38, 22, "OnSurfVar");
        ((PathIcon)_like.Content).RenderTransform = new ScaleTransform();
        ((PathIcon)_like.Content).RenderTransformOrigin = new Windows.Foundation.Point(0.5, 0.5);
        _play = Ui.IconButton(Ui.Play, "Play or pause (Space)", p.TogglePause, 52, 28, "OnPrimary", "Primary");
        Ui.Colors(_play, "Primary", "PrimaryHover");
        _shuffle = Ui.IconButton(Ui.Shuffle, "Shuffle", () => { p.Queue.SetShuffle(!p.Queue.Shuffle); Refresh(); }, 38, 20, "OnSurfVar");
        _repeat = Ui.IconButton(Ui.Repeat, "Repeat", () => { p.Queue.Repeat = (RepeatMode)(((int)p.Queue.Repeat + 1) % 3); Refresh(); }, 38, 20, "OnSurfVar");
        var prev = Ui.IconButton(Ui.Prev, "Previous (Ctrl+←)", () => _ = p.PreviousAsync(), 40, 24);
        var next = Ui.IconButton(Ui.Next, "Next (Ctrl+→)", () => _ = p.NextAsync(), 40, 24);
        var queue = Ui.IconButton(Ui.Queue, "Up next", () => ToggleQueue?.Invoke(), 38, 20, "OnSurfVar");
        var expand = Ui.IconButton(Ui.Expand, "Now playing", () => Expand?.Invoke(), 38, 20, "OnSurfVar");
        _mute = Ui.IconButton(Ui.Volume, "Mute", () => { _volume.Value = _volume.Value > 0 ? 0 : 100; Volume(_volume.Value); }, 38, 20, "OnSurfVar");
        _volume.Value = 100;
        _volume.Changed += Volume;
        _retry = Ui.TextButton("Retry", false, () => _ = p.RetryAsync());
        _retry.Visibility = Visibility.Collapsed; _retry.Height = 28; _retry.Padding = new Thickness(12, 0, 12, 0);

        // left: the song
        var words = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
        words.Children.Add(_title); words.Children.Add(_artist);
        // a grid, not a stack: the words share what is left beside the cover; a long title slides
        var song = new Grid { ColumnSpacing = 16 };
        song.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        song.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        song.Children.Add(_cover);
        Grid.SetColumn(words, 1); song.Children.Add(words);
        var open = new Button { Content = song, HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch, Padding = new Thickness(4), CornerRadius = new CornerRadius(16), BorderThickness = new Thickness(0) };
        _open = open;
        Ui.Colors(open, "Clear", "Clear");
        open.Click += (_, _) => Expand?.Invoke();
        ToolTipService.SetToolTip(open, "Open Now Playing");
        var left = new Grid { ColumnSpacing = 4, VerticalAlignment = VerticalAlignment.Center };
        left.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        left.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        left.Children.Add(open);
        Grid.SetColumn(_retry, 1); left.Children.Add(_retry);

        // middle: the transport, then the timeline in the room that is left
        var transport = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, HorizontalAlignment = HorizontalAlignment.Center };
        foreach (var b in new UIElement[] { _shuffle, prev, _play, next, _repeat }) transport.Children.Add(b);
        _pos.Width = _dur.Width = 44; _pos.TextAlignment = TextAlignment.Right; _dur.TextAlignment = TextAlignment.Left; _pos.VerticalAlignment = _dur.VerticalAlignment = VerticalAlignment.Center;
        var scrub = new Grid { ColumnSpacing = 10, VerticalAlignment = VerticalAlignment.Center };
        scrub.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        scrub.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        scrub.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        scrub.Children.Add(_pos);
        Grid.SetColumn(_seek, 1); scrub.Children.Add(_seek);
        Grid.SetColumn(_dur, 2); scrub.Children.Add(_dur);

        // right
        _along.VerticalAlignment = VerticalAlignment.Center; _along.Margin = new Thickness(0, 0, 10, 0); _along.Visibility = Visibility.Collapsed;
        var right = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
        right.Children.Add(_along); right.Children.Add(_add); right.Children.Add(_like); right.Children.Add(queue); right.Children.Add(_mute); right.Children.Add(_volume); right.Children.Add(expand);
        _volume.Margin = new Thickness(4, 0, 8, 0);
        _wide.Add(_volume); _wider.Add(_mute); _widest.AddRange([_add, queue]);

        var grid = new Grid { Height = 88, Padding = new Thickness(14, 0, 20, 0), ColumnSpacing = 24 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1.6, GridUnitType.Star), MinWidth = 220 });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        grid.ColumnDefinitions.Add(_scrubCol = new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star), MinWidth = 150 }); // the timeline grows and shrinks
        _scrub = scrub;
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); // the right-hand controls take what they need, so none is clipped out of reach
        grid.Children.Add(left);
        Grid.SetColumn(transport, 1); grid.Children.Add(transport);
        Grid.SetColumn(scrub, 2); grid.Children.Add(scrub);
        Grid.SetColumn(right, 3); grid.Children.Add(right);
        _panel.Shadow = new ThemeShadow();
        _panel.Translation = new System.Numerics.Vector3(0, 0, 36);

        _panel.Child = grid;
        ApplyMaterial();
        Content = _panel;

        _seek.Committed += v => p.Seek(TimeSpan.FromSeconds(v));
        _seek.Changed += v => _pos.Text = Ui.Time(TimeSpan.FromSeconds(v));
        p.StateChanged += () => DispatcherQueue.TryEnqueue(Refresh);
        p.Queue.Changed += () => DispatcherQueue.TryEnqueue(Refresh);
        Services.LibraryChanged += Refresh;
        _tick = new DispatcherTimerWrap(DispatcherQueue, TimeSpan.FromMilliseconds(250), Tick);
        Refresh();
    }

    /// <summary>The bar floats over the page on frosted glass: the page shows through it, blurred.</summary>
    public void ApplyMaterial()
    {
        var dark = Theme.Dark;
        // dark: charcoal #19191C glass, the blurred page showing through; light: warm paper glass
        _panel.Background = dark
            ? new AcrylicBrush { TintColor = Theme.Argb(0xFF19191C), TintOpacity = 0.42, TintLuminosityOpacity = 0.55, FallbackColor = Theme.Argb(0xE619191C) }
            : Ui.Glass(0.55);
        PaintAdd();
        _panel.BorderBrush = new SolidColorBrush(Windows.UI.Color.FromArgb(dark ? (byte)0x26 : (byte)0x26, dark ? (byte)255 : (byte)0, dark ? (byte)255 : (byte)0, dark ? (byte)255 : (byte)0));
    }

    private void Volume(double v)
    {
        Services.Player.Volume = (float)(v / 100);
        Ui.SetIcon(_mute, v == 0 ? Ui.Mute : Ui.Volume);
    }

    /// <summary>The plus sits like its neighbours: a plain icon, a faint wash under the pointer.</summary>
    private void PaintAdd() => Ui.Colors(_add, "Clear", "IconHover", "Surf3");

    private void AddMenu()
    {
        if (Services.Player.Current is not { } song) return;
        var lib = Services.Library;
        var m = new MenuFlyout();
        void Put(string text, Action go) { var i = new MenuFlyoutItem { Text = text }; i.Click += (_, _) => { lib.EnsureSong(song); go(); Services.NotifyLibraryChanged(); }; m.Items.Add(i); }
        foreach (var pl in lib.Playlists().Where(x => x.GroupCode == null)) Put(pl.Name, () => lib.AddToPlaylist(pl.Id, song));
        if (m.Items.Count > 0) m.Items.Add(new MenuFlyoutSeparator());
        Put("New playlist with this song", () => lib.AddToPlaylist(lib.CreatePlaylist(song.Title), song));
        m.ShowAt(_add);
    }

    /// <summary>The heart settles with a small pop when it fills.</summary>
    private static void Pop(PathIcon icon)
    {
        if (icon.RenderTransform is not ScaleTransform st) return;
        var sb = new Storyboard();
        foreach (var axis in new[] { "ScaleX", "ScaleY" })
        {
            var a = new DoubleAnimationUsingKeyFrames();
            a.KeyFrames.Add(new LinearDoubleKeyFrame { KeyTime = TimeSpan.Zero, Value = 0.7 });
            a.KeyFrames.Add(new EasingDoubleKeyFrame { KeyTime = TimeSpan.FromMilliseconds(110), Value = 1.2, EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });
            a.KeyFrames.Add(new EasingDoubleKeyFrame { KeyTime = TimeSpan.FromMilliseconds(200), Value = 1, EasingFunction = new CubicEase { EasingMode = EasingMode.EaseInOut } });
            Storyboard.SetTarget(a, st); Storyboard.SetTargetProperty(a, axis);
            sb.Children.Add(a);
        }
        sb.Begin();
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
        _dur.Text = dur > 0 ? Ui.Time(p.Duration) : "";
        if (_seek.Dragging) return;
        _seek.Value = Math.Min(p.Position.TotalSeconds, _seek.Maximum);
        _pos.Text = Ui.Time(p.Position);
    }

    private void Refresh()
    {
        var p = Services.Player;
        var s = p.Current;
        if (s?.Id != _shownSong)
        {
            _shownSong = s?.Id;
            Ui.SetCover(_cover, s?.ThumbnailUrl, 120);
            _title.Text = s?.Title ?? "Nothing playing";
            _shownArtist = s?.Artist ?? "Nothing playing";
            ToolTipService.SetToolTip(_open, s == null ? "Nothing playing" : s.Title + "\n" + s.Artist + "\nOpen Now Playing");
        }
        var host = Services.Friends?.Following is { Accepted: true } f ? f.Host.Name : null;
        var failed = p.Status == PlayerStatus.Failed;
        var status = failed ? "Couldn't play this one" : p.Status == PlayerStatus.Loading ? "Loading…" : null;
        _artist.Text = status ?? (host == null ? _shownArtist : _shownArtist + " · with " + host);
        _artist.Color = Ui.B(failed ? "Error" : "OnSurfVar");
        _along.Visibility = host == null ? Visibility.Collapsed : Visibility.Visible;
        Ui.SetIcon(_play, p.Status == PlayerStatus.Playing ? Ui.Pause : Ui.Play);
        _add.IsEnabled = s != null;
        var liked = s != null && Services.Library.IsLiked(s.Id);
        Ui.SetIcon(_like, liked ? Ui.HeartFill : Ui.Heart);
        ((PathIcon)_like.Content).Foreground = Ui.IconBrush(liked ? "Accent" : "OnSurfVar");
        if (liked && !_wasLiked && s?.Id == _likeSong) Pop((PathIcon)_like.Content);
        _wasLiked = liked; _likeSong = s?.Id;
        ((PathIcon)_shuffle.Content).Foreground = Ui.IconBrush(p.Queue.Shuffle ? "Accent" : "OnSurfVar");
        Ui.SetIcon(_repeat, p.Queue.Repeat == RepeatMode.One ? Ui.RepeatOne : Ui.Repeat);
        ((PathIcon)_repeat.Content).Foreground = Ui.IconBrush(p.Queue.Repeat == RepeatMode.Off ? "OnSurfVar" : "Accent");
        _retry.Visibility = failed ? Visibility.Visible : Visibility.Collapsed;
        Tick();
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
