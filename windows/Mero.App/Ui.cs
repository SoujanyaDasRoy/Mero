using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Text;
using Windows.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;

namespace Mero.App;

/// <summary>Small builders so pages stay short: text, icons, covers, song rows, cards, shelves.</summary>
public static class Ui
{
    public static readonly FontFamily IconFont = new("Segoe Fluent Icons, Segoe MDL2 Assets");

    /// <summary>The phone's typeface (Manrope), shipped with the app.</summary>
    public static readonly FontFamily Font = new("ms-appx:///Assets/Manrope.ttf#Manrope");

    public const string Play = "", Pause = "", Next = "", Prev = "", Shuffle = "", Repeat = "",
        RepeatOne = "", Heart = "", HeartFill = "", Volume = "", Mute = "", Queue = "", Home = "",
        Search = "", Library = "", Settings = "", Back = "", More = "", Expand = "", Collapse = "",
        Download = "", Add = "", Lyrics = "", Close = "", Music = "", Person = "", Album = "",
        Delete = "", Share = "", Check = "", Sync = "", Eq = "", Image = "", Refresh = "";

    public static Brush B(string key) => Theme.Brush(key);

    public static TextBlock Text(string text, double size = 14, FontWeight? weight = null, string color = "OnBg", int lines = 1) => new()
    {
        Text = text, FontSize = size, FontWeight = weight ?? FontWeights.Normal, Foreground = B(color), FontFamily = Font,
        TextTrimming = TextTrimming.CharacterEllipsis, MaxLines = lines, TextWrapping = lines > 1 ? TextWrapping.WrapWholeWords : TextWrapping.NoWrap,
    };

    public static FontIcon Glyph(string glyph, double size = 18, string color = "OnBg") => new()
    {
        Glyph = glyph, FontFamily = IconFont, FontSize = size, Foreground = B(color),
    };

    /// <summary>A round, borderless icon button in the phone's style.</summary>
    public static Button IconButton(string glyph, string tip, Action click, double size = 40, double icon = 18, string color = "OnBg", string? fill = null)
    {
        var b = new Button
        {
            Content = Glyph(glyph, icon, color), Width = size, Height = size, Padding = new Thickness(0), CornerRadius = new CornerRadius(size / 2),
            Background = fill != null ? B(fill) : B("Clear"), BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Center,
        };
        ToolTipService.SetToolTip(b, tip);
        AutomationHelper.Name(b, tip);
        b.Click += (_, _) => click();
        return b;
    }

    public static Border Cover(string? url, double size, double radius = 12, int px = 0)
    {
        var box = new Border
        {
            Width = size, Height = size, CornerRadius = new CornerRadius(radius), Background = B("Surf3"),
            Child = Glyph(Music, size * 0.35, "OnSurfVar"),
        };
        SetCover(box, url, px > 0 ? px : (int)Math.Ceiling(size * 2));
        return box;
    }

    /// <summary>A playlist's own picture (chosen, synced or from its group) if it has one, else its first song's art.</summary>
    public static string? PlaylistArt(Mero.Core.Data.PlaylistRow p, IReadOnlyList<Song> songs) =>
        p.CoverPath is { } path && File.Exists(path) ? path : songs.FirstOrDefault()?.ThumbnailUrl;

    public static void SetCover(Border box, string? url, int px)
    {
        var art = Artwork.At(url, px);
        if (art == null) { box.Background = B("Surf3"); box.Child = Glyph(Music, box.Width * 0.35, "OnSurfVar"); return; }
        box.Child = null;
        box.Background = new ImageBrush { ImageSource = new BitmapImage(new Uri(art)) { DecodePixelWidth = px }, Stretch = Stretch.UniformToFill };
    }

    public static string Time(TimeSpan t) => t.TotalHours >= 1 ? $"{(int)t.TotalHours}:{t.Minutes:00}:{t.Seconds:00}" : $"{t.Minutes}:{t.Seconds:00}";

    public static string Time(int seconds) => Time(TimeSpan.FromSeconds(seconds));

