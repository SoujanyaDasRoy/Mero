using Mero.Core.Data;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>
/// The left side, as two rounded panels (design canvas "Mero for Windows redesign"): where to go (Home, Search,
/// Friends, and Settings by the logo), and below it Your library, which fills the rest of the height with
/// Liked songs and every playlist so nothing is empty space.
/// </summary>
public sealed class Sidebar : UserControl
{
    private readonly Dictionary<Type, Button> _nav = [];
    private readonly StackPanel _list = new() { Spacing = 2 };
    private readonly TextBlock _friendsBadge = Ui.Text("", 12, FontWeights.Bold, "Accent");
    private readonly Grid _layout = new() { RowSpacing = 8, Padding = new Thickness(12, 12, 0, 8) };
    private readonly List<FrameworkElement> _labels = [];
    private string _filter = "All";
    private bool _compact;

    /// <summary>The library panel's header was clicked: open the full Library page.</summary>
    public event Action? OpenLibrary;

    public Sidebar()
    {
        _layout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _layout.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        _layout.Children.Add(NavPanel());
        var lib = LibraryPanel();
        Grid.SetRow(lib, 1);
        _layout.Children.Add(lib);
        Content = _layout;
        Width = 288;
        Nav.Navigated += Highlight;
        Services.LibraryChanged += () => DispatcherQueue.TryEnqueue(FillList);
        FillList();
    }

    /// <summary>Friends' badge: how many are playing now, or that someone is waiting for an answer.</summary>
    public void SetFriendsLive(int live, int waiting) =>
        _friendsBadge.Text = waiting > 0 ? $"● {waiting} new" : live > 0 ? $"● {live} live" : "";

    private static Border Panel(UIElement child) => new()
    {
        Background = Ui.B("Bg"), CornerRadius = new CornerRadius(20), Child = child,
    };

    private Border NavPanel()
    {
        var p = new StackPanel { Spacing = 2, Padding = new Thickness(12, 16, 12, 12) };
        var brand = new Grid { Margin = new Thickness(8, 0, 0, 12) };
        brand.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        brand.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        brand.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var logo = new Image { Source = new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(new Uri(Path.Combine(AppContext.BaseDirectory, "Assets", "mero_mark.png"))), Width = 28, Height = 28 };
        brand.Children.Add(logo);
        var name = Ui.Text("Mero", 20, FontWeights.ExtraBold);
        name.Margin = new Thickness(10, 0, 0, 0); name.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(name, 1); brand.Children.Add(name);
        _labels.Add(name);
        var gear = Ui.IconButton(Ui.Settings, "Settings", () => Nav.Root(typeof(SettingsPage)), 36, 16, "OnSurfVar");
        Grid.SetColumn(gear, 2); brand.Children.Add(gear);
        _nav[typeof(SettingsPage)] = gear;
        p.Children.Add(brand);
        p.Children.Add(Item("Home", Ui.Home, typeof(HomePage), null));
        p.Children.Add(Item("Search", Ui.Search, typeof(SearchPage), null));
        p.Children.Add(Item("Friends", Ui.Person, typeof(FriendsPage), _friendsBadge));
        return Panel(p);
    }

    private Button Item(string label, string glyph, Type page, UIElement? trailing)
    {
        var row = new Grid { ColumnSpacing = 14 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.Children.Add(Ui.Glyph(glyph, 18));
        var text = Ui.Text(label, 15, FontWeights.SemiBold);
        text.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(text, 1); row.Children.Add(text);
        _labels.Add(text);
        if (trailing is FrameworkElement t)
        {
            t.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(t, 2); row.Children.Add(t);
            _labels.Add(t);
        }
        var b = new Button
        {
            Content = row, HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Padding = new Thickness(12, 11, 12, 11), CornerRadius = new CornerRadius(14), Background = Ui.B("Clear"), BorderThickness = new Thickness(0),
        };
        ToolTipService.SetToolTip(b, label);
        b.Click += (_, _) => { Nav.Root(page); MainWindow.Main.CloseNowPlaying(); };
        _nav[page] = b;
        return b;
    }

    private Border LibraryPanel()
    {
        var grid = new Grid { RowSpacing = 10, Padding = new Thickness(10, 14, 10, 10) };
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

        var head = new Grid { Padding = new Thickness(8, 0, 0, 0) };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var title = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        title.Children.Add(Ui.Glyph(Ui.Library, 18, "OnSurfVar"));
        var t = Ui.Text("Your library", 15, FontWeights.Bold, "OnSurfVar");
        title.Children.Add(t);
        _labels.Add(t);
        var open = new Button { Content = title, Background = Ui.B("Clear"), BorderThickness = new Thickness(0), Padding = new Thickness(4) };
        open.Click += (_, _) => { OpenLibrary?.Invoke(); MainWindow.Main.CloseNowPlaying(); };
        _nav[typeof(LibraryPage)] = open;
        head.Children.Add(open);
        var add = Ui.IconButton(Ui.Add, "New playlist", NewPlaylist, 32, 14, "OnBg", "Surf3");
        Grid.SetColumn(add, 1); head.Children.Add(add);
        grid.Children.Add(head);

        var chips = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, Padding = new Thickness(8, 0, 0, 0) };
        void Chips()
        {
            chips.Children.Clear();
            foreach (var f in new[] { "All", "Playlists", "Smart" })
                chips.Children.Add(SmallChip(f, f == _filter, () => { _filter = f; Chips(); FillList(); }));
        }
        Chips();
        _labels.Add(chips);
        Grid.SetRow(chips, 1); grid.Children.Add(chips);

        var scroll = new ScrollViewer { Content = _list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        Grid.SetRow(scroll, 2); grid.Children.Add(scroll);
        return Panel(grid);
    }

    private static Border SmallChip(string text, bool on, Action click)
    {
        var c = new Border
        {
            CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 5, 12, 6),
            Background = Ui.B(on ? "SecContainer" : "Surf3"), Child = Ui.Text(text, 12, FontWeights.SemiBold, on ? "OnBg" : "OnSurfVar"),
        };
        c.Tapped += (_, _) => click();
        return c;
    }

