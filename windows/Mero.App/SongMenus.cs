using Mero.Core.Data;
using Mero.Core.Playback;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.ApplicationModel.DataTransfer;

namespace Mero.App;

/// <summary>The song menu: play next, add to queue, add to playlist, like, copy link.</summary>
public static class SongMenus
{
    public static void Show(Song song, FrameworkElement anchor)
    {
        var lib = Services.Library;
        var q = Services.Player.Queue;
        var m = new MenuFlyout();
        Add(m, "Play next", Ui.Next, () => { if (q.Current == null) _ = Services.Player.PlayAsync([song], 0); else q.PlayNext(song); });
        Add(m, "Add to queue", Ui.Queue, () => { if (q.Current == null) _ = Services.Player.PlayAsync([song], 0); else q.Add([song]); });
        var pl = new MenuFlyoutSubItem { Text = "Add to playlist", Icon = new FontIcon { Glyph = Ui.Add, FontFamily = Ui.IconFont } };
        foreach (var p in lib.Playlists().Where(p => p.GroupCode == null))
            Add(pl, p.Name, null, () => { lib.EnsureSong(song); lib.AddToPlaylist(p.Id, song); Services.NotifyLibraryChanged(); });
        if (pl.Items.Count == 0) pl.Items.Add(new MenuFlyoutItem { Text = "No playlists yet", IsEnabled = false });
        m.Items.Add(pl);
        var liked = lib.IsLiked(song.Id);
        Add(m, liked ? "Remove from Liked" : "Like", liked ? Ui.HeartFill : Ui.Heart, () => { lib.ToggleLiked(song); Services.NotifyLibraryChanged(); });
        m.Items.Add(new MenuFlyoutSeparator());
        Add(m, "Copy link", Ui.Share, () =>
        {
            var pkg = new DataPackage();
            pkg.SetText("https://music.youtube.com/watch?v=" + song.Id);
            Clipboard.SetContent(pkg);
        });
        m.ShowAt(anchor);
    }

    private static void Add(MenuFlyout m, string text, string? glyph, Action click) => m.Items.Add(Item(text, glyph, click));
    private static void Add(MenuFlyoutSubItem m, string text, string? glyph, Action click) => m.Items.Add(Item(text, glyph, click));

    private static MenuFlyoutItem Item(string text, string? glyph, Action click)
    {
        var i = new MenuFlyoutItem { Text = text };
        if (glyph != null) i.Icon = new FontIcon { Glyph = glyph, FontFamily = Ui.IconFont };
        i.Click += (_, _) => click();
        return i;
    }
}
