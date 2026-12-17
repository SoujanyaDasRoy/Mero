using Mero.Core.Data;
using Mero.Core.Music;
using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.UI;

namespace Mero.App;

/// <summary>
/// Now Playing, full window: the cover and every control on the left (about 40%); Lyrics, Up next and Related on the right
/// (about 60%), over a blurred, dimmed copy of the cover that crossfades when the song changes. An overlay over the whole
/// window, never a destination.
/// </summary>
public sealed class NowPlayingView : UserControl
{
    private readonly Border _cover = Ui.Cover(null, 400, 14, 800);
    private readonly Marquee _title = new("Nothing playing", 30, FontWeights.SemiBold, "OnBg");
    private readonly Marquee _artist = new("Nothing playing", 16, FontWeights.Normal, "OnSurfVar");
    private readonly StackPanel _info = new() { Spacing = 2, VerticalAlignment = VerticalAlignment.Center };
    private readonly Button _like, _play, _shuffle, _repeat;
    private readonly SeekBar _seek = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBlock _pos = Ui.Text("0:00", 14, null, "OnSurfVar");
    private readonly TextBlock _dur = Ui.Text("0:00", 14, null, "OnSurfVar");
    private readonly Border _along = new() { Visibility = Visibility.Collapsed, HorizontalAlignment = HorizontalAlignment.Right };
    private readonly TextBlock _source = Ui.Text("", 12, null, "OnSurfVar");
    private readonly StackPanel _related = new() { Spacing = 2 };
    private bool _hooked;
    private string? _relatedFor;
    private readonly Grid _body = new();
    private readonly StackPanel _lyrics = new() { Spacing = 20 };
    private readonly ScrollViewer _lyricsScroll = new() { VerticalScrollBarVisibility = ScrollBarVisibility.Hidden };
    private readonly ListView _queue = new() { CanReorderItems = true, AllowDrop = true, SelectionMode = ListViewSelectionMode.None };
    private readonly Border _page = new() { OpacityTransition = new ScalarTransition { Duration = TimeSpan.FromMilliseconds(110) } };
    private readonly List<(long At, TextBlock Block)> _lines = [];
    private string? _song;
    private int _current = -1;
    private bool _synced;
    private string _tab = "Lyrics";
    private int _tabGen;
    private CancellationTokenSource? _lyricsLoad;
    private readonly DispatcherTimerWrap _tick;
    private readonly Grid _lyricsPage = new();
    private const double BaseLyricSize = 34, MinScale = 0.7, MaxScale = 1.8, Upcoming = 0.6, Past = 0.36;
    private static readonly string[] TabNames = ["Lyrics", "Up next", "Related"];
    // Inter for Latin, then Nirmala UI (Windows' own Devanagari face) so Hindi matras and conjuncts are drawn by a font made for them.
    private static readonly FontFamily LyricFont = new("ms-appx:///Assets/Fonts/Inter_18pt-SemiBold.ttf#Inter 18pt, Nirmala UI, Segoe UI Variable Text, Segoe UI");

    // Backdrop: two layers (the cover, tiny and stretched, with a tint from its dominant colour) that crossfade; then a blur,
    // a dark scrim (about 70% together with the blur) and a soft vignette. Plain colour when Settings turns the glass off.
    private sealed class Layer : Grid
    {
        public readonly Image Art = new() { Stretch = Stretch.UniformToFill };
        public readonly Border Tint = new();
        public Layer()
        {
            Opacity = 0; IsHitTestVisible = false;
            OpacityTransition = new ScalarTransition { Duration = TimeSpan.FromMilliseconds(700) }; // after Opacity: set first, WinUI faults on an element not yet in the tree
            Children.Add(Art); Children.Add(Tint);
        }
    }
    private readonly Grid _root = new();
    private readonly Layer[] _layers = [new(), new()];
    private readonly Border _blur = new() { IsHitTestVisible = false }, _dim = new() { IsHitTestVisible = false };
    private readonly Grid _vignette = new() { IsHitTestVisible = false };
    private int _front, _fade;
    private string? _artUrl;
    public static bool GlassOn => Services.Library.GetString("glass", "on") == "on";

