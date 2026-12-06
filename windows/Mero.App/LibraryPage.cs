using Mero.Core.Data;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;

namespace Mero.App;

/// <summary>Opens on Playlists, like the phone; tabs Playlists · Songs · Liked · Downloads, moved with the arrow keys.</summary>
public sealed class LibraryPage : ScrollPage
{
    private static readonly string[] Tabs = ["Playlists", "Songs", "Liked", "Downloads"];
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
            default: Songs(lib.DownloadedNow(), "Right-click a song and choose Download to keep it for offline."); break;
        }
    }

    private void Songs(List<Song> songs, string empty)
    {
        if (songs.Count == 0) { _content.Children.Add(Ui.Text(empty, 14, null, "OnSurfVar", 2)); return; }
        _content.Children.Add(SongList(songs));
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
                songs.FirstOrDefault()?.ThumbnailUrl, () => Nav.To(typeof(CollectionPage), new CollectionRef("mine", p.Id))));
        }
        var grid = new WrapPanel();
        foreach (var c in cards) grid.Children.Add(c);
        var add = SecondaryButton("New playlist", Ui.Add, NewPlaylist);
        var join = SecondaryButton("Join group playlist", Ui.Person, JoinGroup);
        var buttons = new WrapPanel { Margin = new Thickness(0, 0, 0, 12) };
        add.Margin = new Thickness(0, 0, 8, 0);
        buttons.Children.Add(add);
        buttons.Children.Add(join);
        _content.Children.Add(buttons);
        _content.Children.Add(grid);
    }

    private async void JoinGroup()
    {
        var link = new TextBox { PlaceholderText = "https://meroapp.pages.dev/g/…" };
        var status = Ui.Text("", 13, null, "Error", 2);
        var panel = new StackPanel { Spacing = 8 };
        panel.Children.Add(link); panel.Children.Add(status);
        var dialog = new ContentDialog { Title = "Join a group playlist", Content = panel, PrimaryButtonText = "Join", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary, XamlRoot = XamlRoot, Background = Ui.B("Surf2") };
        dialog.PrimaryButtonClick += async (_, e) =>
        {
            var deferral = e.GetDeferral();
            try
            {
                var code = Mero.Core.Groups.GroupLink.Parse(link.Text);
                if (code == null) { status.Text = "That isn't a group link."; e.Cancel = true; }
                else
                {
                    await Services.Groups.Join(code);
                    Services.NotifyLibraryChanged();
                }
            }
            catch (Mero.Core.Groups.GroupGone) { status.Text = "That group doesn't exist any more."; e.Cancel = true; }
            catch (Exception ex) when (ex is IOException or HttpRequestException or TaskCanceledException) { status.Text = "Couldn't reach Mero. Check your connection."; e.Cancel = true; }
            finally { deferral.Complete(); }
        };
        await dialog.ShowAsync();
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
