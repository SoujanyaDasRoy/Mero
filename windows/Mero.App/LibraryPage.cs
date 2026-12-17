using Mero.Core.Data;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>
/// The Library (design canvas "Mero for Windows redesign"): your playlists as big covers, with one row of tabs for the
/// song lists (Songs, Liked, Recent, Most played, Downloads, On this PC). Left and right arrows move between tabs;
/// Back (Esc) returns to Playlists.
/// </summary>
public sealed class LibraryPage : ScrollPage
{
    private static readonly string[] Tabs = ["Playlists", "Songs", "Liked", "Recent", "Most played", "Downloads", "On this PC"];
    private static int _tab;
    private static string _sort = "Recent";
    private readonly StackPanel _chips = new() { Orientation = Orientation.Horizontal, Spacing = 8 };
    private readonly StackPanel _content = new() { Spacing = 0 };
    private readonly Button _sortButton = new() { Background = Ui.B("Clear"), BorderThickness = new Thickness(0), CornerRadius = new CornerRadius(18), Height = 36, Padding = new Thickness(14, 0, 14, 0) };
    private readonly TextBox _filter = new() { PlaceholderText = "Search your library", Width = 220, Height = 36, CornerRadius = new CornerRadius(18), FontFamily = Ui.Font };

    public LibraryPage()
    {
        var head = new Grid { Margin = new Thickness(0, 0, 0, 22), ColumnSpacing = 12 };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var title = Ui.Text("Library", 36, FontWeights.ExtraBold);
        title.VerticalAlignment = VerticalAlignment.Center;
        head.Children.Add(title);
        var create = HeaderButton("+ New playlist", true);
        var menu = new MenuFlyout();
        menu.Items.Add(MenuItem("Playlist", NewPlaylist));
        menu.Items.Add(MenuItem("Smart playlist", NewSmart));
        menu.Items.Add(MenuItem("Join a group", () => JoinDialog.Show(XamlRoot, "")));
        create.Flyout = menu;
        Grid.SetColumn(create, 1); head.Children.Add(create);
        var import = HeaderButton("Import", false);
        var from = new MenuFlyout();
        from.Items.Add(MenuItem("Music files…", async () => await LocalImport.PickFiles()));
        from.Items.Add(MenuItem("A folder of music…", async () => await LocalImport.PickFolder()));
        import.Flyout = from;
        Grid.SetColumn(import, 2); head.Children.Add(import);
        Body.Children.Add(head);

        var sorts = new MenuFlyout();
        foreach (var s in new[] { "Recent", "A–Z", "Most songs" }) sorts.Items.Add(MenuItem(s, () => { _sort = s; Build(); }));
        _sortButton.Flyout = sorts;
        _filter.TextChanged += (_, _) => Build();
        var bar = new Grid { Margin = new Thickness(0, 0, 0, 22), ColumnSpacing = 8 };
        bar.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        bar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        bar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        bar.Children.Add(new ScrollViewer
        {
            Content = _chips, HorizontalScrollBarVisibility = ScrollBarVisibility.Hidden, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            HorizontalScrollMode = ScrollMode.Enabled, VerticalScrollMode = ScrollMode.Disabled,
        });
        Grid.SetColumn(_sortButton, 1); bar.Children.Add(_sortButton);
        Grid.SetColumn(_filter, 2); bar.Children.Add(_filter);
        Body.Children.Add(bar);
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

    private static MenuFlyoutItem MenuItem(string text, Action click)
    {
        var item = new MenuFlyoutItem { Text = text };
        item.Click += (_, _) => click();
        return item;
    }

    private static Button HeaderButton(string text, bool primary) => new()
    {
        Content = Ui.Text(text, 14, FontWeights.Bold, primary ? "OnAccent" : "OnBg"), Height = 40, Padding = new Thickness(18, 0, 18, 0),
        CornerRadius = new CornerRadius(20), Background = Ui.B(primary ? "Accent" : "Surf3"), BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Center,
    };

    /// <summary>A tab: filled when open, otherwise an outline.</summary>
    private static Border Tab(string text, bool on, Action click)
    {
        var c = new Border
        {
            Height = 36, CornerRadius = new CornerRadius(18), Padding = new Thickness(18, 0, 18, 0), Background = Ui.B(on ? "SecContainer" : "Clear"),
            BorderBrush = Ui.B("OutlineVar"), BorderThickness = new Thickness(on ? 0 : 1),
            Child = Ui.Text(text, 13, on ? FontWeights.Bold : FontWeights.SemiBold, "OnBg"),
        };
        ((TextBlock)c.Child).VerticalAlignment = VerticalAlignment.Center;
        c.Tapped += (_, _) => click();
        return c;
    }

    protected override void Rebuild() => Build();

    private string Query => _filter.Text.Trim();

    private void Build()
    {
        _chips.Children.Clear();
        for (var i = 0; i < Tabs.Length; i++)
        {
            var idx = i;
            _chips.Children.Add(Tab(Tabs[i], i == _tab, () => { _tab = idx; Build(); }));
        }
        _sortButton.Visibility = _tab == 0 ? Visibility.Visible : Visibility.Collapsed;
        _sortButton.Content = Ui.Text("Sort: " + _sort, 13, FontWeights.SemiBold, "OnSurfVar");
        _content.Children.Clear();
        if (_tab == 0) { Playlists(); return; }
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

    /// <summary>Every playlist as a cover with its name and size, Liked songs first.</summary>
    private void Playlists()
    {
        var lib = Services.Library;
        var q = Query.ToLowerInvariant();
        var items = new List<(string Name, string Sub, string? Art, int Count, long Created, Action Open)>();
        foreach (var p in lib.Playlists())
        {
            var songs = lib.PlaylistSongs(p.Id);
            items.Add((p.Name, p.GroupCode != null ? "Group · " + Count(songs.Count) : Count(songs.Count), Ui.PlaylistArt(p, songs), songs.Count, p.CreatedAt,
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
        var cards = new List<UIElement>();
        if (q.Length == 0 || "liked songs".Contains(q))
        {
            var liked = lib.Liked();
            cards.Add(CollectionCard("Liked songs", Count(liked.Count), liked.FirstOrDefault(s => s.ThumbnailUrl != null)?.ThumbnailUrl,
                () => Nav.To(typeof(CollectionPage), new CollectionRef("liked", ""))));
        }
        foreach (var i in items) cards.Add(CollectionCard(i.Name, i.Sub, i.Art, i.Open));
        if (cards.Count == 0)
            _content.Children.Add(Ui.Text(q.Length > 0 ? $"No playlist matches \"{Query}\"." : "No playlists yet. Press New playlist, then add songs from any song's menu.", 14, null, "OnSurfVar", 2));
        else
            _content.Children.Add(new ItemsRepeater
            {
                ItemsSource = cards,
                Layout = new UniformGridLayout { MinItemWidth = 190, MinColumnSpacing = 20, MinRowSpacing = 24, ItemsStretch = UniformGridLayoutItemsStretch.Fill },
            });
        if (q.Length > 0) Songs(SongsOf("Songs"), "Songs");
    }

    private static string Count(int n) => n == 1 ? "1 song" : $"{n} songs";

    /// <summary>A square cover that grows with its column, then the name and how many songs.</summary>
    private static UIElement CollectionCard(string name, string sub, string? art, Action open)
    {
        var cover = Ui.Cover(art, 160, 20, 420);
        cover.Width = double.NaN;
        cover.HorizontalAlignment = HorizontalAlignment.Stretch;
        var card = new StackPanel { Spacing = 8, Background = Ui.B("Clear") };
        card.Children.Add(cover);
        var words = new StackPanel { Spacing = 2, Margin = new Thickness(2, 0, 2, 0) };
        words.Children.Add(Ui.Text(name, 14, FontWeights.Bold));
        words.Children.Add(Ui.Text(sub, 12, null, "Outline"));
        card.Children.Add(words);
        card.SizeChanged += (_, e) => cover.Height = e.NewSize.Width;
        card.Tapped += (_, _) => open();
        Ui.Lift(card, 1.02f);
        ToolTipService.SetToolTip(card, name);
        return card;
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
