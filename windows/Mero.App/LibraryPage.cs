using Mero.Core.Data;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;

namespace Mero.App;

/// <summary>Opens on Playlists, like the phone; tabs Playlists · Songs · Liked · Recent · Most played · Downloads · On this PC, moved with the arrow keys.</summary>
public sealed class LibraryPage : ScrollPage
{
    private static readonly string[] Tabs = ["Playlists", "Songs", "Liked", "Recent", "Most played", "Downloads", "On this PC"];
    private static int _tab;
    private readonly StackPanel _chips = new() { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 12) };
    private readonly StackPanel _content = new();

    public LibraryPage()
    {
        Body.Children.Add(Ui.Header("Library"));
        Body.Children.Add(_chips);
        Body.Children.Add(_content);
        Build();
        KeyDown += (_, e) =>
        {
            if (e.OriginalSource is TextBox) return;
            if (e.Key == Windows.System.VirtualKey.Right && _tab < Tabs.Length - 1) { _tab++; Build(); e.Handled = true; }
            else if (e.Key == Windows.System.VirtualKey.Left && _tab > 0) { _tab--; Build(); e.Handled = true; }
        };
        Loaded += (_, _) => Focus(FocusState.Programmatic);
        IsTabStop = true;
    }

    protected override void Rebuild() => Build();

    private void Build()
    {
        _chips.Children.Clear();
        for (var i = 0; i < Tabs.Length; i++)
        {
            var idx = i;
            _chips.Children.Add(Ui.Chip(Tabs[i], i == _tab, () => { _tab = idx; Build(); }));
        }
        _content.Children.Clear();
        var lib = Services.Library;
        switch (Tabs[_tab])
        {
            case "Playlists": Playlists(); break;
            case "Songs": Songs(lib.AllSongs(), "Songs you like, add to playlists or play will show up here."); break;
            case "Liked": Songs(lib.Liked(), "Tap the heart on a song and it lands here."); break;
            case "Recent": Songs(lib.RecentlyPlayed(), "Songs you play show up here, newest first."); break;
            case "Most played": Songs(lib.MostPlayed(), "Play a few songs and your favourites rise to the top."); break;
            case "On this PC": OnThisPc(); break;
            default: Songs(lib.DownloadedNow(), "Right-click a song and choose Download to keep it for offline."); break;
        }
    }

    private void Songs(List<Song> songs, string empty)
    {
        if (songs.Count == 0) { _content.Children.Add(Ui.Text(empty, 14, null, "OnSurfVar", 2)); return; }
        _content.Children.Add(SongList(songs));
    }

    private void OnThisPc()
    {
        var buttons = new WrapPanel { Margin = new Thickness(0, 0, 0, 12) };
        buttons.Children.Add(SecondaryButton("Add files", Ui.Add, async () => await LocalImport.PickFiles()));
        buttons.Children.Add(SecondaryButton("Add folder", Ui.Music, async () => await LocalImport.PickFolder()));
        _content.Children.Add(buttons);
        var songs = Services.Library.LocalNow();
        if (songs.Count == 0)
        {
            _content.Children.Add(Ui.Text("Add music files from this computer. They play right where they are and stay on this PC: they are not synced to your other devices.", 14, null, "OnSurfVar", 3));
            return;
        }
        _content.Children.Add(SongList(songs, remove: s => { Services.Library.RemoveLocal(s.Id); Services.NotifyLibraryChanged(); }, removeLabel: "Remove from Mero"));
    }

    private void Playlists()
    {
        var lib = Services.Library;
        var cards = new List<UIElement>();
        var likedCount = lib.Liked().Count;
        cards.Add(Ui.Card("Liked songs", $"{likedCount} songs", lib.Liked().FirstOrDefault()?.ThumbnailUrl,
            () => Nav.To(typeof(CollectionPage), new CollectionRef("liked", ""))));
        foreach (var p in lib.Playlists())
        {
            var songs = lib.PlaylistSongs(p.Id);
            cards.Add(Ui.Card(p.Name, p.GroupCode != null ? $"Group · {songs.Count} songs" : $"{songs.Count} songs",
                Ui.PlaylistArt(p, songs), () => Nav.To(typeof(CollectionPage), new CollectionRef("mine", p.Id))));
        }
        foreach (var s in lib.SmartPlaylists().OrderByDescending(s => s.CreatedAt))
            cards.Add(Ui.Card(s.Name, $"Smart · {lib.SmartSongs(s).Count} songs", lib.SmartSongs(s).FirstOrDefault()?.ThumbnailUrl,
                () => Nav.To(typeof(CollectionPage), new CollectionRef("smart", s.Id))));
        var grid = new WrapPanel();
        foreach (var c in cards) grid.Children.Add(c);
        var add = SecondaryButton("New playlist", Ui.Add, NewPlaylist);
        var join = SecondaryButton("Join group playlist", Ui.Person, JoinGroup);
        var buttons = new WrapPanel { Margin = new Thickness(0, 0, 0, 12) };
        add.Margin = new Thickness(0, 0, 8, 0);
        buttons.Children.Add(add);
        buttons.Children.Add(join);
        buttons.Children.Add(SecondaryButton("New smart playlist", Ui.Sync, NewSmart));
        _content.Children.Add(buttons);
        _content.Children.Add(grid);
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

    private void JoinGroup() => JoinDialog.Show(XamlRoot, "");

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
