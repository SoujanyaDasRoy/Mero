using Mero.Core.Data;
using Mero.Core.Playback;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.ApplicationModel.DataTransfer;

namespace Mero.App;

/// <summary>The song menu: play next, add to queue, add to playlist, like, copy link.</summary>
public static class SongMenus
{
    /// <param name="removeFromPlaylist">Given inside one of your playlists: adds "Remove from this playlist".</param>
    public static void Show(Song song, FrameworkElement anchor, Action? removeFromPlaylist = null, string removeLabel = "Remove from this playlist")
    {
        var lib = Services.Library;
        var q = Services.Player.Queue;
        var m = new MenuFlyout();
        Add(m, "Play next", Ui.Next, () => { if (q.Current == null) _ = Services.Player.PlayAsync([song], 0); else q.PlayNext(song); });
        Add(m, "Add to queue", Ui.Queue, () => { if (q.Current == null) _ = Services.Player.PlayAsync([song], 0); else q.Add([song]); });
        var pl = new MenuFlyoutSubItem { Text = "Add to playlist", Icon = new PathIcon { Data = Ui.Geo(Ui.Add, 16), Width = 16, Height = 16 } };
        foreach (var p in lib.Playlists().Where(p => p.GroupCode == null))
            Add(pl, p.Name, null, () => { lib.EnsureSong(song); lib.AddToPlaylist(p.Id, song); Services.NotifyLibraryChanged(); });
        if (pl.Items.Count == 0) pl.Items.Add(new MenuFlyoutItem { Text = "No playlists yet", IsEnabled = false });
        m.Items.Add(pl);
        var liked = lib.IsLiked(song.Id);
        Add(m, liked ? "Remove from Liked" : "Like", liked ? Ui.HeartFill : Ui.Heart, () => { lib.ToggleLiked(song); Services.NotifyLibraryChanged(); });
        var local = LocalSongs.IsLocal(song.Id); // a file on this PC: already offline, and has no link
        if (!local)
        {
            var kept = Services.Cache.IsPinned(song.Id);
            Add(m, kept ? "Remove download" : "Download", Ui.Download, () => _ = kept ? Unkeep(song) : Keep(song, anchor));
        }
        m.Items.Add(new MenuFlyoutSeparator());
        if (removeFromPlaylist != null) Add(m, removeLabel, Ui.Delete, removeFromPlaylist);
        if (!local)
            Add(m, "Copy link", Ui.Share, () =>
            {
                var pkg = new DataPackage();
                pkg.SetText("https://music.youtube.com/watch?v=" + song.Id);
                Clipboard.SetContent(pkg);
            });
        m.ShowAt(anchor);
    }

    private static Task Unkeep(Song song)
    {
        Services.Cache.Unpin(song.Id);
        Services.Library.SetDownloaded(song.Id, false);
        Services.NotifyLibraryChanged();
        return Task.CompletedTask;
    }

    private static async Task Keep(Song song, FrameworkElement anchor)
    {
        try
        {
            Services.Library.EnsureSong(song);
            await Services.Cache.Pin(song.Id);
            Services.Library.SetDownloaded(song.Id, true);
            Services.NotifyLibraryChanged();
        }
        catch (Exception e) when (e is IOException or HttpRequestException or Mero.Core.Music.ExtractionFailed)
        {
            await new ContentDialog { Title = "Couldn't download", Content = "Check your connection and try again.", CloseButtonText = "OK", XamlRoot = anchor.XamlRoot, Background = Ui.B("Surf2") }.ShowAsync();
        }
    }

    private static void Add(MenuFlyout m, string text, string? glyph, Action click) => m.Items.Add(Item(text, glyph, click));
    private static void Add(MenuFlyoutSubItem m, string text, string? glyph, Action click) => m.Items.Add(Item(text, glyph, click));

    private static MenuFlyoutItem Item(string text, string? glyph, Action click)
    {
        var i = new MenuFlyoutItem { Text = text };
        if (glyph != null) i.Icon = new PathIcon { Data = Ui.Geo(glyph, 16), Width = 16, Height = 16 };
        i.Click += (_, _) => click();
        return i;
    }
}
