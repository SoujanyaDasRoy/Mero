using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

/// <summary>
/// Quick search, Raycast-style (Ctrl+K, or the search pill on Home): one box over the app for songs, your playlists,
/// pasted links and commands. Arrow keys move, Enter runs, Esc closes. Local results appear as you type; YouTube Music
/// songs follow a moment later.
/// </summary>
public sealed class QuickSearchOverlay : UserControl
{
    private sealed record Row(string Glyph, string Title, string? Subtitle, string Hint, Func<Task> Run, string? Art = null, bool Round = false, string? Group = null);

    private readonly TextBox _box = new() { PlaceholderText = "Search songs and playlists, or type a command", FontSize = 16, Padding = new Thickness(4, 12, 4, 12) };
    private readonly StackPanel _list = new() { Spacing = 2 };
    private readonly List<(Row Row, Grid View, UIElement Hint)> _rows = [];
    private int _selected;
    private int _version;
    private CancellationTokenSource? _remote;
    private Windows.Foundation.Point? _lastPointer; // the mouse picks a row only when it actually moves

    public event Action? Closed;

    public QuickSearchOverlay()
    {
        var scrim = new Border { Background = Ui.B("Scrim") };
        scrim.Tapped += (_, _) => Close();
        Ui.Plain(_box);
        var head = new Grid { ColumnSpacing = 12, Padding = new Thickness(20, 4, 14, 4) };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var icon = Ui.Glyph(Ui.Search, 18, "OnSurfVar");
        icon.VerticalAlignment = VerticalAlignment.Center;
        head.Children.Add(icon);
        Grid.SetColumn(_box, 1); head.Children.Add(_box);
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var esc = Keycap("Esc");
        esc.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(esc, 2); head.Children.Add(esc);
        var panel = new Grid
        {
            Width = 680, MaxHeight = 560, VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(0, 90, 0, 0), CornerRadius = new CornerRadius(Ui.RadiusGroup + 2),
            BorderBrush = Ui.B("GlassStrong"), BorderThickness = new Thickness(1),
        };
        panel.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        panel.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        panel.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        panel.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        panel.Background = Ui.Glass(0.5);
        panel.Children.Add(head);
        var line = new Border { Height = 1, Background = Ui.B("OutlineVar") };
        Grid.SetRow(line, 1); panel.Children.Add(line);
        var scroll = new ScrollViewer { Content = _list, Padding = new Thickness(8), VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        Grid.SetRow(scroll, 2); panel.Children.Add(scroll);
        var foot = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 18, Padding = new Thickness(20, 9, 20, 9), Background = Ui.B("GlassFill") };
        foreach (var (key, what) in new[] { ("↑↓", "Move"), ("↵", "Open"), ("Esc", "Close") })
        {
            var tip = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
            tip.Children.Add(Keycap(key));
            var label = Ui.Text(what, 12, null, "OnSurfVar");
            label.VerticalAlignment = VerticalAlignment.Center;
            tip.Children.Add(label);
            foot.Children.Add(tip);
        }
        Grid.SetRow(foot, 3); panel.Children.Add(foot);
        var root = new Grid();
        root.Children.Add(scrim);
        root.Children.Add(panel);
        Content = root;
        _box.TextChanged += (_, _) => Fill();
        _box.KeyDown += OnKey;
        Loaded += (_, _) => { _box.Focus(FocusState.Programmatic); Fill(); };
    }

    private static Border Keycap(string key) => new()
    {
        Padding = new Thickness(6, 2, 6, 2), CornerRadius = new CornerRadius(5), Background = Ui.B("GlassFill"), BorderBrush = Ui.B("OutlineVar"), BorderThickness = new Thickness(1),
        Child = Ui.Text(key, 12, FontWeights.SemiBold, "OnSurfVar"),
    };

    public void Close()
    {
        _remote?.Cancel();
        Closed?.Invoke();
    }

    private void OnKey(object sender, KeyRoutedEventArgs e)
    {
        switch (e.Key)
        {
            case Windows.System.VirtualKey.Escape: Close(); e.Handled = true; break;
            case Windows.System.VirtualKey.Down: Select(_selected + 1); e.Handled = true; break;
            case Windows.System.VirtualKey.Up: Select(_selected - 1); e.Handled = true; break;
            case Windows.System.VirtualKey.Enter:
                if (_rows.Count > 0) _ = RunRow(_rows[Math.Clamp(_selected, 0, _rows.Count - 1)].Row);
                e.Handled = true;
                break;
        }
    }