    private void FillList()
    {
        _list.Children.Clear();
        var lib = Services.Library;
        if (_filter == "All")
        {
            var liked = lib.Liked();
            _list.Children.Add(Row("Liked songs", $"Playlist · {liked.Count} songs", liked.FirstOrDefault()?.ThumbnailUrl, false,
                () => Nav.To(typeof(CollectionPage), new CollectionRef("liked", ""))));
        }
        if (_filter is "All" or "Playlists")
            foreach (var p in lib.Playlists().OrderByDescending(p => p.CreatedAt))
            {
                var songs = lib.PlaylistSongs(p.Id);
                _list.Children.Add(Row(p.Name, (p.GroupCode != null ? "Group · " : "Playlist · ") + Count(songs.Count), Ui.PlaylistArt(p, songs), false,
                    () => Nav.To(typeof(CollectionPage), new CollectionRef("mine", p.Id))));
            }
        if (_filter is "All" or "Smart")
            foreach (var s in lib.SmartPlaylists().OrderByDescending(s => s.CreatedAt))
            {
                var songs = lib.SmartSongs(s);
                _list.Children.Add(Row(s.Name, "Smart · " + Count(songs.Count), songs.FirstOrDefault()?.ThumbnailUrl, false,
                    () => Nav.To(typeof(CollectionPage), new CollectionRef("smart", s.Id))));
            }
        if (_list.Children.Count == 0)
            _list.Children.Add(Ui.Text(_filter == "Smart" ? "No smart playlists yet." : "No playlists yet. Press + to make one.", 13, null, "OnSurfVar", 3));
    }

    private static string Count(int n) => n == 1 ? "1 song" : $"{n} songs";

    private Grid Row(string name, string sub, string? art, bool round, Action open)
    {
        var row = new Grid { ColumnSpacing = 12, Padding = new Thickness(8, 6, 8, 6), CornerRadius = new CornerRadius(14), Background = Ui.B("Clear") };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.Children.Add(Ui.Cover(art, 44, round ? 22 : 10, 88));
        var text = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 1 };
        text.Children.Add(Ui.Text(name, 14, FontWeights.SemiBold));
        text.Children.Add(Ui.Text(sub, 12, null, "OnSurfVar"));
        Grid.SetColumn(text, 1); row.Children.Add(text);
        text.Visibility = _compact ? Visibility.Collapsed : Visibility.Visible;
        ToolTipService.SetToolTip(row, name);
        row.PointerEntered += (_, _) => row.Background = Ui.B("Hover");
        row.PointerExited += (_, _) => row.Background = Ui.B("Clear");
        row.Tapped += (_, _) => { open(); MainWindow.Main.CloseNowPlaying(); };
        return row;
    }

    private async void NewPlaylist()
    {
        var name = new TextBox { PlaceholderText = "Playlist name", MaxLength = 80 };
        var dialog = new ContentDialog
        {
            Title = "New playlist", Content = name, PrimaryButtonText = "Create", CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Primary, XamlRoot = XamlRoot, Background = Ui.B("Surf2"),
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary || name.Text.Trim().Length == 0) return;
        Services.Library.CreatePlaylist(name.Text);
        Services.NotifyLibraryChanged();
    }

    private void Highlight(Type page)
    {
        foreach (var (p, b) in _nav)
        {
            if (p == typeof(SettingsPage) || p == typeof(LibraryPage)) continue;
            b.Background = Ui.B(p == page ? "Surf3" : "Clear");
        }
    }

    /// <summary>Narrow window: icons and covers only.</summary>
    public void SetCompact(bool compact)
    {
        if (compact == _compact) return;
        _compact = compact;
        Width = compact ? 92 : 288;
        foreach (var l in _labels) l.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        FillList();
    }
}
