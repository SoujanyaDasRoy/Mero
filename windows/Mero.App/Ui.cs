using Mero.Core.Data;
using Mero.Core.Music;
using Microsoft.UI.Text;
using Windows.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Documents;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;

namespace Mero.App;

/// <summary>Small builders so pages stay short: text, icons, covers, song rows, cards, shelves.</summary>
public static partial class Ui
{

    /// <summary>Windows' own interface typeface: sharp at small sizes, and it follows the system.</summary>
    public static readonly FontFamily Font = new("ms-appx:///Assets/Fonts/Inter_18pt-Regular.ttf#Inter 18pt, Segoe UI Variable Text, Segoe UI");

    private static readonly FontFamily Medium = new("ms-appx:///Assets/Fonts/Inter_18pt-Medium.ttf#Inter 18pt, Segoe UI Variable Text, Segoe UI");
    private static readonly FontFamily Semi = new("ms-appx:///Assets/Fonts/Inter_18pt-SemiBold.ttf#Inter 18pt, Segoe UI Variable Text, Segoe UI");
    private static readonly FontFamily Heavy = new("ms-appx:///Assets/Fonts/Inter_18pt-Bold.ttf#Inter 18pt, Segoe UI Variable Text, Segoe UI");

    /// <summary>Optical size for large titles.</summary>
    public static readonly FontFamily DisplayFont = new("ms-appx:///Assets/Fonts/Inter_28pt-Bold.ttf#Inter 28pt, Segoe UI Variable Display, Segoe UI");

    /// <summary>Each weight is its own font file, so the family follows the weight.</summary>
    public static FontFamily Family(Windows.UI.Text.FontWeight? w) => w is null ? Font : w.Value.Weight switch
    {
        >= 700 => Heavy, >= 600 => Semi, >= 500 => Medium, _ => Font,
    };

    /// <summary>One shape scale for the whole app: controls and covers, then grouped surfaces.</summary>
    public const double Radius = 8, RadiusGroup = 14;

    /// <summary>A quiet rounded square behind a glyph: the one icon shape the sidebar, Settings and Library share.</summary>
    public static Border Tile(string glyph, double size = 32, double icon = 18) => new()
    {
        Width = size, Height = size, CornerRadius = new CornerRadius(Radius - 2), Background = B("Surf3"), Child = Glyph(glyph, icon, "OnSurfVar"), VerticalAlignment = VerticalAlignment.Center,
    };


    /// <summary>Path data to a new geometry scaled from its 24-unit grid to <paramref name="size"/> (one per icon: a geometry cannot be shared).</summary>
    public static Microsoft.UI.Xaml.Media.Geometry Geo(string path, double size = 24)
    {
        var g = (Microsoft.UI.Xaml.Media.Geometry)Microsoft.UI.Xaml.Markup.XamlBindingHelper.ConvertValue(typeof(Microsoft.UI.Xaml.Media.Geometry), path);
        // a scale of exactly 1 makes the icon vanish, so nudge it
        var s = size == 24 ? 1.001 : size / 24;
        g.Transform = new Microsoft.UI.Xaml.Media.ScaleTransform { ScaleX = s, ScaleY = s };
        return g;
    }

    /// <summary>Swaps the icon inside an icon button, keeping its size.</summary>
    public static void SetIcon(Button b, string path)
    {
        var icon = (PathIcon)b.Content;
        icon.Data = Geo(path, icon.Width);
    }

    /// <summary>A filled icon from path data on a 24-unit grid, drawn at <paramref name="size"/> in a brush colour.</summary>
    public static PathIcon Glyph(string path, double size = 18, string color = "OnBg") => new()
    {
        Data = Geo(path, size), Width = size, Height = size, Foreground = IconBrush(color), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
    };

    public static PathIcon Solid(string path, double size, string color) => Glyph(path, size, color);

