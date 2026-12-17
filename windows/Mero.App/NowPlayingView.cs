using Mero.Core.Data;
using Mero.Core.Music;
using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

/// <summary>
/// Now Playing, full window (design canvas "Mero for Windows redesign"): cover and every control on the left; Lyrics, Up next
/// and Related on the right. An overlay over the whole window, never a destination.
/// </summary>
public sealed class NowPlayingView : UserControl
{
    private readonly Border _cover = Ui.Cover(null, 400, 32, 800);
    private readonly TextBlock _title = Ui.Text("", 30, FontWeights.ExtraBold, "OnBg", 1);
    private readonly TextBlock _artist = Ui.Text("", 16, FontWeights.SemiBold, "OnSurfVar", 1);
    private readonly Button _like, _play, _shuffle, _repeat;
    private readonly Slider _seek = new() { Minimum = 0, Maximum = 1, HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBlock _pos = Ui.Text("0:00", 12, null, "OnSurfVar");
    private readonly TextBlock _dur = Ui.Text("0:00", 12, null, "OnSurfVar");
    private readonly Border _along = new() { Visibility = Visibility.Collapsed, HorizontalAlignment = HorizontalAlignment.Right };
    private readonly TextBlock _source = Ui.Text("", 13, FontWeights.Bold, "OnSurfVar");
    private readonly StackPanel _related = new() { Spacing = 2 };
    private bool _dragging, _hooked;
    private string? _relatedFor;
    private readonly Grid _body = new();
    private readonly StackPanel _lyrics = new() { Spacing = 14, Padding = new Thickness(8, 40, 8, 200) };
    private readonly ScrollViewer _lyricsScroll = new() { VerticalScrollBarVisibility = ScrollBarVisibility.Hidden };
    private readonly ListView _queue = new() { CanReorderItems = true, AllowDrop = true, SelectionMode = ListViewSelectionMode.None };
    private readonly Border _tabs = new();
    private readonly Border _page = new();
    private readonly List<(long At, TextBlock Block)> _lines = [];
    private string? _song;
    private int _current = -1;
    private bool _synced;
    private string _tab = "Lyrics";
    private CancellationTokenSource? _lyricsLoad;
    private readonly DispatcherTimerWrap _tick;
    /// <summary>Glass: the cover, fetched tiny and stretched, under in-app acrylic (a real blur) and a veil.</summary>
    private readonly Image _glassArt = new() { Stretch = Stretch.UniformToFill, Opacity = 0.9 };
    private readonly Border _glassVeil = new();
    public static bool GlassOn => Services.Library.GetString("glass", "on") == "on";
    private readonly Grid _lyricsPage = new();
    private const double BaseLyricSize = 30, MinScale = 0.7, MaxScale = 1.8;

    public event Action? Close;

    public NowPlayingView()
    {
        var p = Services.Player;
        _like = Ui.IconButton(Ui.Heart, "Like", ToggleLike, 44, 20, "OnSurfVar", "Hover");
        _shuffle = Ui.IconButton(Ui.Shuffle, "Shuffle", () => { p.Queue.SetShuffle(!p.Queue.Shuffle); RefreshState(); }, 44, 18, "OnSurfVar");
        _repeat = Ui.IconButton(Ui.Repeat, "Repeat", () => { p.Queue.Repeat = (RepeatMode)(((int)p.Queue.Repeat + 1) % 3); RefreshState(); }, 44, 18, "OnSurfVar");
        var prev = Ui.IconButton(Ui.Prev, "Previous", () => _ = p.PreviousAsync(), 56, 22, "OnBg", "Hover");
        var next = Ui.IconButton(Ui.Next, "Next", () => _ = p.NextAsync(), 56, 22, "OnBg", "Hover");
        _play = Ui.IconButton(Ui.Play, "Play", p.TogglePause, 80, 30, "OnAccent", "Accent");
        _play.CornerRadius = new CornerRadius(28);
        _title.TextTrimming = TextTrimming.CharacterEllipsis; _artist.TextTrimming = TextTrimming.CharacterEllipsis;

        var titles = new Grid { ColumnSpacing = 12 };
        titles.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        titles.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var words = new StackPanel { Spacing = 4, VerticalAlignment = VerticalAlignment.Center };
        words.Children.Add(_title);
        words.Children.Add(_artist);
        titles.Children.Add(words);
        Grid.SetColumn(_like, 1); titles.Children.Add(_like);

        _pos.HorizontalAlignment = HorizontalAlignment.Left;
        _dur.HorizontalAlignment = HorizontalAlignment.Right;
        var times = new Grid();
        times.Children.Add(_pos);
        times.Children.Add(_dur);
        var progress = new StackPanel { Spacing = 0 };
        progress.Children.Add(_seek);
        progress.Children.Add(times);
        _seek.AddHandler(UIElement.PointerPressedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, _) => _dragging = true), true);
        _seek.AddHandler(UIElement.PointerReleasedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, _) => { _dragging = false; p.Seek(TimeSpan.FromSeconds(_seek.Value)); }), true);
        _seek.AddHandler(UIElement.PointerCaptureLostEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, _) => _dragging = false), true);
        _seek.ValueChanged += (_, e) => { if (_dragging) _pos.Text = Ui.Time(TimeSpan.FromSeconds(e.NewValue)); };

        var controls = new Grid();
        for (var i = 0; i < 5; i++) controls.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var buttons = new Button[] { _shuffle, prev, _play, next, _repeat };
        for (var i = 0; i < buttons.Length; i++) { buttons[i].HorizontalAlignment = HorizontalAlignment.Center; Grid.SetColumn(buttons[i], i); controls.Children.Add(buttons[i]); }

        var left = new StackPanel { Spacing = 22, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center, Width = 400, Margin = new Thickness(0, 56, 0, 24) };
        left.Children.Add(_cover);
        left.Children.Add(titles);
        left.Children.Add(progress);
        left.Children.Add(controls);

        var tabRow = new Grid { Margin = new Thickness(0, 0, 0, 14) };
        tabRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tabRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var tabs = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        void Tabs()
        {
            tabs.Children.Clear();
            foreach (var name in new[] { "Lyrics", "Up next", "Related" }) tabs.Children.Add(Tab(name, name == _tab, () => { _tab = name; Tabs(); ShowTab(); }));
        }
        Tabs();
        tabRow.Children.Add(tabs);
        Grid.SetColumn(_along, 1); tabRow.Children.Add(_along);

        _lyricsScroll.Content = _lyrics;
        // Ctrl + mouse wheel resizes, like the phone's pinch.
        _lyricsScroll.AddHandler(UIElement.PointerWheelChangedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, e) =>
        {
            if (!e.KeyModifiers.HasFlag(Windows.System.VirtualKeyModifiers.Control)) return;
            Zoom(e.GetCurrentPoint(_lyricsScroll).Properties.MouseWheelDelta > 0 ? 0.1 : -0.1);
            e.Handled = true;
        }), true);
        var tools = new Grid { Margin = new Thickness(0, 12, 0, 0), ColumnSpacing = 8 };
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        tools.Children.Add(TextTool("A−", "Smaller text", () => Zoom(-0.1)));
        var bigger = TextTool("A+", "Larger text", () => Zoom(0.1));
        Grid.SetColumn(bigger, 1); tools.Children.Add(bigger);
        var wrong = TextTool("Wrong lyrics?", "Search with your own words", WrongLyrics);
        wrong.Width = double.NaN; wrong.Padding = new Thickness(14, 0, 14, 0);
        Grid.SetColumn(wrong, 2); tools.Children.Add(wrong);
        _source.HorizontalAlignment = HorizontalAlignment.Right; _source.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(_source, 3); tools.Children.Add(_source);
        _lyricsPage.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        _lyricsPage.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _lyricsPage.Children.Add(_lyricsScroll);
        Grid.SetRow(tools, 1); _lyricsPage.Children.Add(tools);

        var right = new Grid { Margin = new Thickness(24, 40, 56, 32) };
        right.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        right.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        right.Children.Add(tabRow);
        Grid.SetRow(_page, 1); right.Children.Add(_page);

        var close = Ui.IconButton(Ui.Collapse, "Close", () => Close?.Invoke(), 44, 20, "OnBg", "Hover");
        close.HorizontalAlignment = HorizontalAlignment.Left; close.VerticalAlignment = VerticalAlignment.Top; close.Margin = new Thickness(24, 20, 0, 0);

        _body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(560) });
        _body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        _body.Children.Add(left);
        Grid.SetColumn(right, 1); _body.Children.Add(right);
        var root = new Grid { Background = Ui.B("PlayerTint") };
        root.Children.Add(_glassArt);
        root.Children.Add(_glassVeil);
        root.Children.Add(_body);
        ApplyGlass();
        root.Children.Add(close);
        Content = root;

        _queue.DragItemsCompleted += OnReordered;
        p.StateChanged += () => DispatcherQueue.TryEnqueue(Refresh);
        p.Queue.Changed += () => DispatcherQueue.TryEnqueue(() => { Refresh(); BuildQueue(); });
        Services.LibraryChanged += () => DispatcherQueue.TryEnqueue(RefreshState);
        _tick = new DispatcherTimerWrap(DispatcherQueue, TimeSpan.FromMilliseconds(250), Tick);
        ShowTab();
        // A song restored at start raises no event, so look now and whenever this opens.
        Refresh();
        IsVisibleChanged();
        // The cover takes what the window can give: never so big that the controls fall off the bottom.
        root.SizeChanged += (_, e) =>
        {
            var side = Math.Clamp(Math.Min(e.NewSize.Height - 340, e.NewSize.Width * 0.45 - 140), 160, 400);
            _cover.Width = _cover.Height = side;
            left.Width = side;
            _body.ColumnDefinitions[0].Width = new GridLength(Math.Min(560, side + 160));
        };
    }

    /// <summary>A tab: filled when open, plain otherwise.</summary>
    private static Border Tab(string text, bool on, Action click)
    {
        var t = Ui.Text(text, 14, FontWeights.Bold, on ? "OnBg" : "OnSurfVar");
        t.VerticalAlignment = VerticalAlignment.Center;
        var c = new Border { Height = 40, CornerRadius = new CornerRadius(20), Padding = new Thickness(20, 0, 20, 0), Background = Ui.B(on ? "Surf4" : "Clear"), Child = t };
        c.Tapped += (_, _) => click();
        return c;
    }

    private void ToggleLike()
    {
        if (Services.Player.Current is { } s) { Services.Library.ToggleLiked(s); Services.NotifyLibraryChanged(); }
    }

    /// <summary>The "Listening along with …" pill, while following a friend.</summary>
    private void Along()
    {
        if (Services.Friends?.Following is not { Accepted: true } f) { _along.Visibility = Visibility.Collapsed; return; }
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
        row.Children.Add(Ui.Text("Listening along with " + f.Host.Name, 13, FontWeights.Bold));
        var stop = new Button
        {
            Content = Ui.Text("Stop", 12, FontWeights.Bold), Height = 28, Padding = new Thickness(12, 0, 12, 0), CornerRadius = new CornerRadius(14),
            Background = Ui.B("Surf4"), BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Center,
        };
        stop.Click += async (_, _) => await Services.Friends!.Stop(f.Host.Id);
        row.Children.Add(stop);
        _along.Child = row;
        _along.Height = 40; _along.CornerRadius = new CornerRadius(20); _along.Padding = new Thickness(16, 0, 6, 0);
        _along.Background = new Microsoft.UI.Xaml.Media.SolidColorBrush(Theme.Argb(0x40000000));
        _along.Visibility = Visibility.Visible;
    }

    private static Button TextTool(string text, string tip, Action click)
    {
        var b = new Button { Content = Ui.Text(text, 13, FontWeights.Bold, "OnBg"), Width = 44, Height = 36, Padding = new Thickness(0), CornerRadius = new CornerRadius(18), Background = Ui.B("Hover"), BorderThickness = new Thickness(0) };
        ToolTipService.SetToolTip(b, tip);
        AutomationHelper.Name(b, tip);
        b.Click += (_, _) => click();
        return b;
    }

    /// <summary>Shows or hides the glass and points it at the current cover (Settings › Appearance › Glass player).</summary>
    public void ApplyGlass()
    {
        var on = GlassOn;
        var art = on ? Artwork.At(Services.Player.Current?.ThumbnailUrl, 64) : null;
        _glassArt.Source = art == null ? null : new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(new Uri(art)) { DecodePixelWidth = 48 };
        _glassArt.Visibility = art == null ? Visibility.Collapsed : Visibility.Visible;
        _glassVeil.Visibility = _glassArt.Visibility;
        _glassVeil.Background = new Microsoft.UI.Xaml.Media.AcrylicBrush
        {
            TintColor = Theme.Dark ? Theme.Argb(0xFF0E0E10) : Theme.Argb(0xFFFFFFFF),
            TintOpacity = Theme.Dark ? 0.45 : 0.55,
            TintLuminosityOpacity = Theme.Dark ? 0.55 : 0.75,
            FallbackColor = Theme.Dark ? Theme.Argb(0xE0141218) : Theme.Argb(0xE0FFF8F5),
        };
    }

    private void IsVisibleChanged() =>
        RegisterPropertyChangedCallback(VisibilityProperty, (_, _) => { if (Visibility == Visibility.Visible) Refresh(); });

    private void ShowTab()
    {
        if (_tab == "Lyrics") _page.Child = _lyricsPage;
        else if (_tab == "Up next") { BuildQueue(); _page.Child = _queue; }
        else { _ = BuildRelated(); _page.Child = new ScrollViewer { Content = _related, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; }
    }

    /// <summary>Play, like, shuffle and repeat as they are now.</summary>
    private void RefreshState()
    {
        var p = Services.Player;
        ((FontIcon)_play.Content).Glyph = p.Status == PlayerStatus.Playing ? Ui.Pause : Ui.Play;
        var liked = p.Current != null && Services.Library.IsLiked(p.Current.Id);
        ((FontIcon)_like.Content).Glyph = liked ? Ui.HeartFill : Ui.Heart;
        ((FontIcon)_like.Content).Foreground = Ui.B(liked ? "Accent" : "OnSurfVar");
        ((FontIcon)_shuffle.Content).Foreground = Ui.B(p.Queue.Shuffle ? "Accent" : "OnSurfVar");
        ((FontIcon)_repeat.Content).Glyph = p.Queue.Repeat == RepeatMode.One ? Ui.RepeatOne : Ui.Repeat;
        ((FontIcon)_repeat.Content).Foreground = Ui.B(p.Queue.Repeat == RepeatMode.Off ? "OnSurfVar" : "Accent");
        Along();
    }

    private void Refresh()
    {
        RefreshState();
        var s = Services.Player.Current;
        if (s?.Id == _song) return;
        _song = s?.Id;
        _title.Text = s?.Title ?? "";
        _artist.Text = s == null ? "" : s.Album.Length > 0 ? s.Artist + " · " + s.Album : s.Artist;
        _source.Text = "";
        _relatedFor = null;
        if (_tab == "Related") _ = BuildRelated();
        Ui.SetCover(_cover, s?.ThumbnailUrl, 700);
        ApplyGlass();
        _lyrics.Children.Clear(); _lines.Clear(); _current = -1;
        _lyricsLoad?.Cancel();
        if (s == null) return;
        _lyricsLoad = new CancellationTokenSource();
        _ = LoadLyrics(s, _lyricsLoad.Token);
    }

    private async Task LoadLyrics(Song s, CancellationToken ct)
    {
        _lyrics.Children.Add(Ui.Text("Looking for lyrics…", 16, null, "OnSurfVar"));
        Lyrics l;
        try { l = await Services.Lyrics.LyricsFor(s, ct); }
        catch (Exception) when (!ct.IsCancellationRequested) { l = Lyrics.None; }
        catch (OperationCanceledException) { return; }
        if (ct.IsCancellationRequested) return;
        ShowLyrics(l);
    }

    private double Scale => double.TryParse(Services.Library.GetPrefJson("lyrics_scale") is { } j ? System.Text.Json.Nodes.JsonNode.Parse(j)?["v"]?.ToString() : null,
        System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var s) ? Math.Clamp(s, MinScale, MaxScale) : 1;

    /// <summary>Resizes the lyrics and remembers it; the phone reads the same setting through sync.</summary>
    private void Zoom(double by)
    {
        var scale = Math.Round(Math.Clamp(Scale + by, MinScale, MaxScale), 2);
        Services.Library.PutPrefJson("lyrics_scale", new System.Text.Json.Nodes.JsonObject { ["t"] = "f", ["v"] = scale }.ToJsonString());
        foreach (var (_, block) in _lines) block.FontSize = BaseLyricSize * scale;
        Services.NotifyLibraryChanged();
    }

    private async void WrongLyrics()
    {
        if (Services.Player.Current is not { } song) return;
        var q = new TextBox { Header = "Words from the song, or its title and artist", Text = song.Title + " " + song.Artist, MinWidth = 340 };
        var dialog = new ContentDialog { Title = "Search lyrics", Content = q, PrimaryButtonText = "Search", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary, XamlRoot = XamlRoot, Background = Ui.B("Surf2") };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary || q.Text.Trim().Length == 0) return;
        _lyricsLoad?.Cancel();
        _lyricsLoad = new CancellationTokenSource();
        var ct = _lyricsLoad.Token;
        _lyrics.Children.Clear();
        _lyrics.Children.Add(Ui.Text("Looking for lyrics…", 16, null, "OnSurfVar"));
        try { ShowLyrics(await Services.Lyrics.Search(song, q.Text.Trim(), ct)); }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException)
        {
            if (!ct.IsCancellationRequested) { _lyrics.Children.Clear(); _lyrics.Children.Add(Ui.Text("Couldn't search. Check your connection.", 16, null, "OnSurfVar")); }
        }
    }

    private void ShowLyrics(Lyrics l)
    {
        _lyrics.Children.Clear(); _lines.Clear(); _current = -1;
        _synced = l.Synced;
        _source.Text = l.IsEmpty ? "" : (l.Synced ? "Synced lyrics" : "Lyrics") + " · LRCLIB";
        if (l.IsEmpty) { _lyrics.Children.Add(Ui.Text("No lyrics for this one.", 16, null, "OnSurfVar")); return; }
        foreach (var line in l.Lines)
        {
            var t = Ui.Text(line.Text.Length == 0 ? "♪" : line.Text, BaseLyricSize * Scale, FontWeights.ExtraBold, "OnBg", 4);
            t.Opacity = l.Synced ? 0.35 : 0.9;
            if (l.Synced) t.Tapped += (_, _) => Services.Player.Seek(TimeSpan.FromMilliseconds(line.AtMs));
            _lyrics.Children.Add(t);
            _lines.Add((line.AtMs, t));
        }
    }

    private void Tick()
    {
        if (!_hooked && Services.Friends != null) { _hooked = true; Services.Friends.Changed += () => DispatcherQueue.TryEnqueue(Along); Along(); }
        if (Visibility == Visibility.Visible && !_dragging)
        {
            var pl = Services.Player;
            var dur = pl.Duration.TotalSeconds;
            if (dur > 0 && _seek.Maximum != dur) _seek.Maximum = dur;
            _seek.Value = Math.Min(pl.Position.TotalSeconds, _seek.Maximum);
            _pos.Text = Ui.Time(pl.Position);
            _dur.Text = Ui.Time(pl.Duration);
        }
        if (Visibility != Visibility.Visible || !_synced || _lines.Count == 0) return;
        var pos = (long)Services.Player.Position.TotalMilliseconds;
        var idx = -1;
        for (var i = 0; i < _lines.Count && _lines[i].At <= pos; i++) idx = i;
        if (idx == _current) return;
        if (_current >= 0 && _current < _lines.Count) { _lines[_current].Block.Opacity = 0.35; }
        _current = idx;
        if (idx < 0) return;
        var b = _lines[idx].Block;
        b.Opacity = 1;
        var y = b.TransformToVisual(_lyrics).TransformPoint(new Windows.Foundation.Point(0, 0)).Y;
        _lyricsScroll.ChangeView(null, Math.Max(0, y - _lyricsScroll.ViewportHeight / 3), null, false);
    }

    private void BuildQueue()
    {
        if (_tab != "Up next") return;
        _queue.Items.Clear();
        var q = Services.Player.Queue;
        for (var i = 0; i < q.Items.Count; i++)
        {
            var idx = i;
            var song = q.Items[i];
            var row = Ui.SongRow(song, () => { q.JumpTo(idx); _ = Services.Player.PlayCurrentAsync(); },
                a => SongMenus.Show(song, a), current: i == q.Index);
            row.Tag = idx;
            _queue.Items.Add(row);
        }
    }

    /// <summary>Songs like the one playing, from YouTube Music's radio, in the order your taste ranks them.</summary>
    private async Task BuildRelated()
    {
        if (Services.Player.Current is not { } s || _relatedFor == s.Id) return;
        _relatedFor = s.Id;
        _related.Children.Clear();
        _related.Children.Add(Ui.Text("Finding similar songs…", 16, null, "OnSurfVar"));
        try
        {
            var songs = (await Services.Radio.RadioFor(s.Id, Recommender.TasteFrom(Services.Library))).Where(x => x.Id != s.Id).Take(30).ToList();
            if (_relatedFor != s.Id) return;
            _related.Children.Clear();
            if (songs.Count == 0) { _related.Children.Add(Ui.Text("Nothing similar found for this one.", 16, null, "OnSurfVar")); return; }
            for (var i = 0; i < songs.Count; i++)
            {
                var idx = i; var song = songs[i];
                _related.Children.Add(Ui.SongRow(song, () => _ = Services.Player.PlayAsync(songs, idx), a => SongMenus.Show(song, a)));
            }
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException)
        {
            if (_relatedFor != s.Id) return;
            _relatedFor = null;
            _related.Children.Clear();
            _related.Children.Add(Ui.Failure("Couldn't load similar songs. Check your connection.", () => _ = BuildRelated()));
        }
    }

    private void OnReordered(ListViewBase sender, DragItemsCompletedEventArgs e)
    {
        if (e.Items.Count != 1 || e.Items[0] is not Grid { Tag: int from } moved) return;
        var to = _queue.Items.IndexOf(moved);
        if (to >= 0 && to != from) Services.Player.Queue.Move(from, to);
    }
}
