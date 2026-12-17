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

    protected override void Rebuild() { if (_ref.Kind is "mine" or "liked" or "smart") Build(); }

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
                    Show(p.Name, $"{songs.Count} songs", Ui.PlaylistArt(p, songs), songs, true, p.Description);
                    break;
                case "smart":
                    var sp = Services.Library.SmartPlaylists().FirstOrDefault(s => s.Id == _ref.Id);
                    if (sp == null) { Nav.Back(); return; }
                    var found = Services.Library.SmartSongs(sp);
                    Show(sp.Name, $"Smart playlist · {found.Count} songs", found.FirstOrDefault()?.ThumbnailUrl, found, false);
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

    private void RemoveSong(Song s)
    {
        Services.Library.RemoveFromPlaylist(_ref.Id, s.Id);
        Services.NotifyLibraryChanged();
    }

    private async void EditDetails()
    {
        var p = Services.Library.GetPlaylist(_ref.Id);
        if (p == null) return;
        var name = new TextBox { Header = "Name", Text = p.Name, MaxLength = 80 };
        var desc = new TextBox { Header = "Description", Text = p.Description ?? "", AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, MinHeight = 80, MaxLength = 300 };
        var form = new StackPanel { Spacing = 10, MinWidth = 340 };
        form.Children.Add(name);
        form.Children.Add(desc);
        var dialog = new ContentDialog { Title = "Edit playlist", Content = form, PrimaryButtonText = "Save", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary, XamlRoot = XamlRoot, Background = Ui.B("Surf2") };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
        if (name.Text.Trim().Length > 0 && name.Text.Trim() != p.Name) Services.Library.RenamePlaylist(p.Id, name.Text);
        Services.Library.SetPlaylistDescription(p.Id, desc.Text);
        Services.NotifyLibraryChanged();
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

    private void Show(string title, string subtitle, string? thumb, IReadOnlyList<Song> songs, bool editable, string? description = null)
    {
        // A grid, not a row: the info column gets the width that is left, so the buttons wrap instead of running off the window.
        var head = new Grid { ColumnSpacing = 24, Margin = new Thickness(0, 0, 0, 16) };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        if (Nav.CanGoBack) head.Children.Add(Ui.IconButton(Ui.Back, "Back", Nav.Back));
        var coverView = Ui.Cover(thumb, 232, Ui.RadiusGroup, 400);
        Grid.SetColumn(coverView, 1);
        head.Children.Add(coverView);
        var info = new StackPanel { VerticalAlignment = VerticalAlignment.Bottom, Spacing = 8 };
        info.Children.Add(Ui.Text(title, 34, Microsoft.UI.Text.FontWeights.SemiBold, "OnBg", 2));
        info.Children.Add(Ui.Text(subtitle, 15, null, "OnSurfVar"));
        if (!string.IsNullOrWhiteSpace(description)) info.Children.Add(Ui.Text(description, 13, null, "OnBg", 3));
        var buttons = new WrapPanel { Margin = new Thickness(0, 8, 0, 0) };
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
        if (editable && Services.Library.GetPlaylist(_ref.Id)?.GroupCode == null)
            buttons.Children.Add(SecondaryButton("Change cover", Ui.Image, async () =>
            {
                if (await CoverPicker.Pick() is not { } jpeg) return;
                if (Services.Covers.Save(_ref.Id, jpeg) is { } path) Services.Library.SetPlaylistCover(_ref.Id, path);
                Services.NotifyLibraryChanged();
            }));
        if (editable) buttons.Children.Add(SecondaryButton("Edit details", Ui.Settings, EditDetails));
        if (editable || _ref.Kind == "smart")
            buttons.Children.Add(SecondaryButton("Delete", Ui.Delete, () =>
            {
                if (_ref.Kind == "smart") Services.Library.DeleteSmartPlaylist(_ref.Id); else Services.Library.DeletePlaylist(_ref.Id);
                Services.NotifyLibraryChanged();
                Nav.Back();
            }));
        info.Children.Add(buttons);
        Grid.SetColumn(info, 2);
        head.Children.Add(info);
        Body.Children.Add(head);
        Body.Children.Add(songs.Count == 0 ? Ui.Text("No songs yet.", 13, null, "OnSurfVar") : SongList(songs, numbered: true, remove: editable ? RemoveSong : null));
    }
}