    /// <summary>A song as a wide row: cover, title and artist, time, like and a menu. Click plays.</summary>
    public static Grid SongRow(Song song, Action play, Action<FrameworkElement>? menu = null, bool showCover = true, int? number = null, bool current = false)
    {
        var row = new Grid { ColumnSpacing = 12, Padding = new Thickness(8, 6, 8, 6), CornerRadius = new CornerRadius(14), Background = B("Clear"), Tag = song.Id };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(120) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        if (number is { } n)
        {
            var num = Text(n.ToString(), 14, null, "OnSurfVar");
            num.Width = 28; num.VerticalAlignment = VerticalAlignment.Center; num.TextAlignment = TextAlignment.Center;
            row.Children.Add(num);
        }
        else if (showCover)
        {
            row.Children.Add(Cover(song.ThumbnailUrl, 48, 10, 96));
        }
        var titles = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
        titles.Children.Add(Text(song.Title, 15, FontWeights.Medium, current ? "Accent" : "OnBg"));
        titles.Children.Add(Text(song.Artist, 13, null, "OnSurfVar"));
        Grid.SetColumn(titles, 1);
        row.Children.Add(titles);
        var album = Text(song.Album, 13, null, "OnSurfVar");
        album.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(album, 2);
        row.Children.Add(album);
        var dur = Text(song.DurationSec > 0 ? Time(song.DurationSec) : "", 13, null, "OnSurfVar");
        dur.VerticalAlignment = VerticalAlignment.Center; dur.Width = 48; dur.TextAlignment = TextAlignment.Right;
        Grid.SetColumn(dur, 3);
        row.Children.Add(dur);
        if (menu != null)
        {
            var more = IconButton(More, "More", () => menu(row), 36, 16, "OnSurfVar");
            Grid.SetColumn(more, 4);
            row.Children.Add(more);
            row.RightTapped += (_, e) => { menu(row); e.Handled = true; };
        }
        row.PointerEntered += (_, _) => row.Background = B("Hover");
        row.PointerExited += (_, _) => row.Background = B("Clear");
        row.Tapped += (_, e) => { if (e.OriginalSource is not FrameworkElement { Name: "more" } && !IsButtonTap(e)) play(); };
        row.IsTabStop = true;
        row.KeyDown += (_, e) => { if (e.Key == Windows.System.VirtualKey.Enter) play(); };
        return row;
    }

    private static bool IsButtonTap(TappedRoutedEventArgs e)
    {
        for (var d = e.OriginalSource as DependencyObject; d != null; d = VisualTreeHelper.GetParent(d))
            if (d is Button) return true;
        return false;
    }

    /// <summary>A square-cover card: albums, playlists, artists (round) and songs in a shelf.</summary>
    public static StackPanel Card(string title, string subtitle, string? thumb, Action open, bool round = false, double size = 160)
    {
        var card = new StackPanel { Width = size, Spacing = 8, Padding = new Thickness(8), CornerRadius = new CornerRadius(18), Background = B("Clear") };
        card.Children.Add(Cover(thumb, size - 16, round ? (size - 16) / 2 : 14, (int)size * 2));
        var t = Text(title, 14, FontWeights.SemiBold, "OnBg"); 
        card.Children.Add(t);
        if (subtitle.Length > 0) card.Children.Add(Text(subtitle, 12, null, "OnSurfVar"));
        card.PointerEntered += (_, _) => card.Background = B("Hover");
        card.PointerExited += (_, _) => card.Background = B("Clear");
        card.Tapped += (_, _) => open();
        Lift(card);
        return card;
    }

    public static UIElement Header(string title, string? subtitle = null)
    {
        var p = new StackPanel { Spacing = 4, Margin = new Thickness(0, 8, 0, 12) };
        p.Children.Add(Text(title, 36, FontWeights.ExtraBold));
        if (subtitle != null) p.Children.Add(Text(subtitle, 14, null, "Outline"));
        return p;
    }

    public static UIElement Section(string title) => new TextBlock
    {
        Text = title, FontSize = 18, FontWeight = FontWeights.ExtraBold, Foreground = B("OnBg"), Margin = new Thickness(0, 22, 0, 10),
    };

