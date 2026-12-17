using Mero.Core.Music;
using Microsoft.UI.Xaml;

namespace Mero.App;

public sealed class ArtistPage : ScrollPage
{
    private string _id = "";

    public override void Open(object? arg)
    {
        _id = arg as string ?? "";
        Load();
    }

    private async void Load()
    {
        Body.Children.Clear();
        Body.Children.Add(Ui.Text("Loading…", 14, null, "OnSurfVar"));
        try
        {
            var a = await Services.Yt.Artist(_id);
            Body.Children.Clear();
            var head = new Microsoft.UI.Xaml.Controls.StackPanel { Orientation = Microsoft.UI.Xaml.Controls.Orientation.Horizontal, Spacing = 24, Margin = new Thickness(0, 0, 0, 16) };
            head.Children.Add(Ui.IconButton(Ui.Back, "Back", Nav.Back, 40, 18));
            head.Children.Add(Ui.Cover(a.ThumbnailUrl, 180, 90, 360));
            var info = new Microsoft.UI.Xaml.Controls.StackPanel { VerticalAlignment = VerticalAlignment.Bottom, Spacing = 8 };
            info.Children.Add(Ui.Text(a.Name, 40, Microsoft.UI.Text.FontWeights.ExtraBold, "OnBg", 2));
            if (a.Subscribers != null) info.Children.Add(Ui.Text(a.Subscribers, 14, null, "OnSurfVar"));
            if (a.TopSongs.Count > 0) info.Children.Add(PrimaryButton("Play", Ui.Play, () => PlaySongs(a.TopSongs, 0)));
            head.Children.Add(info);
            Body.Children.Add(head);
            if (a.TopSongs.Count > 0)
            {
                Body.Children.Add(Ui.Section("Top songs"));
                Body.Children.Add(SongList(a.TopSongs));
            }
            foreach (var shelf in a.Shelves.Where(s => s.Items.Count > 0))
            {
                Body.Children.Add(Ui.Section(shelf.Title));
                Body.Children.Add(Ui.ShelfRow(shelf.Items.Select(i => Nav.CardFor(i, shelf.Items))));
            }
            if (!string.IsNullOrWhiteSpace(a.Description))
            {
                Body.Children.Add(Ui.Section("About"));
                Body.Children.Add(Ui.Text(a.Description!, 14, null, "OnSurfVar", 8));
            }
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException)
        {
            Body.Children.Clear();
            BackHeader("Couldn't load this artist");
            Body.Children.Add(Ui.Failure("Couldn't reach YouTube Music.", Load));
        }
    }
}
