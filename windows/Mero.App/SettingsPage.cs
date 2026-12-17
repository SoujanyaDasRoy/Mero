using Mero.Core.Data;
using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

/// <summary>
/// Settings as grouped lists, in the manner of a Mac settings window: each row is a coloured tile, a name with one
/// plain line under it, and its control on the right. Groups are soft cards with a quiet heading above.
/// </summary>
public sealed class SettingsPage : ScrollPage
{
    private static Library Lib => Services.Library;

    /// <summary>A soft card of rows with a small heading above it. Rows are divided by a faint line that starts at the text.</summary>
    private void Group(string title, params UIElement[] rows)
    {
        var heading = Ui.Text(title, 13, FontWeights.SemiBold, "OnSurfVar");
        heading.Margin = new Thickness(8, 22, 0, 8);
        var list = new StackPanel();
        for (var i = 0; i < rows.Length; i++)
        {
            if (i > 0) list.Children.Add(new Border { Height = 1, Margin = new Thickness(66, 0, 0, 0), Background = Ui.B("OutlineVar"), Opacity = 0.5 });
            list.Children.Add(rows[i]);
        }
        var card = new Border { Background = Ui.B("Surf1"), CornerRadius = new CornerRadius(Ui.RadiusGroup), Child = list };
        var box = new StackPanel { Width = 820, HorizontalAlignment = HorizontalAlignment.Left };
        box.Children.Add(heading); box.Children.Add(card);
        Body.Children.Add(box);
    }

    /// <summary>One setting: tile, name, a line of help, and the control on the right (or a chevron for a row you open).</summary>
    private static Grid Row(string glyph, string title, string? help, UIElement? control)
    {
        var g = new Grid { Padding = new Thickness(16, 12, 16, 12), ColumnSpacing = 16, MinHeight = 64 };
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var icon = Ui.Glyph(glyph, 20, "OnSurfVar");
        icon.Width = 34; icon.VerticalAlignment = VerticalAlignment.Center;
        g.Children.Add(icon);
        var words = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
        words.Children.Add(Ui.Text(title, 15, FontWeights.SemiBold));
        if (help != null) words.Children.Add(Ui.Text(help, 13, null, "OnSurfVar", 2));
        Grid.SetColumn(words, 1); g.Children.Add(words);
        if (control is FrameworkElement c) { c.VerticalAlignment = VerticalAlignment.Center; Grid.SetColumn(c, 2); g.Children.Add(c); }
        return g;
    }

    /// <summary>A row you press to open something: the whole row reacts, a chevron says so.</summary>
    private static Button LinkRow(string glyph, string title, string help, Action open)
    {
        var chevron = Ui.Glyph(Ui.Chevron, 18, "OnSurfVar");
        var b = new Button
        {
            Content = Row(glyph, title, help, chevron), HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Padding = new Thickness(0), CornerRadius = new CornerRadius(Ui.RadiusGroup), BorderThickness = new Thickness(0),
        };
        Ui.Colors(b, "Clear", "Surf2");
        b.Click += (_, _) => open();
        return b;
    }

