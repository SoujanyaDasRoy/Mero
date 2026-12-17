using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Windows.UI;

namespace Mero.App;

/// <summary>
/// Home: a greeting, one featured mix (tinted by its cover), quick access, then shelves that each have their own shape:
/// Recently played (small cards), Your heavy rotation (ranked list), Made for you (large cards), Top picks (cards),
/// Explore by mood (colour tiles), then YouTube Music's own shelves. A shelf with nothing to show is left out.
/// </summary>
public sealed class HomePage : ScrollPage
{
    private static readonly (string Label, string Query, uint From, uint To)[] Moods =
    [
        ("Romance", "romantic songs", 0xFF9C3E5C, 0xFF5E2038), ("Chill", "chill songs", 0xFF2F7A8A, 0xFF1B4652),
        ("Party", "party songs", 0xFF8A4FB0, 0xFF512C6B), ("Workout", "workout songs", 0xFFC2582F, 0xFF7A3219),
        ("Focus", "focus instrumental music", 0xFF3F68B0, 0xFF223F6E), ("Sad", "sad songs", 0xFF566074, 0xFF2F3644),
        ("Devotional", "devotional songs", 0xFFBA8328, 0xFF70500F), ("Retro", "old is gold retro songs", 0xFF925F3D, 0xFF553623),
    ];
    private const string ServedKey = "mix_served";
    private const double Content = 1240;
    private static readonly TimeSpan Fade = TimeSpan.FromMilliseconds(160);
    private int _version;
    private readonly List<FrameworkElement> _wide = [];

    public HomePage()
    {
        Build();
        Body.SizeChanged += (_, _) => FitAll();
    }

    /// <summary>The wide sections share one width: the page's, up to a comfortable maximum.</summary>
    private void FitAll() { foreach (var e in _wide) e.Width = Math.Max(0, Math.Min(Content, Body.ActualWidth - Body.Padding.Left - Body.Padding.Right)); }

    private T Fit<T>(T e) where T : FrameworkElement { _wide.Add(e); return e; }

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
        _wide.Clear();
        Body.Spacing = 0;
        Body.Children.Add(Header());
        var lib = Services.Library;
        var recent = lib.RecentlyPlayed(18);
        var taste = Recommender.TasteFrom(lib, seedLimit: 15);
        if (taste.Seeds.Count > 0) Body.Children.Add(Fit(Hero(taste)));
        if (QuickAccess(lib.Liked(), recent) is { } quick) Body.Children.Add(Fit(quick));

        var earlier = recent.Skip(6).Take(12).ToList(); // the first six are already tiles above
        if (earlier.Count >= 4) Body.Children.Add(SongShelf("Recently played", "Pick up where you left off", earlier, 160));
        var heavy = lib.MostPlayed(8);
        if (heavy.Count >= 4) Body.Children.Add(Fit(HeavyRotation(heavy)));

        var mixes = new StackPanel();
        Body.Children.Add(mixes);
        MadeForYou(mixes);

        var personal = new StackPanel();
        Body.Children.Add(personal);
        _ = Personal(mine, personal, taste, recent);

        Body.Children.Add(Fit(MoodTiles()));
        FitAll();