    /// <summary>Glyphs use the icon tokens, not the text ones: OnBg is the primary icon colour, OnSurfVar the secondary, Accent the active.</summary>
    public static Brush IconBrush(string key) => B(key switch { "OnBg" => "IconPrimary", "OnSurfVar" => "IconSecondary", "Accent" => "IconActive", _ => key });

    /// <summary>Fades a button's fill in and out over 160ms instead of snapping.</summary>
    public static void EaseHover(Button b) => b.Loaded += (_, _) =>
    {
        if (Microsoft.UI.Xaml.Media.VisualTreeHelper.GetChildrenCount(b) > 0 && Microsoft.UI.Xaml.Media.VisualTreeHelper.GetChild(b, 0) is ContentPresenter cp)
            cp.BackgroundTransition = new BrushTransition { Duration = TimeSpan.FromMilliseconds(160) };
    };

    /// <summary>True while a page is scrolling: hover fills and play buttons hold still so nothing flickers under the pointer.</summary>
    public static bool Scrolling { get; set; }

    public static Brush B(string key) => Theme.Brush(key);

    private static readonly double[] TypeScale = [12, 14, 16, 22, 32];

    /// <summary>One type scale for the whole app: 12 caption, 14 body, 16 lead, 22 heading, 32 title. Any size asked for snaps to the nearest.</summary>
    public static double Snap(double size) => TypeScale.MinBy(s => Math.Abs(s - size));

    /// <summary>Text in the app's type scale and its two weights (regular, semibold); digits line up in columns.</summary>
    public static TextBlock Text(string text, double size = 14, FontWeight? weight = null, string color = "OnBg", int lines = 1)
    {
        var w = weight is { Weight: >= 600 } ? FontWeights.SemiBold : FontWeights.Normal;
        var t = new TextBlock
        {
            Text = text, FontSize = Snap(size), FontWeight = w, Foreground = B(color), FontFamily = Family(w),
            TextTrimming = TextTrimming.CharacterEllipsis, MaxLines = lines, TextWrapping = lines > 1 ? TextWrapping.WrapWholeWords : TextWrapping.NoWrap,
        };
        Typography.SetNumeralAlignment(t, FontNumeralAlignment.Tabular);
        return t;
    }

    /// <summary>Makes a button's own colours win over the system's hover and pressed greys.</summary>
    public static void Colors(Button b, string rest, string hover, string? pressed = null)
    {
        b.Background = B(rest);
        b.Resources["ButtonBackground"] = B(rest);
        b.Resources["ButtonBackgroundPointerOver"] = B(hover);
        b.Resources["ButtonBackgroundPressed"] = B(pressed ?? hover);
        b.Resources["ButtonBorderBrush"] = B("Clear");
        b.Resources["ButtonBorderBrushPointerOver"] = B("Clear");
        b.Resources["ButtonBorderBrushPressed"] = B("Clear");
    }

    /// <summary>A square-cornered icon button; its fill shows only when hovered.</summary>
    public static Button IconButton(string glyph, string tip, Action click, double size = 38, double icon = 22, string color = "OnBg", string? fill = null)
    {
        var b = new Button
        {
            Content = Glyph(glyph, icon, color), Width = size, Height = size, Padding = new Thickness(0), CornerRadius = new CornerRadius(size / 2),
            BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Center,
        };
        if (fill == null) Colors(b, "Clear", "IconHover", "Surf3"); else Colors(b, fill, "Surf4");
        EaseHover(b);
        ToolTipService.SetToolTip(b, tip);
        AutomationHelper.Name(b, tip);
        b.Click += (_, _) => click();
        return b;
    }

