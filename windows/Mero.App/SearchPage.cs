using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

public sealed class SearchPage : ScrollPage
{
    private readonly AutoSuggestBox _box = new() { PlaceholderText = "Songs, artists, albums, playlists" };
    private readonly StackPanel _results = new() { Margin = new Thickness(0, 12, 0, 0) };
    private CancellationTokenSource? _suggest;
    private int _version;
    private static string _last = "";

    /// <summary>Opens with this query already searched (quick search's "See all results").</summary>
    public static void Prefill(string query) => _last = query;

    public SearchPage()
    {
        Body.Children.Add(Ui.Header("Search"));
        var field = Ui.Field(_box, Ui.Search);
        field.Width = 640;
        field.HorizontalAlignment = HorizontalAlignment.Left;
        Body.Children.Add(field);
        Body.Children.Add(_results);
        if (_last.Length == 0) _results.Children.Add(Welcome());
        _box.TextChanged += OnText;
        _box.QuerySubmitted += (_, e) => Run(e.QueryText);
        _box.SuggestionChosen += (_, e) => _box.Text = (string)e.SelectedItem;
        Loaded += (_, _) => { _box.Focus(FocusState.Programmatic); if (_last.Length > 0) { _box.Text = _last; Run(_last); } };
    }

    /// <summary>What the page says before anything is searched.</summary>
    private static UIElement Welcome()
    {
        var p = new StackPanel { Spacing = 6, Margin = new Thickness(2, 40, 0, 0), MaxWidth = 440, HorizontalAlignment = HorizontalAlignment.Left };
        p.Children.Add(Ui.Text("Search YouTube Music", 16, Microsoft.UI.Text.FontWeights.SemiBold));
        p.Children.Add(Ui.Text("Songs, artists, albums and playlists. Paste a YouTube link to play it straight away.", 14, null, "OnSurfVar", 3));
        return p;
    }

    private async void OnText(AutoSuggestBox sender, AutoSuggestBoxTextChangedEventArgs e)
    {
        if (e.Reason != AutoSuggestionBoxTextChangeReason.UserInput) return;
        _suggest?.Cancel();
        var cts = _suggest = new CancellationTokenSource();
        var q = sender.Text.Trim();
        if (q.Length < 2) { sender.ItemsSource = null; return; }
        try
        {
            await Task.Delay(180, cts.Token);
            var s = await Services.Yt.Suggest(q, cts.Token);
            if (!cts.IsCancellationRequested) sender.ItemsSource = s.Queries.ToList();
        }
        catch (Exception) { /* suggestions are a convenience; the search itself reports failures */ }
    }

    private async void Run(string query)
    {
        query = query.Trim();
        if (query.Length == 0) return;
        _last = query;
        _suggest?.Cancel();          // a suggestion still on its way must not reopen the list over the results
        _box.ItemsSource = null;
        _box.IsSuggestionListOpen = false;
        var mine = ++_version;
        _results.Children.Clear();
        if (YouTubeLink.Parse(query) is { } link) { OpenLink(link, query, mine); return; }
        _results.Children.Add(Ui.Text("Searching…", 14, null, "OnSurfVar"));
        try
        {
            var songsT = Services.Yt.Search(query, SearchResultType.Song);
            var artistsT = Services.Yt.Search(query, SearchResultType.Artist);
            var albumsT = Services.Yt.Search(query, SearchResultType.Album);
            var playlistsT = Services.Yt.Search(query, SearchResultType.Playlist);
            var songs = (await songsT).Where(s => s.Song != null).Select(s => s.Song!).ToList();
            if (mine != _version) return;
            _results.Children.Clear();
            if (songs.Count == 0) _results.Children.Add(Ui.Text("No songs found.", 14, null, "OnSurfVar"));
            else
            {
                _results.Children.Add(Ui.Section("Songs"));
                _results.Children.Add(SongList(songs));
            }
            await AddShelf("Artists", artistsT, mine);
            await AddShelf("Albums", albumsT, mine);
            await AddShelf("Playlists", playlistsT, mine);
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException)
        {
            if (mine != _version) return;
            _results.Children.Clear();
            _results.Children.Add(Ui.Failure("Search failed. Check your connection.", () => Run(query)));
        }
    }

    /// <summary>A pasted YouTube address: a video plays at once, a playlist opens.</summary>
    private async void OpenLink(YouTubeLink link, string query, int mine)
    {
        _results.Children.Add(Ui.Text("Opening link…", 14, null, "OnSurfVar"));
        try
        {
            if (link.VideoId == null) { Nav.To(typeof(CollectionPage), new CollectionRef("playlist", link.PlaylistId!)); return; }
            var song = await new LinkResolver(Services.Yt).Video(link.VideoId);
            if (mine != _version) return;
            _results.Children.Clear();
            _results.Children.Add(Ui.Section("From your link"));
            _results.Children.Add(SongList([song]));
            PlaySongs([song], 0);
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or InvalidOperationException)
        {
            if (mine != _version) return;
            _results.Children.Clear();
            _results.Children.Add(Ui.Failure(e is InvalidOperationException ? "That link can't be played." : "Couldn't open the link. Check your connection.", () => Run(query)));
        }
    }

    private async Task AddShelf(string title, Task<List<SearchItem>> task, int mine)
    {
        List<SearchItem> items;
        try { items = await task; } catch (Exception) { return; }
        if (mine != _version || items.Count == 0) return;
        _results.Children.Add(Ui.Section(title));
        _results.Children.Add(Ui.ShelfRow(items.Select(i => Nav.CardFor(i))));
    }
}
