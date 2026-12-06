using Mero.Core.Music;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml;

namespace Mero.App;

public sealed class HomePage : ScrollPage
{
    public HomePage()
    {
        Build();
    }

    protected override void Rebuild() => Build();

    private static string Greeting()
    {
        var h = DateTime.Now.Hour;
        var hello = h < 5 ? "Late night" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening";
        var name = Services.Library.GetString("display_name", "").Trim();
        return name.Length > 0 ? $"{hello}, {name}" : hello;
    }

    private int _version;

    private void Build()
    {
        var mine = ++_version;
        Body.Children.Clear();
        Body.Children.Add(Ui.Header(Greeting()));

        var liked = Services.Library.Liked();
        if (liked.Count > 0)
        {
            Body.Children.Add(Ui.Section("From your likes"));
            Body.Children.Add(Ui.ShelfRow(liked.Take(20).Select((s, i) =>
                Ui.Card(s.Title, s.Artist, s.ThumbnailUrl, () => PlaySongs(liked, liked.IndexOf(s))))));
        }

        var mix = new StackPanel { Spacing = 0 };
        Body.Children.Add(mix);
        _ = LoadMix(mine, mix);

        var status = Ui.Text("Loading music…", 14, null, "OnSurfVar");
        Body.Children.Add(status);
        _ = Load(mine, status);
    }

    /// <summary>"Your Mix": built from likes and listening, shown once there is some taste to build from.</summary>
    private async Task LoadMix(int mine, StackPanel host)
    {
        try
        {
            var taste = Recommender.TasteFrom(Services.Library);
            if (taste.Seeds.Count == 0) return;
            var songs = await Services.Radio.MixFor(taste);
            if (mine != _version || songs.Count == 0) return;
            host.Children.Add(Ui.Section("Your Mix"));
            host.Children.Add(Ui.ShelfRow(songs.Take(20).Select(s => Ui.Card(s.Title, s.Artist, s.ThumbnailUrl, () => PlaySongs(songs, songs.IndexOf(s))))));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException) { /* the YouTube shelves report their own failure */ }
    }

    private async Task Load(int mine, Microsoft.UI.Xaml.Controls.TextBlock status)
    {
        try
        {
            var home = await Services.Yt.Home();
            if (mine != _version) return;
            Body.Children.Remove(status);
            foreach (var shelf in home.Shelves.Where(s => s.Items.Count > 0))
            {
                Body.Children.Add(Ui.Section(shelf.Title));
                Body.Children.Add(Ui.ShelfRow(shelf.Items.Select(it => Nav.CardFor(it, shelf.Items))));
            }
            if (home.Shelves.Count == 0) Body.Children.Add(Ui.Text("Nothing to show yet. Try searching.", 14, null, "OnSurfVar"));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException)
        {
            if (mine != _version) return;
            Body.Children.Remove(status);
            Body.Children.Add(Ui.Failure("Couldn't reach YouTube Music. Check your connection.", () => Build()));
        }
    }
}