    public static Border Cover(string? url, double size, double radius = Radius, int px = 0)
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
        var row = new Grid { ColumnSpacing = 12, Padding = new Thickness(8, 6, 8, 6), CornerRadius = new CornerRadius(Radius), Background = B("Clear"), Tag = song.Id };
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
            row.Children.Add(Cover(song.ThumbnailUrl, 48, 8, 96));
        }
        var titles = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
        titles.Children.Add(Text(song.Title, 15, FontWeights.SemiBold, current ? "Accent" : "OnBg"));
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
            var more = IconButton(More, "More", () => menu(row), 34, 17, "OnSurfVar");
            Grid.SetColumn(more, 4);
            row.Children.Add(more);
            row.RightTapped += (_, e) => { menu(row); e.Handled = true; };
        }
        row.PointerEntered += (_, _) => { if (!Scrolling) row.Background = B("Hover"); };
        row.PointerExited += (_, _) => row.Background = B("Clear");
        row.Hand().Tapped += (_, e) => { if (e.OriginalSource is not FrameworkElement { Name: "more" } && !IsButtonTap(e)) play(); };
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
    /// <summary>Lays a round play button over the bottom-right of a cover; it fades in while the pointer is over <paramref name="hover"/>.</summary>
    public static Grid HoverPlay(FrameworkElement cover, FrameworkElement hover, double button = 44)
    {
        var play = new Border
        {
            Width = button, Height = button, CornerRadius = new CornerRadius(button / 2), Background = B("Accent"), Opacity = 0, IsHitTestVisible = false,
            HorizontalAlignment = button > 48 ? HorizontalAlignment.Center : HorizontalAlignment.Right,
            VerticalAlignment = button > 48 ? VerticalAlignment.Center : VerticalAlignment.Bottom,
            Margin = button > 48 ? new Thickness(0) : new Thickness(0, 0, 10, 10),
            OpacityTransition = new ScalarTransition(), Child = Glyph(Play, 20, "OnAccent"),
        };
        var g = new Grid { HorizontalAlignment = HorizontalAlignment.Left, TranslationTransition = new Vector3Transition { Duration = TimeSpan.FromMilliseconds(160) } };
        hover.PointerEntered += (_, _) => { if (Scrolling) return; play.Opacity = 1; g.Translation = new System.Numerics.Vector3(0, -3, 0); }; // the cover lifts a touch
        hover.PointerExited += (_, _) => { play.Opacity = 0; g.Translation = default; };
        g.Children.Add(cover);
        g.Children.Add(play);
        return g;
    }

    public static StackPanel Card(string title, string subtitle, string? thumb, Action open, bool round = false, double size = 176, bool hoverPlay = false)
    {
        var card = new StackPanel { Width = size, Spacing = 8, Padding = new Thickness(8), CornerRadius = new CornerRadius(RadiusGroup), Background = B("Clear") };
        var cover = Cover(thumb, size - 16, round ? (size - 16) / 2 : 14, (int)size * 2);
        card.Children.Add(hoverPlay ? HoverPlay(cover, card) : cover);
        var words = new StackPanel { Spacing = 1 };
        words.Children.Add(Text(title, 14, FontWeights.SemiBold, "OnBg"));
        if (subtitle.Length > 0) words.Children.Add(Text(subtitle, 13, null, "OnSurfVar"));
        card.Children.Add(words);
        card.Wash().Tapped += (_, _) => open();
        return card;
    }

    public static UIElement Header(string title, string? subtitle = null)
    {
        var p = new StackPanel { Spacing = 4, Margin = new Thickness(0, 4, 0, 16) };
        var t = Text(title, 32, FontWeights.SemiBold);
        t.FontFamily = DisplayFont;
        p.Children.Add(t);
        if (subtitle != null) p.Children.Add(Text(subtitle, 15, null, "OnSurfVar"));
        return p;
    }

    public static UIElement Section(string title) => new TextBlock
    {
        Text = title, FontSize = 22, FontWeight = FontWeights.SemiBold, Foreground = B("OnBg"), FontFamily = Semi, Margin = new Thickness(0, 24, 0, 8),
    };

    /// <summary>Frosted glass: the page behind shows through, blurred. Lower tint = clearer glass; keep it above ~0.4 so text stays readable.</summary>
    public static Microsoft.UI.Xaml.Media.AcrylicBrush Glass(double tint = 0.5)
    {
        var c = Theme.Argb(Theme.Dark ? 0xFF1E1D23 : 0xFFF6F1E7);
        return new Microsoft.UI.Xaml.Media.AcrylicBrush { TintColor = c, TintOpacity = tint, TintLuminosityOpacity = Theme.Dark ? 0.55 : 0.7, FallbackColor = c };
    }

    /// <summary>Strips WinUI's own text-box chrome (box outline, focus underline, dimmed placeholder) so the host draws the field.</summary>
    public static void Plain(Control box)
    {
        foreach (var k in new[] { "TextControlBackground", "TextControlBackgroundPointerOver", "TextControlBackgroundFocused", "TextControlBorderBrush", "TextControlBorderBrushPointerOver", "TextControlBorderBrushFocused" })
            box.Resources[k] = B("Clear");
        box.Resources["TextControlBorderThemeThickness"] = new Thickness(0);
        box.Resources["TextControlBorderThemeThicknessFocused"] = new Thickness(0);
        foreach (var k in new[] { "TextControlPlaceholderForeground", "TextControlPlaceholderForegroundPointerOver", "TextControlPlaceholderForegroundFocused" })
            box.Resources[k] = B("OnSurfVar");
        foreach (var k in new[] { "TextControlForeground", "TextControlForegroundPointerOver", "TextControlForegroundFocused" })
            box.Resources[k] = B("OnBg");
        box.Background = B("Clear"); box.BorderThickness = new Thickness(0); box.FontFamily = Font; box.MinHeight = 0;
    }

    /// <summary>A text input drawn as one calm field: icon, borderless text, a hairline that turns to the accent on focus.</summary>
    public static Border Field(Control box, string icon, double height = 44)
    {
        Plain(box);
        box.FontSize = 15;
        box.VerticalAlignment = VerticalAlignment.Center;
        var row = new Grid { ColumnSpacing = 10, Padding = new Thickness(14, 0, 8, 0) };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var mag = Glyph(icon, 17, "OnSurfVar");
        mag.VerticalAlignment = VerticalAlignment.Center;
        row.Children.Add(mag);
        Grid.SetColumn(box, 1); row.Children.Add(box);
        var field = new Border { Height = height, CornerRadius = new CornerRadius(Radius + 2), Background = B("Surf2"), BorderThickness = new Thickness(1), BorderBrush = B("OutlineVar"), Child = row };
        box.GotFocus += (_, _) => field.BorderBrush = B("Accent");
        box.LostFocus += (_, _) => field.BorderBrush = B("OutlineVar");
        return field;
    }

    public static ScrollViewer ShelfRow(IEnumerable<UIElement> cards)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4 };
        foreach (var c in cards) row.Children.Add(c);
        return new ScrollViewer
        {
            Content = row, HorizontalScrollBarVisibility = ScrollBarVisibility.Hidden, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
            HorizontalScrollMode = ScrollMode.Enabled, VerticalScrollMode = ScrollMode.Disabled, Padding = new Thickness(0, 0, 0, 12),
            Margin = new Thickness(-8, 0, 0, 0), // cards carry their own 8px, so covers line up with the heading
        };
    }

    /// <summary>
    /// A titled shelf: heading, a quiet line under it, and arrows on the right that page the row (no scrollbar). Shift +
    /// wheel scrolls it too.
    /// </summary>
    public static StackPanel Shelf(string title, string? subtitle, IEnumerable<UIElement> cards)
    {
        var scroller = ShelfRow(cards);
        var head = new Grid { Margin = new Thickness(0, 32, 0, 8) };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var titles = Heading(title, subtitle);
        titles.VerticalAlignment = VerticalAlignment.Bottom;
        head.Children.Add(titles);
        var arrows = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Bottom };
        var left = IconButton(CaretLeft, "Scroll left", () => scroller.ChangeView(Math.Max(0, scroller.HorizontalOffset - scroller.ViewportWidth * 0.8), null, null), 34, 14, "OnBg");
        var right = IconButton(CaretRight, "Scroll right", () => scroller.ChangeView(scroller.HorizontalOffset + scroller.ViewportWidth * 0.8, null, null), 34, 14, "OnBg");
        Colors(left, "Surf3", "Surf4"); Colors(right, "Surf3", "Surf4");
        arrows.Children.Add(left);
        arrows.Children.Add(right);
        Grid.SetColumn(arrows, 1);
        head.Children.Add(arrows);
        var shelf = new StackPanel();
        shelf.Children.Add(head);
        shelf.Children.Add(scroller);
        return shelf;
    }

    /// <summary>A section's title with a quiet line under it.</summary>
    public static StackPanel Heading(string title, string? subtitle)
    {
        var titles = new StackPanel { Spacing = 2 };
        titles.Children.Add(Text(title, 24, FontWeights.Bold));
        if (subtitle != null) titles.Children.Add(Text(subtitle, 14, null, "OnSurfVar"));
        return titles;
    }

    public static Border Chip(string text, bool selected, Action click)
    {
        var c = new Border
        {
            CornerRadius = new CornerRadius(18), Padding = new Thickness(16, 0, 16, 0), Margin = new Thickness(0, 0, 8, 0), MinHeight = 36,
            Background = B(selected ? "OnBg" : "Surf3"),
            Child = Text(text, 14, FontWeights.SemiBold, selected ? "Bg" : "OnBg"),
        };
        ((TextBlock)c.Child).VerticalAlignment = VerticalAlignment.Center;
        (selected ? c.Hand() : c.Wash("Surf4")).Tapped += (_, _) => click();
        return c;
    }

    /// <summary>A text button: primary is the calm off-white one (one per screen), otherwise a quiet grey.</summary>
    public static Button TextButton(string text, bool primary, Action click, string? glyph = null)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        if (glyph != null) row.Children.Add(Glyph(glyph, 16, primary ? "Accent" : "OnBg"));
        row.Children.Add(Text(text, 14, FontWeights.SemiBold, primary ? "Accent" : "OnBg"));
        var b = new Button { Content = row, Height = 36, Padding = new Thickness(18, 0, 18, 0), CornerRadius = new CornerRadius(Radius), BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Center };
        Colors(b, "Surf3", "Surf4");
        b.Click += (_, _) => click();
        return b;
    }

    /// <summary>Text tabs with a thin accent line under the open one.</summary>
    public static Button Tab(string text, bool on, Action click)
    {
        var label = Text(text, 15, on ? FontWeights.SemiBold : FontWeights.Medium, on ? "OnBg" : "OnSurfVar");
        var stack = new StackPanel { Spacing = 7 };
        stack.Children.Add(label);
        stack.Children.Add(new Border { Height = 3, CornerRadius = new CornerRadius(1.5), Background = B(on ? "Accent" : "Clear") });
        var b = new Button { Content = stack, Padding = new Thickness(14, 8, 14, 0), CornerRadius = new CornerRadius(Radius), BorderThickness = new Thickness(0), MinHeight = 0 };
        Colors(b, "Clear", "Hover");
        b.Click += (_, _) => click();
        return b;
    }

    /// <summary>A visible, retryable failure line (spec §9).</summary>
    public static UIElement Failure(string what, Action retry)
    {
        var p = new StackPanel { Spacing = 12, Padding = new Thickness(0, 24, 0, 0) };
        p.Children.Add(Text(what, 15, null, "Error", 3));
        var b = TextButton("Try again", false, retry);
        b.HorizontalAlignment = HorizontalAlignment.Left;
        p.Children.Add(b);
        return p;
    }

}

public static class AutomationHelper
{
    public static void Name(DependencyObject d, string name) => Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(d, name);
}
