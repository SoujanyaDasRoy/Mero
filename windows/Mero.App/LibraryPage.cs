using Mero.Core.Data;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>
/// The Library, as on the phone: "All" shows your collections as tiles and every playlist as a sortable grid; the other
/// tabs are song lists with Play and Shuffle. Left and right arrows move between tabs; Back (Esc) returns to All.
/// </summary>
public sealed class LibraryPage : ScrollPage
{
    private static readonly string[] Tabs = ["All", "Liked", "Downloads", "Recent", "Most played", "On this PC", "Songs"];
    private static int _tab;
    private static string _sort = "Recent";
    private readonly StackPanel _chips = new() { Orientation = Orientation.Horizontal, Spacing = 8, Margin = new Thickness(0, 0, 0, 16) };
    private readonly StackPanel _content = new() { Spacing = 0 };
    private readonly TextBox _filter = new() { PlaceholderText = "Search your library", Width = 280, Height = 40, CornerRadius = new CornerRadius(20), FontFamily = Ui.Font };

    public LibraryPage()
    {
        var head = new Grid { Margin = new Thickness(0, 4, 0, 16), ColumnSpacing = 12 };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        head.Children.Add(Ui.Text("Library", 34, FontWeights.ExtraBold));
        _filter.TextChanged += (_, _) => Build();
        _filter.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(_filter, 1); head.Children.Add(_filter);
        Body.Children.Add(head);
        Body.Children.Add(new ScrollViewer
        {
            Content = _chips, HorizontalScrollBarVisibility = ScrollBarVisibility.Hidden, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            HorizontalScrollMode = ScrollMode.Enabled, VerticalScrollMode = ScrollMode.Disabled,
        });
        Body.Children.Add(_content);
        Build();
        KeyDown += (_, e) =>
        {
            if (e.OriginalSource is TextBox) return;
            if (e.Key == Windows.System.VirtualKey.Right && _tab < Tabs.Length - 1) { _tab++; Build(); e.Handled = true; }
            else if (e.Key == Windows.System.VirtualKey.Left && _tab > 0) { _tab--; Build(); e.Handled = true; }
            else if (e.Key == Windows.System.VirtualKey.Escape && _tab > 0) { _tab = 0; Build(); e.Handled = true; }
        };
        Loaded += (_, _) => Focus(FocusState.Programmatic);
        IsTabStop = true;
    }

    protected override void Rebuild() => Build();

    private string Query => _filter.Text.Trim();

    private void Build()
    {
        _chips.Children.Clear();
        for (var i = 0; i < Tabs.Length; i++)
        {
            var idx = i;
            _chips.Children.Add(Ui.Chip(Tabs[i], i == _tab, () => { _tab = idx; Build(); }));
        }
        _content.Children.Clear();
        if (Tabs[_tab] == "All") { Overview(); return; }
        Songs(SongsOf(Tabs[_tab]));
    }

    private static List<Song> SongsOf(string tab)
    {
        var lib = Services.Library;
        return tab switch
        {
            "Liked" => lib.Liked(),
            "Downloads" => lib.DownloadedNow(),
            "Recent" => lib.RecentlyPlayed(),
            "Most played" => lib.MostPlayed(),
            "On this PC" => lib.LocalNow(),
            _ => lib.AllSongs(),
        };
    }

    private void Overview()
    {
        if (Query.Length == 0)
        {
            var grid = new Grid { ColumnSpacing = 12, RowSpacing = 12, Margin = new Thickness(0, 0, 0, 8) };
            var tiles = new[] { "Liked", "Downloads", "Recent", "Most played" }.Select(t => (Tab: t, Songs: SongsOf(t))).ToList();
            if (Services.Library.LocalNow() is { Count: > 0 } local) tiles.Add(("On this PC", local));
            for (var c = 0; c < 3; c++) grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            for (var i = 0; i < tiles.Count; i++)
            {
                if (i % 3 == 0) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                var tile = Tile(tiles[i].Tab, tiles[i].Songs);
                Grid.SetRow(tile, i / 3); Grid.SetColumn(tile, i % 3);
                grid.Children.Add(tile);
            }
            _content.Children.Add(grid);
        }

        var sortRow = new Grid { Margin = new Thickness(0, 20, 0, 10) };
        sortRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        sortRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var left = new StackPanel { Spacing = 10 };
        left.Children.Add(Ui.Text("Playlists", 22, FontWeights.ExtraBold));
        var actions = new WrapPanel();
        actions.Children.Add(PrimaryButton("New playlist", Ui.Add, NewPlaylist));
        actions.Children.Add(SecondaryButton("Smart playlist", Ui.Sync, NewSmart));
        actions.Children.Add(SecondaryButton("Join group", Ui.Person, () => JoinDialog.Show(XamlRoot, "")));
        left.Children.Add(actions);
        sortRow.Children.Add(left);
        var sorts = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Top };
        foreach (var s in new[] { "Recent", "A–Z", "Most songs" })
            sorts.Children.Add(Ui.Chip(s, s == _sort, () => { _sort = s; Build(); }));
        Grid.SetColumn(sorts, 1); sortRow.Children.Add(sorts);
        _content.Children.Add(sortRow);