    private async Task RunRow(Row row)
    {
        Close();
        await row.Run();
    }

    private void Select(int i)
    {
        if (_rows.Count == 0) return;
        _selected = Math.Clamp(i, 0, _rows.Count - 1);
        for (var k = 0; k < _rows.Count; k++)
        {
            _rows[k].View.Background = Ui.B(k == _selected ? "GlassHover" : "Clear");
            _rows[k].Hint.Visibility = k == _selected ? Visibility.Visible : Visibility.Collapsed;
        }
        _rows[_selected].View.StartBringIntoView();
    }

    private static Task Do(Action a) { a(); return Task.CompletedTask; }

    /// <summary>Things you can do from the box, matched by name.</summary>
    private static List<Row> Commands()
    {
        var p = Services.Player;
        var playing = p.Status == Mero.Core.Playback.PlayerStatus.Playing;
        return
        [
            new(playing ? Ui.Pause : Ui.Play, playing ? "Pause" : "Play", p.Current?.Title, "Command", () => Do(p.TogglePause)),
            new(Ui.Next, "Next song", null, "Command", () => p.NextAsync()),
            new(Ui.Prev, "Previous song", null, "Command", () => p.PreviousAsync()),
            new(Ui.Shuffle, p.Queue.Shuffle ? "Shuffle off" : "Shuffle on", null, "Command", () => Do(() => p.Queue.SetShuffle(!p.Queue.Shuffle))),
            new(Ui.HeartFill, "Like this song", p.Current?.Title, "Command", () => Do(() => { if (p.Current is { } s) { Services.Library.ToggleLiked(s); Services.NotifyLibraryChanged(); } })),
            new(Ui.Expand, "Now Playing", null, "Open", () => Do(MainWindow.Main.OpenNowPlaying)),
            new(Ui.Library, "Library", null, "Open", () => Do(() => Nav.Root(typeof(LibraryPage)))),
            new(Ui.Friends, "Friends", null, "Open", () => Do(() => Nav.Root(typeof(FriendsPage)))),
            new(Ui.Eq, "Equalizer", null, "Open", () => Do(() => Nav.To(typeof(EqualizerPage)))),
            new(Ui.Settings, "Settings", null, "Open", () => Do(() => Nav.Root(typeof(SettingsPage)))),
            new(Ui.Add, "New playlist", null, "Command", () => Do(() => Nav.Root(typeof(LibraryPage)))),
        ];
    }

    private void Fill()
    {
        var mine = ++_version;
        _remote?.Cancel();
        var q = _box.Text.Trim();
        var rows = new List<Row>();
        if (YouTubeLink.Parse(q) is { VideoId: { } vid })
            rows.Add(new(Ui.Play, "Play this link", q, "Play", async () =>
            {
                try { var song = await new LinkResolver(Services.Yt).Video(vid); await Services.Player.PlayAsync([song], 0); }
                catch (Exception e) when (e is HttpRequestException or InvalidOperationException or TaskCanceledException) { }
            }));

        var lib = Services.Library;
        if (q.Length == 0)
        {
            var recent = lib.RecentlyPlayed(5);
            foreach (var s in recent) rows.Add(SongRow(s, recent, "Recently played"));
            rows.AddRange(Commands().Take(4).Select(r => r with { Group = "Commands" }));
        }
        else
        {
            rows.AddRange(QuickSearch.Rank(q, Commands(), r => r.Title, r => r.Hint, 3).Select(r => r with { Group = "Commands" }));
            var places = new List<Row>();
            var liked = lib.Liked();
            places.Add(new(Ui.HeartFill, "Liked songs", $"{liked.Count} songs", "Open", () => Do(() => Nav.To(typeof(CollectionPage), new CollectionRef("liked", ""))), liked.FirstOrDefault()?.ThumbnailUrl));
            foreach (var pl in lib.Playlists())
            {
                var id = pl.Id;
                places.Add(new(Ui.Queue, pl.Name, "Playlist", "Open", () => Do(() => Nav.To(typeof(CollectionPage), new CollectionRef("mine", id))), pl.CoverPath));
            }
            foreach (var sp in lib.SmartPlaylists())
            {
                var id = sp.Id;
                places.Add(new(Ui.Sync, sp.Name, "Smart playlist", "Open", () => Do(() => Nav.To(typeof(CollectionPage), new CollectionRef("smart", id)))));
            }
            rows.AddRange(QuickSearch.Rank(q, places, r => r.Title, r => r.Subtitle, 4).Select(r => r with { Group = "Playlists" }));
            var known = lib.AllSongs();
            var mineSongs = QuickSearch.Rank(q, known, s => s.Title, s => s.Artist, 5);
            foreach (var s in mineSongs) rows.Add(SongRow(s, mineSongs, "Your songs"));
            rows.Add(new(Ui.Search, $"See all results for \"{q}\"", "Songs, albums, artists and playlists on YouTube Music", "Search", () => Do(() =>
            {
                SearchPage.Prefill(q);
                Nav.Root(typeof(SearchPage));
            })));
            _ = Remote(mine, q);
        }
        Show(rows);
    }