    public static ScrollViewer ShelfRow(IEnumerable<UIElement> cards)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4 };
        foreach (var c in cards) row.Children.Add(c);
        return new ScrollViewer
        {
            Content = row, HorizontalScrollBarVisibility = ScrollBarVisibility.Hidden, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            HorizontalScrollMode = ScrollMode.Enabled, VerticalScrollMode = ScrollMode.Disabled, Padding = new Thickness(0, 0, 0, 12),
        };
    }

    /// <summary>
    /// A titled shelf: heading, a quiet line under it, and arrows on the right that page the row (no scrollbar). Shift +
    /// wheel scrolls it too.
    /// </summary>
    public static StackPanel Shelf(string title, string? subtitle, IEnumerable<UIElement> cards)
    {
        var scroller = ShelfRow(cards);
        var head = new Grid { Margin = new Thickness(0, 24, 0, 10) };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var titles = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12, VerticalAlignment = VerticalAlignment.Bottom };
        titles.Children.Add(Text(title, 22, FontWeights.ExtraBold));
        if (subtitle != null)
        {
            var sub = Text(subtitle, 13, null, "OnSurfVar");
            sub.VerticalAlignment = VerticalAlignment.Bottom; sub.Margin = new Thickness(0, 0, 0, 3);
            titles.Children.Add(sub);
        }
        head.Children.Add(titles);
        var arrows = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Bottom };
        arrows.Children.Add(IconButton(Back, "Scroll left", () => scroller.ChangeView(Math.Max(0, scroller.HorizontalOffset - scroller.ViewportWidth * 0.8), null, null), 32, 12, "OnBg", "Surf3"));
        arrows.Children.Add(IconButton("", "Scroll right", () => scroller.ChangeView(scroller.HorizontalOffset + scroller.ViewportWidth * 0.8, null, null), 32, 12, "OnBg", "Surf3"));
        Grid.SetColumn(arrows, 1);
        head.Children.Add(arrows);
        var shelf = new StackPanel();
        shelf.Children.Add(head);
        shelf.Children.Add(scroller);
        return shelf;
    }

    /// <summary>Grows slightly under the pointer and settles back: the hover feel of the whole app.</summary>
    public static void Lift(FrameworkElement e, float to = 1.03f)
    {
        void Animate(float scale)
        {
            var visual = Microsoft.UI.Xaml.Hosting.ElementCompositionPreview.GetElementVisual(e);
            visual.CenterPoint = new System.Numerics.Vector3((float)e.ActualWidth / 2, (float)e.ActualHeight / 2, 0);
            var anim = visual.Compositor.CreateSpringVector3Animation();
            anim.FinalValue = new System.Numerics.Vector3(scale, scale, 1);
            anim.DampingRatio = 0.7f;
            anim.Period = TimeSpan.FromMilliseconds(45);
            visual.StartAnimation("Scale", anim);
        }
        e.PointerEntered += (_, _) => Animate(to);
        e.PointerExited += (_, _) => Animate(1f);
        e.PointerCanceled += (_, _) => Animate(1f);
    }

    public static Border Chip(string text, bool selected, Action click)
    {
        var c = new Border
        {
            CornerRadius = new CornerRadius(18), Padding = new Thickness(18, 8, 18, 8), Margin = new Thickness(0, 0, 8, 0),
            Background = B(selected ? "SecContainer" : "Clear"), BorderBrush = B("OutlineVar"), BorderThickness = new Thickness(selected ? 0 : 1),
            Child = Text(text, 13, selected ? FontWeights.Bold : FontWeights.SemiBold, "OnBg"),
        };
        c.Tapped += (_, _) => click();
        return c;
    }

    /// <summary>A visible, retryable failure line (spec §9).</summary>
    public static UIElement Failure(string what, Action retry)
    {
        var p = new StackPanel { Spacing = 12, Padding = new Thickness(0, 24, 0, 0) };
        p.Children.Add(Text(what, 15, null, "Error", 3));
        var b = new Button { Content = "Try again" };
        b.Click += (_, _) => retry();
        p.Children.Add(b);
        return p;
    }

}

public static class AutomationHelper
{
    public static void Name(DependencyObject d, string name) => Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(d, name);
}
