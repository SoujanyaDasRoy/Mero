using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>An album, a YouTube playlist, one of your playlists, or Liked: a header and its songs.</summary>
public sealed class CollectionPage : ScrollPage
{
    private CollectionRef _ref = new("liked", "");

    public override void Open(object? arg)
    {
        _ref = arg as CollectionRef ?? _ref;
        Build();
    }

    protected override void Rebuild() { if (_ref.Kind is "mine" or "liked") Build(); }

    private async void Build()
    {
        Body.Children.Clear();
        try
        {
            switch (_ref.Kind)
            {
                case "liked":
                    Show("Liked songs", $"{Services.Library.Liked().Count} songs", null, Services.Library.Liked(), false);
                    break;
                case "mine":
                    var p = Services.Library.GetPlaylist(_ref.Id);
                    if (p == null) { Nav.Back(); return; }
                    var songs = Services.Library.PlaylistSongs(p.Id);
                    Show(p.Name, $"{songs.Count} songs", songs.FirstOrDefault()?.ThumbnailUrl, songs, true);
                    break;
                default:
                    Body.Children.Add(Ui.Text("Loading…", 14, null, "OnSurfVar"));
                    var page = _ref.Kind == "album" ? await Services.Yt.Album(_ref.Id) : await Services.Yt.Playlist(_ref.Id);
                    Body.Children.Clear();
                    Show(page.Title, page.Subtitle, page.ThumbnailUrl, page.Songs, false);
                    break;
            }
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException)
        {
            Body.Children.Clear();
            BackHeader("Couldn't load this");
            Body.Children.Add(Ui.Failure("Couldn't reach YouTube Music.", Build));
        }
    }

    private async void Share()
    {
        try
        {
            var link = await Services.Groups.MakeGroup(_ref.Id);
            var pkg = new Windows.ApplicationModel.DataTransfer.DataPackage();
            pkg.SetText(link);
            Windows.ApplicationModel.DataTransfer.Clipboard.SetContent(pkg);
            await new ContentDialog { Title = "Group link copied", Content = Ui.Text("Send it to friends. Anyone with the link can add and remove songs, and you all see the same playlist.", 14, null, "OnBg", 4), CloseButtonText = "OK", XamlRoot = XamlRoot, Background = Ui.B("Surf2") }.ShowAsync();
            Services.NotifyLibraryChanged();
        }
        catch (Exception e) when (e is IOException or HttpRequestException or InvalidOperationException or Mero.Core.Groups.GroupRejected)
        {
            await new ContentDialog { Title = "Couldn't make the group", Content = e is InvalidOperationException ? e.Message : "Check your connection and try again.", CloseButtonText = "OK", XamlRoot = XamlRoot, Background = Ui.B("Surf2") }.ShowAsync();
        }
    }

    private void Show(string title, string subtitle, string? thumb, IReadOnlyList<Song> songs, bool editable)
    {
        var head = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 24, Margin = new Thickness(0, 0, 0, 16) };
        if (Nav.CanGoBack) head.Children.Add(Ui.IconButton(Ui.Back, "Back", Nav.Back, 40, 18));
        head.Children.Add(Ui.Cover(thumb, 200, 24, 400));
        var info = new StackPanel { VerticalAlignment = VerticalAlignment.Bottom, Spacing = 8 };
        info.Children.Add(Ui.Text(title, 34, Microsoft.UI.Text.FontWeights.SemiBold, "OnBg", 2));
        info.Children.Add(Ui.Text(subtitle, 14, null, "OnSurfVar"));
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Margin = new Thickness(0, 8, 0, 0) };
        buttons.Children.Add(PrimaryButton("Play", Ui.Play, () => { if (songs.Count > 0) PlaySongs(songs, 0); }));
        buttons.Children.Add(SecondaryButton("Shuffle", Ui.Shuffle, () =>
        {
            if (songs.Count == 0) return;
            PlaySongs(songs, Random.Shared.Next(songs.Count));
            Services.Player.Queue.SetShuffle(true);
        }));
        buttons.Children.Add(SecondaryButton("Add to queue", Ui.Queue, () => { if (songs.Count > 0) Services.Player.Queue.Add(songs); }));
        if (editable)
        {
            var group = Services.Library.GetPlaylist(_ref.Id)?.GroupCode;
            buttons.Children.Add(SecondaryButton(group == null ? "Share with friends" : "Copy group link", Ui.Share, () => Share()));
            if (group != null) buttons.Children.Add(SecondaryButton("Leave group", Ui.Close, async () => { await Services.Groups.Leave(_ref.Id); Services.NotifyLibraryChanged(); }));
        }
        if (editable)
            buttons.Children.Add(SecondaryButton("Delete", Ui.Delete, () =>
            {
                Services.Library.DeletePlaylist(_ref.Id);
                Services.NotifyLibraryChanged();
                Nav.Back();
            }));
        info.Children.Add(buttons);
        head.Children.Add(info);
        Body.Children.Add(head);
        Body.Children.Add(songs.Count == 0 ? Ui.Text("No songs yet.", 14, null, "OnSurfVar") : SongList(songs, numbered: true));
    }
}