        var status = Ui.Text("Loading music…", 14, null, "OnSurfVar");
        status.Margin = new Thickness(0, 24, 0, 0);
        Body.Children.Add(status);
        _ = YouTubeShelves(mine, status);
    }

    private UIElement Header()
    {
        var hello = Ui.Text(Greeting(), 32, FontWeights.SemiBold);
        hello.FontFamily = Ui.DisplayFont;
        hello.Margin = new Thickness(0, 0, 0, 20);
        return hello;
    }

    // ---- hero -------------------------------------------------------------------------------------------------------

    /// <summary>One featured mix: big cover, a tint taken from that cover, a line on who is in it, and Play.</summary>
    private static Grid Hero(Taste taste)
    {
        const double art = 152;
        var covers = taste.Seeds.Select(s => s.Song.ThumbnailUrl).Where(u => u != null).Distinct().Take(4).ToList();
        var cover = new Grid { Width = art, Height = art, CornerRadius = new CornerRadius(Ui.RadiusGroup), VerticalAlignment = VerticalAlignment.Center };
        if (covers.Count >= 4)
        {
            cover.RowDefinitions.Add(new RowDefinition()); cover.RowDefinitions.Add(new RowDefinition());
            cover.ColumnDefinitions.Add(new ColumnDefinition()); cover.ColumnDefinitions.Add(new ColumnDefinition());
            for (var i = 0; i < 4; i++)
            {
                var cell = Ui.Cover(covers[i], art / 2, 0, (int)art);
                Grid.SetRow(cell, i / 2); Grid.SetColumn(cell, i % 2);
                cover.Children.Add(cell);
            }
        }
        else cover.Children.Add(Ui.Cover(covers.FirstOrDefault(), art, 0, (int)art * 2));

        var text = new StackPanel { Spacing = 4, VerticalAlignment = VerticalAlignment.Center };
        text.Children.Add(Ui.Text("Made for you", 14, null, "OnSurfVar"));
        var title = Ui.Text("Your Mix", 32, FontWeights.SemiBold);
        title.FontFamily = Ui.DisplayFont;
        text.Children.Add(title);
        var artists = taste.Seeds.Select(s => s.Song.Artist).Where(a => a.Length > 0).Distinct().Take(3).ToList();
        if (artists.Count > 0) text.Children.Add(Ui.Text("With " + string.Join(", ", artists) + " and more", 14, null, "OnSurfVar", 2));

        var label = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        label.Children.Add(Ui.Glyph(Ui.Play, 16, "OnPrimary"));
        label.Children.Add(Ui.Text("Play", 14, FontWeights.SemiBold, "OnPrimary"));
        var play = new Button { Content = label, Height = 40, Padding = new Thickness(22, 0, 24, 0), CornerRadius = new CornerRadius(20), BorderThickness = new Thickness(0), Margin = new Thickness(0, 14, 0, 0), HorizontalAlignment = HorizontalAlignment.Left };
        Ui.Colors(play, "Primary", "PrimaryHover");
        play.Click += async (_, _) => await PlayYourMix();
        text.Children.Add(play);

        var row = new Grid { ColumnSpacing = 24 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.Children.Add(cover);
        Grid.SetColumn(text, 1); row.Children.Add(text);
        var hero = new Border { Padding = new Thickness(20), CornerRadius = new CornerRadius(Ui.RadiusGroup + 6), Background = Ui.B("Surf1"), Child = row };
        _ = Tint(hero, covers.FirstOrDefault());
        var host = new Grid { HorizontalAlignment = HorizontalAlignment.Left };
        host.Children.Add(hero);
        return host;
    }

    /// <summary>Fades the hero from the cover's colour into the card colour, kept dim so the text stays readable.</summary>
    private static async Task Tint(Border hero, string? coverUrl)
    {
        if (await Palette.Dominant(coverUrl) is not { } c) return;
        var rest = Theme.Brush("Surf1").Color;
        var k = Theme.Dark ? 0.8 : 0.45;
        Color Mix(double t) => Color.FromArgb(255, (byte)(rest.R + (c.R - rest.R) * t), (byte)(rest.G + (c.G - rest.G) * t), (byte)(rest.B + (c.B - rest.B) * t));
        hero.Background = new LinearGradientBrush
        {
            StartPoint = new Windows.Foundation.Point(0, 0), EndPoint = new Windows.Foundation.Point(1, 0.7),
            GradientStops = { new GradientStop { Color = Mix(k), Offset = 0 }, new GradientStop { Color = Mix(k * 0.25), Offset = 0.65 }, new GradientStop { Color = rest, Offset = 1 } },
        };
    }

    private static async Task PlayYourMix()
    {
        var songs = await Services.Radio.MixFor(Recommender.TasteFrom(Services.Library, seedLimit: 15), Served());
        RememberServed(songs);
        if (songs.Count > 0) _ = Services.Player.PlayAsync(songs, 0, "MIX");
    }

    // ---- quick access -----------------------------------------------------------------------------------------------

    /// <summary>Six tiles: Liked songs, then what you played last. Cover flush left, name beside it, Play on hover.</summary>
    private static Grid? QuickAccess(List<Song> liked, List<Song> recent)
    {
        var tiles = new List<(string Name, string? Art, Action Open)>();
        if (liked.Count > 0) tiles.Add(("Liked songs", liked.FirstOrDefault(s => s.ThumbnailUrl != null)?.ThumbnailUrl, () => Nav.To(typeof(CollectionPage), new CollectionRef("liked", ""))));
        foreach (var s in recent.Take(6 - tiles.Count))
        {
            var song = s;
            tiles.Add((s.Title, s.ThumbnailUrl, () => PlaySongs(recent, recent.IndexOf(song))));
        }
        if (tiles.Count == 0) return null;
        var grid = new Grid { ColumnSpacing = 12, RowSpacing = 12, Margin = new Thickness(0, 24, 0, 0), HorizontalAlignment = HorizontalAlignment.Left };
        for (var c = 0; c < 3; c++) grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        for (var i = 0; i < tiles.Count; i++)
        {
            if (i % 3 == 0) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            var (name, art, open) = tiles[i];
            var tile = new Grid { Height = 72, CornerRadius = new CornerRadius(Ui.RadiusGroup), Background = Ui.B("Surf1"), BackgroundTransition = new BrushTransition { Duration = Fade }, ColumnSpacing = 14 };
            tile.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(72) });
            tile.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            tile.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var thumb = Ui.Cover(art, 72, 0, 144);
            thumb.CornerRadius = new CornerRadius(Ui.RadiusGroup, 0, 0, Ui.RadiusGroup);
            tile.Children.Add(thumb);
            var label = Ui.Text(name, 14, FontWeights.SemiBold, "OnBg", 2);
            label.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(label, 1); tile.Children.Add(label);
            var go = new Border
            {
                Width = 36, Height = 36, CornerRadius = new CornerRadius(18), Background = Ui.B("Accent"), Opacity = 0, IsHitTestVisible = false, OpacityTransition = new ScalarTransition { Duration = Fade },
                Margin = new Thickness(0, 0, 16, 0), VerticalAlignment = VerticalAlignment.Center, Child = Ui.Glyph(Ui.Play, 16, "OnAccent"),
            };
            Grid.SetColumn(go, 2); tile.Children.Add(go);
            tile.PointerEntered += (_, _) => { if (Ui.Scrolling) return; tile.Background = Ui.B("Surf3"); go.Opacity = 1; };
            tile.PointerExited += (_, _) => { tile.Background = Ui.B("Surf1"); go.Opacity = 0; };
            tile.Hand().Tapped += (_, _) => open();
            Grid.SetRow(tile, i / 3); Grid.SetColumn(tile, i % 3);
            grid.Children.Add(tile);
        }
        return grid;
    }

    // ---- shelves ----------------------------------------------------------------------------------------------------

    /// <summary>What you play most, as a ranked two-column list (a list, not cards, so it reads differently from the shelves).</summary>
    private static StackPanel HeavyRotation(List<Song> songs)
    {
        var grid = new Grid { ColumnSpacing = 12, RowSpacing = 4 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var rows = (songs.Count + 1) / 2;
        for (var r = 0; r < rows; r++) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        for (var i = 0; i < songs.Count; i++)
        {
            var at = i;
            var song = songs[i];
            var row = new Grid { Padding = new Thickness(8, 6, 12, 6), CornerRadius = new CornerRadius(Ui.RadiusGroup - 2), Background = Ui.B("Clear"), BackgroundTransition = new BrushTransition { Duration = Fade }, ColumnSpacing = 12 };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(28) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            var rank = Ui.Text((i + 1).ToString(), 16, FontWeights.SemiBold, "OnSurfVar");
            rank.VerticalAlignment = VerticalAlignment.Center; rank.TextAlignment = TextAlignment.Center;
            row.Children.Add(rank);
            var cover = Ui.Cover(song.ThumbnailUrl, 52, 10, 104);
            Grid.SetColumn(cover, 1); row.Children.Add(cover);
            var words = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
            words.Children.Add(Ui.Text(song.Title, 14, FontWeights.SemiBold));
            words.Children.Add(Ui.Text(song.Artist, 14, null, "OnSurfVar"));
            Grid.SetColumn(words, 2); row.Children.Add(words);
            row.Wash("Surf3").Tapped += (_, _) => PlaySongs(songs, at);
            Grid.SetRow(row, i % rows); Grid.SetColumn(row, i / rows); // read down the left column first
            grid.Children.Add(row);
        }
        var shelf = new StackPanel();
        var head = Ui.Heading("Your heavy rotation", "What you play most");
        head.Margin = new Thickness(0, 32, 0, 12);
        shelf.Children.Add(head);
        shelf.Children.Add(grid);
        return shelf;
    }

    private static Dictionary<string, long> Served() => Freshness.ParseServed(Services.Library.GetString(ServedKey, ""));

    private static void RememberServed(IEnumerable<Song> songs) =>
        Services.Library.SetString(ServedKey, Freshness.AddServed(Services.Library.GetString(ServedKey, ""), songs.Take(25).Select(s => s.Id), Freshness.Today()));

    /// <summary>Today's artist mixes: big cards that start a mix, different every day (Your Mix has the hero).</summary>
    private static void MadeForYou(StackPanel host)
    {
        var lib = Services.Library;
        var ranked = lib.MostPlayed(50).Concat(lib.Liked()).ToList();
        var seeds = Freshness.MixSeedsForDay(ranked, Freshness.Today());
        if (seeds.Count == 0) return;
        var cards = new List<UIElement>();
        foreach (var m in seeds)
        {
            var mix = m;
            cards.Add(MixCard(mix.Artist + " Mix", "New every day", mix.Seed.ThumbnailUrl, async () =>
            {
                var rest = await Services.Radio.MixFrom(mix.Seed.Id, Recommender.TasteFrom(lib), Served());
                RememberServed(rest);
                _ = Services.Player.PlayAsync([mix.Seed, .. rest], 0, "MIX");
            }));
        }
        host.Children.Add(Ui.Shelf("Made for you", "New mixes every day, from what you love", cards));
    }

    private static UIElement MixCard(string title, string subtitle, string? art, Func<Task> play)
    {
        const double size = 196;
        var outer = new StackPanel { Width = size, Spacing = 8, Padding = new Thickness(8), CornerRadius = new CornerRadius(Ui.RadiusGroup), Background = Ui.B("Clear"), BackgroundTransition = new BrushTransition { Duration = Fade } };
        outer.Children.Add(Ui.HoverPlay(Ui.Cover(art, size - 16, 14, (int)size * 2), outer));
        var words = new StackPanel { Spacing = 1 };
        words.Children.Add(Ui.Text(title, 14, FontWeights.SemiBold));
        words.Children.Add(Ui.Text(subtitle, 14, null, "OnSurfVar"));
        outer.Children.Add(words);
        outer.PointerEntered += (_, _) => { if (!Ui.Scrolling) outer.Background = Ui.B("Surf1"); };
        outer.PointerExited += (_, _) => outer.Background = Ui.B("Clear");
        outer.Hand().Tapped += async (_, _) => await play();
        ToolTipService.SetToolTip(outer, "Play " + title);
        return outer;
    }

    /// <summary>More like your last song, Top picks (new to you), Rediscover (loved, not heard in a month).</summary>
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
            if (discover.Count >= 4) host.Children.Add(SongShelf("Top picks for you", "New to you, close to what you play", discover));
            var again = Freshness.Rediscover(Recommender.StatsFrom(Services.Library), DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), day);
            if (again.Count >= 4) host.Children.Add(SongShelf("Rediscover", "Songs you loved and haven't heard in a while", again));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException) { }
    }

    private static UIElement SongShelf(string title, string subtitle, List<Song> songs, double size = 196) =>
        Ui.Shelf(title, subtitle, songs.Select((s, i) => (UIElement)Ui.Card(s.Title, s.Artist, s.ThumbnailUrl, () => PlaySongs(songs, i), size: size, hoverPlay: true)));

    // ---- moods ------------------------------------------------------------------------------------------------------

    /// <summary>Each mood is a colour tile; one click starts a mix of that kind, ranked by your taste.</summary>
    private static StackPanel MoodTiles()
    {
        var grid = new Grid { ColumnSpacing = 12, RowSpacing = 12 };
        for (var c = 0; c < 4; c++) grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        for (var i = 0; i < Moods.Length; i++)
        {
            if (i % 4 == 0) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            var (label, query, from, to) = Moods[i];
            var tile = new Grid
            {
                Height = 80, Padding = new Thickness(18, 0, 18, 0), CornerRadius = new CornerRadius(Ui.RadiusGroup),
                TranslationTransition = new Vector3Transition { Duration = Fade },
                Background = new LinearGradientBrush { StartPoint = new Windows.Foundation.Point(0, 0), EndPoint = new Windows.Foundation.Point(1, 1), GradientStops = { new GradientStop { Color = Theme.Argb(from), Offset = 0 }, new GradientStop { Color = Theme.Argb(to), Offset = 1 } } },
            };
            var name = Ui.Text(label, 16, FontWeights.SemiBold);
            name.Foreground = new SolidColorBrush(Theme.Argb(0xFFF5F5F7)); // on a colour tile the text is white in both themes
            name.VerticalAlignment = VerticalAlignment.Center;
            tile.Children.Add(name);
            tile.PointerEntered += (_, _) => { if (!Ui.Scrolling) tile.Translation = new System.Numerics.Vector3(0, -3, 0); };
            tile.PointerExited += (_, _) => tile.Translation = default;
            tile.Hand().Tapped += (_, _) => _ = PlayMood(label, query);
            ToolTipService.SetToolTip(tile, "Start a " + label.ToLowerInvariant() + " mix");
            Grid.SetRow(tile, i / 4); Grid.SetColumn(tile, i % 4);
            grid.Children.Add(tile);
        }
        var section = new StackPanel();
        var head = Ui.Heading("Explore by mood", "Start a mix that fits the moment");
        head.Margin = new Thickness(0, 32, 0, 12);
        section.Children.Add(head);
        section.Children.Add(grid);
        return section;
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