    private readonly Border _underline = new()
    {
        Width = 22, Height = 3, CornerRadius = new CornerRadius(1.5), Background = Ui.B("Accent"), HorizontalAlignment = HorizontalAlignment.Left, VerticalAlignment = VerticalAlignment.Bottom,
        TranslationTransition = new Vector3Transition { Duration = TimeSpan.FromMilliseconds(220) },
    };
    private readonly Dictionary<string, (Button Button, TextBlock Label)> _tabButtons = [];
    private readonly Grid _tabBar = new() { Height = 40 };

    public event Action? Close;

    public NowPlayingView()
    {
        var p = Services.Player;
        _source.Opacity = 0.7; // attribution stays quiet
        _like = Ui.IconButton(Ui.Heart, "Like (Ctrl+L)", ToggleLike, 44, 24, "OnSurfVar");
        _shuffle = Ui.IconButton(Ui.Shuffle, "Shuffle", () => { p.Queue.SetShuffle(!p.Queue.Shuffle); RefreshState(); }, 40, 20, "OnSurfVar");
        _repeat = Ui.IconButton(Ui.Repeat, "Repeat", () => { p.Queue.Repeat = (RepeatMode)(((int)p.Queue.Repeat + 1) % 3); RefreshState(); }, 40, 20, "OnSurfVar");
        var prev = Ui.IconButton(Ui.Prev, "Previous (Ctrl+←)", () => _ = p.PreviousAsync(), 46, 24, "OnBg", "GlassFill");
        var next = Ui.IconButton(Ui.Next, "Next (Ctrl+→)", () => _ = p.NextAsync(), 46, 24, "OnBg", "GlassFill");
        _play = Ui.IconButton(Ui.Play, "Play or pause (Space)", p.TogglePause, 68, 32, "OnPrimary", "Primary");
        _play.CornerRadius = new CornerRadius(34);
        foreach (var b in new[] { _like, _shuffle, _repeat }) Ui.Colors(b, "Clear", "GlassHover");
        foreach (var b in new[] { prev, next }) Ui.Colors(b, "GlassFill", "GlassHover");
        foreach (var b in new[] { _like, _shuffle, prev, _play, next, _repeat }) Tactile(b);

        var titles = new Grid { ColumnSpacing = 12 };
        titles.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        titles.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _info.Children.Add(_title);
        _info.Children.Add(_artist);
        titles.Children.Add(_info);
        Grid.SetColumn(_like, 1); titles.Children.Add(_like);

        _pos.HorizontalAlignment = HorizontalAlignment.Left;
        _dur.HorizontalAlignment = HorizontalAlignment.Right;
        var times = new Grid();
        times.Children.Add(_pos);
        times.Children.Add(_dur);
        var progress = new StackPanel { Spacing = 0 };
        progress.Children.Add(_seek);
        progress.Children.Add(times);
        _seek.Committed += v => p.Seek(TimeSpan.FromSeconds(v));
        _seek.Changed += v => _pos.Text = Ui.Time(TimeSpan.FromSeconds(v));

        var controls = new Grid();
        for (var i = 0; i < 5; i++) controls.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var buttons = new Button[] { _shuffle, prev, _play, next, _repeat };
        for (var i = 0; i < buttons.Length; i++) { buttons[i].HorizontalAlignment = HorizontalAlignment.Center; Grid.SetColumn(buttons[i], i); controls.Children.Add(buttons[i]); }

        _cover.HorizontalAlignment = HorizontalAlignment.Center;
        _cover.Shadow = new ThemeShadow(); // falls on the dim layer behind it
        _cover.Translation = new System.Numerics.Vector3(0, 0, 48);
        ((ThemeShadow)_cover.Shadow).Receivers.Add(_dim);
        var left = new StackPanel { Spacing = 20, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center, Width = 400, Margin = new Thickness(0, 40, 0, 24) };
        left.Children.Add(_cover);
        left.Children.Add(titles);
        left.Children.Add(progress);
        left.Children.Add(controls);

        // tabs: the open one is bright, with a short accent line that slides to it
        var tabRow = new Grid { Margin = new Thickness(0, 0, 0, 12) };
        tabRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tabRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var tabs = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4 };
        foreach (var name in TabNames)
        {
            var n = name;
            var label = Ui.Text(n, 16, FontWeights.SemiBold, "OnSurfVar");
            var b = new Button { Content = label, Height = 38, Padding = new Thickness(12, 0, 12, 0), CornerRadius = new CornerRadius(Ui.Radius), BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Top };
            Ui.Colors(b, "Clear", "GlassFill");
            b.Click += (_, _) => { if (_tab == n) return; _tab = n; StyleTabs(); ShowTab(true); };
            _tabButtons[n] = (b, label);
            tabs.Children.Add(b);
        }
        _tabBar.Children.Add(tabs);
        _tabBar.Children.Add(_underline);
        tabs.SizeChanged += (_, _) => StyleTabs();
        tabRow.Children.Add(_tabBar);
        Grid.SetColumn(_along, 1); tabRow.Children.Add(_along);