    private static Row SongRow(Song s, List<Song> context, string group) =>
        new(Ui.Music, s.Title, s.Artist, "Play", () => Services.Player.PlayAsync(context, Math.Max(0, context.IndexOf(s))), s.ThumbnailUrl, Group: group);

    /// <summary>YouTube Music songs, after a short pause in typing; added above "See all results".</summary>
    private async Task Remote(int mine, string q)
    {
        var cts = _remote = new CancellationTokenSource();
        try
        {
            await Task.Delay(250, cts.Token);
            var found = (await Services.Yt.Search(q, SearchResultType.Song, cts.Token)).Where(i => i.Song != null).Select(i => i.Song!).Take(6).ToList();
            if (mine != _version || found.Count == 0) return;
            var rows = _rows.Select(r => r.Row).ToList();
            var known = rows.Where(r => r.Hint == "Play").Select(r => r.Title + r.Subtitle).ToHashSet();
            rows.InsertRange(Math.Max(0, rows.Count - 1), found.Where(s => !known.Contains(s.Title + s.Artist)).Select(s => SongRow(s, found, "YouTube Music")));
            Show(rows, keep: true);
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or OperationCanceledException or System.Text.Json.JsonException or InvalidOperationException) { }
    }

    private void Show(List<Row> rows, bool keep = false)
    {
        var selected = keep ? _selected : 0;
        _rows.Clear();
        _list.Children.Clear();
        string? group = null;
        foreach (var r in rows)
        {
            var row = r;
            if (r.Group != null && r.Group != group)
            {
                var h = Ui.Text(r.Group, 12, FontWeights.SemiBold, "OnSurfVar");
                h.Margin = new Thickness(10, group == null ? 4 : 12, 0, 4);
                _list.Children.Add(h);
            }
            if (r.Group != null) group = r.Group;
            var view = new Grid { ColumnSpacing = 14, Padding = new Thickness(8, 6, 10, 6), CornerRadius = new CornerRadius(Ui.Radius), Background = Ui.B("Clear") };
            view.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            view.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            view.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            if (r.Art != null) view.Children.Add(Ui.Cover(r.Art, 40, r.Round ? 20 : 6, 80));
            else view.Children.Add(new Border { Width = 40, Height = 40, CornerRadius = new CornerRadius(Ui.Radius), Background = Ui.B("Surf3"), Child = Ui.Glyph(r.Glyph, 16, "OnSurfVar") });
            var text = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 1 };
            text.Children.Add(Ui.Text(r.Title, 15, FontWeights.SemiBold));
            if (r.Subtitle is { Length: > 0 } sub) text.Children.Add(Ui.Text(sub, 12, null, "OnSurfVar"));
            Grid.SetColumn(text, 1); view.Children.Add(text);
            var hint = Keycap(r.Hint == "Command" ? "↵ Run" : "↵ " + r.Hint);
            hint.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(hint, 2); view.Children.Add(hint);
            var index = _rows.Count;
            view.PointerMoved += (_, e) =>
            {
                var at = e.GetCurrentPoint(null).Position;
                if (_lastPointer is { } was && Math.Abs(was.X - at.X) + Math.Abs(was.Y - at.Y) < 2) return;
                _lastPointer = at;
                if (_selected != index) Select(index);
            };
            view.Hand().Tapped += async (_, _) => await RunRow(row);
            _rows.Add((r, view, hint));
            _list.Children.Add(view);
        }
        if (_rows.Count == 0) _list.Children.Add(Ui.Text("Nothing matches. Press Enter to search YouTube Music.", 14, null, "OnSurfVar"));
        Select(selected);
    }
}
