using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>Where each screen is opened from. The player is not in here: it is not a destination.</summary>
public static class Nav
{
    private static ContentControl _host = null!;
    private static readonly Stack<(Type Page, object? Arg)> Stack = new();
    private static (Type Page, object? Arg)? _current;

    public static event Action<Type>? Navigated;
    public static bool CanGoBack => Stack.Count > 0;

    public static void Init(ContentControl host) => _host = host;

    /// <summary>Opens a screen on top of the current one (Back returns).</summary>
    public static void To(Type page, object? arg = null)
    {
        if (_current is { } c) Stack.Push(c);
        Show(page, arg);
    }

    /// <summary>Opens a top-level screen (rail items) and forgets the way back.</summary>
    public static void Root(Type page)
    {
        Stack.Clear();
        Show(page, null);
    }

    public static void Back()
    {
        if (Stack.Count > 0) { var (p, a) = Stack.Pop(); Show(p, a); }
    }

    private static void Show(Type page, object? arg)
    {
        _current = (page, arg);
        var screen = (ScrollPage)Activator.CreateInstance(page)!;
        _host.Content = screen;
        screen.Open(arg);
        Navigated?.Invoke(page);
    }

    public static void Open(SearchItem item)
    {
        switch (item.Type)
        {
            case SearchResultType.Song when item.Song != null: _ = Services.Player.PlayAsync([item.Song], 0); break;
            case SearchResultType.Artist: To(typeof(ArtistPage), item.Id); break;
            case SearchResultType.Album: To(typeof(CollectionPage), new CollectionRef("album", item.Id)); break;
            case SearchResultType.Playlist: To(typeof(CollectionPage), new CollectionRef("playlist", item.Id)); break;
        }
    }

    public static UIElement CardFor(SearchItem it, IReadOnlyList<SearchItem>? context = null)
    {
        var round = it.Type == SearchResultType.Artist;
        return Ui.Card(it.Title, it.Subtitle, it.ThumbnailUrl, () =>
        {
            if (it.Type == SearchResultType.Song && it.Song != null && context != null)
            {
                var songs = context.Where(c => c.Song != null).Select(c => c.Song!).ToList();
                _ = Services.Player.PlayAsync(songs, Math.Max(0, songs.FindIndex(s => s.Id == it.Song.Id)));
            }
            else Open(it);
        }, round);
    }
}

public sealed record CollectionRef(string Kind, string Id);

/// <summary>A scrolling page with a padded column; subclasses fill <see cref="Body"/>.</summary>
public abstract class ScrollPage : UserControl
{
    protected StackPanel Body { get; } = new() { Padding = new Thickness(44, 32, 44, 24), MaxWidth = 1400, HorizontalAlignment = HorizontalAlignment.Stretch };
    protected ScrollViewer Scroller { get; }

    /// <summary>Called once after the screen is created, with what was passed to Nav.To.</summary>
    public virtual void Open(object? arg) { }

    protected ScrollPage()
    {
        Scroller = new ScrollViewer { Content = Body, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        Content = Scroller;
        Services.LibraryChanged += OnLibraryChanged;
        Unloaded += (_, _) => Services.LibraryChanged -= OnLibraryChanged;
    }

    private void OnLibraryChanged() => DispatcherQueue.TryEnqueue(Rebuild);

    /// <summary>Redraw after a local like or playlist change. Default: nothing.</summary>
    protected virtual void Rebuild() { }

    protected void BackHeader(string title, string? subtitle = null)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        if (Nav.CanGoBack) row.Children.Add(Ui.IconButton(Ui.Back, "Back", Nav.Back, 40, 18));
        row.Children.Add(Ui.Header(title, subtitle));
        Body.Children.Add(row);
    }

    protected static void PlaySongs(IReadOnlyList<Song> songs, int start) => _ = Services.Player.PlayAsync(songs, start);

    protected static Button PrimaryButton(string text, string glyph, Action click)
    {
        var content = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        content.Children.Add(Ui.Glyph(glyph, 16, "OnAccent"));
        content.Children.Add(Ui.Text(text, 14, Microsoft.UI.Text.FontWeights.Bold, "OnAccent"));
        var b = new Button { Content = content, Background = Ui.B("Accent"), CornerRadius = new CornerRadius(20), Height = 40, Padding = new Thickness(20, 0, 20, 0), Margin = new Thickness(0, 0, 8, 8) };
        b.Click += (_, _) => click();
        return b;
    }

    protected static Button SecondaryButton(string text, string glyph, Action click)
    {
        var content = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        content.Children.Add(Ui.Glyph(glyph, 16, "OnBg"));
        content.Children.Add(Ui.Text(text, 14, Microsoft.UI.Text.FontWeights.Bold, "OnBg"));
        var b = new Button { Content = content, Background = Ui.B("Surf3"), CornerRadius = new CornerRadius(20), Height = 40, Padding = new Thickness(20, 0, 20, 0), Margin = new Thickness(0, 0, 8, 8) };
        b.Click += (_, _) => click();
        return b;
    }

    protected UIElement SongList(IReadOnlyList<Song> songs, bool numbered = false, Action<Song>? remove = null, string removeLabel = "Remove from this playlist")
    {
        var list = new StackPanel { Spacing = 2 };
        var currentId = Services.Player.Current?.Id;
        for (var i = 0; i < songs.Count; i++)
        {
            var idx = i; var song = songs[i];
            list.Children.Add(Ui.SongRow(song, () => PlaySongs(songs, idx), a => SongMenus.Show(song, a, remove == null ? null : () => remove(song), removeLabel), number: numbered ? i + 1 : null, current: song.Id == currentId));
        }
        return list;
    }
}
