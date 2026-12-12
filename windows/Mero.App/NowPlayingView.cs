using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

/// <summary>Now Playing: big cover with the accent tint, synced lyrics, queue. An overlay, never a destination.</summary>
public sealed class NowPlayingView : UserControl
{
    private readonly Border _cover = Ui.Cover(null, 340, 28, 700);
    private readonly TextBlock _title = Ui.Text("", 28, FontWeights.SemiBold, "OnBg", 2);
    private readonly TextBlock _artist = Ui.Text("", 16, null, "OnSurfVar");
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
    private const double BaseLyricSize = 26, MinScale = 0.7, MaxScale = 1.8;

    public event Action? Close;

    public NowPlayingView()
    {
        var left = new StackPanel { Spacing = 14, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center, Width = 340, Margin = new Thickness(24) };
        left.Children.Add(_cover);
        left.Children.Add(_title);
        left.Children.Add(_artist);

        var tabRow = new StackPanel { Orientation = Orientation.Horizontal };
        void Tabs()
        {
            tabRow.Children.Clear();
            foreach (var t in new[] { "Lyrics", "Queue" }) tabRow.Children.Add(Ui.Chip(t, t == _tab, () => { _tab = t; Tabs(); ShowTab(); }));
        }
        Tabs();
        _lyricsScroll.Content = _lyrics;
        // Ctrl + mouse wheel resizes, like the phone's pinch.
        _lyricsScroll.AddHandler(UIElement.PointerWheelChangedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, e) =>
        {
            if (!e.KeyModifiers.HasFlag(Windows.System.VirtualKeyModifiers.Control)) return;
            Zoom(e.GetCurrentPoint(_lyricsScroll).Properties.MouseWheelDelta > 0 ? 0.1 : -0.1);
            e.Handled = true;
        }), true);
        var tools = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, Margin = new Thickness(0, 4, 0, 0) };
        tools.Children.Add(TextTool("A−", "Smaller text", () => Zoom(-0.1)));
        tools.Children.Add(TextTool("A+", "Larger text", () => Zoom(0.1)));
        tools.Children.Add(Ui.IconButton(Ui.Search, "Wrong lyrics? Search with your own words", WrongLyrics, 36, 14, "OnSurfVar"));
        _lyricsPage.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _lyricsPage.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        _lyricsPage.Children.Add(tools);
        Grid.SetRow(_lyricsScroll, 1); _lyricsPage.Children.Add(_lyricsScroll);
        var right = new Grid { Margin = new Thickness(24, 24, 32, 12) };
        right.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        right.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        right.Children.Add(tabRow);
        Grid.SetRow(_page, 1); right.Children.Add(_page);

        var close = Ui.IconButton(Ui.Collapse, "Close", () => Close?.Invoke(), 40, 18);
        close.HorizontalAlignment = HorizontalAlignment.Left; close.VerticalAlignment = VerticalAlignment.Top; close.Margin = new Thickness(16, 12, 0, 0);

        _body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(420) });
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
        Services.Player.StateChanged += () => DispatcherQueue.TryEnqueue(Refresh);
        Services.Player.Queue.Changed += () => DispatcherQueue.TryEnqueue(() => { Refresh(); BuildQueue(); });
        _tick = new DispatcherTimerWrap(DispatcherQueue, TimeSpan.FromMilliseconds(250), Tick);
        ShowTab();
        // A song restored at start raises no event, so look now and whenever this opens.
        Refresh();
        IsVisibleChanged();
        // The cover takes what the panel can give: never so big that the title falls off the bottom.
        root.SizeChanged += (_, e) =>
        {
            var side = Math.Clamp(Math.Min(e.NewSize.Height - 200, e.NewSize.Width * 0.4 - 48), 160, 440);
            _cover.Width = _cover.Height = side;
            left.Width = side;
            _body.ColumnDefinitions[0].Width = new GridLength(side + 72);
        };
    }

    private static Button TextTool(string text, string tip, Action click)
    {
        var b = new Button { Content = Ui.Text(text, 14, FontWeights.SemiBold, "OnSurfVar"), Width = 36, Height = 36, Padding = new Thickness(0), CornerRadius = new CornerRadius(18), Background = Ui.B("Clear"), BorderThickness = new Thickness(0) };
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
        else { BuildQueue(); _page.Child = _queue; }
    }

    private void Refresh()
    {
        var s = Services.Player.Current;
        if (s?.Id == _song) return;
        _song = s?.Id;
        _title.Text = s?.Title ?? "";
        _artist.Text = s?.Artist ?? "";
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
        if (l.IsEmpty) { _lyrics.Children.Add(Ui.Text("No lyrics for this one.", 16, null, "OnSurfVar")); return; }
        foreach (var line in l.Lines)
        {
            var t = Ui.Text(line.Text.Length == 0 ? "♪" : line.Text, BaseLyricSize * Scale, FontWeights.Bold, "OnSurfVar", 4);
            t.Opacity = l.Synced ? 0.5 : 0.9;
            if (l.Synced) t.Tapped += (_, _) => Services.Player.Seek(TimeSpan.FromMilliseconds(line.AtMs));
            _lyrics.Children.Add(t);
            _lines.Add((line.AtMs, t));
        }
    }

    private void Tick()
    {
        if (Visibility != Visibility.Visible || !_synced || _lines.Count == 0) return;
        var pos = (long)Services.Player.Position.TotalMilliseconds;
        var idx = -1;
        for (var i = 0; i < _lines.Count && _lines[i].At <= pos; i++) idx = i;
        if (idx == _current) return;
        if (_current >= 0 && _current < _lines.Count) { _lines[_current].Block.Foreground = Ui.B("OnSurfVar"); _lines[_current].Block.Opacity = 0.5; }
        _current = idx;
        if (idx < 0) return;
        var b = _lines[idx].Block;
        b.Foreground = Ui.B("OnBg"); b.Opacity = 1;
        var y = b.TransformToVisual(_lyrics).TransformPoint(new Windows.Foundation.Point(0, 0)).Y;
        _lyricsScroll.ChangeView(null, Math.Max(0, y - _lyricsScroll.ViewportHeight / 3), null, false);
    }

    private void BuildQueue()
    {
        if (_tab != "Queue") return;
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

    private void OnReordered(ListViewBase sender, DragItemsCompletedEventArgs e)
    {
        if (e.Items.Count != 1 || e.Items[0] is not Grid { Tag: int from } moved) return;
        var to = _queue.Items.IndexOf(moved);
        if (to >= 0 && to != from) Services.Player.Queue.Move(from, to);
    }
}
