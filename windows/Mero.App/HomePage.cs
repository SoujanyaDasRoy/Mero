using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

/// <summary>
/// Home, as the redesign draws it: greeting and search, moods, Jump back in, Made for you (mixes that change every
/// day), Discover and Rediscover from your own listening, then YouTube Music's shelves.
/// </summary>
public sealed class HomePage : ScrollPage
{
    private static readonly (string Label, string Query)[] Moods =
    [
        ("Romance", "romantic songs"), ("Chill", "chill songs"), ("Party", "party songs"), ("Workout", "workout songs"),
        ("Focus", "focus instrumental music"), ("Sad", "sad songs"), ("Devotional", "devotional songs"), ("Retro", "old is gold retro songs"),
    ];
    private const string ServedKey = "mix_served";
    private int _version;

    public HomePage() => Build();

    protected override void Rebuild() { } // Home is not rebuilt on every like: it would jump while being read.

    private static string Greeting()
    {
        var h = DateTime.Now.Hour;
        var hello = h < 5 ? "Still up" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening";
        var name = Services.Library.GetString("display_name", "").Trim();
        return name.Length > 0 ? $"{hello}, {name}" : hello;
    }

    private void Build()
    {
        var mine = ++_version;
        Body.Children.Clear();
        Body.Spacing = 0;
        Body.Children.Add(Header());
        Body.Children.Add(MoodRow());
        var lib = Services.Library;
        var recent = lib.RecentlyPlayed(12);
        if (JumpBackIn(lib.Liked(), recent) is { } jump) Body.Children.Add(jump);

        var taste = Recommender.TasteFrom(lib, seedLimit: 15);
        var mixes = new StackPanel();
        Body.Children.Add(mixes);
        MadeForYou(mixes, taste);

        var personal = new StackPanel();
        Body.Children.Add(personal);
        _ = Personal(mine, personal, taste, recent);

        var status = Ui.Text("Loading more music…", 14, null, "OnSurfVar");
        status.Margin = new Thickness(0, 24, 0, 0);
        Body.Children.Add(status);
        _ = YouTubeShelves(mine, status);
    }

    private UIElement Header()
    {
        var head = new Grid { Margin = new Thickness(0, 4, 0, 18), ColumnSpacing = 16 };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var hello = Ui.Text(Greeting(), 34, FontWeights.ExtraBold);
        hello.VerticalAlignment = VerticalAlignment.Center;
        head.Children.Add(hello);
        var pill = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        pill.Children.Add(Ui.Glyph(Ui.Search, 16, "OnSurfVar"));
        pill.Children.Add(Ui.Text("Search songs, artists, or paste a link", 14, null, "OnSurfVar"));
        var search = new Button
        {
            Content = pill, Width = 360, Height = 44, CornerRadius = new CornerRadius(22), Padding = new Thickness(18, 0, 18, 0),
            HorizontalContentAlignment = HorizontalAlignment.Left, Background = Ui.B("Surf3"), BorderThickness = new Thickness(0),
        };
        search.Click += (_, _) => MainWindow.Main.ShowQuickSearch();
        ToolTipService.SetToolTip(search, "Quick search (Ctrl+K)");
        Grid.SetColumn(search, 1);
        head.Children.Add(search);
        return head;
    }

