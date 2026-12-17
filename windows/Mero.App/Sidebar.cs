using Mero.Core.Data;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>
/// A source list in the manner of a Mac music app: Home, Library and Friends, then your playlists, with Settings
/// pinned at the bottom. Bare outline icons in a quiet grey; the open row fills its icon, turns it to the accent and takes a faint accent wash.
/// </summary>
public sealed class Sidebar : UserControl
{
    private readonly Dictionary<string, Button> _rows = [];
    private readonly StackPanel _playlists = new() { Spacing = 1 };
    private readonly TextBlock _friends = Ui.Text("", 12, FontWeights.SemiBold, "Accent");
    private readonly List<FrameworkElement> _labels = [];
    private string _active = nameof(HomePage);
    private readonly Dictionary<string, Border> _tiles = [];
    private readonly Dictionary<string, (PathIcon Outline, PathIcon Filled)> _icons = [];
    private bool _compact;

    public Sidebar()
    {
        Width = 244;
        var grid = new Grid { Background = Ui.B("Clear"), Padding = new Thickness(12, 16, 12, 12), RowSpacing = 14 };
        grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

        var body = new StackPanel { Spacing = 1 };
        body.Children.Add(Page("Home", Ui.Home, Ui.HomeFill, typeof(HomePage)));
        body.Children.Add(Page("Library", Ui.Library, Ui.LibraryFill, typeof(LibraryPage)));
        body.Children.Add(Page("Friends", Ui.Friends, Ui.FriendsFill, typeof(FriendsPage), _friends));
        var head = new Grid { Margin = new Thickness(10, 22, 0, 6) };
        head.Children.Add(Ui.Text("Playlists", 12, FontWeights.SemiBold, "OnSurfVar"));
        var add = Ui.IconButton(Ui.AddCircle, "New playlist", NewPlaylist, 30, 20, "OnSurfVar");
        add.HorizontalAlignment = HorizontalAlignment.Right; add.Margin = new Thickness(0, -6, 0, -6);
        head.Children.Add(add);
        _labels.Add(head);
        body.Children.Add(head);
        body.Children.Add(_playlists);
        grid.Children.Add(new ScrollViewer { Content = body, VerticalScrollBarVisibility = ScrollBarVisibility.Auto });

        var settings = Page("Settings", Ui.Settings, Ui.SettingsFill, typeof(SettingsPage));
        Grid.SetRow(settings, 1);
        grid.Children.Add(settings);
        Content = grid;

        Nav.Navigated += Highlight;
        Services.LibraryChanged += () => DispatcherQueue.TryEnqueue(Fill);
        Fill();
    }

    public void SetFriendsLive(int live, int waiting) =>
        _friends.Text = waiting > 0 ? $"{waiting} new" : live > 0 ? $"{live} live" : "";

    private Button Page(string label, string outline, string filled, Type page, UIElement? trailing = null)
    {
        return Row(page.Name, NavIcon(page.Name, outline, filled), Ui.Text(label, 15, FontWeights.Medium), trailing,
            () => { _active = page.Name; Nav.Root(page); MainWindow.Main.CloseNowPlaying(); Paint(); });
    }

    private Button Row(string key, UIElement icon, UIElement label, UIElement? trailing, Action click)
    {
        var row = new Grid { ColumnSpacing = 12, Padding = new Thickness(10, 0, 10, 0), CornerRadius = new CornerRadius(Ui.Radius), Background = Ui.B("Clear") };
        row.BackgroundTransition = new BrushTransition { Duration = TimeSpan.FromMilliseconds(180) };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(32) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        if (icon is FrameworkElement i) { i.HorizontalAlignment = HorizontalAlignment.Center; i.VerticalAlignment = VerticalAlignment.Center; }
        row.Children.Add(icon);
        if (label is FrameworkElement l) { l.VerticalAlignment = VerticalAlignment.Center; _labels.Add(l); }
        Grid.SetColumn((FrameworkElement)label, 1); row.Children.Add(label);
        if (trailing is FrameworkElement t) { t.VerticalAlignment = VerticalAlignment.Center; Grid.SetColumn(t, 2); row.Children.Add(t); _labels.Add(t); }
        var b = new Button
        {
            Content = row, HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Height = 42, Padding = new Thickness(0), CornerRadius = new CornerRadius(Ui.Radius), BorderThickness = new Thickness(0),
        };
        Ui.Colors(b, "Clear", "IconHover");
        Ui.EaseHover(b);
        // an icon that is not open lifts from the quiet grey to the primary colour under the pointer
        void Lift(bool on) { if (key != _active && _icons.TryGetValue(key, out var ic)) ic.Outline.Foreground = Ui.IconBrush(on ? "OnBg" : "OnSurfVar"); }
        b.PointerEntered += (_, _) => Lift(true);
        b.PointerExited += (_, _) => Lift(false);
        b.Click += (_, _) => click();
        ToolTipService.SetToolTip(b, label is TextBlock tb ? tb.Text : key);
        _rows[key] = b;
        return b;
    }