        _lyricsScroll.Content = _lyrics;
        _lyricsScroll.SizeChanged += (_, _) => PadLyrics();
        // Ctrl + mouse wheel resizes, like the phone's pinch.
        _lyricsScroll.AddHandler(UIElement.PointerWheelChangedEvent, new PointerEventHandler((_, e) =>
        {
            if (!e.KeyModifiers.HasFlag(Windows.System.VirtualKeyModifiers.Control)) return;
            Zoom(e.GetCurrentPoint(_lyricsScroll).Properties.MouseWheelDelta > 0 ? 0.1 : -0.1);
            e.Handled = true;
        }), true);
        var tools = new Grid { Margin = new Thickness(0, 8, 0, 0), ColumnSpacing = 6 };
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        tools.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        tools.Children.Add(TextTool("A−", "Smaller text", () => Zoom(-0.1)));
        var bigger = TextTool("A+", "Larger text", () => Zoom(0.1));
        Grid.SetColumn(bigger, 1); tools.Children.Add(bigger);
        var wrong = TextTool("Wrong lyrics?", "Search with your own words", WrongLyrics, quiet: true);
        Grid.SetColumn(wrong, 2); tools.Children.Add(wrong);
        _source.HorizontalAlignment = HorizontalAlignment.Right; _source.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(_source, 3); tools.Children.Add(_source);
        _lyricsPage.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        _lyricsPage.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _lyricsPage.Children.Add(_lyricsScroll);
        Grid.SetRow(tools, 1); _lyricsPage.Children.Add(tools);

        var right = new Grid { Margin = new Thickness(8, 36, 40, 20) };
        right.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        right.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        right.Children.Add(tabRow);
        Grid.SetRow(_page, 1); right.Children.Add(_page);

        var close = Ui.IconButton(Ui.Collapse, "Close", () => Close?.Invoke(), 44, 20, "OnBg", "GlassFill");
        close.HorizontalAlignment = HorizontalAlignment.Left; close.VerticalAlignment = VerticalAlignment.Top; close.Margin = new Thickness(20, 16, 0, 0);