    private UIElement MoodRow()
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        row.Children.Add(new Border
        {
            Height = 36, CornerRadius = new CornerRadius(18), Padding = new Thickness(18, 0, 18, 0), Background = Ui.B("Accent"),
            Child = new TextBlock { Text = "All", FontSize = 13, FontWeight = FontWeights.Bold, FontFamily = Ui.Font, Foreground = Ui.B("OnAccent"), VerticalAlignment = VerticalAlignment.Center },
        });
        foreach (var (label, query) in Moods)
        {
            var b = new Button
            {
                Content = Ui.Text(label, 13, FontWeights.SemiBold), CornerRadius = new CornerRadius(18), Height = 36,
                Padding = new Thickness(18, 0, 18, 0), Background = Ui.B("Clear"), BorderBrush = Ui.B("OutlineVar"), BorderThickness = new Thickness(1),
            };
            b.Click += async (_, _) => await PlayMood(label, query);
            row.Children.Add(b);
        }
        return new ScrollViewer
        {
            Content = row, HorizontalScrollBarVisibility = ScrollBarVisibility.Hidden, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            HorizontalScrollMode = ScrollMode.Enabled, VerticalScrollMode = ScrollMode.Disabled,
        };
    }

    private static async Task PlayMood(string label, string query)
    {
        try
        {
            var found = (await Services.Yt.Search(query, SearchResultType.Song)).Where(i => i.Song != null).Select(i => i.Song!).ToList();
            var ranked = Recommender.BlendRadios([(1.0, found)], Recommender.TasteFrom(Services.Library));
            if (ranked.Count > 0) PlaySongs(ranked, 0);
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException) { }
    }

    /// <summary>Six quick tiles: Liked songs, then what you played last.</summary>
    private static UIElement? JumpBackIn(List<Song> liked, List<Song> recent)
    {
        var tiles = new List<(string Name, string? Art, Action Open)>();
        if (liked.Count > 0) tiles.Add(("Liked songs", liked.FirstOrDefault(s => s.ThumbnailUrl != null)?.ThumbnailUrl, () => Nav.To(typeof(CollectionPage), new CollectionRef("liked", ""))));
        foreach (var s in recent.Take(6 - tiles.Count))
        {
            var song = s;
            tiles.Add((s.Title, s.ThumbnailUrl, () => PlaySongs(recent, recent.IndexOf(song))));
        }
        if (tiles.Count == 0) return null;
        var grid = new Grid { ColumnSpacing = 12, RowSpacing = 12, Margin = new Thickness(0, 20, 0, 0) };
        for (var c = 0; c < 3; c++) grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        for (var i = 0; i < tiles.Count; i++)
        {
            if (i % 3 == 0) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            var (name, art, open) = tiles[i];
            var tile = new Grid { Height = 64, CornerRadius = new CornerRadius(16), Background = Ui.B("Surf2"), ColumnSpacing = 14 };
            tile.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(64) });
            tile.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            tile.Children.Add(Ui.Cover(art, 64, 0, 128));
            var label = Ui.Text(name, 14, FontWeights.Bold);
            label.VerticalAlignment = VerticalAlignment.Center; label.Margin = new Thickness(0, 0, 12, 0);
            Grid.SetColumn(label, 1); tile.Children.Add(label);
            tile.PointerEntered += (_, _) => tile.Background = Ui.B("Surf3");
            tile.PointerExited += (_, _) => tile.Background = Ui.B("Surf2");
            tile.Tapped += (_, _) => open();
            Ui.Lift(tile, 1.02f);
            Grid.SetRow(tile, i / 3); Grid.SetColumn(tile, i % 3);
            grid.Children.Add(tile);
        }
        return grid;
    }

    private static Dictionary<string, long> Served() => Freshness.ParseServed(Services.Library.GetString(ServedKey, ""));

    private static void RememberServed(IEnumerable<Song> songs) =>
        Services.Library.SetString(ServedKey, Freshness.AddServed(Services.Library.GetString(ServedKey, ""), songs.Take(25).Select(s => s.Id), Freshness.Today()));

    /// <summary>Your Mix and today's artist mixes: big cards that start a mix, different every day.</summary>
    private static void MadeForYou(StackPanel host, Taste taste)
    {
        var lib = Services.Library;
        var ranked = lib.MostPlayed(50).Concat(lib.Liked()).ToList();
        var seeds = Freshness.MixSeedsForDay(ranked, Freshness.Today());
        if (seeds.Count == 0 && taste.Seeds.Count == 0) return;
        var cards = new List<UIElement>();
        if (taste.Seeds.Count > 0)
            cards.Add(MixCard("Your Mix", "Made for you", "From your likes and plays", taste.Seeds.Select(s => s.Song.ThumbnailUrl).Where(u => u != null).Distinct().Take(4).ToList(), async () =>
            {
                var songs = await Services.Radio.MixFor(Recommender.TasteFrom(lib, seedLimit: 15), Served());
                RememberServed(songs);
                if (songs.Count > 0) _ = Services.Player.PlayAsync(songs, 0, "MIX");
            }));
        foreach (var m in seeds)
        {
            var mix = m;
            cards.Add(MixCard(mix.Artist + " Mix", "Mix", "New every day", [mix.Seed.ThumbnailUrl], async () =>
            {
                var rest = await Services.Radio.MixFrom(mix.Seed.Id, Recommender.TasteFrom(lib), Served());
                RememberServed(rest);
                _ = Services.Player.PlayAsync([mix.Seed, .. rest], 0, "MIX");
            }));
        }
        host.Children.Add(Ui.Shelf("Made for you", "New mixes every day, from what you love", cards));
    }

    /// <summary>A mix card: one cover, or for Your Mix four different favourites as a 2×2 collage.</summary>
    private static UIElement MixCard(string title, string kicker, string subtitle, IReadOnlyList<string?> art, Func<Task> play)
    {
        const double size = 188;
        var outer = new StackPanel { Width = size, Spacing = 8, Margin = new Thickness(0, 0, 14, 0) };
        var card = new Grid { Width = size, Height = size, CornerRadius = new CornerRadius(22) };
        outer.Children.Add(card);
        if (art.Count >= 4)
        {
            var collage = new Grid();
            collage.RowDefinitions.Add(new RowDefinition()); collage.RowDefinitions.Add(new RowDefinition());
            collage.ColumnDefinitions.Add(new ColumnDefinition()); collage.ColumnDefinitions.Add(new ColumnDefinition());
            for (var i = 0; i < 4; i++)
            {
                var cell = Ui.Cover(art[i], size / 2, 0, (int)size);
                Grid.SetRow(cell, i / 2); Grid.SetColumn(cell, i % 2);
                collage.Children.Add(cell);
            }
            card.Children.Add(collage);
        }
        else card.Children.Add(Ui.Cover(art.FirstOrDefault(), size, 22, (int)size * 2));
        card.Children.Add(new Border
        {
            Background = new LinearGradientBrush
            {
                StartPoint = new Windows.Foundation.Point(0, 0.35), EndPoint = new Windows.Foundation.Point(0, 1),
                GradientStops = { new GradientStop { Color = Theme.Argb(0x00000000), Offset = 0 }, new GradientStop { Color = Theme.Argb(0xD0000000), Offset = 1 } },
            },
        });
        card.Children.Add(new TextBlock
        {
            Text = kicker.ToUpperInvariant(), FontSize = 11, FontWeight = FontWeights.Bold, CharacterSpacing = 80, Foreground = new SolidColorBrush(Theme.Argb(0xFFFFFFFF)),
            FontFamily = Ui.Font, VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(16, 0, 16, 14),
        });
        outer.Children.Add(Ui.Text(title, 15, FontWeights.Bold));
        outer.Children.Add(Ui.Text(subtitle, 12, null, "Outline"));
        outer.Background = Ui.B("Clear");
        outer.Tapped += async (_, _) => await play();
        Ui.Lift(outer);
        ToolTipService.SetToolTip(outer, "Play " + title);
        return outer;
    }

    /// <summary>More like your last song, Discover (new to you), Rediscover (loved, not heard in a month).</summary>
    private async Task Personal(int mine, StackPanel host, Taste taste, List<Song> recent)
    {
        var day = Freshness.Today();
        try
        {
            var seed = Freshness.DailyPick(recent.Where(s => !LocalSongs.IsLocal(s.Id)).Take(5), day, 20, 1, _ => 1.0).FirstOrDefault();
            if (seed != null)
            {
                var like = await Services.Radio.RadioFor(seed.Id, taste);
                if (mine != _version) return;
                if (like.Count >= 4) host.Children.Add(SongShelf("More like " + seed.Title.Split(" (")[0], "Because you played it", like.Take(15).ToList()));
            }
            var picks = Freshness.DailyPick(taste.Seeds, day, 40, 3, s => s.Weight);
            var pool = (await Task.WhenAll(picks.Select(p => Services.Radio.Similar(p.Song.Id)))).SelectMany(x => x).OrderBy(_ => new Random((int)day).Next()).ToList();
            var discover = Freshness.DiscoverFilter(pool, taste.Plays.Keys.Concat(recent.Select(s => s.Id)).ToHashSet(), taste.ArtistAffinity.Keys.ToHashSet(), 15);
            if (mine != _version) return;
            if (discover.Count >= 4) host.Children.Add(SongShelf("Discover for you", "New to you, close to what you play", discover));
            var again = Freshness.Rediscover(Recommender.StatsFrom(Services.Library), DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), day);
            if (again.Count >= 4) host.Children.Add(SongShelf("Rediscover", "Songs you loved and haven't heard in a while", again));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException) { }
    }

    private static UIElement SongShelf(string title, string subtitle, List<Song> songs) =>
        Ui.Shelf(title, subtitle, songs.Select((s, i) => (UIElement)Ui.Card(s.Title, s.Artist, s.ThumbnailUrl, () => PlaySongs(songs, i), size: 176)));

    private async Task YouTubeShelves(int mine, TextBlock status)
    {
        try
        {
            var home = await Services.Yt.Home();
            if (mine != _version) return;
            Body.Children.Remove(status);
            foreach (var shelf in home.Shelves.Where(s => s.Items.Count > 0))
                Body.Children.Add(Ui.Shelf(shelf.Title, null, shelf.Items.Select(it => Nav.CardFor(it, shelf.Items))));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException)
        {
            if (mine != _version) return;
            Body.Children.Remove(status);
            Body.Children.Add(Ui.Failure("Couldn't reach YouTube Music. Check your connection.", Build));
        }
    }
}