    /// <summary>Narrow window: icons and covers only, so the page keeps its room.</summary>
    public void SetCompact(bool compact)
    {
        if (compact == _compact) return;
        _compact = compact;
        Width = compact ? 76 : 244;
        foreach (var l in _labels) l.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        foreach (var b in _rows.Values)
        {
            var g = (Grid)b.Content;
            g.ColumnSpacing = compact ? 0 : 12;
            g.Padding = new Thickness(compact ? 0 : 10, 0, compact ? 0 : 10, 0);
            g.ColumnDefinitions[0].Width = compact ? new GridLength(1, GridUnitType.Star) : new GridLength(32);
            g.ColumnDefinitions[1].Width = compact ? GridLength.Auto : new GridLength(1, GridUnitType.Star);
        }
    }

    private void Paint()
    {
        foreach (var (key, tile) in _tiles)
        {
            var on = key == _active;
            tile.Background = Ui.B(on ? "Accent" : "Surf3");
            ((Microsoft.UI.Xaml.Controls.PathIcon)tile.Child).Foreground = on ? new Microsoft.UI.Xaml.Media.SolidColorBrush(Microsoft.UI.Colors.White) : Ui.B(key == "#liked" ? "Accent" : "OnSurfVar");
        }
        foreach (var (key, icon) in _icons)
        {
            var on = key == _active;
            // outline fades out as the filled one fades in
            icon.Outline.Opacity = on ? 0 : 1; icon.Filled.Opacity = on ? 1 : 0;
            icon.Outline.Foreground = Ui.IconBrush("OnSurfVar");
        }
        // the open row takes a faint accent wash (a brush that follows the theme), eased in
        foreach (var (key, b) in _rows) ((Grid)b.Content).Background = Ui.B(key == _active ? "NavWash" : "Clear");
    }

    private void Highlight(Type page)
    {
        // A playlist keeps its own highlight; every other page highlights itself (or the page it belongs to).
        if (page == typeof(CollectionPage)) { Paint(); return; }
        _active = page == typeof(ArtistPage) ? nameof(LibraryPage) : page == typeof(EqualizerPage) ? nameof(SettingsPage) : page.Name;
        Paint();
    }

    private void Fill()
    {
        _playlists.Children.Clear();
        var lib = Services.Library;
        foreach (var key in _rows.Keys.Where(k => k[0] == '#').ToList()) _rows.Remove(key);
        void Add(string key, string name, string? art, CollectionRef open)
        {
            FrameworkElement cover = key == "liked" ? SideTile("#liked", Ui.HeartFill) : Ui.Cover(art, 32, 10, 64);
            _playlists.Children.Add(Row("#" + key, cover, Ui.Text(name, 14), null, () =>
            {
                _active = "#" + key; Nav.To(typeof(CollectionPage), open); MainWindow.Main.CloseNowPlaying(); Paint();
            }));
        }
        Add("liked", "Liked songs", lib.Liked().FirstOrDefault()?.ThumbnailUrl, new CollectionRef("liked", ""));
        foreach (var p in lib.Playlists().OrderByDescending(p => p.CreatedAt))
            Add("p" + p.Id, p.Name, Ui.PlaylistArt(p, lib.PlaylistSongs(p.Id)), new CollectionRef("mine", p.Id));
        foreach (var s in lib.SmartPlaylists().OrderByDescending(s => s.CreatedAt))
            Add("s" + s.Id, s.Name, lib.SmartSongs(s).FirstOrDefault()?.ThumbnailUrl, new CollectionRef("smart", s.Id));
        var compact = _compact; // new rows start wide: bring them in line
        _compact = !compact;
        SetCompact(compact);
        Paint();
    }

    /// <summary>A bare 24px icon in two weights stacked: outline when closed, filled and accent when open (see Paint).</summary>
    private FrameworkElement NavIcon(string key, string outline, string filled)
    {
        var o = Ui.Glyph(outline, 24, "OnSurfVar");
        var f = Ui.Glyph(filled, 24, "Accent");
        o.Opacity = 1; f.Opacity = 0;
        _icons[key] = (o, f);
        var box = new Grid { Width = 28, Height = 28 };
        box.Children.Add(o); box.Children.Add(f);
        // WinUI faults on an opacity change to an element with a transition that is not in the tree yet, so the fade is attached once it is
        box.Loaded += (_, _) =>
        {
            o.OpacityTransition = new ScalarTransition { Duration = TimeSpan.FromMilliseconds(180) };
            f.OpacityTransition = new ScalarTransition { Duration = TimeSpan.FromMilliseconds(180) };
        };
        return box;
    }

    /// <summary>A quiet grey square with a grey glyph; the open destination turns to the accent colour (see Paint).</summary>
    private Border SideTile(string key, string glyph)
    {
        var tile = Ui.Tile(glyph, 32, 18);
        _tiles[key] = tile;
        return tile;
    }

    private async void NewPlaylist()
    {
        var name = new TextBox { PlaceholderText = "Name", MaxLength = 80 };
        var dialog = new ContentDialog
        {
            Title = "New playlist", Content = name, PrimaryButtonText = "Create", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary,
            XamlRoot = XamlRoot, Background = Ui.B("Surf2"),
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary || name.Text.Trim().Length == 0) return;
        Services.Library.CreatePlaylist(name.Text.Trim());
        Services.NotifyLibraryChanged();
    }
}