        _body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(2, GridUnitType.Star) });
        _body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(3, GridUnitType.Star) });
        _body.Children.Add(left);
        Grid.SetColumn(right, 1); _body.Children.Add(right);

        var top = new Border { Background = Gradient(Microsoft.UI.Colors.Black, [(0, 0x66), (0.3, 0), (0.7, 0), (1, 0x99)], vertical: true), IsHitTestVisible = false };
        var sides = new Border { Background = Gradient(Microsoft.UI.Colors.Black, [(0, 0x55), (0.18, 0), (0.82, 0), (1, 0x55)], vertical: false), IsHitTestVisible = false };
        _vignette.Children.Add(top); _vignette.Children.Add(sides);
        foreach (var l in _layers) _root.Children.Add(l);
        _root.Children.Add(_blur);
        _root.Children.Add(_dim);
        _root.Children.Add(_vignette);
        _root.Children.Add(_body);
        _root.Children.Add(close);
        Content = _root;
        ApplyGlass();

        _queue.DragItemsCompleted += OnReordered;
        p.StateChanged += () => DispatcherQueue.TryEnqueue(Refresh);
        p.Queue.Changed += () => DispatcherQueue.TryEnqueue(() => { Refresh(); BuildQueue(); });
        Services.LibraryChanged += () => DispatcherQueue.TryEnqueue(RefreshState);
        _tick = new DispatcherTimerWrap(DispatcherQueue, TimeSpan.FromMilliseconds(250), Tick);
        ShowTab(false);
        // A song restored at start raises no event, so look now and whenever this opens.
        Refresh();
        IsVisibleChanged();
        // The cover takes what the window can give (about 40% of the width, up to 460px), never so big that the controls fall off the bottom.
        _root.SizeChanged += (_, e) =>
        {
            var side = Math.Clamp(Math.Min(e.NewSize.Height - 300, e.NewSize.Width * 0.4 - 96), 160, 460);
            _cover.Width = _cover.Height = side;
            left.Width = Math.Max(side, 340);
        };
    }

    private static LinearGradientBrush Gradient(Color c, (double At, byte Alpha)[] stops, bool vertical)
    {
        var g = new LinearGradientBrush { StartPoint = new Windows.Foundation.Point(0, 0), EndPoint = vertical ? new Windows.Foundation.Point(0, 1) : new Windows.Foundation.Point(1, 0) };
        foreach (var (at, a) in stops) g.GradientStops.Add(new GradientStop { Color = Color.FromArgb(a, c.R, c.G, c.B), Offset = at });
        return g;
    }

    /// <summary>A button shrinks a touch under the pointer and eases back, and grows a touch when hovered.</summary>
    private static void Tactile(Button b)
    {
        b.ScaleTransition = new Vector3Transition { Duration = TimeSpan.FromMilliseconds(120) };
        b.SizeChanged += (_, e) => b.CenterPoint = new System.Numerics.Vector3((float)e.NewSize.Width / 2, (float)e.NewSize.Height / 2, 0);
        void To(float s) => b.Scale = new System.Numerics.Vector3(s, s, 1);
        b.PointerEntered += (_, _) => To(1.06f);
        b.PointerExited += (_, _) => To(1);
        b.AddHandler(UIElement.PointerPressedEvent, new PointerEventHandler((_, _) => To(0.92f)), true);
        b.AddHandler(UIElement.PointerReleasedEvent, new PointerEventHandler((_, _) => To(1.06f)), true);
        b.AddHandler(UIElement.PointerCaptureLostEvent, new PointerEventHandler((_, _) => To(1)), true);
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
        row.Children.Add(Ui.Text("Listening along with " + f.Host.Name, 14, FontWeights.SemiBold));
        var stop = Ui.TextButton("Stop", false, () => _ = Services.Friends!.Stop(f.Host.Id));
        stop.Height = 26; stop.Padding = new Thickness(10, 0, 10, 0);
        row.Children.Add(stop);
        _along.Child = row;
        _along.Height = 40; _along.CornerRadius = new CornerRadius(Ui.Radius); _along.Padding = new Thickness(12, 0, 4, 0);
        _along.Background = new SolidColorBrush(Theme.Argb(0x40000000));
        _along.Visibility = Visibility.Visible;
    }

    /// <summary>A small text button under the lyrics; quiet ones have no fill until hovered.</summary>
    private static Button TextTool(string text, string tip, Action click, bool quiet = false)
    {
        var b = new Button { Content = Ui.Text(text, 14, FontWeights.SemiBold, quiet ? "OnSurfVar" : "OnBg"), Height = 32, MinWidth = quiet ? 0 : 40, Padding = new Thickness(quiet ? 10 : 8, 0, quiet ? 10 : 8, 0), CornerRadius = new CornerRadius(Ui.Radius), BorderThickness = new Thickness(0) };
        Ui.Colors(b, quiet ? "Clear" : "GlassFill", "GlassHover");
        ToolTipService.SetToolTip(b, tip);
        AutomationHelper.Name(b, tip);
        b.Click += (_, _) => click();
        return b;
    }

    /// <summary>Paints the backdrop for the theme and points it at the current cover (also Settings › Appearance › Glass player).</summary>
    public void ApplyGlass()
    {
        var dark = Theme.Dark;
        _root.Background = dark ? new SolidColorBrush(Theme.Argb(0xFF171719)) : Ui.B("PlayerTint");
        _blur.Background = new AcrylicBrush
        {
            TintColor = dark ? Theme.Argb(0xFF171719) : Theme.Argb(0xFFF6F1E7),
            TintOpacity = dark ? 0.3 : 0.6,
            TintLuminosityOpacity = dark ? 0.5 : 0.9,
            FallbackColor = dark ? Theme.Argb(0xE0171719) : Theme.Argb(0xE0F6F1E7),
        };
        _dim.Background = new SolidColorBrush(Theme.Argb(dark ? 0x8C171719u : 0x01F6F1E7u)); // about 55% over the blur; faintly there in light so the cover's shadow has something to fall on
        var url = GlassOn ? Services.Player.Current?.ThumbnailUrl : null;
        var show = url != null ? Visibility.Visible : Visibility.Collapsed;
        _blur.Visibility = _dim.Visibility = show;
        _vignette.Visibility = dark ? show : Visibility.Collapsed;
        _ = Crossfade(url);
    }

    /// <summary>The new cover fades in over the old one; the old one is let go only once it is fully covered, so the colour never dips.</summary>
    private async Task Crossfade(string? url)
    {
        if (url == _artUrl) return;
        _artUrl = url;
        var gen = ++_fade;
        var prev = _layers[_front];
        if (url == null || Artwork.At(url, 64) is not { } art) { prev.Opacity = 0; return; }
        var next = _layers[1 - _front];
        next.Art.Source = new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(new Uri(art)) { DecodePixelWidth = 48 };
        var c = await Palette.Dominant(url);
        if (gen != _fade) return;
        next.Tint.Background = c is { } col ? Gradient(col, [(0, 0x59), (1, 0)], vertical: false) : null;
        Canvas.SetZIndex(next, -1); Canvas.SetZIndex(prev, -2); // both stay behind the rest of the window
        next.Opacity = 1;
        _front = 1 - _front;
        await Task.Delay(750);
        if (gen == _fade) prev.Opacity = 0;
    }

    private void IsVisibleChanged() =>
        RegisterPropertyChangedCallback(VisibilityProperty, (_, _) => { if (Visibility == Visibility.Visible) Refresh(); });

    /// <summary>Bright label for the open tab; the accent line slides under it.</summary>
    private void StyleTabs()
    {
        foreach (var (name, (_, label)) in _tabButtons) label.Foreground = Ui.B(name == _tab ? "OnBg" : "OnSurfVar");
        var open = _tabButtons[_tab].Button;
        if (open.ActualWidth == 0) return;
        var x = open.TransformToVisual(_tabBar).TransformPoint(new Windows.Foundation.Point(0, 0)).X + open.ActualWidth / 2 - _underline.Width / 2;
        _underline.Translation = new System.Numerics.Vector3((float)x, 0, 0);
    }

    /// <summary>Switches the page; the old one fades out first so the change is not a cut.</summary>
    private async void ShowTab(bool fade)
    {
        var gen = ++_tabGen;
        if (fade) { _page.Opacity = 0; await Task.Delay(110); if (gen != _tabGen) return; }
        if (_tab == "Lyrics") _page.Child = _lyricsPage;
        else if (_tab == "Up next") { BuildQueue(); _page.Child = _queue; }
        else { _ = BuildRelated(); _page.Child = new ScrollViewer { Content = _related, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }; }
        if (fade) _page.Opacity = 1;
    }

    /// <summary>Play, like, shuffle and repeat as they are now.</summary>
    private void RefreshState()
    {
        var p = Services.Player;
        Ui.SetIcon(_play, p.Status == PlayerStatus.Playing ? Ui.Pause : Ui.Play);
        var liked = p.Current != null && Services.Library.IsLiked(p.Current.Id);
        Ui.SetIcon(_like, liked ? Ui.HeartFill : Ui.Heart);
        ((PathIcon)_like.Content).Foreground = Ui.IconBrush(liked ? "Accent" : "OnSurfVar");
        ((PathIcon)_shuffle.Content).Foreground = Ui.IconBrush(p.Queue.Shuffle ? "Accent" : "OnSurfVar");
        Ui.SetIcon(_repeat, p.Queue.Repeat == RepeatMode.One ? Ui.RepeatOne : Ui.Repeat);
        ((PathIcon)_repeat.Content).Foreground = Ui.IconBrush(p.Queue.Repeat == RepeatMode.Off ? "OnSurfVar" : "Accent");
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
        ToolTipService.SetToolTip(_info, s == null ? null : s.Title + "\n" + _artist.Text);
        _source.Text = "";
        _relatedFor = null;
        if (_tab == "Related") _ = BuildRelated();
        Ui.SetCover(_cover, s?.ThumbnailUrl, 700);
        ApplyGlass();
        _lines.Clear(); _current = -1;
        _lyricsLoad?.Cancel();
        if (s == null) { ShowNote("Nothing playing", "Play a song and its lyrics show up here.", true); return; }
        _lyricsLoad = new CancellationTokenSource();
        _ = LoadLyrics(s, _lyricsLoad.Token);
    }

    private async Task LoadLyrics(Song s, CancellationToken ct)
    {
        ShowNote("Loading lyrics…", null, false);
        Lyrics l;
        try { l = await Services.Lyrics.LyricsFor(s, ct); }
        catch (Exception) when (!ct.IsCancellationRequested) { l = Lyrics.None; }
        catch (OperationCanceledException) { return; }
        if (ct.IsCancellationRequested) return;
        ShowLyrics(l);
    }

    private double Scale => double.TryParse(Services.Library.GetPrefJson("lyrics_scale") is { } j ? System.Text.Json.Nodes.JsonNode.Parse(j)?["v"]?.ToString() : null,
        System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var s) ? Math.Clamp(s, MinScale, MaxScale) : 1;

    /// <summary>Size, a line height tall enough for Devanagari matras, and the Hindi language tag for lines that need it.</summary>
    private void StyleLine(TextBlock t)
    {
        var size = Math.Round(BaseLyricSize * Scale);
        t.FontSize = size;
        t.LineHeight = Math.Round(size * 1.3);
        t.LineStackingStrategy = LineStackingStrategy.BlockLineHeight;
    }

    private static bool HasDevanagari(string s) => s.Any(c => c is >= 'ऀ' and <= 'ॿ');

    /// <summary>Resizes the lyrics and remembers it; the phone reads the same setting through sync.</summary>
    private void Zoom(double by)
    {
        var scale = Math.Round(Math.Clamp(Scale + by, MinScale, MaxScale), 2);
        Services.Library.PutPrefJson("lyrics_scale", new System.Text.Json.Nodes.JsonObject { ["t"] = "f", ["v"] = scale }.ToJsonString());
        foreach (var (_, block) in _lines) StyleLine(block);
        Services.NotifyLibraryChanged();
        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () => CenterCurrent(false));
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
        _lines.Clear(); _current = -1;
        ShowNote("Loading lyrics…", null, false);
        try { ShowLyrics(await Services.Lyrics.Search(song, q.Text.Trim(), ct)); }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException)
        {
            if (!ct.IsCancellationRequested) ShowNote("Couldn't search", "Check your connection and try again.", true);
        }
    }

    /// <summary>A message in the lyrics area: loading, nothing found, nothing playing. Never filler lyrics.</summary>
    private void ShowNote(string title, string? detail, bool icon)
    {
        _lyrics.Children.Clear();
        var note = new StackPanel { Spacing = 10, HorizontalAlignment = HorizontalAlignment.Center, MaxWidth = 340 };
        if (icon) { var g = Ui.Glyph(Ui.Music, 32, "OnSurfVar"); g.HorizontalAlignment = HorizontalAlignment.Center; g.Opacity = 0.7; note.Children.Add(g); }
        var t = Ui.Text(title, 16, FontWeights.SemiBold, "OnSurfVar"); t.HorizontalAlignment = HorizontalAlignment.Center;
        note.Children.Add(t);
        if (detail != null) { var d = Ui.Text(detail, 14, null, "OnSurfVar", 3); d.TextAlignment = TextAlignment.Center; d.Opacity = 0.8; note.Children.Add(d); }
        _lyrics.Children.Add(note);
        PadLyrics();
    }

    /// <summary>Lines get half a panel of room above and below so any of them can sit in the middle; a note sits a little above centre.</summary>
    private void PadLyrics()
    {
        var vp = _lyricsScroll.ViewportHeight;
        _lyrics.Padding = _lines.Count > 0 ? new Thickness(8, vp / 2, 24, vp / 2) : new Thickness(8, Math.Max(24, vp * 0.36), 8, 24);
    }

    private void ShowLyrics(Lyrics l)
    {
        _lines.Clear(); _current = -1;
        _synced = l.Synced;
        _source.Text = l.IsEmpty ? "" : (l.Synced ? "Synced lyrics" : "Lyrics") + " · LRCLIB";
        if (l.IsEmpty) { ShowNote("No lyrics for this song", "Try “Wrong lyrics?” below to search with your own words.", true); return; }
        _lyrics.Children.Clear();
        foreach (var line in l.Lines)
        {
            var text = line.Text.Length == 0 ? "♪" : line.Text;
            // Line-level timestamps only (LRCLIB), so the whole current line is lit; words are never timed by guesswork.
            var t = new TextBlock { Text = text, FontFamily = LyricFont, FontWeight = FontWeights.SemiBold, Foreground = Ui.B("OnBg"), TextWrapping = TextWrapping.WrapWholeWords, Opacity = l.Synced ? Upcoming : 0.92, OpacityTransition = new ScalarTransition { Duration = TimeSpan.FromMilliseconds(300) } };
            if (HasDevanagari(text)) t.Language = "hi-IN";
            StyleLine(t);
            if (l.Synced) t.Hand().Tapped += (_, _) => Services.Player.Seek(TimeSpan.FromMilliseconds(line.AtMs));
            _lyrics.Children.Add(t);
            _lines.Add((line.AtMs, t));
        }
        PadLyrics();
    }

    /// <summary>Scrolls so the current line sits in the middle of the panel (animated, unless the size just changed).</summary>
    private void CenterCurrent(bool animate)
    {
        if (_current < 0 || _current >= _lines.Count) return;
        var b = _lines[_current].Block;
        var y = b.TransformToVisual(_lyrics).TransformPoint(new Windows.Foundation.Point(0, 0)).Y + b.ActualHeight / 2 - _lyricsScroll.ViewportHeight / 2;
        _lyricsScroll.ChangeView(null, Math.Max(0, y), null, !animate);
    }

    private void Tick()
    {
        if (!_hooked && Services.Friends != null) { _hooked = true; Services.Friends.Changed += () => DispatcherQueue.TryEnqueue(Along); Along(); }
        if (Visibility == Visibility.Visible && !_seek.Dragging)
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
        _current = idx;
        // the line being sung is bright, lines already sung are the quietest, lines to come sit in between
        for (var i = 0; i < _lines.Count; i++) _lines[i].Block.Opacity = i == idx ? 1 : i < idx ? Past : Upcoming;
        CenterCurrent(true);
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
        _related.Children.Add(Ui.Text("Loading similar songs…", 16, null, "OnSurfVar"));
        try
        {
            var songs = (await Services.Radio.RadioFor(s.Id, Recommender.TasteFrom(Services.Library))).Where(x => x.Id != s.Id).Take(30).ToList();
            if (_relatedFor != s.Id) return;
            _related.Children.Clear();
            if (songs.Count == 0) { _related.Children.Add(Ui.Text("No similar songs found.", 16, null, "OnSurfVar")); return; }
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