    /// <summary>Two or three choices in one rounded track; the chosen one is lifted.</summary>
    private static Border Segmented(string[] options, Func<string> current, Action<string> pick)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 2 };
        void Fill()
        {
            row.Children.Clear();
            var cur = current();
            foreach (var o in options)
            {
                var chip = Ui.Chip(o, o.Equals(cur, StringComparison.OrdinalIgnoreCase), () => { pick(o); Fill(); });
                chip.Margin = new Thickness(0); chip.MinHeight = 32; chip.CornerRadius = new CornerRadius(16); chip.Padding = new Thickness(16, 0, 16, 0);
                row.Children.Add(chip);
            }
        }
        Fill();
        return new Border { Background = Ui.B("Surf3"), CornerRadius = new CornerRadius(19), Padding = new Thickness(3), Child = row };
    }

    public SettingsPage()
    {
        Body.Children.Add(Ui.Header("Settings"));

        Group("General",
            Row(Ui.AppWindow, "Close button", "Keep music playing from the tray, or quit Mero",
                Segmented(["Tray", "Quit"], () => Lib.GetString("close_to_tray", "on") == "on" ? "Tray" : "Quit", v => Lib.SetString("close_to_tray", v == "Tray" ? "on" : "off"))));

        var id = new StackPanel { Padding = new Thickness(16, 4, 16, 16) };
        id.Children.Add(new MeroIdSettings());
        var idCard = new StackPanel();
        idCard.Children.Add(Row(Ui.Sync, "Mero ID", "Keep your library with you on every device", null));
        idCard.Children.Add(new Border { Margin = new Thickness(66, 0, 0, 0), Child = id });
        Group("Account", idCard);

        Group("Appearance",
            Row(Ui.ThemeHalf, "Theme", "Follow Windows, or stay light or dark",
                Segmented(["System", "Light", "Dark"], () => Lib.GetString("theme_mode", "Dark"), v => { Lib.SetString("theme_mode", v); MainWindow.ApplyTheme(); })),
            Row(Ui.Image, "Now Playing", "Blur the cover art behind the song",
                Segmented(["Glass", "Plain"], () => NowPlayingView.GlassOn ? "Glass" : "Plain", v => { Lib.SetString("glass", v == "Glass" ? "on" : "off"); MainWindow.Main.RefreshGlass(); })),
            AccentRow());

        Group("Sound", LinkRow(Ui.Eq, "Equalizer", "Bass, treble and presets tuned for your headphones", () => Nav.To(typeof(EqualizerPage))));

        About();
    }

    /// <summary>The accent colours as dots under the name; the chosen one wears a ring.</summary>
    private static Grid AccentRow()
    {
        var row = Row(Ui.Drop, "Accent colour", null, null);
        ((FrameworkElement)row.Children[0]).VerticalAlignment = VerticalAlignment.Top;
        var words = (StackPanel)row.Children[1];
        words.Children.Add(Ui.Text("Buttons, sliders and highlights", 13, null, "OnSurfVar"));
        var dots = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10, Margin = new Thickness(0, 10, 0, 0) };
        words.Children.Add(new ScrollViewer { Content = dots, HorizontalScrollBarVisibility = ScrollBarVisibility.Hidden, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled, HorizontalScrollMode = ScrollMode.Enabled, VerticalScrollMode = ScrollMode.Disabled, Padding = new Thickness(0, 4, 0, 4) });
        void Fill()
        {
            dots.Children.Clear();
            foreach (var a in Theme.Accents)
            {
                var on = a.Name == Theme.Current.Name;
                var ring = new Border { Width = 34, Height = 34, CornerRadius = new CornerRadius(17), BorderThickness = new Thickness(2), BorderBrush = on ? Ui.B("OnBg") : Ui.B("Clear"), Padding = new Thickness(3) };
                ring.Child = new Border { CornerRadius = new CornerRadius(14), Background = new SolidColorBrush(Theme.Argb(a.Swatch)) };
                ToolTipService.SetToolTip(ring, a.Name);
                ring.Hand().Tapped += (_, _) => { Lib.SetString("accent", a.Name.ToLowerInvariant()); MainWindow.ApplyTheme(); Fill(); };
                dots.Children.Add(ring);
            }
        }
        Fill();
        return row;
    }

    private void About()
    {
        var rows = new List<UIElement> { Row(Ui.Info, "Mero for Windows", Updater.Installed ? "Version " + Updater.Version : "Development build", null) };
        if (Updater.Installed)
        {
            var status = Ui.Text("", 13, null, "OnSurfVar");
            var action = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
            action.Children.Add(status);
            var btn = Ui.TextButton("Check for updates", false, async () =>
            {
                status.Text = "Checking…";
                try
                {
                    var v = await Updater.CheckAsync();
                    if (v == null) { status.Text = "Mero is up to date."; return; }
                    status.Text = "Version " + v + " is ready.";
                    action.Children.Add(Ui.TextButton("Restart to update", true, Updater.ApplyAndRestart));
                }
                catch (Exception e) { status.Text = "Could not check: " + e.Message; }
            }, Ui.Refresh);
            action.Children.Insert(0, btn);
            rows.Add(Row(Ui.Refresh, "Updates", "New versions arrive on their own", action));
        }
        Group("About", [.. rows]);
        var note = Ui.Text("Free and ad-free, under the GPL-3.0. Music streams anonymously from YouTube Music, and there is no Google sign-in.", 13, null, "OnSurfVar", 3);
        note.Margin = new Thickness(8, 12, 0, 0); note.MaxWidth = 700; note.HorizontalAlignment = HorizontalAlignment.Left;
        Body.Children.Add(note);
    }
}