        var lib = Services.Library;
        var q = Query.ToLowerInvariant();
        var items = new List<(string Name, string Sub, string? Art, int Count, long Created, Action Open)>();
        foreach (var p in lib.Playlists())
        {
            var songs = lib.PlaylistSongs(p.Id);
            items.Add((p.Name, (p.GroupCode != null ? "Group · " : "Playlist · ") + Count(songs.Count), Ui.PlaylistArt(p, songs), songs.Count, p.CreatedAt,
                () => Nav.To(typeof(CollectionPage), new CollectionRef("mine", p.Id))));
        }
        foreach (var s in lib.SmartPlaylists())
        {
            var songs = lib.SmartSongs(s);
            items.Add((s.Name, "Smart · " + Count(songs.Count), songs.FirstOrDefault()?.ThumbnailUrl, songs.Count, s.CreatedAt,
                () => Nav.To(typeof(CollectionPage), new CollectionRef("smart", s.Id))));
        }
        items = items.Where(i => q.Length == 0 || i.Name.Contains(q, StringComparison.OrdinalIgnoreCase)).ToList();
        items = _sort switch
        {
            "A–Z" => items.OrderBy(i => i.Name, StringComparer.CurrentCultureIgnoreCase).ToList(),
            "Most songs" => items.OrderByDescending(i => i.Count).ToList(),
            _ => items.OrderByDescending(i => i.Created).ToList(),
        };
        if (items.Count == 0)
        {
            _content.Children.Add(Ui.Text(q.Length > 0 ? $"No playlist matches \"{Query}\"." : "No playlists yet. Press New playlist, then add songs from any song's menu.", 14, null, "OnSurfVar", 2));
            if (q.Length > 0) Songs(SongsOf("Songs"), "Songs");
            return;
        }
        var wrap = new WrapPanel();
        foreach (var i in items) wrap.Children.Add(Ui.Card(i.Name, i.Sub, i.Art, i.Open, size: 190));
        _content.Children.Add(wrap);
        if (q.Length > 0) Songs(SongsOf("Songs"), "Songs");
    }

    private static string Count(int n) => n == 1 ? "1 song" : $"{n} songs";

    private Grid Tile(string tab, List<Song> songs)
    {
        var label = tab == "Liked" ? "Liked songs" : tab;
        var tile = new Grid { Height = 72, CornerRadius = new CornerRadius(18), Background = Ui.B("Surf2"), ColumnSpacing = 14 };
        tile.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(72) });
        tile.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var art = songs.FirstOrDefault(s => s.ThumbnailUrl != null)?.ThumbnailUrl;
        if (art != null) tile.Children.Add(Ui.Cover(art, 72, 0, 144));
        else tile.Children.Add(new Border { Background = Ui.B("AccentContainer"), Child = Ui.Glyph(tab switch
        {
            "Liked" => Ui.HeartFill, "Downloads" => Ui.Download, "Recent" => Ui.Refresh, "On this PC" => Ui.Music, _ => Ui.Play,
        }, 22, "OnAccentContainer") });
        var text = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
        text.Children.Add(Ui.Text(label, 15, FontWeights.Bold));
        text.Children.Add(Ui.Text(Count(songs.Count), 13, null, "OnSurfVar"));
        Grid.SetColumn(text, 1); tile.Children.Add(text);
        tile.PointerEntered += (_, _) => tile.Background = Ui.B("Surf3");
        tile.PointerExited += (_, _) => tile.Background = Ui.B("Surf2");
        tile.Tapped += (_, _) => { _tab = Array.IndexOf(Tabs, tab); Build(); };
        Ui.Lift(tile, 1.02f);
        return tile;
    }

    private void Songs(List<Song> songs, string? heading = null)
    {
        var q = Query;
        if (q.Length > 0) songs = songs.Where(s => s.Title.Contains(q, StringComparison.OrdinalIgnoreCase) || s.Artist.Contains(q, StringComparison.OrdinalIgnoreCase)).ToList();
        var tab = heading ?? Tabs[_tab];
        if (heading != null) _content.Children.Add(Ui.Section(heading));
        if (tab == "On this PC")
        {
            var add = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 12) };
            add.Children.Add(SecondaryButton("Add files", Ui.Add, async () => await LocalImport.PickFiles()));
            add.Children.Add(SecondaryButton("Add folder", Ui.Music, async () => await LocalImport.PickFolder()));
            _content.Children.Add(add);
        }
        if (songs.Count == 0)
        {
            _content.Children.Add(Ui.Text(tab switch
            {
                "Liked" => "Tap the heart on a song and it lands here.",
                "Downloads" => "Right-click a song and choose Download to keep it for offline.",
                "Recent" or "Most played" => "Songs you play show up here.",
                "On this PC" => "Add music files from this computer. They play where they are and stay on this PC.",
                _ => q.Length > 0 ? "No songs match." : "Songs you like, add to playlists or play show up here.",
            }, 14, null, "OnSurfVar", 3));
            return;
        }
        if (heading == null)
        {
            var bar = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 8) };
            bar.Children.Add(PrimaryButton("Play", Ui.Play, () => PlaySongs(songs, 0)));
            bar.Children.Add(SecondaryButton("Shuffle", Ui.Shuffle, () => { PlaySongs(songs, Random.Shared.Next(songs.Count)); Services.Player.Queue.SetShuffle(true); }));
            var count = Ui.Text(Count(songs.Count), 14, null, "OnSurfVar");
            count.VerticalAlignment = VerticalAlignment.Center; count.Margin = new Thickness(8, 0, 0, 8);
            bar.Children.Add(count);
            _content.Children.Add(bar);
        }
        _content.Children.Add(tab == "On this PC"
            ? SongList(songs, remove: s => { Services.Library.RemoveLocal(s.Id); Services.NotifyLibraryChanged(); }, removeLabel: "Remove from Mero")
            : SongList(songs));
    }

    private async void NewSmart()
    {
        var name = new TextBox { PlaceholderText = "Name", MaxLength = 80 };
        var rule = new ComboBox { HorizontalAlignment = HorizontalAlignment.Stretch, SelectedIndex = 0, ItemsSource = new[] { "Most played", "Recently played", "Liked", "Downloads", "Custom rules" } };
        var min = new NumberBox { Header = "Minimum plays", Value = 3, Minimum = 0, SpinButtonPlacementMode = NumberBoxSpinButtonPlacementMode.Inline, Visibility = Visibility.Collapsed };
        var artist = new TextBox { Header = "Artist contains (optional)", Visibility = Visibility.Collapsed };
        rule.SelectionChanged += (_, _) => min.Visibility = artist.Visibility = rule.SelectedIndex == 4 ? Visibility.Visible : Visibility.Collapsed;
        var form = new StackPanel { Spacing = 10, MinWidth = 320 };
        foreach (var e in new UIElement[] { name, rule, min, artist }) form.Children.Add(e);
        var dialog = new ContentDialog
        {
            Title = "New smart playlist", Content = form, PrimaryButtonText = "Create", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary,
            XamlRoot = XamlRoot, Background = Ui.B("Surf2"),
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary || name.Text.Trim().Length == 0) return;
        var key = new[] { "most", "recent", "liked", "downloads", "custom" }[Math.Max(0, rule.SelectedIndex)];
        Services.Library.PutSmartPlaylist(new SmartPlaylistRow("smart-" + Guid.NewGuid().ToString("N")[..10], name.Text.Trim(), key,
            double.IsNaN(min.Value) ? 0 : (int)min.Value, artist.Text.Trim(), DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()));
        Services.NotifyLibraryChanged();
    }

    private async void NewPlaylist()
    {
        var name = new TextBox { PlaceholderText = "Playlist name", MaxLength = 80 };
        var dialog = new ContentDialog
        {
            Title = "New playlist", Content = name, PrimaryButtonText = "Create", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary,
            XamlRoot = XamlRoot, Background = Ui.B("Surf2"),
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary || name.Text.Trim().Length == 0) return;
        Services.Library.CreatePlaylist(name.Text);
        Services.NotifyLibraryChanged();
    }
}
