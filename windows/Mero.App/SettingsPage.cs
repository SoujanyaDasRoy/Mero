using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

public sealed class SettingsPage : ScrollPage
{
    /// <summary>A group of settings in a soft card with a bold heading, as on the Friends page.</summary>
    private StackPanel Card(string title)
    {
        var inner = new StackPanel { Spacing = 10, Padding = new Thickness(22) };
        inner.Children.Add(Ui.Text(title, 16, FontWeights.ExtraBold));
        Body.Children.Add(new Border { Background = Ui.B("Surf2"), CornerRadius = new CornerRadius(24), Margin = new Thickness(0, 0, 0, 16), Width = 720, HorizontalAlignment = HorizontalAlignment.Left, Child = inner });
        return inner;
    }

    public SettingsPage()
    {
        Body.Children.Add(Ui.Header("Settings"));
        var window = Card("Window");
        var tray = new StackPanel { Orientation = Orientation.Horizontal };
        void Tray()
        {
            tray.Children.Clear();
            var on = Services.Library.GetString("close_to_tray", "on") == "on";
            tray.Children.Add(Ui.Chip("Keep playing in the tray when closed", on, () => { Services.Library.SetString("close_to_tray", "on"); Tray(); }));
            tray.Children.Add(Ui.Chip("Quit when closed", !on, () => { Services.Library.SetString("close_to_tray", "off"); Tray(); }));
        }
        Tray();
        window.Children.Add(tray);
        Card("Mero ID").Children.Add(new MeroIdSettings());
        Appearance();
        Sound();
        About();
    }

    private void Appearance()
    {
        var card = Card("Appearance");
        var lib = Services.Library;
        var mode = new StackPanel { Orientation = Orientation.Horizontal };
        void Modes()
        {
            mode.Children.Clear();
            var cur = lib.GetString("theme_mode", "Dark");
            foreach (var m in new[] { "System", "Light", "Dark" })
                mode.Children.Add(Ui.Chip(m, m.Equals(cur, StringComparison.OrdinalIgnoreCase), () =>
                {
                    lib.SetString("theme_mode", m);
                    MainWindow.ApplyTheme();
                    Modes();
                }));
        }
        Modes();
        card.Children.Add(mode);

        card.Children.Add(Ui.Text("Now Playing", 13, null, "Outline"));
        var glass = new StackPanel { Orientation = Orientation.Horizontal };
        void Glass()
        {
            glass.Children.Clear();
            var on = NowPlayingView.GlassOn;
            glass.Children.Add(Ui.Chip("Glass: blurred cover art", on, () => { lib.SetString("glass", "on"); MainWindow.Main.RefreshGlass(); Glass(); }));
            glass.Children.Add(Ui.Chip("Plain", !on, () => { lib.SetString("glass", "off"); MainWindow.Main.RefreshGlass(); Glass(); }));
        }
        Glass();
        card.Children.Add(glass);

        card.Children.Add(Ui.Text("Accent", 13, null, "Outline"));
        var swatches = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
        void Swatches()
        {
            swatches.Children.Clear();
            foreach (var a in Theme.Accents)
            {
                var on = a.Name == Theme.Current.Name;
                var dot = new Border
                {
                    Width = 36, Height = 36, CornerRadius = new CornerRadius(18), Background = new SolidColorBrush(Theme.Argb(a.Swatch)),
                    BorderThickness = new Thickness(on ? 3 : 0), BorderBrush = Ui.B("OnBg"),
                };
                ToolTipService.SetToolTip(dot, a.Name);
                dot.Tapped += (_, _) =>
                {
                    lib.SetString("accent", a.Name.ToLowerInvariant());
                    MainWindow.ApplyTheme();
                    Swatches();
                };
                swatches.Children.Add(dot);
            }
        }
        Swatches();
        card.Children.Add(swatches);
    }

    private void Sound()
    {
        Card("Sound").Children.Add(Ui.Chip("Open Equalizer", false, () => Nav.To(typeof(EqualizerPage))));
    }

    private void About()
    {
        var card = Card("About");
        card.Children.Add(Ui.Text("Mero for Windows · free and ad-free · GPL-3.0", 14, null, "OnSurfVar"));
        card.Children.Add(Ui.Text("Music streams anonymously from YouTube Music. There is no Google sign-in.", 14, null, "OnSurfVar", 2));
        card.Children.Add(Ui.Text("Version " + Updater.Version, 14, null, "OnSurfVar", 2));
        if (!Updater.Installed) return;
        var status = Ui.Text("", 14, null, "OnSurfVar", 2);
        var row = new StackPanel { Orientation = Orientation.Horizontal };
        var btn = Ui.Chip("Check for updates", false, async () =>
        {
            status.Text = "Checking…";
            try
            {
                var v = await Updater.CheckAsync();
                if (v == null) { status.Text = "Mero is up to date."; return; }
                status.Text = "Version " + v + " is ready.";
                row.Children.Add(Ui.Chip("Restart to update", true, Updater.ApplyAndRestart));
            }
            catch (Exception e) { status.Text = "Could not check: " + e.Message; }
        });
        row.Children.Add(btn);
        card.Children.Add(row);
        card.Children.Add(status);
    }
}
